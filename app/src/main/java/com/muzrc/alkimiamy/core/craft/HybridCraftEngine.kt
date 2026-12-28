package com.muzrc.alkimiamy.core.craft

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.room.withTransaction
import com.muzrc.alkimiamy.core.achievement.AchievementManager
import com.muzrc.alkimiamy.core.achievement.MedalReadyEvent
import com.muzrc.alkimiamy.core.ai.AiCraftResponse
import com.muzrc.alkimiamy.core.ai.GeminiCraftClient
import com.muzrc.alkimiamy.core.security.ApiKeyStore
import com.muzrc.alkimiamy.data.local.CraftDatabase
import com.muzrc.alkimiamy.data.local.ElementEntity
import com.muzrc.alkimiamy.data.local.PlayerProfileEntity
import com.muzrc.alkimiamy.data.local.RecipeEntity
import kotlinx.coroutines.CompletableDeferred
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

sealed class CraftOutcome {
    data class Success(
        val element: ElementEntity,
        val source: String, // "base" | "cache" | "ai"
        val isNewDiscovery: Boolean,
        val isAiFirstDiscovery: Boolean,
        val isSecretDiscovery: Boolean,
        val ingredientCount: Int,
        val newlyReadyMedals: List<MedalReadyEvent>
    ) : CraftOutcome()

    data class TimedOut(
        val reason: String,
        val autoSwitchedOffline: Boolean,
        val newlyReadyMedals: List<MedalReadyEvent>
    ) : CraftOutcome()

    data class SwitchedToOffline(
        val reason: String,
        val httpCode: Int,
        val newlyReadyMedals: List<MedalReadyEvent>
    ) : CraftOutcome()

    data class NoRecipeOffline(
        val hasApiKey: Boolean,
        val isOnline: Boolean,
        val reason: String,
        val newlyReadyMedals: List<MedalReadyEvent>
    ) : CraftOutcome()

    data class Error(val message: String) : CraftOutcome()
}

class HybridCraftEngine(
    private val context: Context,
    private val database: CraftDatabase,
    private val apiKeyStore: ApiKeyStore,
    private val geminiClient: GeminiCraftClient,
    private val achievementManager: AchievementManager,
    private val isHybridModeEnabled: () -> Boolean,
    private val onSwitchToOfflineMode: () -> Unit
) {

    private val dao = database.craftDao()
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<CraftOutcome>>()
    private val consecutiveTimeouts = AtomicInteger(0)

    suspend fun craft(idA: String, idB: String): CraftOutcome = craftMany(listOf(idA, idB))

    suspend fun craftMany(ids: List<String>): CraftOutcome {
        val sortedIds = TextNormalizer.sortedIngredientIds(ids)
        if (sortedIds.size < MIN_INGREDIENTS) {
            return CraftOutcome.Error("Place at least 2 elements in the Hex Forge.")
        }
        if (sortedIds.size > MAX_INGREDIENTS) {
            return CraftOutcome.Error("Hex Forge supports up to 6 elements per mix.")
        }

        val comboKey = TextNormalizer.canonicalComboKey(sortedIds)
        val newDeferred = CompletableDeferred<CraftOutcome>()
        val existingDeferred = inFlight.putIfAbsent(comboKey, newDeferred)
        if (existingDeferred != null) {
            return existingDeferred.await()
        }

        return try {
            val outcome = executeCraft(sortedIds, comboKey)
            newDeferred.complete(outcome)
            outcome
        } catch (e: Exception) {
            val err = CraftOutcome.Error(e.message ?: "Crafting failed unexpectedly.")
            newDeferred.complete(err)
            err
        } finally {
            inFlight.remove(comboKey, newDeferred)
        }
    }

    private suspend fun executeCraft(sortedIds: List<String>, comboKey: String): CraftOutcome {
        val resolvedIngredients = ArrayList<ElementEntity>(sortedIds.size)
        for (id in sortedIds) {
            val el = dao.getElementById(id)
                ?: return CraftOutcome.Error("Element '$id' not found.")
            resolvedIngredients.add(el)
        }

        val isSameElement = resolvedIngredients.all { it.id == resolvedIngredients[0].id }
        val isMultiMix = resolvedIngredients.size >= 3
        val usageIds = resolvedIngredients.map { it.id }.distinct()
        dao.incrementUseCounts(usageIds)

        val hybridActive = isHybridModeEnabled()
        val computedTier = (resolvedIngredients.maxOfOrNull { it.tier } ?: 0) + 1

        // --- LAYER 1: Local Room DB (Base 2..6 + Secret Recipes + Cached AI Recipes) ---
        val existingRecipe = dao.getRecipeByPairKey(comboKey)
        if (existingRecipe != null) {
            val resultEl = dao.getElementById(existingRecipe.resultElementId)
            if (resultEl != null) {
                val now = System.currentTimeMillis()
                var isNewDiscovery = false

                val updatedElement = database.withTransaction {
                    dao.markRecipeDiscovered(comboKey)
                    if (!resultEl.discovered) {
                        isNewDiscovery = true
                        dao.markElementDiscovered(
                            id = resultEl.id,
                            discoveredAt = now,
                            pairKey = comboKey,
                            tier = if (resultEl.tier > 0) resultEl.tier else computedTier
                        )
                    }
                    dao.getElementById(resultEl.id) ?: resultEl
                }

                val isSecretDisc = (updatedElement.isSecret || existingRecipe.isSecret) && isNewDiscovery
                val profile = recordCraftStats(
                    success = true,
                    isNewDiscovery = isNewDiscovery,
                    isSameElement = isSameElement,
                    isMultiMixSuccess = isMultiMix,
                    isOfflineDiscovery = !hybridActive && isNewDiscovery
                )
                val readyMedals = achievementManager.recalculateAll(profile)

                val displaySource = if (existingRecipe.source == "ai") "cache" else "base"
                return CraftOutcome.Success(
                    element = updatedElement,
                    source = displaySource,
                    isNewDiscovery = isNewDiscovery,
                    isAiFirstDiscovery = false,
                    isSecretDiscovery = isSecretDisc,
                    ingredientCount = resolvedIngredients.size,
                    newlyReadyMedals = readyMedals
                )
            }
        }

        // --- LAYER 2: Online BYOK Gemini AI ---
        val apiKey = apiKeyStore.getApiKey()
        val online = isNetworkAvailable()

        if (!hybridActive || apiKey.isNullOrBlank() || !online) {
            val profile = recordCraftStats(
                success = false,
                isNewDiscovery = false,
                isSameElement = isSameElement,
                isMultiMixSuccess = false,
                isOfflineDiscovery = false
            )
            val readyMedals = achievementManager.recalculateAll(profile)
            val formulaPreview = if (resolvedIngredients.size <= 3) {
                resolvedIngredients.joinToString(" + ") { it.name }
            } else {
                "this ${resolvedIngredients.size}-element mix"
            }
            val reason = when {
                !hybridActive -> "No offline recipe for $formulaPreview."
                apiKey.isNullOrBlank() -> "Add your Gemini API key in Settings for infinite AI mixes."
                else -> "No internet connection. Playing with classic & secret offline recipes."
            }
            return CraftOutcome.NoRecipeOffline(
                hasApiKey = !apiKey.isNullOrBlank(),
                isOnline = online,
                reason = reason,
                newlyReadyMedals = readyMedals
            )
        }

        val hintCategories = resolvedIngredients.map { it.category }.distinct()
        val existingHints = dao.getElementNamesByCategories(hintCategories, 24)
        val modelName = apiKeyStore.getModelName()
        val ingredientNames = resolvedIngredients.map { it.name }

        when (val aiResp = geminiClient.craftMany(ingredientNames, existingHints, apiKey, modelName)) {
            is AiCraftResponse.Success -> {
                consecutiveTimeouts.set(0)
                val cleanName = TextNormalizer.sanitizeDisplayName(aiResp.rawName)
                if (cleanName == null) {
                    val profile = recordCraftStats(false, false, isSameElement, false, false)
                    val readyMedals = achievementManager.recalculateAll(profile)
                    return CraftOutcome.NoRecipeOffline(
                        hasApiKey = true,
                        isOnline = true,
                        reason = "AI returned an invalid concept. Try again.",
                        newlyReadyMedals = readyMedals
                    )
                }

                val category = TextNormalizer.sanitizeCategory(aiResp.rawCategory)
                val emoji = TextNormalizer.sanitizeEmojiForAndroid8(aiResp.rawEmoji, category)
                val normKey = TextNormalizer.normalizeKey(cleanName)
                val now = System.currentTimeMillis()
                val encodedIngredients = TextNormalizer.encodeIngredientIds(sortedIds)

                var isNewDiscovery = false
                var isAiFirstDiscovery = false

                val finalElement = database.withTransaction {
                    var matched = dao.getElementByNormalizedKey(normKey)
                    if (matched == null) {
                        for (singularKey in TextNormalizer.candidateSingularKeys(normKey)) {
                            val candidate = dao.getElementByNormalizedKey(singularKey)
                            if (candidate != null) {
                                matched = candidate
                                break
                            }
                        }
                    }

                    val resolvedElement = if (matched != null) {
                        if (!matched.discovered) {
                            isNewDiscovery = true
                            dao.markElementDiscovered(
                                id = matched.id,
                                discoveredAt = now,
                                pairKey = comboKey,
                                tier = if (matched.tier > 0) matched.tier else computedTier
                            )
                            dao.getElementById(matched.id) ?: matched
                        } else {
                            matched
                        }
                    } else {
                        val candidateId = resolveUniqueElementId(TextNormalizer.toSlugId(cleanName))
                        val newEntity = ElementEntity(
                            id = candidateId,
                            name = cleanName,
                            normalizedKey = normKey,
                            emoji = emoji,
                            category = category,
                            source = "ai",
                            tier = computedTier,
                            discovered = true,
                            isFirstDiscovery = true,
                            discoveredAt = now,
                            firstRecipePairKey = comboKey,
                            useCount = 0,
                            isSecret = false
                        )
                        val insertedRow = dao.insertElementIgnore(newEntity)
                        if (insertedRow != -1L) {
                            isNewDiscovery = true
                            isAiFirstDiscovery = true
                            newEntity
                        } else {
                            dao.getElementByNormalizedKey(normKey) ?: newEntity
                        }
                    }

                    dao.insertRecipeIgnore(
                        RecipeEntity(
                            pairKey = comboKey,
                            elementAId = sortedIds[0],
                            elementBId = sortedIds[1],
                            resultElementId = resolvedElement.id,
                            source = "ai",
                            discoveredByPlayer = true,
                            createdAt = now,
                            ingredientIds = encodedIngredients,
                            ingredientCount = sortedIds.size,
                            isSecret = false
                        )
                    )
                    resolvedElement
                }

                val isSecretDisc = finalElement.isSecret && isNewDiscovery
                val profile = recordCraftStats(
                    success = true,
                    isNewDiscovery = isNewDiscovery,
                    isSameElement = isSameElement,
                    isMultiMixSuccess = isMultiMix,
                    isOfflineDiscovery = false
                )
                val readyMedals = achievementManager.recalculateAll(profile)

                return CraftOutcome.Success(
                    element = finalElement,
                    source = "ai",
                    isNewDiscovery = isNewDiscovery,
                    isAiFirstDiscovery = isAiFirstDiscovery,
                    isSecretDiscovery = isSecretDisc,
                    ingredientCount = sortedIds.size,
                    newlyReadyMedals = readyMedals
                )
            }

            is AiCraftResponse.TimedOut -> {
                val count = consecutiveTimeouts.incrementAndGet()
                val switchOffline = count >= MAX_CONSECUTIVE_TIMEOUTS_BEFORE_OFFLINE
                if (switchOffline) {
                    consecutiveTimeouts.set(0)
                    onSwitchToOfflineMode()
                }
                val profile = recordCraftStats(false, false, isSameElement, false, false)
                val readyMedals = achievementManager.recalculateAll(profile)
                val msg = if (switchOffline) {
                    "AI timed out twice in a row. Switched to Offline mode."
                } else {
                    aiResp.reason
                }
                return CraftOutcome.TimedOut(
                    reason = msg,
                    autoSwitchedOffline = switchOffline,
                    newlyReadyMedals = readyMedals
                )
            }

            is AiCraftResponse.ServerRejected -> {
                consecutiveTimeouts.set(0)
                onSwitchToOfflineMode()
                val profile = recordCraftStats(false, false, isSameElement, false, false)
                val readyMedals = achievementManager.recalculateAll(profile)
                return CraftOutcome.SwitchedToOffline(
                    reason = aiResp.reason,
                    httpCode = aiResp.httpCode,
                    newlyReadyMedals = readyMedals
                )
            }

            is AiCraftResponse.ParseFailure -> {
                consecutiveTimeouts.set(0)
                val profile = recordCraftStats(false, false, isSameElement, false, false)
                val readyMedals = achievementManager.recalculateAll(profile)
                return CraftOutcome.NoRecipeOffline(
                    hasApiKey = true,
                    isOnline = true,
                    reason = aiResp.reason,
                    newlyReadyMedals = readyMedals
                )
            }
        }
    }

    private suspend fun resolveUniqueElementId(baseSlug: String): String {
        if (dao.getElementById(baseSlug) == null) return baseSlug
        var suffix = 2
        while (dao.getElementById("${baseSlug}_$suffix") != null) {
            suffix++
        }
        return "${baseSlug}_$suffix"
    }

    private suspend fun recordCraftStats(
        success: Boolean,
        isNewDiscovery: Boolean,
        isSameElement: Boolean,
        isMultiMixSuccess: Boolean,
        isOfflineDiscovery: Boolean
    ): PlayerProfileEntity {
        val now = System.currentTimeMillis()
        val current = dao.getProfile() ?: PlayerProfileEntity(startedAt = now)

        var dailyStreak = current.dailyStreak
        var maxDailyStreak = current.maxDailyStreak
        var lastDay = current.lastDiscoveryDay

        if (isNewDiscovery) {
            val today = LocalDate.now()
            val todayStr = today.toString()
            if (lastDay.isEmpty()) {
                dailyStreak = 1
                lastDay = todayStr
            } else if (lastDay != todayStr) {
                val prevDate = try {
                    LocalDate.parse(lastDay)
                } catch (_: Exception) {
                    null
                }
                dailyStreak = if (prevDate != null && ChronoUnit.DAYS.between(prevDate, today) == 1L) {
                    dailyStreak + 1
                } else {
                    1
                }
                lastDay = todayStr
            }
            if (dailyStreak > maxDailyStreak) maxDailyStreak = dailyStreak
        }

        val newOfflineStreak = when {
            isOfflineDiscovery -> current.offlineDiscoveryStreak + 1
            isNewDiscovery -> 0
            else -> current.offlineDiscoveryStreak
        }
        val newMaxOfflineStreak = maxOf(current.maxOfflineDiscoveryStreak, newOfflineStreak)

        val updated = current.copy(
            totalCrafts = current.totalCrafts + 1,
            successfulCrafts = current.successfulCrafts + if (success) 1 else 0,
            failedCrafts = current.failedCrafts + if (!success) 1 else 0,
            sameElementCrafts = current.sameElementCrafts + if (isSameElement) 1 else 0,
            multiMixCrafts = current.multiMixCrafts + if (isMultiMixSuccess) 1 else 0,
            offlineDiscoveryStreak = newOfflineStreak,
            maxOfflineDiscoveryStreak = newMaxOfflineStreak,
            dailyStreak = dailyStreak,
            maxDailyStreak = maxDailyStreak,
            lastDiscoveryDay = lastDay,
            startedAt = if (current.startedAt > 0L) current.startedAt else now
        )
        dao.upsertProfile(updated)
        return updated
    }

    fun isNetworkAvailable(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    companion object {
        const val MIN_INGREDIENTS = 2
        const val MAX_INGREDIENTS = 6
        private const val MAX_CONSECUTIVE_TIMEOUTS_BEFORE_OFFLINE = 2
    }
}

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

sealed class CraftOutcome {
    data class Success(
        val element: ElementEntity,
        val source: String, // "base" | "cache" | "ai"
        val isNewDiscovery: Boolean,
        val isAiFirstDiscovery: Boolean,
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

/**
 * 4-layer Hybrid Crafting Engine with strict anti-duplicate resolution,
 * in-flight request deduplication, and automatic fallback to Offline mode
 * whenever the BYOK Gemini server rejects a request.
 */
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

    suspend fun craft(idA: String, idB: String): CraftOutcome {
        val pairKey = TextNormalizer.canonicalPairKey(idA, idB)

        // Deduplicate concurrent double-drops of the exact same pair
        val newDeferred = CompletableDeferred<CraftOutcome>()
        val existingDeferred = inFlight.putIfAbsent(pairKey, newDeferred)
        if (existingDeferred != null) {
            return existingDeferred.await()
        }

        return try {
            val outcome = executeCraft(idA.trim(), idB.trim(), pairKey)
            newDeferred.complete(outcome)
            outcome
        } catch (e: Exception) {
            val err = CraftOutcome.Error(e.message ?: "Crafting failed unexpectedly.")
            newDeferred.complete(err)
            err
        } finally {
            inFlight.remove(pairKey, newDeferred)
        }
    }

    private suspend fun executeCraft(idA: String, idB: String, pairKey: String): CraftOutcome {
        val elA = dao.getElementById(idA)
            ?: return CraftOutcome.Error("Element '$idA' not found.")
        val elB = dao.getElementById(idB)
            ?: return CraftOutcome.Error("Element '$idB' not found.")

        val isSameElement = elA.id == elB.id
        val usageIds = if (isSameElement) listOf(elA.id) else listOf(elA.id, elB.id)
        dao.incrementUseCounts(usageIds)

        val hybridActive = isHybridModeEnabled()

        // --- LAYER 1: Local Room DB (Base Recipes + Previously Cached AI Recipes) ---
        val existingRecipe = dao.getRecipeByPairKey(pairKey)
        if (existingRecipe != null) {
            val resultEl = dao.getElementById(existingRecipe.resultElementId)
            if (resultEl != null) {
                val now = System.currentTimeMillis()
                val computedTier = maxOf(elA.tier, elB.tier) + 1
                var isNewDiscovery = false

                val updatedElement = database.withTransaction {
                    dao.markRecipeDiscovered(pairKey)
                    if (!resultEl.discovered) {
                        isNewDiscovery = true
                        dao.markElementDiscovered(
                            id = resultEl.id,
                            discoveredAt = now,
                            pairKey = pairKey,
                            tier = if (resultEl.tier > 0) resultEl.tier else computedTier
                        )
                    }
                    dao.getElementById(resultEl.id) ?: resultEl
                }

                val profile = recordCraftStats(
                    success = true,
                    isNewDiscovery = isNewDiscovery,
                    isSameElement = isSameElement,
                    isOfflineDiscovery = !hybridActive && isNewDiscovery
                )
                val readyMedals = achievementManager.recalculateAll(profile)

                val displaySource = if (existingRecipe.source == "ai") "cache" else "base"
                return CraftOutcome.Success(
                    element = updatedElement,
                    source = displaySource,
                    isNewDiscovery = isNewDiscovery,
                    isAiFirstDiscovery = false,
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
                isOfflineDiscovery = false
            )
            val readyMedals = achievementManager.recalculateAll(profile)
            val reason = when {
                !hybridActive -> "No offline recipe for ${elA.name} + ${elB.name}."
                apiKey.isNullOrBlank() -> "Add your Gemini API key in Settings to unlock infinite AI crafting."
                else -> "No internet connection. Playing with classic offline recipes."
            }
            return CraftOutcome.NoRecipeOffline(
                hasApiKey = !apiKey.isNullOrBlank(),
                isOnline = online,
                reason = reason,
                newlyReadyMedals = readyMedals
            )
        }

        val hintCategories = listOf(elA.category, elB.category).distinct()
        val existingHints = dao.getElementNamesByCategories(hintCategories, 24)
        val modelName = apiKeyStore.getModelName()

        when (val aiResp = geminiClient.craft(elA.name, elB.name, existingHints, apiKey, modelName)) {
            is AiCraftResponse.Success -> {
                val cleanName = TextNormalizer.sanitizeDisplayName(aiResp.rawName)
                if (cleanName == null) {
                    val profile = recordCraftStats(false, false, isSameElement, false)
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
                val computedTier = maxOf(elA.tier, elB.tier) + 1
                val (sortedA, sortedB) = TextNormalizer.sortedPair(elA.id, elB.id)

                var isNewDiscovery = false
                var isAiFirstDiscovery = false

                val finalElement = database.withTransaction {
                    // Anti-duplicate resolution: exact normalizedKey -> safe singular match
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
                                pairKey = pairKey,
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
                            firstRecipePairKey = pairKey,
                            useCount = 0
                        )
                        val insertedRow = dao.insertElementIgnore(newEntity)
                        if (insertedRow != -1L) {
                            isNewDiscovery = true
                            isAiFirstDiscovery = true
                            newEntity
                        } else {
                            // Concurrent insert won — re-fetch canonical element
                            dao.getElementByNormalizedKey(normKey) ?: newEntity
                        }
                    }

                    dao.insertRecipeIgnore(
                        RecipeEntity(
                            pairKey = pairKey,
                            elementAId = sortedA,
                            elementBId = sortedB,
                            resultElementId = resolvedElement.id,
                            source = "ai",
                            discoveredByPlayer = true,
                            createdAt = now
                        )
                    )
                    resolvedElement
                }

                val profile = recordCraftStats(
                    success = true,
                    isNewDiscovery = isNewDiscovery,
                    isSameElement = isSameElement,
                    isOfflineDiscovery = false
                )
                val readyMedals = achievementManager.recalculateAll(profile)

                return CraftOutcome.Success(
                    element = finalElement,
                    source = "ai",
                    isNewDiscovery = isNewDiscovery,
                    isAiFirstDiscovery = isAiFirstDiscovery,
                    newlyReadyMedals = readyMedals
                )
            }

            is AiCraftResponse.ServerRejected -> {
                // Decision #4: unlimited BYOK until server rejects -> auto-switch to Offline mode
                onSwitchToOfflineMode()
                val profile = recordCraftStats(false, false, isSameElement, false)
                val readyMedals = achievementManager.recalculateAll(profile)
                return CraftOutcome.SwitchedToOffline(
                    reason = aiResp.reason,
                    httpCode = aiResp.httpCode,
                    newlyReadyMedals = readyMedals
                )
            }

            is AiCraftResponse.ParseFailure -> {
                val profile = recordCraftStats(false, false, isSameElement, false)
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
}

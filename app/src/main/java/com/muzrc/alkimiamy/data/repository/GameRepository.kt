package com.muzrc.alkimiamy.data.repository

import android.content.Context
import androidx.room.withTransaction
import com.muzrc.alkimiamy.core.achievement.AchievementDefinitions
import com.muzrc.alkimiamy.core.achievement.AchievementManager
import com.muzrc.alkimiamy.core.achievement.ClaimResult
import com.muzrc.alkimiamy.core.achievement.MedalReadyEvent
import com.muzrc.alkimiamy.core.ai.GeminiCraftClient
import com.muzrc.alkimiamy.core.ai.TestKeyResult
import com.muzrc.alkimiamy.core.backup.BackupManager
import com.muzrc.alkimiamy.core.backup.BackupSettingsSnapshot
import com.muzrc.alkimiamy.core.craft.CraftOutcome
import com.muzrc.alkimiamy.core.craft.HybridCraftEngine
import com.muzrc.alkimiamy.core.craft.TextNormalizer
import com.muzrc.alkimiamy.core.security.ApiKeyStore
import com.muzrc.alkimiamy.data.local.CraftDatabase
import com.muzrc.alkimiamy.data.local.ElementEntity
import com.muzrc.alkimiamy.data.local.PlayerProfileEntity
import com.muzrc.alkimiamy.data.local.RecipeEntity
import com.muzrc.alkimiamy.data.local.WorkspaceItemEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.Locale

class GameRepository private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val database = CraftDatabase.getInstance(appContext)
    private val dao = database.craftDao()
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    val apiKeyStore = ApiKeyStore(appContext)
    private val geminiClient = GeminiCraftClient()
    private val achievementManager = AchievementManager(dao)
    private val backupManager = BackupManager(database, achievementManager)

    private val craftEngine = HybridCraftEngine(
        context = appContext,
        database = database,
        apiKeyStore = apiKeyStore,
        geminiClient = geminiClient,
        achievementManager = achievementManager,
        isHybridModeEnabled = { getEngineMode() == "hybrid" },
        onSwitchToOfflineMode = { setEngineMode("offline") }
    )

    private val initMutex = Mutex()
    @Volatile
    private var initialized = false

    suspend fun initializeIfNeeded() = withContext(Dispatchers.IO) {
        if (initialized) return@withContext
        initMutex.withLock {
            if (initialized) return@withLock
            seedStartersAndBaseRecipes()
            ensureProfileExists()
            val profile = dao.getProfile() ?: PlayerProfileEntity(startedAt = System.currentTimeMillis())
            achievementManager.recalculateAll(profile)
            initialized = true
        }
    }

    private suspend fun ensureProfileExists() {
        if (dao.getProfile() == null) {
            dao.upsertProfile(PlayerProfileEntity(startedAt = System.currentTimeMillis()))
        }
    }

    private suspend fun seedStartersAndBaseRecipes() {
        val now = System.currentTimeMillis()
        val starters = listOf(
            ElementEntity("water", "Water", "water", "\uD83D\uDCA7", "water", "starter", 0, true, false, now, null, 0, false),
            ElementEntity("fire", "Fire", "fire", "\uD83D\uDD25", "fire", "starter", 0, true, false, now + 1, null, 0, false),
            ElementEntity("wind", "Wind", "wind", "\uD83D\uDCA8", "wind", "starter", 0, true, false, now + 2, null, 0, false),
            ElementEntity("earth", "Earth", "earth", "\uD83C\uDF0D", "earth", "starter", 0, true, false, now + 3, null, 0, false)
        )

        val assetJson = readAssetTextOrNull(BASE_RECIPES_ASSET)
        database.withTransaction {
            dao.insertElementsIgnore(starters)

            if (!assetJson.isNullOrBlank()) {
                val root = JSONObject(assetJson)
                val elementsArr = root.optJSONArray("elements") ?: JSONArray()
                val baseElements = ArrayList<ElementEntity>(elementsArr.length())
                val secretElementIds = ArrayList<String>()

                for (i in 0 until elementsArr.length()) {
                    val obj = elementsArr.optJSONObject(i) ?: continue
                    val id = obj.optString("id", "").trim().lowercase(Locale.US)
                    val cleanName = TextNormalizer.sanitizeDisplayName(obj.optString("name", "")) ?: continue
                    if (id.isEmpty()) continue
                    val category = TextNormalizer.sanitizeCategory(obj.optString("category", "misc"))
                    val emoji = TextNormalizer.sanitizeEmojiForAndroid8(obj.optString("emoji", ""), category)
                    val normKey = TextNormalizer.normalizeKey(cleanName)
                    val isStarter = id in setOf("water", "fire", "wind", "earth")
                    val isSecret = obj.optBoolean("secret", false)
                    if (isSecret) secretElementIds.add(id)

                    baseElements.add(
                        ElementEntity(
                            id = id,
                            name = cleanName,
                            normalizedKey = normKey,
                            emoji = emoji,
                            category = category,
                            source = if (isStarter) "starter" else "base",
                            tier = if (isStarter) 0 else obj.optInt("tier", 1).coerceAtLeast(1),
                            discovered = isStarter,
                            isFirstDiscovery = false,
                            discoveredAt = if (isStarter) now else 0L,
                            firstRecipePairKey = null,
                            useCount = 0,
                            isSecret = isSecret
                        )
                    )
                }
                if (baseElements.isNotEmpty()) {
                    dao.insertElementsIgnore(baseElements)
                }
                for (sid in secretElementIds) {
                    dao.markElementAsSecret(sid)
                }

                val recipesArr = root.optJSONArray("recipes") ?: JSONArray()
                val baseRecipes = ArrayList<RecipeEntity>(recipesArr.length())
                val secretPairKeys = ArrayList<String>()

                for (i in 0 until recipesArr.length()) {
                    val obj = recipesArr.optJSONObject(i) ?: continue
                    val result = obj.optString("result", "").trim().lowercase(Locale.US)
                    if (result.isEmpty()) continue

                    val ids = ArrayList<String>()
                    val ingArr = obj.optJSONArray("ingredients")
                    if (ingArr != null && ingArr.length() >= 2) {
                        for (j in 0 until ingArr.length()) {
                            val token = ingArr.optString(j, "").trim().lowercase(Locale.US)
                            if (token.isNotEmpty()) ids.add(token)
                        }
                    } else {
                        val a = obj.optString("a", "").trim().lowercase(Locale.US)
                        val b = obj.optString("b", "").trim().lowercase(Locale.US)
                        if (a.isNotEmpty() && b.isNotEmpty()) {
                            ids.add(a)
                            ids.add(b)
                        }
                    }

                    val sorted = TextNormalizer.sortedIngredientIds(ids)
                    if (sorted.size < 2 || sorted.size > 6) continue

                    val comboKey = TextNormalizer.canonicalComboKey(sorted)
                    val isSecret = obj.optBoolean("secret", false)
                    if (isSecret) secretPairKeys.add(comboKey)

                    baseRecipes.add(
                        RecipeEntity(
                            pairKey = comboKey,
                            elementAId = sorted[0],
                            elementBId = sorted[1],
                            resultElementId = result,
                            source = "base",
                            discoveredByPlayer = false,
                            createdAt = 0L,
                            ingredientIds = TextNormalizer.encodeIngredientIds(sorted),
                            ingredientCount = sorted.size,
                            isSecret = isSecret
                        )
                    )
                }
                if (baseRecipes.isNotEmpty()) {
                    dao.insertRecipesIgnore(baseRecipes)
                }
                for (spk in secretPairKeys) {
                    dao.markRecipeAsSecret(spk)
                }
            }
        }
    }

    private fun readAssetTextOrNull(assetPath: String): String? {
        return try {
            appContext.assets.open(assetPath).use { input ->
                BufferedReader(InputStreamReader(input, StandardCharsets.UTF_8)).use { it.readText() }
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun craft(idA: String, idB: String): CraftOutcome = withContext(Dispatchers.IO) {
        initializeIfNeeded()
        craftEngine.craft(idA, idB)
    }

    suspend fun craftMany(ids: List<String>): CraftOutcome = withContext(Dispatchers.IO) {
        initializeIfNeeded()
        craftEngine.craftMany(ids)
    }

    suspend fun getOfflineHintJson(): String = withContext(Dispatchers.IO) {
        initializeIfNeeded()
        val discoveredSet = dao.getDiscoveredElementIds().toHashSet()
        val candidates = dao.getUndiscoveredNonSecretBaseRecipes().filter { r ->
            val ing = TextNormalizer.decodeIngredientIds(r.ingredientIds, r.elementAId, r.elementBId)
            ing.all { discoveredSet.contains(it) }
        }

        if (candidates.isEmpty()) {
            return@withContext JSONObject().apply {
                put("available", false)
                put("message", "You discovered every craftable classic recipe right now! Check Secrets in Collection for mythic riddles.")
            }.toString()
        }

        val picked = candidates.take(25).random()
        val ingIds = TextNormalizer.decodeIngredientIds(picked.ingredientIds, picked.elementAId, picked.elementBId)
        val elA = dao.getElementById(ingIds.first())
        val elB = if (ingIds.size >= 2) dao.getElementById(ingIds[1]) else null
        val res = dao.getElementById(picked.resultElementId)

        val message = when {
            ingIds.size >= 3 && elA != null -> {
                "Hex Combo (${ingIds.size} slots): include ${elA.emoji} ${elA.name}" +
                    (if (elB != null) " and ${elB.emoji} ${elB.name}" else "") +
                    " in the ring!"
            }
            elA != null && elB != null && elA.id == elB.id ->
                "Try mixing ${elA.emoji} ${elA.name} with itself!"
            elA != null && elB != null -> {
                val catLabel = elB.category.replaceFirstChar { it.titlecase(Locale.US) }
                val isStarterCatName = elB.category in setOf("water", "fire", "wind", "earth")
                if (isStarterCatName && elB.id != elB.category) {
                    "Try mixing ${elA.emoji} ${elA.name} with a $catLabel-category element (not basic $catLabel)."
                } else {
                    "Try mixing ${elA.emoji} ${elA.name} with a $catLabel-category element."
                }
            }
            else -> "Experiment by filling 2 to 6 slots in the Hex Forge."
        }

        JSONObject().apply {
            put("available", true)
            put("ingredientCount", ingIds.size)
            put("hintElementId", elA?.id ?: "")
            put("hintElementName", elA?.name ?: "")
            put("resultCategory", res?.category ?: "misc")
            put("message", message)
        }.toString()
    }

    suspend fun getSecretGrimoireJson(): String = withContext(Dispatchers.IO) {
        initializeIfNeeded()
        val secretElements = dao.getSecretElements().associateBy { it.id }
        val secretRecipes = dao.getAllSecretRecipes()
        val arr = JSONArray()
        var discoveredCount = 0

        for (r in secretRecipes) {
            val el = secretElements[r.resultElementId] ?: dao.getElementById(r.resultElementId) ?: continue
            val isFound = el.discovered
            if (isFound) discoveredCount++

            val ingIds = TextNormalizer.decodeIngredientIds(r.ingredientIds, r.elementAId, r.elementBId)
            val obj = JSONObject().apply {
                put("id", el.id)
                put("discovered", isFound)
                put("ingredientCount", ingIds.size)
                put("category", el.category)
                put("clue", SECRET_CLUES[el.id] ?: "A forgotten 5–6 element ritual hidden in the forge.")
                if (isFound) {
                    put("name", el.name)
                    put("emoji", el.emoji)
                    put("tier", el.tier)
                    put("ingredients", JSONArray().apply {
                        for (iid in ingIds) {
                            val ie = dao.getElementById(iid)
                            if (ie != null) {
                                put(JSONObject().apply {
                                    put("id", ie.id)
                                    put("name", ie.name)
                                    put("emoji", ie.emoji)
                                })
                            }
                        }
                    })
                } else {
                    put("name", "???")
                    put("emoji", "\u2753")
                    put("ingredients", JSONArray())
                }
            }
            arr.put(obj)
        }

        JSONObject().apply {
            put("discoveredCount", discoveredCount)
            put("totalCount", arr.length())
            put("secrets", arr)
        }.toString()
    }

    suspend fun getElementRecipesJson(elementId: String): String = withContext(Dispatchers.IO) {
        initializeIfNeeded()
        val element = dao.getElementById(elementId)
            ?: return@withContext JSONObject().put("found", false).toString()

        val recipes = dao.getDiscoveredRecipesForElement(elementId)
        val arr = JSONArray()
        for (r in recipes) {
            val ingIds = TextNormalizer.decodeIngredientIds(r.ingredientIds, r.elementAId, r.elementBId)
            val ingJson = JSONArray()
            for (iid in ingIds) {
                val ie = dao.getElementById(iid)
                if (ie != null) {
                    ingJson.put(JSONObject().apply {
                        put("id", ie.id)
                        put("name", ie.name)
                        put("emoji", ie.emoji)
                    })
                }
            }
            if (ingJson.length() >= 2) {
                val a = dao.getElementById(ingIds[0])
                val b = dao.getElementById(ingIds[1])
                arr.put(JSONObject().apply {
                    put("pairKey", r.pairKey)
                    put("ingredients", ingJson)
                    put("ingredientCount", ingJson.length())
                    put("aId", a?.id ?: ingIds[0])
                    put("aName", a?.name ?: ingIds[0])
                    put("aEmoji", a?.emoji ?: "")
                    put("bId", b?.id ?: ingIds[1])
                    put("bName", b?.name ?: ingIds[1])
                    put("bEmoji", b?.emoji ?: "")
                    put("source", r.source)
                    put("isSecret", r.isSecret)
                })
            }
        }

        JSONObject().apply {
            put("found", true)
            put("element", elementToJson(element))
            put("recipes", arr)
        }.toString()
    }

    suspend fun saveWorkspaceFromJson(itemsJson: String) = withContext(Dispatchers.IO) {
        initializeIfNeeded()
        try {
            val arr = JSONArray(itemsJson)
            val items = ArrayList<WorkspaceItemEntity>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val instanceId = obj.optString("instanceId", "").trim()
                val elementId = obj.optString("elementId", "").trim()
                if (instanceId.isEmpty() || elementId.isEmpty()) continue
                items.add(
                    WorkspaceItemEntity(
                        instanceId = instanceId,
                        elementId = elementId,
                        x = obj.optDouble("x", 0.5).toFloat().coerceIn(0f, 1f),
                        y = obj.optDouble("y", 0.5).toFloat().coerceIn(0f, 1f),
                        zIndex = obj.optInt("zIndex", i)
                    )
                )
            }
            database.withTransaction {
                dao.clearWorkspaceItems()
                if (items.isNotEmpty()) {
                    dao.insertWorkspaceItems(items)
                }
            }
        } catch (_: Exception) {
            // Ignore malformed workspace payload
        }
    }

    suspend fun recordWorkbenchSweep(): List<MedalReadyEvent> = withContext(Dispatchers.IO) {
        initializeIfNeeded()
        val current = dao.getProfile() ?: PlayerProfileEntity(startedAt = System.currentTimeMillis())
        val updated = current.copy(sweepCount = current.sweepCount + 1)
        dao.upsertProfile(updated)
        achievementManager.recalculateAll(updated)
    }

    suspend fun lockPlayerNickname(rawName: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        initializeIfNeeded()
        val current = dao.getProfile() ?: PlayerProfileEntity(startedAt = System.currentTimeMillis())
        if (current.isNameLocked) {
            return@withContext false to "Your nickname is already locked."
        }
        val clean = TextNormalizer.sanitizeNickname(rawName)
            ?: return@withContext false to "Use 3 to 18 letters, numbers, spaces, dots, or underscores."

        dao.upsertProfile(current.copy(nickname = clean, isNameLocked = true))
        true to clean
    }

    suspend fun updatePlayerAvatar(avatarId: String): Boolean = withContext(Dispatchers.IO) {
        initializeIfNeeded()
        if (AchievementDefinitions.AVATARS.none { it.id == avatarId }) return@withContext false
        val current = dao.getProfile() ?: PlayerProfileEntity(startedAt = System.currentTimeMillis())
        dao.upsertProfile(current.copy(avatarId = avatarId))
        true
    }

    suspend fun updatePlayerFrame(frameId: String): Boolean = withContext(Dispatchers.IO) {
        initializeIfNeeded()
        val totalClaimed = dao.getTotalClaimedTiers()
        if (!AchievementDefinitions.isFrameUnlocked(frameId, totalClaimed)) return@withContext false
        val current = dao.getProfile() ?: PlayerProfileEntity(startedAt = System.currentTimeMillis())
        dao.upsertProfile(current.copy(frameId = frameId))
        true
    }

    suspend fun claimAchievement(achievementId: String): ClaimResult = withContext(Dispatchers.IO) {
        initializeIfNeeded()
        achievementManager.claimNextTier(achievementId)
    }

    suspend fun claimAllAchievements(): ClaimResult = withContext(Dispatchers.IO) {
        initializeIfNeeded()
        achievementManager.claimAll()
    }

    fun getTheme(): String = prefs.getString(PREF_THEME, "light") ?: "light"
    fun setTheme(value: String) {
        val clean = if (value == "dark") "dark" else "light"
        prefs.edit().putString(PREF_THEME, clean).apply()
    }

    fun getTextSize(): String = prefs.getString(PREF_TEXT_SIZE, "normal") ?: "normal"
    fun setTextSize(value: String) {
        val clean = if (value == "large") "large" else "normal"
        prefs.edit().putString(PREF_TEXT_SIZE, clean).apply()
    }

    fun getGraphicsQuality(): String = prefs.getString(PREF_GRAPHICS, "smooth") ?: "smooth"
    fun setGraphicsQuality(value: String) {
        val clean = if (value in setOf("smooth", "high", "fallback2d")) value else "smooth"
        prefs.edit().putString(PREF_GRAPHICS, clean).apply()
    }

    fun isSoundEnabled(): Boolean = prefs.getBoolean(PREF_SOUND, true)
    fun setSoundEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_SOUND, enabled).apply()
    }

    fun isHapticsEnabled(): Boolean = prefs.getBoolean(PREF_HAPTICS, true)
    fun setHapticsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_HAPTICS, enabled).apply()
    }

    fun getEngineMode(): String = prefs.getString(PREF_ENGINE_MODE, "hybrid") ?: "hybrid"
    fun setEngineMode(value: String) {
        val clean = if (value == "offline") "offline" else "hybrid"
        prefs.edit().putString(PREF_ENGINE_MODE, clean).apply()
    }

    fun isOnboardingDone(): Boolean = prefs.getBoolean(PREF_ONBOARDING_DONE, false)
    fun setOnboardingDone(done: Boolean) {
        prefs.edit().putBoolean(PREF_ONBOARDING_DONE, done).apply()
    }

    suspend fun testApiKey(candidateKey: String?, candidateModel: String?): TestKeyResult {
        val keyToTest = candidateKey?.trim()?.ifEmpty { null } ?: apiKeyStore.getApiKey().orEmpty()
        val modelToTest = if (!candidateModel.isNullOrBlank()) {
            apiKeyStore.sanitizeModelName(candidateModel)
        } else {
            apiKeyStore.getModelName()
        }
        return geminiClient.testApiKey(keyToTest, modelToTest)
    }

    suspend fun clearAiCache(): Int = withContext(Dispatchers.IO) {
        initializeIfNeeded()
        database.withTransaction {
            val aiCount = dao.countDiscoveredAiElements()
            dao.deleteAiRecipes()
            dao.deleteAiElements()
            dao.pruneInvalidWorkspaceItems()
            aiCount
        }
    }

    suspend fun resetProgress() = withContext(Dispatchers.IO) {
        initializeIfNeeded()
        val now = System.currentTimeMillis()
        database.withTransaction {
            dao.deleteAiRecipes()
            dao.deleteAiElements()
            dao.resetBaseRecipesDiscovery()
            dao.resetBaseElementsDiscovery()
            dao.resetStarterElementsUsage(now)
            dao.clearAchievements()
            dao.clearWorkspaceItems()
            dao.upsertProfile(PlayerProfileEntity(startedAt = now))
        }
        setOnboardingDone(false)
        val freshProfile = dao.getProfile() ?: PlayerProfileEntity(startedAt = now)
        achievementManager.recalculateAll(freshProfile)
    }

    suspend fun exportBackupJson(): String = withContext(Dispatchers.IO) {
        initializeIfNeeded()
        backupManager.exportToJson(
            BackupSettingsSnapshot(
                theme = getTheme(),
                textSize = getTextSize(),
                graphicsQuality = getGraphicsQuality(),
                soundEnabled = isSoundEnabled(),
                hapticsEnabled = isHapticsEnabled(),
                engineMode = getEngineMode(),
                modelName = apiKeyStore.getModelName(),
                onboardingDone = isOnboardingDone()
            )
        )
    }

    suspend fun importBackupJson(rawJson: String): Result<Int> = withContext(Dispatchers.IO) {
        initializeIfNeeded()
        backupManager.importFromJson(rawJson) { s ->
            setTheme(s.theme)
            setTextSize(s.textSize)
            setGraphicsQuality(s.graphicsQuality)
            setSoundEnabled(s.soundEnabled)
            setHapticsEnabled(s.hapticsEnabled)
            setEngineMode(s.engineMode)
            if (s.modelName.isNotBlank()) apiKeyStore.setModelName(s.modelName)
            setOnboardingDone(s.onboardingDone)
        }
    }

    suspend fun getBootstrapStateJson(): String = withContext(Dispatchers.IO) {
        initializeIfNeeded()
        val elements = dao.getDiscoveredElements()
        val workspace = dao.getWorkspaceItems()

        JSONObject().apply {
            put("elements", JSONArray().apply {
                for (el in elements) put(elementToJson(el))
            })
            put("workspace", JSONArray().apply {
                for (w in workspace) {
                    put(JSONObject().apply {
                        put("instanceId", w.instanceId)
                        put("elementId", w.elementId)
                        put("x", w.x.toDouble())
                        put("y", w.y.toDouble())
                        put("zIndex", w.zIndex)
                    })
                }
            })
            put("profile", buildProfileJson())
            put("medals", buildMedalsJson())
            put("secrets", JSONObject(getSecretGrimoireJson()))
            put("settings", buildSettingsJson())
        }.toString()
    }

    suspend fun getProfileAndMedalsJson(): String = withContext(Dispatchers.IO) {
        initializeIfNeeded()
        JSONObject().apply {
            put("profile", buildProfileJson())
            put("medals", buildMedalsJson())
            put("secrets", JSONObject(getSecretGrimoireJson()))
        }.toString()
    }

    fun getSettingsJsonString(): String = buildSettingsJson().toString()

    private suspend fun buildProfileJson(): JSONObject {
        val profile = dao.getProfile() ?: PlayerProfileEntity(startedAt = System.currentTimeMillis())
        val discoveredTotal = dao.countDiscoveredElements()
        val discoveredBase = dao.countDiscoveredBaseElements()
        val totalBase = dao.countTotalBaseElements()
        val offlineElementsFound = dao.countDiscoveredAllBaseElements()
        val offlineElementsTotal = dao.countTotalAllBaseElements()
        val offlineRecipesFound = dao.countDiscoveredAllBaseRecipes()
        val offlineRecipesTotal = dao.countTotalAllBaseRecipes()
        val discoveredAi = dao.countDiscoveredAiElements()
        val discoveredSecrets = dao.countDiscoveredSecretElements()
        val totalSecrets = dao.countTotalSecretElements()
        val maxTier = dao.getMaxDiscoveredTier()
        val mostUsed = dao.getMostUsedElement()
        val totalClaimedTiers = dao.getTotalClaimedTiers()
        val pendingClaims = achievementManager.countPendingClaims()
        val rank = AchievementDefinitions.rankForDiscoveredCount(discoveredTotal)
        val avatar = AchievementDefinitions.avatarById(profile.avatarId)

        val successRate = if (profile.totalCrafts > 0) {
            (profile.successfulCrafts * 100) / profile.totalCrafts
        } else 0
        val basePercent = if (totalBase > 0) (discoveredBase * 100) / totalBase else 0

        return JSONObject().apply {
            put("nickname", profile.nickname)
            put("isNameLocked", profile.isNameLocked)
            put("avatarId", avatar.id)
            put("avatarEmoji", avatar.emoji)
            put("frameId", profile.frameId)
            put("startedAt", profile.startedAt)
            put("rank", JSONObject().apply {
                put("title", rank.title)
                put("levelIndex", rank.levelIndex)
                put("currentThreshold", rank.currentThreshold)
                if (rank.nextThreshold != null) put("nextThreshold", rank.nextThreshold) else put("nextThreshold", JSONObject.NULL)
            })
            put("stats", JSONObject().apply {
                put("discoveredTotal", discoveredTotal)
                put("discoveredBase", discoveredBase)
                put("totalBase", totalBase)
                put("basePercent", basePercent)
                put("offlineElementsFound", offlineElementsFound)
                put("offlineElementsTotal", offlineElementsTotal)
                put("offlineRecipesFound", offlineRecipesFound)
                put("offlineRecipesTotal", offlineRecipesTotal)
                put("discoveredAi", discoveredAi)
                put("discoveredSecrets", discoveredSecrets)
                put("totalSecrets", totalSecrets)
                put("multiMixCrafts", profile.multiMixCrafts)
                put("totalCrafts", profile.totalCrafts)
                put("successfulCrafts", profile.successfulCrafts)
                put("failedCrafts", profile.failedCrafts)
                put("successRate", successRate)
                put("maxTier", maxTier)
                put("dailyStreak", profile.dailyStreak)
                put("maxDailyStreak", profile.maxDailyStreak)
                put("totalClaimedTiers", totalClaimedTiers)
                put("maxPossibleTiers", AchievementDefinitions.ALL.size * 5)
                put("pendingClaims", pendingClaims)
                if (mostUsed != null) {
                    put("mostUsedElement", JSONObject().apply {
                        put("id", mostUsed.id)
                        put("name", mostUsed.name)
                        put("emoji", mostUsed.emoji)
                        put("useCount", mostUsed.useCount)
                    })
                } else {
                    put("mostUsedElement", JSONObject.NULL)
                }
            })
            put("avatars", JSONArray().apply {
                for (opt in AchievementDefinitions.AVATARS) {
                    put(JSONObject().apply {
                        put("id", opt.id)
                        put("emoji", opt.emoji)
                        put("label", opt.label)
                    })
                }
            })
            put("frames", JSONArray().apply {
                for (f in AchievementDefinitions.AVATAR_FRAMES) {
                    put(JSONObject().apply {
                        put("id", f.id)
                        put("title", f.title)
                        put("requiredClaimedTiers", f.requiredClaimedTiers)
                        put("unlocked", totalClaimedTiers >= f.requiredClaimedTiers)
                    })
                }
            })
        }
    }

    private suspend fun buildMedalsJson(): JSONArray {
        val progressMap = dao.getAllAchievements().associateBy { it.achievementId }
        val arr = JSONArray()
        for (spec in AchievementDefinitions.ALL) {
            val p = progressMap[spec.id]
            val currentVal = p?.currentValue ?: 0
            val unlocked = p?.unlockedTier ?: 0
            val claimed = p?.claimedTier ?: 0
            val nextTargetIndex = claimed.coerceAtMost(spec.thresholds.lastIndex)
            val nextTarget = spec.thresholds[nextTargetIndex]

            arr.put(JSONObject().apply {
                put("id", spec.id)
                put("title", spec.title)
                put("description", spec.description)
                put("group", spec.group)
                put("icon", spec.icon)
                put("unitSuffix", spec.unitSuffix)
                put("currentValue", currentVal)
                put("unlockedTier", unlocked)
                put("claimedTier", claimed)
                put("claimedTierName", AchievementDefinitions.TIER_NAMES.getOrElse(claimed) { "Locked" })
                put("nextTierName", AchievementDefinitions.TIER_NAMES.getOrElse((claimed + 1).coerceAtMost(5)) { "Mythic" })
                put("nextTarget", nextTarget)
                put("canClaim", unlocked > claimed)
                put("pendingCount", (unlocked - claimed).coerceAtLeast(0))
                put("isMaxed", claimed >= 5)
                put("thresholds", JSONArray(spec.thresholds))
            })
        }
        return arr
    }

    private fun buildSettingsJson(): JSONObject {
        val hasKey = apiKeyStore.hasApiKey()
        val isOnline = craftEngine.isNetworkAvailable()
        val mode = getEngineMode()
        return JSONObject().apply {
            put("theme", getTheme())
            put("textSize", getTextSize())
            put("graphicsQuality", getGraphicsQuality())
            put("soundEnabled", isSoundEnabled())
            put("hapticsEnabled", isHapticsEnabled())
            put("engineMode", mode)
            put("aiActive", mode == "hybrid" && hasKey && isOnline)
            put("hasApiKey", hasKey)
            put("maskedApiKey", apiKeyStore.getMaskedApiKey())
            put("modelName", apiKeyStore.getModelName())
            put("isOnline", isOnline)
            put("onboardingDone", isOnboardingDone())
        }
    }

    fun elementToJson(el: ElementEntity): JSONObject = JSONObject().apply {
        put("id", el.id)
        put("name", el.name)
        put("emoji", el.emoji)
        put("category", el.category)
        put("source", el.source)
        put("tier", el.tier)
        put("isFirstDiscovery", el.isFirstDiscovery)
        put("isSecret", el.isSecret)
        put("discoveredAt", el.discoveredAt)
        put("useCount", el.useCount)
    }

    companion object {
        private const val PREFS_NAME = "alkimiamy_prefs"
        private const val BASE_RECIPES_ASSET = "web/data/recipes.json"
        private const val PREF_THEME = "theme"
        private const val PREF_TEXT_SIZE = "text_size"
        private const val PREF_GRAPHICS = "graphics_quality"
        private const val PREF_SOUND = "sound_enabled"
        private const val PREF_HAPTICS = "haptics_enabled"
        private const val PREF_ENGINE_MODE = "engine_mode"
        private const val PREF_ONBOARDING_DONE = "onboarding_done"

        private val SECRET_CLUES: Map<String, String> = mapOf(
            "philosophers_stone" to "An alchemist's magnum opus forged from arcane craft, precious metal, hardest gem, clear prism, and flame.",
            "elixir_of_life" to "Brewed immortality: a mystical brew touched by vitality, golden nectar, day's star, and night's orb.",
            "excalibur" to "The royal blade drawn from still water, bound in forged metal, enchantment, and sovereignty.",
            "atlantis" to "A sunken metropolis on an island of deep waters, crowned by a gleaming sanctuary and luminous stone.",
            "big_bang" to "Cosmic genesis: the entire cosmos collapsing into radiance, raw force, dying star, void, and ticking eternity.",
            "world_tree" to "The sacred axis linking realm and root: an ancient giant fed by soil, rain, sunlight, vitality, and spellcraft."
        )

        @Volatile
        private var instance: GameRepository? = null

        fun getInstance(context: Context): GameRepository {
            return instance ?: synchronized(this) {
                instance ?: GameRepository(context.applicationContext).also { instance = it }
            }
        }
    }
}

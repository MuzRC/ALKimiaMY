package com.muzrc.alkimiamy.core.backup

import androidx.room.withTransaction
import com.muzrc.alkimiamy.core.achievement.AchievementManager
import com.muzrc.alkimiamy.core.craft.TextNormalizer
import com.muzrc.alkimiamy.data.local.AchievementProgressEntity
import com.muzrc.alkimiamy.data.local.CraftDatabase
import com.muzrc.alkimiamy.data.local.ElementEntity
import com.muzrc.alkimiamy.data.local.PlayerProfileEntity
import com.muzrc.alkimiamy.data.local.RecipeEntity
import com.muzrc.alkimiamy.data.local.WorkspaceItemEntity
import org.json.JSONArray
import org.json.JSONObject

data class BackupSettingsSnapshot(
    val theme: String,
    val textSize: String,
    val graphicsQuality: String,
    val soundEnabled: Boolean,
    val hapticsEnabled: Boolean,
    val engineMode: String,
    val modelName: String,
    val onboardingDone: Boolean
)

class BackupManager(
    private val database: CraftDatabase,
    private val achievementManager: AchievementManager
) {

    private val dao = database.craftDao()

    suspend fun exportToJson(settings: BackupSettingsSnapshot): String {
        val profile = dao.getProfile() ?: PlayerProfileEntity(startedAt = System.currentTimeMillis())
        val elements = dao.getAllElements().filter { it.discovered || it.source == "ai" }
        val recipes = dao.getPlayerOrAiRecipes()
        val achievements = dao.getAllAchievements()
        val workspace = dao.getWorkspaceItems()

        val root = JSONObject().apply {
            put("app", "ALKimiaMY")
            put("schemaVersion", SCHEMA_VERSION)
            put("exportedAt", System.currentTimeMillis())

            put("profile", JSONObject().apply {
                put("nickname", profile.nickname)
                put("isNameLocked", profile.isNameLocked)
                put("avatarId", profile.avatarId)
                put("frameId", profile.frameId)
                put("totalCrafts", profile.totalCrafts)
                put("successfulCrafts", profile.successfulCrafts)
                put("failedCrafts", profile.failedCrafts)
                put("sameElementCrafts", profile.sameElementCrafts)
                put("multiMixCrafts", profile.multiMixCrafts)
                put("sweepCount", profile.sweepCount)
                put("offlineDiscoveryStreak", profile.offlineDiscoveryStreak)
                put("maxOfflineDiscoveryStreak", profile.maxOfflineDiscoveryStreak)
                put("dailyStreak", profile.dailyStreak)
                put("maxDailyStreak", profile.maxDailyStreak)
                put("lastDiscoveryDay", profile.lastDiscoveryDay)
                put("startedAt", profile.startedAt)
            })

            put("settings", JSONObject().apply {
                put("theme", settings.theme)
                put("textSize", settings.textSize)
                put("graphicsQuality", settings.graphicsQuality)
                put("soundEnabled", settings.soundEnabled)
                put("hapticsEnabled", settings.hapticsEnabled)
                put("engineMode", settings.engineMode)
                put("modelName", settings.modelName)
                put("onboardingDone", settings.onboardingDone)
            })

            put("elements", JSONArray().apply {
                for (el in elements) {
                    put(JSONObject().apply {
                        put("id", el.id)
                        put("name", el.name)
                        put("emoji", el.emoji)
                        put("category", el.category)
                        put("source", el.source)
                        put("tier", el.tier)
                        put("discovered", el.discovered)
                        put("isFirstDiscovery", el.isFirstDiscovery)
                        put("isSecret", el.isSecret)
                        put("discoveredAt", el.discoveredAt)
                        if (el.firstRecipePairKey != null) {
                            put("firstRecipePairKey", el.firstRecipePairKey)
                        }
                        put("useCount", el.useCount)
                    })
                }
            })

            put("recipes", JSONArray().apply {
                for (r in recipes) {
                    val decoded = TextNormalizer.decodeIngredientIds(r.ingredientIds, r.elementAId, r.elementBId)
                    put(JSONObject().apply {
                        put("pairKey", r.pairKey)
                        put("elementAId", r.elementAId)
                        put("elementBId", r.elementBId)
                        put("ingredientIds", JSONArray(decoded))
                        put("ingredientCount", decoded.size)
                        put("resultElementId", r.resultElementId)
                        put("source", r.source)
                        put("isSecret", r.isSecret)
                        put("discoveredByPlayer", r.discoveredByPlayer)
                        put("createdAt", r.createdAt)
                    })
                }
            })

            put("achievements", JSONArray().apply {
                for (a in achievements) {
                    put(JSONObject().apply {
                        put("achievementId", a.achievementId)
                        put("currentValue", a.currentValue)
                        put("unlockedTier", a.unlockedTier)
                        put("claimedTier", a.claimedTier)
                        put("updatedAt", a.updatedAt)
                    })
                }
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
        }

        return root.toString(2)
    }

    suspend fun importFromJson(
        rawJson: String,
        onRestoreSettings: (BackupSettingsSnapshot) -> Unit
    ): Result<Int> {
        return try {
            val root = JSONObject(rawJson)
            if (root.optString("app") != "ALKimiaMY") {
                return Result.failure(IllegalArgumentException("Not a valid ALKimiaMY backup file."))
            }
            val version = root.optInt("schemaVersion", 0)
            if (version <= 0 || version > SCHEMA_VERSION) {
                return Result.failure(IllegalArgumentException("Unsupported backup version ($version)."))
            }

            val now = System.currentTimeMillis()
            val restoredProfile = parseProfile(root.optJSONObject("profile"), now)

            val restoredCount = database.withTransaction {
                dao.deleteAiRecipes()
                dao.deleteAiElements()
                dao.resetBaseRecipesDiscovery()
                dao.resetBaseElementsDiscovery()
                dao.clearAchievements()
                dao.clearWorkspaceItems()

                val elementsArr = root.optJSONArray("elements") ?: JSONArray()
                for (i in 0 until elementsArr.length()) {
                    val obj = elementsArr.optJSONObject(i) ?: continue
                    val id = obj.optString("id", "").trim()
                    val cleanName = TextNormalizer.sanitizeDisplayName(obj.optString("name", "")) ?: continue
                    if (id.isEmpty()) continue

                    val category = TextNormalizer.sanitizeCategory(obj.optString("category", "misc"))
                    val emoji = TextNormalizer.sanitizeEmojiForAndroid8(obj.optString("emoji", ""), category)
                    val normKey = TextNormalizer.normalizeKey(cleanName)
                    val discovered = obj.optBoolean("discovered", true)
                    val discoveredAt = obj.optLong("discoveredAt", now)
                    val firstPair = if (obj.has("firstRecipePairKey") && !obj.isNull("firstRecipePairKey")) {
                        obj.optString("firstRecipePairKey")
                    } else null
                    val useCount = obj.optInt("useCount", 0).coerceAtLeast(0)
                    val tier = obj.optInt("tier", 0).coerceAtLeast(0)
                    val isFirst = obj.optBoolean("isFirstDiscovery", false)
                    val isSecret = obj.optBoolean("isSecret", false)

                    val existing = dao.getElementById(id) ?: dao.getElementByNormalizedKey(normKey)
                    if (existing != null) {
                        dao.restoreElementState(
                            id = existing.id,
                            discovered = discovered || existing.source == "starter",
                            discoveredAt = discoveredAt,
                            firstRecipePairKey = firstPair,
                            useCount = useCount,
                            tier = if (existing.source == "starter") 0 else maxOf(existing.tier, tier),
                            isFirstDiscovery = isFirst,
                            isSecret = existing.isSecret || isSecret
                        )
                    } else {
                        val source = obj.optString("source", "ai").let {
                            if (it == "starter" || it == "base" || it == "ai") it else "ai"
                        }
                        dao.insertElementIgnore(
                            ElementEntity(
                                id = id,
                                name = cleanName,
                                normalizedKey = normKey,
                                emoji = emoji,
                                category = category,
                                source = source,
                                tier = tier,
                                discovered = discovered,
                                isFirstDiscovery = isFirst,
                                discoveredAt = discoveredAt,
                                firstRecipePairKey = firstPair,
                                useCount = useCount,
                                isSecret = isSecret
                            )
                        )
                    }
                }

                val recipesArr = root.optJSONArray("recipes") ?: JSONArray()
                for (i in 0 until recipesArr.length()) {
                    val obj = recipesArr.optJSONObject(i) ?: continue
                    val resId = obj.optString("resultElementId", "").trim()
                    if (resId.isEmpty() || dao.getElementById(resId) == null) continue

                    val ids = ArrayList<String>()
                    val ingArr = obj.optJSONArray("ingredientIds")
                    if (ingArr != null && ingArr.length() >= 2) {
                        for (j in 0 until ingArr.length()) {
                            val token = ingArr.optString(j, "").trim()
                            if (token.isNotEmpty()) ids.add(token)
                        }
                    } else {
                        val idA = obj.optString("elementAId", "").trim()
                        val idB = obj.optString("elementBId", "").trim()
                        if (idA.isNotEmpty() && idB.isNotEmpty()) {
                            ids.add(idA)
                            ids.add(idB)
                        }
                    }
                    val sorted = TextNormalizer.sortedIngredientIds(ids)
                    if (sorted.size < 2 || sorted.size > 6) continue

                    val comboKey = TextNormalizer.canonicalComboKey(sorted)
                    val discoveredByPlayer = obj.optBoolean("discoveredByPlayer", true)
                    val existingRecipe = dao.getRecipeByPairKey(comboKey)
                    if (existingRecipe != null) {
                        if (discoveredByPlayer) dao.markRecipeDiscovered(comboKey)
                    } else {
                        val source = if (obj.optString("source") == "base") "base" else "ai"
                        val isSecret = obj.optBoolean("isSecret", false)
                        dao.insertRecipeIgnore(
                            RecipeEntity(
                                pairKey = comboKey,
                                elementAId = sorted[0],
                                elementBId = sorted[1],
                                resultElementId = resId,
                                source = source,
                                discoveredByPlayer = discoveredByPlayer,
                                createdAt = obj.optLong("createdAt", now),
                                ingredientIds = TextNormalizer.encodeIngredientIds(sorted),
                                ingredientCount = sorted.size,
                                isSecret = isSecret
                            )
                        )
                    }
                }

                dao.upsertProfile(restoredProfile)

                val achArr = root.optJSONArray("achievements") ?: JSONArray()
                val achList = ArrayList<AchievementProgressEntity>(achArr.length())
                for (i in 0 until achArr.length()) {
                    val obj = achArr.optJSONObject(i) ?: continue
                    val achId = obj.optString("achievementId", "").trim()
                    if (achId.isEmpty()) continue
                    val unlocked = obj.optInt("unlockedTier", 0).coerceIn(0, 5)
                    val claimed = obj.optInt("claimedTier", 0).coerceIn(0, unlocked)
                    achList.add(
                        AchievementProgressEntity(
                            achievementId = achId,
                            currentValue = obj.optInt("currentValue", 0).coerceAtLeast(0),
                            unlockedTier = unlocked,
                            claimedTier = claimed,
                            updatedAt = obj.optLong("updatedAt", now)
                        )
                    )
                }
                if (achList.isNotEmpty()) dao.upsertAchievements(achList)

                val wsArr = root.optJSONArray("workspace") ?: JSONArray()
                val wsItems = ArrayList<WorkspaceItemEntity>(wsArr.length())
                for (i in 0 until wsArr.length()) {
                    val obj = wsArr.optJSONObject(i) ?: continue
                    val instId = obj.optString("instanceId", "").trim()
                    val elId = obj.optString("elementId", "").trim()
                    if (instId.isEmpty() || elId.isEmpty()) continue
                    wsItems.add(
                        WorkspaceItemEntity(
                            instanceId = instId,
                            elementId = elId,
                            x = obj.optDouble("x", 0.5).toFloat().coerceIn(0f, 1f),
                            y = obj.optDouble("y", 0.5).toFloat().coerceIn(0f, 1f),
                            zIndex = obj.optInt("zIndex", i)
                        )
                    )
                }
                if (wsItems.isNotEmpty()) {
                    dao.insertWorkspaceItems(wsItems)
                    dao.pruneInvalidWorkspaceItems()
                }

                achievementManager.recalculateAll(restoredProfile)
                dao.countDiscoveredElements()
            }

            root.optJSONObject("settings")?.let { s ->
                onRestoreSettings(
                    BackupSettingsSnapshot(
                        theme = s.optString("theme", "light"),
                        textSize = s.optString("textSize", "normal"),
                        graphicsQuality = s.optString("graphicsQuality", "smooth"),
                        soundEnabled = s.optBoolean("soundEnabled", true),
                        hapticsEnabled = s.optBoolean("hapticsEnabled", true),
                        engineMode = s.optString("engineMode", "hybrid"),
                        modelName = s.optString("modelName", ""),
                        onboardingDone = s.optBoolean("onboardingDone", false)
                    )
                )
            }

            Result.success(restoredCount)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun parseProfile(obj: JSONObject?, now: Long): PlayerProfileEntity {
        if (obj == null) return PlayerProfileEntity(startedAt = now)
        val locked = obj.optBoolean("isNameLocked", false)
        val rawNick = obj.optString("nickname", "Alchemist")
        val nick = TextNormalizer.sanitizeNickname(rawNick) ?: "Alchemist"
        return PlayerProfileEntity(
            id = 1,
            nickname = nick,
            isNameLocked = locked,
            avatarId = obj.optString("avatarId", "flask"),
            frameId = obj.optString("frameId", "clean"),
            totalCrafts = obj.optInt("totalCrafts", 0).coerceAtLeast(0),
            successfulCrafts = obj.optInt("successfulCrafts", 0).coerceAtLeast(0),
            failedCrafts = obj.optInt("failedCrafts", 0).coerceAtLeast(0),
            sameElementCrafts = obj.optInt("sameElementCrafts", 0).coerceAtLeast(0),
            multiMixCrafts = obj.optInt("multiMixCrafts", 0).coerceAtLeast(0),
            sweepCount = obj.optInt("sweepCount", 0).coerceAtLeast(0),
            offlineDiscoveryStreak = obj.optInt("offlineDiscoveryStreak", 0).coerceAtLeast(0),
            maxOfflineDiscoveryStreak = obj.optInt("maxOfflineDiscoveryStreak", 0).coerceAtLeast(0),
            dailyStreak = obj.optInt("dailyStreak", 0).coerceAtLeast(0),
            maxDailyStreak = obj.optInt("maxDailyStreak", 0).coerceAtLeast(0),
            lastDiscoveryDay = obj.optString("lastDiscoveryDay", ""),
            startedAt = obj.optLong("startedAt", now).let { if (it > 0L) it else now }
        )
    }

    companion object {
        const val SCHEMA_VERSION = 2
    }
}

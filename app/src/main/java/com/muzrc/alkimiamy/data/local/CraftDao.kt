package com.muzrc.alkimiamy.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface CraftDao {

    // ---------- Elements ----------

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertElementIgnore(element: ElementEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertElementsIgnore(elements: List<ElementEntity>): List<Long>

    @Query("SELECT * FROM elements WHERE id = :id LIMIT 1")
    suspend fun getElementById(id: String): ElementEntity?

    @Query("SELECT * FROM elements WHERE normalizedKey = :normalizedKey LIMIT 1")
    suspend fun getElementByNormalizedKey(normalizedKey: String): ElementEntity?

    @Query("SELECT * FROM elements WHERE discovered = 1 ORDER BY discoveredAt ASC, name ASC")
    suspend fun getDiscoveredElements(): List<ElementEntity>

    @Query("SELECT id FROM elements WHERE discovered = 1")
    suspend fun getDiscoveredElementIds(): List<String>

    @Query("SELECT * FROM elements")
    suspend fun getAllElements(): List<ElementEntity>

    @Query("SELECT * FROM elements WHERE isSecret = 1 ORDER BY tier ASC, name ASC")
    suspend fun getSecretElements(): List<ElementEntity>

    @Query("SELECT COUNT(*) FROM elements WHERE isSecret = 1")
    suspend fun countTotalSecretElements(): Int

    @Query("SELECT COUNT(*) FROM elements WHERE isSecret = 1 AND discovered = 1")
    suspend fun countDiscoveredSecretElements(): Int

    @Query("SELECT name FROM elements WHERE category IN (:categories) ORDER BY discovered DESC, useCount DESC LIMIT :limit")
    suspend fun getElementNamesByCategories(categories: List<String>, limit: Int): List<String>

    @Query("UPDATE elements SET isSecret = 1 WHERE id = :id")
    suspend fun markElementAsSecret(id: String)

    @Query(
        "UPDATE elements SET discovered = 1, discoveredAt = :discoveredAt, " +
            "firstRecipePairKey = COALESCE(firstRecipePairKey, :pairKey), " +
            "tier = CASE WHEN tier = 0 AND source != 'starter' THEN :tier ELSE tier END " +
            "WHERE id = :id AND discovered = 0"
    )
    suspend fun markElementDiscovered(id: String, discoveredAt: Long, pairKey: String?, tier: Int): Int

    @Query("UPDATE elements SET useCount = useCount + 1 WHERE id IN (:ids)")
    suspend fun incrementUseCounts(ids: List<String>)

    @Query(
        "UPDATE elements SET discovered = :discovered, discoveredAt = :discoveredAt, " +
            "firstRecipePairKey = :firstRecipePairKey, useCount = :useCount, " +
            "tier = :tier, isFirstDiscovery = :isFirstDiscovery, isSecret = :isSecret WHERE id = :id"
    )
    suspend fun restoreElementState(
        id: String,
        discovered: Boolean,
        discoveredAt: Long,
        firstRecipePairKey: String?,
        useCount: Int,
        tier: Int,
        isFirstDiscovery: Boolean,
        isSecret: Boolean
    )

    @Query("SELECT COUNT(*) FROM elements WHERE discovered = 1")
    suspend fun countDiscoveredElements(): Int

    @Query("SELECT COUNT(*) FROM elements WHERE source IN ('starter', 'base') AND isSecret = 0")
    suspend fun countTotalBaseElements(): Int

    @Query("SELECT COUNT(*) FROM elements WHERE source IN ('starter', 'base') AND isSecret = 0 AND discovered = 1")
    suspend fun countDiscoveredBaseElements(): Int

    @Query("SELECT COUNT(*) FROM elements WHERE source IN ('starter', 'base')")
    suspend fun countTotalAllBaseElements(): Int

    @Query("SELECT COUNT(*) FROM elements WHERE source IN ('starter', 'base') AND discovered = 1")
    suspend fun countDiscoveredAllBaseElements(): Int

    @Query("SELECT COUNT(*) FROM elements WHERE source = 'ai' AND discovered = 1")
    suspend fun countDiscoveredAiElements(): Int

    @Query("SELECT COALESCE(MAX(tier), 0) FROM elements WHERE discovered = 1")
    suspend fun getMaxDiscoveredTier(): Int

    @Query("SELECT category, COUNT(*) AS count FROM elements WHERE discovered = 1 GROUP BY category")
    suspend fun getDiscoveredCategoryCounts(): List<CategoryCountRow>

    @Query("SELECT * FROM elements WHERE discovered = 1 AND useCount > 0 ORDER BY useCount DESC, discoveredAt ASC LIMIT 1")
    suspend fun getMostUsedElement(): ElementEntity?

    @Query("DELETE FROM elements WHERE source = 'ai'")
    suspend fun deleteAiElements()

    @Query(
        "UPDATE elements SET discovered = 0, discoveredAt = 0, firstRecipePairKey = NULL, " +
            "useCount = 0, isFirstDiscovery = 0 WHERE source = 'base'"
    )
    suspend fun resetBaseElementsDiscovery()

    @Query("UPDATE elements SET useCount = 0, discoveredAt = :startedAt WHERE source = 'starter'")
    suspend fun resetStarterElementsUsage(startedAt: Long)

    // ---------- Recipes ----------

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertRecipeIgnore(recipe: RecipeEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertRecipesIgnore(recipes: List<RecipeEntity>): List<Long>

    @Query("SELECT * FROM recipes WHERE pairKey = :pairKey LIMIT 1")
    suspend fun getRecipeByPairKey(pairKey: String): RecipeEntity?

    @Query("SELECT * FROM recipes WHERE resultElementId = :elementId AND discoveredByPlayer = 1 ORDER BY ingredientCount ASC, createdAt ASC")
    suspend fun getDiscoveredRecipesForElement(elementId: String): List<RecipeEntity>

    @Query("SELECT * FROM recipes WHERE isSecret = 1 ORDER BY resultElementId ASC")
    suspend fun getAllSecretRecipes(): List<RecipeEntity>

    @Query("SELECT * FROM recipes WHERE source = 'ai' OR discoveredByPlayer = 1")
    suspend fun getPlayerOrAiRecipes(): List<RecipeEntity>

    @Query("UPDATE recipes SET discoveredByPlayer = 1 WHERE pairKey = :pairKey")
    suspend fun markRecipeDiscovered(pairKey: String)

    @Query("UPDATE recipes SET isSecret = 1 WHERE pairKey = :pairKey")
    suspend fun markRecipeAsSecret(pairKey: String)

    @Query("SELECT COUNT(*) FROM recipes WHERE source = 'base' AND isSecret = 0")
    suspend fun countBaseRecipes(): Int

    @Query("SELECT COUNT(*) FROM recipes WHERE source = 'base'")
    suspend fun countTotalAllBaseRecipes(): Int

    @Query("SELECT COUNT(*) FROM recipes WHERE source = 'base' AND discoveredByPlayer = 1")
    suspend fun countDiscoveredAllBaseRecipes(): Int

    @Query(
        "SELECT r.* FROM recipes r " +
            "INNER JOIN elements res ON r.resultElementId = res.id " +
            "WHERE r.source = 'base' AND r.isSecret = 0 AND res.isSecret = 0 AND res.discovered = 0 " +
            "ORDER BY r.ingredientCount ASC, res.tier ASC, r.pairKey ASC LIMIT 120"
    )
    suspend fun getUndiscoveredNonSecretBaseRecipes(): List<RecipeEntity>

    @Query("DELETE FROM recipes WHERE source = 'ai'")
    suspend fun deleteAiRecipes()

    @Query("UPDATE recipes SET discoveredByPlayer = 0 WHERE source = 'base'")
    suspend fun resetBaseRecipesDiscovery()

    // ---------- Player Profile ----------

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProfile(profile: PlayerProfileEntity)

    @Query("SELECT * FROM player_profile WHERE id = 1 LIMIT 1")
    suspend fun getProfile(): PlayerProfileEntity?

    // ---------- Achievements ----------

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAchievement(progress: AchievementProgressEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAchievements(progressList: List<AchievementProgressEntity>)

    @Query("SELECT * FROM achievement_progress")
    suspend fun getAllAchievements(): List<AchievementProgressEntity>

    @Query("SELECT * FROM achievement_progress WHERE achievementId = :id LIMIT 1")
    suspend fun getAchievement(id: String): AchievementProgressEntity?

    @Query("SELECT COALESCE(SUM(claimedTier), 0) FROM achievement_progress")
    suspend fun getTotalClaimedTiers(): Int

    @Query("DELETE FROM achievement_progress")
    suspend fun clearAchievements()

    // ---------- Workspace ----------

    @Query("SELECT * FROM workspace_items ORDER BY zIndex ASC")
    suspend fun getWorkspaceItems(): List<WorkspaceItemEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertWorkspaceItems(items: List<WorkspaceItemEntity>)

    @Query("DELETE FROM workspace_items")
    suspend fun clearWorkspaceItems()

    @Query("DELETE FROM workspace_items WHERE elementId NOT IN (SELECT id FROM elements WHERE discovered = 1)")
    suspend fun pruneInvalidWorkspaceItems()
}

package com.muzrc.alkimiamy.core.achievement

import com.muzrc.alkimiamy.data.local.AchievementProgressEntity
import com.muzrc.alkimiamy.data.local.CraftDao
import com.muzrc.alkimiamy.data.local.PlayerProfileEntity

data class MedalReadyEvent(
    val achievementId: String,
    val title: String,
    val newTier: Int,
    val tierName: String
)

data class ClaimResult(
    val claimed: Boolean,
    val achievementId: String? = null,
    val newClaimedTier: Int = 0,
    val tierName: String = "",
    val claimedCount: Int = 0,
    val highestTierClaimed: Int = 0,
    val totalClaimedTiers: Int = 0
)

/**
 * Evaluates all 18 long-term 5-tier medal tracks and handles explicit Claim / Claim All flows.
 */
class AchievementManager(private val dao: CraftDao) {

    /**
     * Recomputes every medal's current progress and unlockedTier from Room DB state.
     * Returns any medals that just crossed into a newly claimable tier.
     */
    suspend fun recalculateAll(profile: PlayerProfileEntity): List<MedalReadyEvent> {
        val existingMap = dao.getAllAchievements().associateBy { it.achievementId }

        val discoveredTotal = dao.countDiscoveredElements()
        val totalBase = dao.countTotalBaseElements()
        val discoveredBase = dao.countDiscoveredBaseElements()
        val basePercent = if (totalBase > 0) (discoveredBase * 100) / totalBase else 0
        val discoveredAi = dao.countDiscoveredAiElements()
        val maxTier = dao.getMaxDiscoveredTier()
        val categoryCounts = dao.getDiscoveredCategoryCounts().associate { it.category to it.count }

        val metrics: Map<String, Int> = mapOf(
            "total_elements" to (discoveredTotal - 4).coerceAtLeast(0),
            "total_crafts" to profile.totalCrafts,
            "base_completion" to basePercent,
            "ai_discoveries" to discoveredAi,
            "max_tier" to maxTier,
            "daily_streak" to profile.maxDailyStreak,
            "cat_water" to (categoryCounts["water"] ?: 0),
            "cat_fire" to (categoryCounts["fire"] ?: 0),
            "cat_earth" to (categoryCounts["earth"] ?: 0),
            "cat_wind" to (categoryCounts["wind"] ?: 0),
            "cat_life" to (categoryCounts["life"] ?: 0),
            "cat_human" to (categoryCounts["human"] ?: 0),
            "cat_tech" to (categoryCounts["tech"] ?: 0),
            "cat_cosmic" to (categoryCounts["cosmic"] ?: 0),
            "double_trouble" to profile.sameElementCrafts,
            "clean_freak" to profile.sweepCount,
            "stubborn_mind" to profile.failedCrafts,
            "offline_streak" to profile.maxOfflineDiscoveryStreak
        )

        val now = System.currentTimeMillis()
        val updates = ArrayList<AchievementProgressEntity>(AchievementDefinitions.ALL.size)
        val newlyReady = ArrayList<MedalReadyEvent>()

        for (spec in AchievementDefinitions.ALL) {
            val prev = existingMap[spec.id]
            val value = metrics[spec.id] ?: 0
            // Never regress an already unlocked tier (e.g. if AI cache is cleared)
            val computedTier = AchievementDefinitions.computeTier(spec, value)
            val prevUnlocked = prev?.unlockedTier ?: 0
            val prevClaimed = prev?.claimedTier ?: 0
            val finalUnlocked = maxOf(prevUnlocked, computedTier)
            val finalClaimed = prevClaimed.coerceAtMost(finalUnlocked)

            if (finalUnlocked > prevUnlocked) {
                newlyReady.add(
                    MedalReadyEvent(
                        achievementId = spec.id,
                        title = spec.title,
                        newTier = finalUnlocked,
                        tierName = AchievementDefinitions.TIER_NAMES.getOrElse(finalUnlocked) { "Medal" }
                    )
                )
            }

            updates.add(
                AchievementProgressEntity(
                    achievementId = spec.id,
                    currentValue = value,
                    unlockedTier = finalUnlocked,
                    claimedTier = finalClaimed,
                    updatedAt = now
                )
            )
        }

        dao.upsertAchievements(updates)
        return newlyReady
    }

    /**
     * Claims the next pending metal tier (Bronze -> Silver -> Gold -> Platinum -> Mythic)
     * one step at a time so each promotion triggers its own visual celebration.
     */
    suspend fun claimNextTier(achievementId: String): ClaimResult {
        val current = dao.getAchievement(achievementId) ?: return ClaimResult(claimed = false)
        if (current.claimedTier >= current.unlockedTier) {
            return ClaimResult(claimed = false)
        }
        val nextTier = (current.claimedTier + 1).coerceAtMost(current.unlockedTier)
        dao.upsertAchievement(
            current.copy(
                claimedTier = nextTier,
                updatedAt = System.currentTimeMillis()
            )
        )
        val totalClaimed = dao.getTotalClaimedTiers()
        return ClaimResult(
            claimed = true,
            achievementId = achievementId,
            newClaimedTier = nextTier,
            tierName = AchievementDefinitions.TIER_NAMES.getOrElse(nextTier) { "Medal" },
            claimedCount = 1,
            highestTierClaimed = nextTier,
            totalClaimedTiers = totalClaimed
        )
    }

    /**
     * Claims all ready medal tiers across every track in a single action.
     */
    suspend fun claimAll(): ClaimResult {
        val all = dao.getAllAchievements()
        val now = System.currentTimeMillis()
        val toUpdate = ArrayList<AchievementProgressEntity>()
        var totalStepClaims = 0
        var highestTier = 0

        for (item in all) {
            if (item.unlockedTier > item.claimedTier) {
                totalStepClaims += (item.unlockedTier - item.claimedTier)
                if (item.unlockedTier > highestTier) highestTier = item.unlockedTier
                toUpdate.add(item.copy(claimedTier = item.unlockedTier, updatedAt = now))
            }
        }

        if (toUpdate.isEmpty()) {
            return ClaimResult(claimed = false)
        }

        dao.upsertAchievements(toUpdate)
        val totalClaimed = dao.getTotalClaimedTiers()
        return ClaimResult(
            claimed = true,
            claimedCount = totalStepClaims,
            highestTierClaimed = highestTier,
            tierName = AchievementDefinitions.TIER_NAMES.getOrElse(highestTier) { "Medal" },
            totalClaimedTiers = totalClaimed
        )
    }

    suspend fun countPendingClaims(): Int {
        return dao.getAllAchievements().sumOf { (it.unlockedTier - it.claimedTier).coerceAtLeast(0) }
    }
}

package com.muzrc.alkimiamy.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "elements",
    indices = [
        Index(value = ["normalizedKey"], unique = true),
        Index(value = ["discovered"]),
        Index(value = ["category"])
    ]
)
data class ElementEntity(
    @PrimaryKey val id: String,
    val name: String,
    val normalizedKey: String,
    val emoji: String,
    val category: String,
    val source: String, // "starter" | "base" | "ai"
    val tier: Int = 0,
    val discovered: Boolean = false,
    val isFirstDiscovery: Boolean = false,
    val discoveredAt: Long = 0L,
    val firstRecipePairKey: String? = null,
    val useCount: Int = 0,
    val isSecret: Boolean = false
)

@Entity(
    tableName = "recipes",
    indices = [
        Index(value = ["resultElementId"]),
        Index(value = ["source"])
    ]
)
data class RecipeEntity(
    @PrimaryKey val pairKey: String, // canonical sorted key: id1::id2[::id3..id6]
    val elementAId: String,
    val elementBId: String,
    val resultElementId: String,
    val source: String, // "base" | "ai"
    val discoveredByPlayer: Boolean = false,
    val createdAt: Long = 0L,
    val ingredientIds: String = "", // comma-separated sorted canonical IDs (2..6)
    val ingredientCount: Int = 2,
    val isSecret: Boolean = false
)

@Entity(tableName = "player_profile")
data class PlayerProfileEntity(
    @PrimaryKey val id: Int = 1,
    val nickname: String = "Alchemist",
    val isNameLocked: Boolean = false,
    val avatarId: String = "flask",
    val frameId: String = "clean",
    val totalCrafts: Int = 0,
    val successfulCrafts: Int = 0,
    val failedCrafts: Int = 0,
    val sameElementCrafts: Int = 0,
    val multiMixCrafts: Int = 0,
    val sweepCount: Int = 0,
    val offlineDiscoveryStreak: Int = 0,
    val maxOfflineDiscoveryStreak: Int = 0,
    val dailyStreak: Int = 0,
    val maxDailyStreak: Int = 0,
    val lastDiscoveryDay: String = "",
    val startedAt: Long = 0L
)

@Entity(tableName = "achievement_progress")
data class AchievementProgressEntity(
    @PrimaryKey val achievementId: String,
    val currentValue: Int = 0,
    val unlockedTier: Int = 0, // 0..5
    val claimedTier: Int = 0,  // 0..5
    val updatedAt: Long = 0L
)

@Entity(tableName = "workspace_items")
data class WorkspaceItemEntity(
    @PrimaryKey val instanceId: String,
    val elementId: String,
    val x: Float,
    val y: Float,
    val zIndex: Int = 0
)

data class CategoryCountRow(
    val category: String,
    val count: Int
)

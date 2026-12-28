package com.muzrc.alkimiamy.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ElementEntity::class,
        RecipeEntity::class,
        PlayerProfileEntity::class,
        AchievementProgressEntity::class,
        WorkspaceItemEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class CraftDatabase : RoomDatabase() {

    abstract fun craftDao(): CraftDao

    companion object {
        private const val DB_NAME = "alkimiamy_craft.db"

        /**
         * Lossless v1 -> v2 migration for Hex Forge (2..6 ingredients), Secret Grimoire,
         * and multi-mix medal tracking. Uses exact table recreation so SQLite TableInfo
         * matches Room's generated schema with zero defaultValue drift.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // 1) Rebuild elements adding isSecret
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `elements_new` (
                        `id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `normalizedKey` TEXT NOT NULL,
                        `emoji` TEXT NOT NULL,
                        `category` TEXT NOT NULL,
                        `source` TEXT NOT NULL,
                        `tier` INTEGER NOT NULL,
                        `discovered` INTEGER NOT NULL,
                        `isFirstDiscovery` INTEGER NOT NULL,
                        `discoveredAt` INTEGER NOT NULL,
                        `firstRecipePairKey` TEXT,
                        `useCount` INTEGER NOT NULL,
                        `isSecret` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `elements_new` (
                        `id`, `name`, `normalizedKey`, `emoji`, `category`, `source`, `tier`,
                        `discovered`, `isFirstDiscovery`, `discoveredAt`, `firstRecipePairKey`,
                        `useCount`, `isSecret`
                    )
                    SELECT
                        `id`, `name`, `normalizedKey`, `emoji`, `category`, `source`, `tier`,
                        `discovered`, `isFirstDiscovery`, `discoveredAt`, `firstRecipePairKey`,
                        `useCount`, 0
                    FROM `elements`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `elements`")
                db.execSQL("ALTER TABLE `elements_new` RENAME TO `elements`")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_elements_normalizedKey` ON `elements` (`normalizedKey`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_elements_discovered` ON `elements` (`discovered`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_elements_category` ON `elements` (`category`)")

                // 2) Rebuild recipes adding ingredientIds, ingredientCount, isSecret
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `recipes_new` (
                        `pairKey` TEXT NOT NULL,
                        `elementAId` TEXT NOT NULL,
                        `elementBId` TEXT NOT NULL,
                        `resultElementId` TEXT NOT NULL,
                        `source` TEXT NOT NULL,
                        `discoveredByPlayer` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `ingredientIds` TEXT NOT NULL,
                        `ingredientCount` INTEGER NOT NULL,
                        `isSecret` INTEGER NOT NULL,
                        PRIMARY KEY(`pairKey`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `recipes_new` (
                        `pairKey`, `elementAId`, `elementBId`, `resultElementId`, `source`,
                        `discoveredByPlayer`, `createdAt`, `ingredientIds`, `ingredientCount`, `isSecret`
                    )
                    SELECT
                        `pairKey`, `elementAId`, `elementBId`, `resultElementId`, `source`,
                        `discoveredByPlayer`, `createdAt`,
                        `elementAId` || ',' || `elementBId`, 2, 0
                    FROM `recipes`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `recipes`")
                db.execSQL("ALTER TABLE `recipes_new` RENAME TO `recipes`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_recipes_resultElementId` ON `recipes` (`resultElementId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_recipes_source` ON `recipes` (`source`)")

                // 3) Rebuild player_profile adding multiMixCrafts
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `player_profile_new` (
                        `id` INTEGER NOT NULL,
                        `nickname` TEXT NOT NULL,
                        `isNameLocked` INTEGER NOT NULL,
                        `avatarId` TEXT NOT NULL,
                        `frameId` TEXT NOT NULL,
                        `totalCrafts` INTEGER NOT NULL,
                        `successfulCrafts` INTEGER NOT NULL,
                        `failedCrafts` INTEGER NOT NULL,
                        `sameElementCrafts` INTEGER NOT NULL,
                        `multiMixCrafts` INTEGER NOT NULL,
                        `sweepCount` INTEGER NOT NULL,
                        `offlineDiscoveryStreak` INTEGER NOT NULL,
                        `maxOfflineDiscoveryStreak` INTEGER NOT NULL,
                        `dailyStreak` INTEGER NOT NULL,
                        `maxDailyStreak` INTEGER NOT NULL,
                        `lastDiscoveryDay` TEXT NOT NULL,
                        `startedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `player_profile_new` (
                        `id`, `nickname`, `isNameLocked`, `avatarId`, `frameId`,
                        `totalCrafts`, `successfulCrafts`, `failedCrafts`, `sameElementCrafts`,
                        `multiMixCrafts`, `sweepCount`, `offlineDiscoveryStreak`,
                        `maxOfflineDiscoveryStreak`, `dailyStreak`, `maxDailyStreak`,
                        `lastDiscoveryDay`, `startedAt`
                    )
                    SELECT
                        `id`, `nickname`, `isNameLocked`, `avatarId`, `frameId`,
                        `totalCrafts`, `successfulCrafts`, `failedCrafts`, `sameElementCrafts`,
                        0, `sweepCount`, `offlineDiscoveryStreak`,
                        `maxOfflineDiscoveryStreak`, `dailyStreak`, `maxDailyStreak`,
                        `lastDiscoveryDay`, `startedAt`
                    FROM `player_profile`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `player_profile`")
                db.execSQL("ALTER TABLE `player_profile_new` RENAME TO `player_profile`")
            }
        }

        @Volatile
        private var instance: CraftDatabase? = null

        fun getInstance(context: Context): CraftDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    CraftDatabase::class.java,
                    DB_NAME
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { instance = it }
            }
        }
    }
}

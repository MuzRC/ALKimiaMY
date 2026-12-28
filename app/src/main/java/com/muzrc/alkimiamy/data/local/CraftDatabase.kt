package com.muzrc.alkimiamy.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        ElementEntity::class,
        RecipeEntity::class,
        PlayerProfileEntity::class,
        AchievementProgressEntity::class,
        WorkspaceItemEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class CraftDatabase : RoomDatabase() {

    abstract fun craftDao(): CraftDao

    companion object {
        private const val DB_NAME = "alkimiamy_craft.db"

        @Volatile
        private var instance: CraftDatabase? = null

        fun getInstance(context: Context): CraftDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    CraftDatabase::class.java,
                    DB_NAME
                )
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { instance = it }
            }
        }
    }
}

package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        AiProviderEntity::class,
        ChatSessionEntity::class,
        ChatMessageEntity::class,
        WebAiProfileEntity::class,
        UserScriptEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class NexusDatabase : RoomDatabase() {
    abstract fun providerDao(): ProviderDao
    abstract fun chatDao(): ChatDao
    abstract fun webProfileDao(): WebProfileDao
    abstract fun userScriptDao(): UserScriptDao

    companion object {
        @Volatile
        private var INSTANCE: NexusDatabase? = null

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE ai_providers ADD COLUMN apiDialect TEXT NOT NULL DEFAULT 'OPENAI'"
                )
                db.execSQL(
                    "ALTER TABLE ai_providers ADD COLUMN topP REAL NOT NULL DEFAULT 0.95"
                )
                db.execSQL(
                    "ALTER TABLE ai_providers ADD COLUMN contextTokenBudget INTEGER NOT NULL DEFAULT 6000"
                )
                db.execSQL(
                    "ALTER TABLE chat_sessions ADD COLUMN draftPrompt TEXT NOT NULL DEFAULT ''"
                )
                db.execSQL(
                    "ALTER TABLE web_ai_profiles ADD COLUMN javaScriptEnabled INTEGER NOT NULL DEFAULT 1"
                )
                db.execSQL(
                    "ALTER TABLE web_ai_profiles ADD COLUMN autoWatchReplies INTEGER NOT NULL DEFAULT 1"
                )
                db.execSQL(
                    "ALTER TABLE web_ai_profiles ADD COLUMN incognitoMode INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    "ALTER TABLE web_ai_profiles ADD COLUMN onPageFinishedScript TEXT NOT NULL DEFAULT ''"
                )
                db.execSQL(
                    "ALTER TABLE web_ai_profiles ADD COLUMN customSendScript TEXT NOT NULL DEFAULT ''"
                )
                db.execSQL(
                    "ALTER TABLE web_ai_profiles ADD COLUMN customExtractScript TEXT NOT NULL DEFAULT ''"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `user_scripts` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `urlPattern` TEXT NOT NULL,
                        `code` TEXT NOT NULL,
                        `isEnabled` INTEGER NOT NULL,
                        `runOnPageLoad` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        fun getInstance(context: Context): NexusDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    NexusDatabase::class.java,
                    "nexus_relay.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}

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
        UserScriptEntity::class,
        CatalogCacheEntity::class,
        ProbeLogEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class NexusDatabase : RoomDatabase() {
    abstract fun providerDao(): ProviderDao
    abstract fun chatDao(): ChatDao
    abstract fun webProfileDao(): WebProfileDao
    abstract fun userScriptDao(): UserScriptDao
    abstract fun catalogCacheDao(): CatalogCacheDao
    abstract fun probeLogDao(): ProbeLogDao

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

        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE ai_providers ADD COLUMN isVerified INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE ai_providers ADD COLUMN lastCheckedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE ai_providers ADD COLUMN lastHttpCode INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE ai_providers ADD COLUMN lastLatencyMs INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE ai_providers ADD COLUMN supportsModelsEndpoint INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE ai_providers ADD COLUMN category TEXT NOT NULL DEFAULT 'API'")

                db.execSQL("ALTER TABLE web_ai_profiles ADD COLUMN lastCheckedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE web_ai_profiles ADD COLUMN lastHttpCode INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE web_ai_profiles ADD COLUMN isVerified INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE web_ai_profiles ADD COLUMN notes TEXT NOT NULL DEFAULT ''")

                db.execSQL("CREATE INDEX IF NOT EXISTS `index_ai_providers_baseUrl` ON `ai_providers` (`baseUrl`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_ai_providers_isDefault` ON `ai_providers` (`isDefault`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_chat_sessions_updatedAt` ON `chat_sessions` (`updatedAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_chat_sessions_providerId` ON `chat_sessions` (`providerId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_chat_messages_sessionId` ON `chat_messages` (`sessionId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_chat_messages_sessionId_timestamp` ON `chat_messages` (`sessionId`, `timestamp`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_web_ai_profiles_url` ON `web_ai_profiles` (`url`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_user_scripts_isEnabled` ON `user_scripts` (`isEnabled`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `catalog_entries` (
                        `id` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `providerName` TEXT NOT NULL,
                        `description` TEXT NOT NULL,
                        `apiBaseUrl` TEXT NOT NULL,
                        `modelId` TEXT NOT NULL,
                        `webUrl` TEXT NOT NULL,
                        `requiresApiKey` INTEGER NOT NULL,
                        `isFreeTier` INTEGER NOT NULL,
                        `isUncensored` INTEGER NOT NULL,
                        `isLiveDiscovered` INTEGER NOT NULL,
                        `contextLength` INTEGER,
                        `tagsCsv` TEXT NOT NULL,
                        `privacyTier` TEXT NOT NULL,
                        `verifiedDate` TEXT NOT NULL,
                        `supportsModelsEndpoint` INTEGER NOT NULL,
                        `lastCheckedAt` INTEGER NOT NULL,
                        `lastHttpCode` INTEGER NOT NULL,
                        `lastLatencyMs` INTEGER NOT NULL,
                        `lastReachable` INTEGER,
                        `lastAuthRequired` INTEGER NOT NULL,
                        `lastModelsCount` INTEGER,
                        `lastProbeSummary` TEXT NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_catalog_entries_providerName` ON `catalog_entries` (`providerName`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_catalog_entries_isUncensored` ON `catalog_entries` (`isUncensored`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_catalog_entries_isFreeTier` ON `catalog_entries` (`isFreeTier`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_catalog_entries_isLiveDiscovered` ON `catalog_entries` (`isLiveDiscovered`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_catalog_entries_privacyTier` ON `catalog_entries` (`privacyTier`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `probe_logs` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `targetKey` TEXT NOT NULL,
                        `targetLabel` TEXT NOT NULL,
                        `targetUrl` TEXT NOT NULL,
                        `isReachable` INTEGER NOT NULL,
                        `httpCode` INTEGER NOT NULL,
                        `latencyMs` INTEGER NOT NULL,
                        `authRequired` INTEGER NOT NULL,
                        `modelsCount` INTEGER,
                        `summary` TEXT NOT NULL,
                        `checkedAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_probe_logs_targetKey` ON `probe_logs` (`targetKey`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_probe_logs_checkedAt` ON `probe_logs` (`checkedAt`)")
            }
        }

        fun getInstance(context: Context): NexusDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    NexusDatabase::class.java,
                    "nexus_relay.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}

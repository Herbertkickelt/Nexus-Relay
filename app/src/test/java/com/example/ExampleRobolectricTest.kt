package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.catalog.ModelCatalogService
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatSessionEntity
import com.example.data.local.NexusDatabase
import com.example.data.local.ProbeLogEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("NexusRelay", appName)
    }

    @Test
    fun `chat session upsert preserves child messages without cascade delete`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, NexusDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val chatDao = db.chatDao()
            val sessionId = chatDao.insertSession(
                ChatSessionEntity(
                    title = "Ursprünglich",
                    providerId = 1L,
                    sourceType = ChatSessionEntity.SOURCE_API
                )
            )
            chatDao.insertMessage(
                ChatMessageEntity(
                    sessionId = sessionId,
                    role = ChatMessageEntity.ROLE_USER,
                    content = "Hallo Welt",
                    sourceLabel = "Nutzer"
                )
            )
            chatDao.insertMessage(
                ChatMessageEntity(
                    sessionId = sessionId,
                    role = ChatMessageEntity.ROLE_ASSISTANT,
                    content = "Antwort",
                    sourceLabel = "KI"
                )
            )

            chatDao.insertSession(
                ChatSessionEntity(
                    id = sessionId,
                    title = "Aktualisiert",
                    providerId = 1L,
                    sourceType = ChatSessionEntity.SOURCE_API
                )
            )

            val updated = chatDao.getSessionById(sessionId)
            val messages = chatDao.getMessagesOnce(sessionId)
            assertEquals("Aktualisiert", updated?.title)
            assertEquals(2, messages.size)
        } finally {
            db.close()
        }
    }

    @Test
    fun `catalog cache dao persists probe results and probe log dao prunes cleanly`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, NexusDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val catalogDao = db.catalogCacheDao()
            val probeLogDao = db.probeLogDao()

            val curated = ModelCatalogService().getCuratedEntries()
            catalogDao.upsertAll(curated.map { ModelCatalogService.toCacheEntity(it) })
            assertEquals(curated.size, catalogDao.countAll())

            val targetId = curated.first().id
            catalogDao.updateProbeResult(
                id = targetId,
                checkedAt = 1700000001000L,
                httpCode = 200,
                latencyMs = 42L,
                isReachable = true,
                authRequired = false,
                modelsCount = 1,
                summary = "Online (HTTP 200 · 42ms)"
            )
            val stored = catalogDao.getById(targetId)
            assertEquals(200, stored?.lastHttpCode)
            assertEquals(true, stored?.lastReachable)
            assertEquals(42L, stored?.lastLatencyMs)

            repeat(5) { idx ->
                probeLogDao.insert(
                    ProbeLogEntity(
                        targetKey = "target_$idx",
                        targetLabel = "Label $idx",
                        targetUrl = "https://example.com/$idx",
                        isReachable = true,
                        httpCode = 200,
                        latencyMs = 10L + idx,
                        authRequired = false,
                        summary = "OK $idx",
                        checkedAt = 1000L + idx
                    )
                )
            }
            probeLogDao.pruneOlderThanLatest(keepCount = 3)
            val remaining = probeLogDao.observeRecent(10).first()
            assertEquals(3, remaining.size)
            assertEquals("target_4", remaining.first().targetKey)
        } finally {
            db.close()
        }
    }

    @Test
    fun `migration 2 to 3 preserves existing user data and creates catalog and probe tables`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbFile = context.getDatabasePath("test_migration_2_3.db")
        if (dbFile.exists()) dbFile.delete()

        val rawDb = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        try {
            rawDb.execSQL(
                """
                CREATE TABLE `ai_providers` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `name` TEXT NOT NULL,
                    `baseUrl` TEXT NOT NULL,
                    `modelId` TEXT NOT NULL,
                    `systemPrompt` TEXT NOT NULL,
                    `temperature` REAL NOT NULL,
                    `maxTokens` INTEGER NOT NULL,
                    `allowLocalHttp` INTEGER NOT NULL,
                    `encryptedApiKey` TEXT NOT NULL,
                    `isDefault` INTEGER NOT NULL,
                    `createdAt` INTEGER NOT NULL,
                    `apiDialect` TEXT NOT NULL,
                    `topP` REAL NOT NULL,
                    `contextTokenBudget` INTEGER NOT NULL
                )
                """.trimIndent()
            )
            rawDb.execSQL(
                """
                CREATE TABLE `chat_sessions` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `title` TEXT NOT NULL,
                    `providerId` INTEGER,
                    `sourceType` TEXT NOT NULL,
                    `updatedAt` INTEGER NOT NULL,
                    `draftPrompt` TEXT NOT NULL
                )
                """.trimIndent()
            )
            rawDb.execSQL(
                """
                CREATE TABLE `chat_messages` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `sessionId` INTEGER NOT NULL,
                    `role` TEXT NOT NULL,
                    `content` TEXT NOT NULL,
                    `sourceLabel` TEXT NOT NULL,
                    `isError` INTEGER NOT NULL,
                    `timestamp` INTEGER NOT NULL,
                    FOREIGN KEY(`sessionId`) REFERENCES `chat_sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """.trimIndent()
            )
            rawDb.execSQL(
                """
                CREATE TABLE `web_ai_profiles` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `name` TEXT NOT NULL,
                    `url` TEXT NOT NULL,
                    `inputSelector` TEXT NOT NULL,
                    `sendButtonSelector` TEXT NOT NULL,
                    `responseSelector` TEXT NOT NULL,
                    `useDesktopUserAgent` INTEGER NOT NULL,
                    `allowLocalHttp` INTEGER NOT NULL,
                    `createdAt` INTEGER NOT NULL,
                    `javaScriptEnabled` INTEGER NOT NULL,
                    `autoWatchReplies` INTEGER NOT NULL,
                    `incognitoMode` INTEGER NOT NULL,
                    `onPageFinishedScript` TEXT NOT NULL,
                    `customSendScript` TEXT NOT NULL,
                    `customExtractScript` TEXT NOT NULL
                )
                """.trimIndent()
            )
            rawDb.execSQL(
                """
                CREATE TABLE `user_scripts` (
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
            rawDb.execSQL(
                "INSERT INTO ai_providers (name, baseUrl, modelId, systemPrompt, temperature, maxTokens, allowLocalHttp, encryptedApiKey, isDefault, createdAt, apiDialect, topP, contextTokenBudget) " +
                    "VALUES ('User Venice', 'https://api.venice.ai/api/v1', 'venice-uncensored-1-2', '', 0.7, 2048, 0, 'enc_secret', 1, 1000, 'OPENAI', 0.95, 8000)"
            )
            rawDb.version = 2
        } finally {
            rawDb.close()
        }

        val migratedRoom = Room.databaseBuilder(context, NexusDatabase::class.java, dbFile.name)
            .addMigrations(NexusDatabase.MIGRATION_1_2, NexusDatabase.MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()
        try {
            val providers = migratedRoom.providerDao().observeAll().first()
            assertEquals(1, providers.size)
            assertEquals("User Venice", providers[0].name)
            assertEquals("enc_secret", providers[0].encryptedApiKey)
            assertTrue(providers[0].supportsModelsEndpoint)
            assertEquals(0, migratedRoom.catalogCacheDao().countAll())
            assertEquals(0, migratedRoom.probeLogDao().count())
        } finally {
            migratedRoom.close()
            dbFile.delete()
        }
    }
}

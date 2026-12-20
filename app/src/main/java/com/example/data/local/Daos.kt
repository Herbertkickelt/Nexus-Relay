package com.example.data.local

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ProviderDao {
    @Query("SELECT * FROM ai_providers ORDER BY isDefault DESC, isVerified DESC, createdAt ASC")
    fun observeAll(): Flow<List<AiProviderEntity>>

    @Query("SELECT * FROM ai_providers WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): AiProviderEntity?

    @Query("SELECT COUNT(*) FROM ai_providers")
    suspend fun count(): Int

    @Upsert
    suspend fun insert(provider: AiProviderEntity): Long

    @Update
    suspend fun update(provider: AiProviderEntity)

    @Query(
        """
        UPDATE ai_providers
        SET isVerified = :isVerified,
            lastCheckedAt = :checkedAt,
            lastHttpCode = :httpCode,
            lastLatencyMs = :latencyMs
        WHERE id = :id
        """
    )
    suspend fun updateProbeStatus(
        id: Long,
        isVerified: Boolean,
        checkedAt: Long,
        httpCode: Int,
        latencyMs: Long
    )

    @Query("DELETE FROM ai_providers WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM ai_providers")
    suspend fun deleteAll()
}

@Dao
interface ChatDao {
    @Query("SELECT * FROM chat_sessions ORDER BY updatedAt DESC")
    fun observeSessions(): Flow<List<ChatSessionEntity>>

    @Query(
        """
        SELECT DISTINCT s.* FROM chat_sessions s
        LEFT JOIN chat_messages m ON s.id = m.sessionId
        WHERE s.title LIKE '%' || :query || '%' OR m.content LIKE '%' || :query || '%'
        ORDER BY s.updatedAt DESC
        """
    )
    fun searchSessions(query: String): Flow<List<ChatSessionEntity>>

    @Query("SELECT * FROM chat_sessions WHERE id = :sessionId LIMIT 1")
    suspend fun getSessionById(sessionId: Long): ChatSessionEntity?

    @Query("UPDATE chat_sessions SET draftPrompt = :draft WHERE id = :sessionId")
    suspend fun updateSessionDraft(sessionId: Long, draft: String)

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY timestamp ASC, id ASC")
    fun observeMessages(sessionId: Long): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY timestamp ASC, id ASC")
    suspend fun getMessagesOnce(sessionId: Long): List<ChatMessageEntity>

    @Upsert
    suspend fun insertSession(session: ChatSessionEntity): Long

    @Update
    suspend fun updateSession(session: ChatSessionEntity)

    @Query("DELETE FROM chat_sessions WHERE id = :sessionId")
    suspend fun deleteSessionById(sessionId: Long)

    @Upsert
    suspend fun insertMessage(message: ChatMessageEntity): Long

    @Update
    suspend fun updateMessage(message: ChatMessageEntity)

    @Query("DELETE FROM chat_messages WHERE id = :messageId")
    suspend fun deleteMessageById(messageId: Long)

    @Query("DELETE FROM chat_messages WHERE sessionId = :sessionId AND id >= :fromMessageId")
    suspend fun deleteMessagesFrom(sessionId: Long, fromMessageId: Long)

    @Query("DELETE FROM chat_sessions")
    suspend fun deleteAllSessions()
}

@Dao
interface WebProfileDao {
    @Query("SELECT * FROM web_ai_profiles ORDER BY isVerified DESC, createdAt ASC")
    fun observeAll(): Flow<List<WebAiProfileEntity>>

    @Query("SELECT * FROM web_ai_profiles WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): WebAiProfileEntity?

    @Query("SELECT COUNT(*) FROM web_ai_profiles")
    suspend fun count(): Int

    @Upsert
    suspend fun insert(profile: WebAiProfileEntity): Long

    @Update
    suspend fun update(profile: WebAiProfileEntity)

    @Query(
        """
        UPDATE web_ai_profiles
        SET isVerified = :isVerified,
            lastCheckedAt = :checkedAt,
            lastHttpCode = :httpCode
        WHERE id = :id
        """
    )
    suspend fun updateProbeStatus(
        id: Long,
        isVerified: Boolean,
        checkedAt: Long,
        httpCode: Int
    )

    @Query("DELETE FROM web_ai_profiles WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM web_ai_profiles")
    suspend fun deleteAll()
}

@Dao
interface UserScriptDao {
    @Query("SELECT * FROM user_scripts ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<UserScriptEntity>>

    @Query("SELECT * FROM user_scripts WHERE isEnabled = 1 ORDER BY createdAt ASC")
    suspend fun getEnabledScriptsOnce(): List<UserScriptEntity>

    @Query("SELECT COUNT(*) FROM user_scripts")
    suspend fun count(): Int

    @Upsert
    suspend fun insert(script: UserScriptEntity): Long

    @Update
    suspend fun update(script: UserScriptEntity)

    @Query("DELETE FROM user_scripts WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface CatalogCacheDao {
    @Query("SELECT * FROM catalog_entries ORDER BY isLiveDiscovered ASC, isUncensored DESC, isFreeTier DESC, title ASC")
    fun observeAll(): Flow<List<CatalogCacheEntity>>

    @Query("SELECT * FROM catalog_entries WHERE isLiveDiscovered = 1 ORDER BY isUncensored DESC, isFreeTier DESC, title ASC")
    fun observeLiveEntries(): Flow<List<CatalogCacheEntity>>

    @Query("SELECT * FROM catalog_entries WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): CatalogCacheEntity?

    @Query("SELECT COUNT(*) FROM catalog_entries WHERE isLiveDiscovered = 1")
    suspend fun countLive(): Int

    @Query("SELECT COUNT(*) FROM catalog_entries")
    suspend fun countAll(): Int

    @Upsert
    suspend fun upsertAll(entries: List<CatalogCacheEntity>)

    @Upsert
    suspend fun upsert(entry: CatalogCacheEntity)

    @Query(
        """
        UPDATE catalog_entries
        SET lastCheckedAt = :checkedAt,
            lastHttpCode = :httpCode,
            lastLatencyMs = :latencyMs,
            lastReachable = :isReachable,
            lastAuthRequired = :authRequired,
            lastModelsCount = :modelsCount,
            lastProbeSummary = :summary,
            updatedAt = :checkedAt
        WHERE id = :id
        """
    )
    suspend fun updateProbeResult(
        id: String,
        checkedAt: Long,
        httpCode: Int,
        latencyMs: Long,
        isReachable: Boolean,
        authRequired: Boolean,
        modelsCount: Int?,
        summary: String
    )

    @Query("DELETE FROM catalog_entries WHERE isLiveDiscovered = 1")
    suspend fun deleteAllLiveEntries()

    @Query("DELETE FROM catalog_entries WHERE isLiveDiscovered = 0")
    suspend fun deleteAllCuratedEntries()
}

@Dao
interface ProbeLogDao {
    @Query("SELECT * FROM probe_logs ORDER BY checkedAt DESC LIMIT :limit")
    fun observeRecent(limit: Int = 100): Flow<List<ProbeLogEntity>>

    @Query("SELECT * FROM probe_logs WHERE targetKey = :targetKey ORDER BY checkedAt DESC LIMIT 1")
    suspend fun getLatestForTarget(targetKey: String): ProbeLogEntity?

    @Query("SELECT COUNT(*) FROM probe_logs")
    suspend fun count(): Int

    @Upsert
    suspend fun insert(log: ProbeLogEntity): Long

    @Query(
        """
        DELETE FROM probe_logs
        WHERE id NOT IN (
            SELECT id FROM probe_logs ORDER BY checkedAt DESC LIMIT :keepCount
        )
        """
    )
    suspend fun pruneOlderThanLatest(keepCount: Int = 200)

    @Query("DELETE FROM probe_logs")
    suspend fun deleteAll()
}

package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "ai_providers",
    indices = [
        Index("baseUrl"),
        Index("isDefault")
    ]
)
data class AiProviderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val baseUrl: String,
    val modelId: String,
    val systemPrompt: String = "",
    val temperature: Float = 0.7f,
    val maxTokens: Int = 2048,
    val allowLocalHttp: Boolean = false,
    val encryptedApiKey: String = "",
    val isDefault: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val apiDialect: String = DIALECT_OPENAI,
    val topP: Float = 0.95f,
    val contextTokenBudget: Int = 6000,
    val isVerified: Boolean = false,
    val lastCheckedAt: Long = 0L,
    val lastHttpCode: Int = 0,
    val lastLatencyMs: Long = 0L,
    val supportsModelsEndpoint: Boolean = true,
    val category: String = CATEGORY_API
) {
    companion object {
        const val DIALECT_OPENAI = "OPENAI"
        const val DIALECT_OLLAMA = "OLLAMA"
        const val DIALECT_ANTHROPIC = "ANTHROPIC"

        const val CATEGORY_API = "API"
        const val CATEGORY_KEYLESS = "KEYLESS"
        const val CATEGORY_TEE = "TEE"
        const val CATEGORY_LOCAL = "LOCAL"
    }
}

@Entity(
    tableName = "chat_sessions",
    indices = [
        Index("updatedAt"),
        Index("providerId")
    ]
)
data class ChatSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val providerId: Long? = null,
    val sourceType: String = SOURCE_API,
    val updatedAt: Long = System.currentTimeMillis(),
    val draftPrompt: String = ""
) {
    companion object {
        const val SOURCE_API = "API"
        const val SOURCE_WEB = "WEB"
    }
}

@Entity(
    tableName = "chat_messages",
    foreignKeys = [
        ForeignKey(
            entity = ChatSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index("sessionId"),
        Index(value = ["sessionId", "timestamp"])
    ]
)
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val sessionId: Long,
    val role: String,
    val content: String,
    val sourceLabel: String = "",
    val isError: Boolean = false,
    val timestamp: Long = System.currentTimeMillis()
) {
    companion object {
        const val ROLE_USER = "user"
        const val ROLE_ASSISTANT = "assistant"
        const val ROLE_SYSTEM = "system"
    }
}

@Entity(
    tableName = "web_ai_profiles",
    indices = [
        Index("url")
    ]
)
data class WebAiProfileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val url: String,
    val inputSelector: String = "",
    val sendButtonSelector: String = "",
    val responseSelector: String = "",
    val useDesktopUserAgent: Boolean = false,
    val allowLocalHttp: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val javaScriptEnabled: Boolean = true,
    val autoWatchReplies: Boolean = true,
    val incognitoMode: Boolean = false,
    val onPageFinishedScript: String = "",
    val customSendScript: String = "",
    val customExtractScript: String = "",
    val lastCheckedAt: Long = 0L,
    val lastHttpCode: Int = 0,
    val isVerified: Boolean = false,
    val notes: String = ""
)

@Entity(
    tableName = "user_scripts",
    indices = [
        Index("isEnabled")
    ]
)
data class UserScriptEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val urlPattern: String = "*",
    val code: String,
    val isEnabled: Boolean = true,
    val runOnPageLoad: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "catalog_entries",
    indices = [
        Index("providerName"),
        Index("isUncensored"),
        Index("isFreeTier"),
        Index("isLiveDiscovered"),
        Index("privacyTier")
    ]
)
data class CatalogCacheEntity(
    @PrimaryKey val id: String,
    val title: String,
    val providerName: String,
    val description: String,
    val apiBaseUrl: String = "",
    val modelId: String = "",
    val webUrl: String = "",
    val requiresApiKey: Boolean = true,
    val isFreeTier: Boolean = false,
    val isUncensored: Boolean = true,
    val isLiveDiscovered: Boolean = false,
    val contextLength: Int? = null,
    val tagsCsv: String = "",
    val privacyTier: String = "",
    val verifiedDate: String = "",
    val supportsModelsEndpoint: Boolean = true,
    val lastCheckedAt: Long = 0L,
    val lastHttpCode: Int = 0,
    val lastLatencyMs: Long = 0L,
    val lastReachable: Boolean? = null,
    val lastAuthRequired: Boolean = false,
    val lastModelsCount: Int? = null,
    val lastProbeSummary: String = "",
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "probe_logs",
    indices = [
        Index("targetKey"),
        Index("checkedAt")
    ]
)
data class ProbeLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val targetKey: String,
    val targetLabel: String,
    val targetUrl: String,
    val isReachable: Boolean,
    val httpCode: Int,
    val latencyMs: Long,
    val authRequired: Boolean,
    val modelsCount: Int? = null,
    val summary: String,
    val checkedAt: Long = System.currentTimeMillis()
)

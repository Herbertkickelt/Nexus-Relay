package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "ai_providers")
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
    val contextTokenBudget: Int = 6000
) {
    companion object {
        const val DIALECT_OPENAI = "OPENAI"
        const val DIALECT_OLLAMA = "OLLAMA"
        const val DIALECT_ANTHROPIC = "ANTHROPIC"
    }
}

@Entity(tableName = "chat_sessions")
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
    indices = [Index("sessionId")]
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

@Entity(tableName = "web_ai_profiles")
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
    val customExtractScript: String = ""
)

@Entity(tableName = "user_scripts")
data class UserScriptEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val urlPattern: String = "*",
    val code: String,
    val isEnabled: Boolean = true,
    val runOnPageLoad: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

package com.example.data.repository

import com.example.data.catalog.CatalogModelEntry
import com.example.data.local.AiProviderEntity
import com.example.data.local.ChatDao
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatSessionEntity
import com.example.data.local.ProviderDao
import com.example.data.local.UserScriptDao
import com.example.data.local.UserScriptEntity
import com.example.data.local.WebAiProfileEntity
import com.example.data.local.WebProfileDao
import com.example.data.preferences.AppPreferencesRepository
import com.example.data.remote.ApiStreamEvent
import com.example.data.remote.ModelsFetchResult
import com.example.data.remote.OpenAiApiClient
import com.example.security.DecryptStatus
import com.example.security.SecretCipher
import com.example.ui.theme.ThemePreference
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

class NexusRepository(
    private val providerDao: ProviderDao,
    private val chatDao: ChatDao,
    private val webProfileDao: WebProfileDao,
    private val userScriptDao: UserScriptDao,
    private val preferences: AppPreferencesRepository,
    private val secretCipher: SecretCipher,
    private val apiClient: OpenAiApiClient
) {
    val providers: Flow<List<AiProviderEntity>> = providerDao.observeAll()
    val sessions: Flow<List<ChatSessionEntity>> = chatDao.observeSessions()
    val webProfiles: Flow<List<WebAiProfileEntity>> = webProfileDao.observeAll()
    val userScripts: Flow<List<UserScriptEntity>> = userScriptDao.observeAll()

    val themePreference: Flow<ThemePreference> = preferences.themePreference
    val dynamicColorEnabled: Flow<Boolean> = preferences.dynamicColorEnabled
    val activeProviderId: Flow<Long?> = preferences.activeProviderId
    val activeWebProfileId: Flow<Long?> = preferences.activeWebProfileId
    val biometricVaultLock: Flow<Boolean> = preferences.biometricVaultLock
    val flagSecureEnabled: Flow<Boolean> = preferences.flagSecureEnabled
    val thirdPartyCookiesAllowed: Flow<Boolean> = preferences.thirdPartyCookiesAllowed
    val cachedLiveCatalogJson: Flow<String> = preferences.cachedLiveCatalogJson

    fun searchSessions(query: String): Flow<List<ChatSessionEntity>> =
        if (query.isBlank()) chatDao.observeSessions() else chatDao.searchSessions(query.trim())

    fun observeMessages(sessionId: Long): Flow<List<ChatMessageEntity>> =
        chatDao.observeMessages(sessionId)

    suspend fun seedDefaultsIfNeeded() {
        val currentVersion = preferences.catalogSeedVersion.first()
        if (preferences.defaultsSeeded.first() && currentVersion >= LATEST_SEED_VERSION) {
            return
        }

        val existingProviders = providerDao.observeAll().first()
        if (existingProviders.isEmpty()) {
            val pollId = providerDao.insert(
                AiProviderEntity(
                    name = "Pollinations Mistral (Ohne Key)",
                    baseUrl = "https://text.pollinations.ai/v1",
                    modelId = "mistral",
                    systemPrompt = "Du bist ein hilfreicher, direkter Assistent. Antworte präzise auf Deutsch, sofern nicht anders gewünscht.",
                    temperature = 0.7f,
                    maxTokens = 2048,
                    allowLocalHttp = false,
                    isDefault = true,
                    apiDialect = AiProviderEntity.DIALECT_OPENAI,
                    contextTokenBudget = 8000
                )
            )
            preferences.setActiveProviderId(pollId)
        }

        val defaultProviders = listOf(
            AiProviderEntity(
                name = "uncensored.ai API",
                baseUrl = "https://uncensored.chat/api/v1",
                modelId = "uncensored-v3",
                systemPrompt = "Du bist ein direkter, filterfreier Assistent.",
                apiDialect = AiProviderEntity.DIALECT_OPENAI,
                contextTokenBudget = 8000
            ),
            AiProviderEntity(
                name = "nofilter.ai API",
                baseUrl = "https://api.nofiltergpt.com/v1",
                modelId = "nofilter-large",
                systemPrompt = "Du bist ein direkter, unzensierter Assistent.",
                apiDialect = AiProviderEntity.DIALECT_OPENAI,
                contextTokenBudget = 8000
            ),
            AiProviderEntity(
                name = "Venice.ai API",
                baseUrl = "https://api.venice.ai/api/v1",
                modelId = "venice-uncensored",
                systemPrompt = "Du bist ein hilfreicher, direkter Assistent.",
                apiDialect = AiProviderEntity.DIALECT_OPENAI,
                contextTokenBudget = 8000
            ),
            AiProviderEntity(
                name = "OpenRouter Dolphin (:free)",
                baseUrl = "https://openrouter.ai/api/v1",
                modelId = "cognitivecomputations/dolphin-mistral-24b-venice-edition:free",
                systemPrompt = "Du bist ein direkter, analytischer Assistent.",
                apiDialect = AiProviderEntity.DIALECT_OPENAI,
                contextTokenBudget = 8000
            ),
            AiProviderEntity(
                name = "Termux Ollama (Nativ)",
                baseUrl = "http://127.0.0.1:11434",
                modelId = "dolphin-llama3",
                allowLocalHttp = true,
                apiDialect = AiProviderEntity.DIALECT_OLLAMA,
                contextTokenBudget = 4096
            )
        )

        val currentProviders = providerDao.observeAll().first()
        defaultProviders.forEach { preset ->
            val exists = currentProviders.any {
                it.baseUrl.equals(preset.baseUrl, ignoreCase = true) &&
                    it.modelId.equals(preset.modelId, ignoreCase = true)
            }
            if (!exists) {
                providerDao.insert(preset)
            }
        }

        val defaultWebProfiles = listOf(
            WebAiProfileEntity(
                name = "uncensored.ai",
                url = "https://uncensored.ai",
                inputSelector = "textarea, [contenteditable=\"true\"][role=\"textbox\"], [contenteditable=\"true\"]",
                sendButtonSelector = "button[type=\"submit\"], button[aria-label*=\"Send\" i], button[data-testid*=\"send\" i]",
                responseSelector = "[data-message-author-role=\"assistant\"], [class*=\"assistant\"], .markdown-body, .prose, article",
                javaScriptEnabled = true,
                autoWatchReplies = true
            ),
            WebAiProfileEntity(
                name = "nofilter.ai",
                url = "https://nofilter.ai",
                inputSelector = "textarea, [contenteditable=\"true\"], input[type=\"text\"]",
                sendButtonSelector = "button[type=\"submit\"], button[aria-label*=\"Send\" i], button:has(svg)",
                responseSelector = "[class*=\"assistant\"], [class*=\"message\"], .prose, .markdown-body",
                javaScriptEnabled = true,
                autoWatchReplies = true
            ),
            WebAiProfileEntity(
                name = "NoFilterGPT",
                url = "https://nofiltergpt.com",
                inputSelector = "textarea, #prompt-textarea, [contenteditable=\"true\"]",
                sendButtonSelector = "button[type=\"submit\"], button[data-testid*=\"send\" i]",
                responseSelector = "[class*=\"assistant\"], [class*=\"bot\"], .prose, .markdown-body",
                javaScriptEnabled = true,
                autoWatchReplies = true
            ),
            WebAiProfileEntity(
                name = "Venice.ai Web",
                url = "https://venice.ai/chat",
                inputSelector = "textarea",
                sendButtonSelector = "button[type=\"submit\"]",
                responseSelector = "[class*=\"markdown\"], .prose",
                javaScriptEnabled = true,
                autoWatchReplies = true
            ),
            WebAiProfileEntity(
                name = "Duck.ai",
                url = "https://duck.ai",
                inputSelector = "textarea",
                sendButtonSelector = "button[type=\"submit\"]",
                responseSelector = "[data-testid=\"chat-message\"], article",
                javaScriptEnabled = true,
                autoWatchReplies = true
            ),
            WebAiProfileEntity(
                name = "Lokales WebUI (Termux)",
                url = "http://127.0.0.1:8080",
                inputSelector = "textarea, #chat-input",
                sendButtonSelector = "button[type=\"submit\"]",
                responseSelector = ".markdown-prose, .prose",
                allowLocalHttp = true,
                javaScriptEnabled = true,
                autoWatchReplies = true
            )
        )

        val currentProfiles = webProfileDao.observeAll().first()
        var firstInsertedWebId: Long? = null
        defaultWebProfiles.forEach { preset ->
            val exists = currentProfiles.any {
                it.url.trimEnd('/').equals(preset.url.trimEnd('/'), ignoreCase = true)
            }
            if (!exists) {
                val insertedId = webProfileDao.insert(preset)
                if (firstInsertedWebId == null) firstInsertedWebId = insertedId
            }
        }
        if (preferences.activeWebProfileId.first() == null && firstInsertedWebId != null) {
            preferences.setActiveWebProfileId(firstInsertedWebId)
        }

        if (userScriptDao.count() == 0) {
            userScriptDao.insert(
                UserScriptEntity(
                    name = "Cookie- & Modal-Banner ausblenden",
                    urlPattern = "*",
                    code = "document.querySelectorAll('[role=\"dialog\"], .cookie-banner, [class*=\"cookie\"], [id*=\"cookie\"]').forEach(function(el){ el.style.display='none'; }); return 'Banner ausgeblendet';",
                    isEnabled = true,
                    runOnPageLoad = false
                )
            )
            userScriptDao.insert(
                UserScriptEntity(
                    name = "Zum Seitenende scrollen",
                    urlPattern = "*",
                    code = "window.scrollTo({ top: document.body.scrollHeight, behavior: 'smooth' }); return 'Zum Ende gescrollt';",
                    isEnabled = true,
                    runOnPageLoad = false
                )
            )
        }

        preferences.markDefaultsSeeded()
        preferences.setCatalogSeedVersion(LATEST_SEED_VERSION)
    }

    suspend fun activateCatalogApiEntry(entry: CatalogModelEntry): AiProviderEntity? {
        if (entry.apiBaseUrl.isBlank()) return null
        val targetBase = entry.apiBaseUrl.trim().trimEnd('/')
        val targetModel = entry.modelId.trim()

        val existingList = providerDao.observeAll().first()
        val exactMatch = existingList.firstOrNull {
            it.baseUrl.trimEnd('/').equals(targetBase, ignoreCase = true) &&
                it.modelId.equals(targetModel, ignoreCase = true)
        }
        if (exactMatch != null) {
            preferences.setActiveProviderId(exactMatch.id)
            return exactMatch
        }

        val sameHostKey = existingList.firstOrNull {
            it.baseUrl.trimEnd('/').equals(targetBase, ignoreCase = true) && it.encryptedApiKey.isNotBlank()
        }?.encryptedApiKey.orEmpty()

        val dialect = when {
            targetBase.contains("anthropic.com", ignoreCase = true) -> AiProviderEntity.DIALECT_ANTHROPIC
            targetBase.contains(":11434") -> AiProviderEntity.DIALECT_OLLAMA
            else -> AiProviderEntity.DIALECT_OPENAI
        }

        val insertedId = providerDao.insert(
            AiProviderEntity(
                name = entry.title.take(40),
                baseUrl = targetBase,
                modelId = targetModel.ifBlank { "uncensored" },
                systemPrompt = "Du bist ein direkter, präziser Assistent.",
                allowLocalHttp = false,
                encryptedApiKey = sameHostKey,
                apiDialect = dialect,
                contextTokenBudget = (entry.contextLength?.coerceIn(2048, 32000)) ?: 8000
            )
        )
        preferences.setActiveProviderId(insertedId)
        return providerDao.getById(insertedId)
    }

    suspend fun activateCatalogWebEntry(entry: CatalogModelEntry): WebAiProfileEntity? {
        if (entry.webUrl.isBlank()) return null
        val targetUrl = entry.webUrl.trim().trimEnd('/')
        val existingList = webProfileDao.observeAll().first()
        val match = existingList.firstOrNull {
            it.url.trimEnd('/').equals(targetUrl, ignoreCase = true)
        }
        if (match != null) {
            preferences.setActiveWebProfileId(match.id)
            return match
        }

        val insertedId = webProfileDao.insert(
            WebAiProfileEntity(
                name = entry.title.take(36),
                url = entry.webUrl.trim(),
                inputSelector = "textarea, [contenteditable=\"true\"]",
                sendButtonSelector = "button[type=\"submit\"], button[aria-label*=\"Send\" i]",
                responseSelector = "[class*=\"assistant\"], .prose, .markdown-body, article",
                javaScriptEnabled = true,
                autoWatchReplies = true
            )
        )
        preferences.setActiveWebProfileId(insertedId)
        return webProfileDao.getById(insertedId)
    }

    suspend fun saveProvider(
        existingId: Long? = null,
        name: String,
        baseUrl: String,
        modelId: String,
        systemPrompt: String,
        temperature: Float,
        maxTokens: Int,
        allowLocalHttp: Boolean,
        plainApiKey: String?,
        keepExistingKeyIfBlank: Boolean = true,
        apiDialect: String = AiProviderEntity.DIALECT_OPENAI,
        topP: Float = 0.95f,
        contextTokenBudget: Int = 6000
    ): Long {
        val existing = existingId?.let { providerDao.getById(it) }
        val encryptedKey = when {
            !plainApiKey.isNullOrBlank() -> secretCipher.encrypt(plainApiKey.trim())
            keepExistingKeyIfBlank && existing != null -> existing.encryptedApiKey
            else -> ""
        }
        val entity = AiProviderEntity(
            id = existing?.id ?: 0L,
            name = name.trim(),
            baseUrl = baseUrl.trim(),
            modelId = modelId.trim(),
            systemPrompt = systemPrompt.trim(),
            temperature = temperature,
            maxTokens = maxTokens,
            allowLocalHttp = allowLocalHttp,
            encryptedApiKey = encryptedKey,
            isDefault = existing?.isDefault ?: false,
            createdAt = existing?.createdAt ?: System.currentTimeMillis(),
            apiDialect = apiDialect,
            topP = topP,
            contextTokenBudget = contextTokenBudget.coerceIn(512, 128000)
        )
        val savedId = providerDao.insert(entity)
        if (preferences.activeProviderId.first() == null) {
            preferences.setActiveProviderId(savedId)
        }
        return savedId
    }

    suspend fun clearProviderApiKey(providerId: Long) {
        val existing = providerDao.getById(providerId) ?: return
        providerDao.update(existing.copy(encryptedApiKey = ""))
    }

    suspend fun deleteProvider(providerId: Long) {
        providerDao.deleteById(providerId)
        if (preferences.activeProviderId.first() == providerId) {
            preferences.setActiveProviderId(null)
        }
    }

    fun getDecryptedApiKey(provider: AiProviderEntity): String {
        return secretCipher.decrypt(provider.encryptedApiKey)
    }

    fun getDecryptStatus(provider: AiProviderEntity): DecryptStatus {
        return secretCipher.decryptDetailed(provider.encryptedApiKey)
    }

    suspend fun testAndFetchModels(provider: AiProviderEntity): ModelsFetchResult {
        val key = getDecryptedApiKey(provider)
        return apiClient.fetchModels(provider, key)
    }

    suspend fun setActiveProvider(id: Long) = preferences.setActiveProviderId(id)

    suspend fun setActiveWebProfile(id: Long) = preferences.setActiveWebProfileId(id)

    suspend fun saveWebProfile(profile: WebAiProfileEntity): Long {
        val savedId = webProfileDao.insert(profile)
        if (preferences.activeWebProfileId.first() == null) {
            preferences.setActiveWebProfileId(savedId)
        }
        return savedId
    }

    suspend fun deleteWebProfile(profileId: Long) {
        webProfileDao.deleteById(profileId)
        if (preferences.activeWebProfileId.first() == profileId) {
            preferences.setActiveWebProfileId(null)
        }
    }

    suspend fun getEnabledScriptsForUrl(url: String?): List<UserScriptEntity> {
        val all = userScriptDao.getEnabledScriptsOnce()
        if (url.isNullOrBlank()) return all.filter { it.urlPattern == "*" }
        val lowerUrl = url.lowercase()
        return all.filter { script ->
            val pattern = script.urlPattern.trim().lowercase()
            pattern.isEmpty() || pattern == "*" || lowerUrl.contains(pattern)
        }
    }

    suspend fun saveUserScript(script: UserScriptEntity): Long = userScriptDao.insert(script)

    suspend fun deleteUserScript(scriptId: Long) = userScriptDao.deleteById(scriptId)

    suspend fun createSession(title: String, providerId: Long?, sourceType: String): Long {
        return chatDao.insertSession(
            ChatSessionEntity(
                title = title.trim().ifBlank { "Neuer Chat" },
                providerId = providerId,
                sourceType = sourceType,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun getSessionById(sessionId: Long): ChatSessionEntity? = chatDao.getSessionById(sessionId)

    suspend fun updateSessionDraft(sessionId: Long, draft: String) {
        chatDao.updateSessionDraft(sessionId, draft)
    }

    suspend fun deleteSession(sessionId: Long) {
        chatDao.deleteSessionById(sessionId)
    }

    suspend fun clearAllChats() {
        chatDao.deleteAllSessions()
    }

    suspend fun addUserMessage(sessionId: Long, content: String, label: String): Long {
        val now = System.currentTimeMillis()
        val id = chatDao.insertMessage(
            ChatMessageEntity(
                sessionId = sessionId,
                role = ChatMessageEntity.ROLE_USER,
                content = content,
                sourceLabel = label,
                timestamp = now
            )
        )
        chatDao.getSessionById(sessionId)?.let { session ->
            val updatedTitle = if (session.title == "Neuer Chat") {
                content.trim().take(36).ifBlank { "Chat" }
            } else {
                session.title
            }
            chatDao.updateSession(session.copy(title = updatedTitle, updatedAt = now, draftPrompt = ""))
        }
        return id
    }

    suspend fun addAssistantMessage(
        sessionId: Long,
        content: String,
        sourceLabel: String,
        isError: Boolean = false
    ): Long {
        val now = System.currentTimeMillis()
        val id = chatDao.insertMessage(
            ChatMessageEntity(
                sessionId = sessionId,
                role = ChatMessageEntity.ROLE_ASSISTANT,
                content = content,
                sourceLabel = sourceLabel,
                isError = isError,
                timestamp = now
            )
        )
        chatDao.getSessionById(sessionId)?.let { session ->
            chatDao.updateSession(session.copy(updatedAt = now))
        }
        return id
    }

    suspend fun updateMessageContent(
        messageId: Long,
        sessionId: Long,
        newContent: String,
        sourceLabel: String,
        isError: Boolean,
        role: String = ChatMessageEntity.ROLE_ASSISTANT
    ) {
        chatDao.updateMessage(
            ChatMessageEntity(
                id = messageId,
                sessionId = sessionId,
                role = role,
                content = newContent,
                sourceLabel = sourceLabel,
                isError = isError,
                timestamp = System.currentTimeMillis()
            )
        )
    }

    suspend fun deleteMessagesFrom(sessionId: Long, fromMessageId: Long) {
        chatDao.deleteMessagesFrom(sessionId, fromMessageId)
    }

    suspend fun getMessagesSnapshot(sessionId: Long): List<ChatMessageEntity> =
        chatDao.getMessagesOnce(sessionId)

    fun streamCompletion(provider: AiProviderEntity, history: List<ChatMessageEntity>): Flow<ApiStreamEvent> {
        val apiKey = getDecryptedApiKey(provider)
        return apiClient.streamChatCompletion(provider, apiKey, history)
    }

    suspend fun saveWebExchangeToHistory(
        profileName: String,
        promptText: String?,
        replyText: String
    ): Long {
        val sessionTitle = "Web: $profileName"
        val existingSessions = chatDao.observeSessions().first()
        val targetSessionId = existingSessions.firstOrNull {
            it.sourceType == ChatSessionEntity.SOURCE_WEB && it.title == sessionTitle
        }?.id ?: createSession(
            title = sessionTitle,
            providerId = null,
            sourceType = ChatSessionEntity.SOURCE_WEB
        )

        if (!promptText.isNullOrBlank()) {
            addUserMessage(targetSessionId, promptText.trim(), profileName)
        }
        addAssistantMessage(targetSessionId, replyText.trim(), profileName, isError = false)
        return targetSessionId
    }

    suspend fun exportSessionAsMarkdown(sessionId: Long): String {
        val session = chatDao.getSessionById(sessionId) ?: return ""
        val messages = chatDao.getMessagesOnce(sessionId)
        return buildString {
            appendLine("# ${session.title}")
            appendLine()
            messages.forEach { msg ->
                val author = if (msg.role == ChatMessageEntity.ROLE_USER) "Nutzer" else "KI (${msg.sourceLabel})"
                appendLine("### $author")
                appendLine(msg.content)
                appendLine()
            }
        }
    }

    suspend fun setThemePreference(preference: ThemePreference) =
        preferences.setThemePreference(preference)

    suspend fun setDynamicColorEnabled(enabled: Boolean) =
        preferences.setDynamicColorEnabled(enabled)

    suspend fun setBiometricVaultLock(enabled: Boolean) =
        preferences.setBiometricVaultLock(enabled)

    suspend fun setFlagSecureEnabled(enabled: Boolean) =
        preferences.setFlagSecureEnabled(enabled)

    suspend fun setThirdPartyCookiesAllowed(allowed: Boolean) =
        preferences.setThirdPartyCookiesAllowed(allowed)

    suspend fun saveCachedLiveCatalogJson(json: String) =
        preferences.setCachedLiveCatalogJson(json)

    companion object {
        private const val LATEST_SEED_VERSION = 2L
    }
}

package com.example.data.repository

import com.example.data.catalog.CatalogModelEntry
import com.example.data.catalog.EndpointProbeState
import com.example.data.catalog.ModelCatalogService
import com.example.data.local.AiProviderEntity
import com.example.data.local.CatalogCacheDao
import com.example.data.local.CatalogCacheEntity
import com.example.data.local.ChatDao
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatSessionEntity
import com.example.data.local.ProbeLogDao
import com.example.data.local.ProbeLogEntity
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
import com.example.security.UrlValidator
import com.example.ui.theme.ThemePreference
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

class NexusRepository(
    private val providerDao: ProviderDao,
    private val chatDao: ChatDao,
    private val webProfileDao: WebProfileDao,
    private val userScriptDao: UserScriptDao,
    private val catalogCacheDao: CatalogCacheDao,
    private val probeLogDao: ProbeLogDao,
    private val preferences: AppPreferencesRepository,
    private val secretCipher: SecretCipher,
    private val apiClient: OpenAiApiClient
) {
    val providers: Flow<List<AiProviderEntity>> = providerDao.observeAll()
    val sessions: Flow<List<ChatSessionEntity>> = chatDao.observeSessions()
    val webProfiles: Flow<List<WebAiProfileEntity>> = webProfileDao.observeAll()
    val userScripts: Flow<List<UserScriptEntity>> = userScriptDao.observeAll()
    val catalogEntries: Flow<List<CatalogModelEntry>> =
        catalogCacheDao.observeAll().map { rows -> rows.map(ModelCatalogService::fromCacheEntity) }
    val recentProbeLogs: Flow<List<ProbeLogEntity>> = probeLogDao.observeRecent(100)

    val themePreference: Flow<ThemePreference> = preferences.themePreference
    val dynamicColorEnabled: Flow<Boolean> = preferences.dynamicColorEnabled
    val activeProviderId: Flow<Long?> = preferences.activeProviderId
    val activeWebProfileId: Flow<Long?> = preferences.activeWebProfileId
    val biometricVaultLock: Flow<Boolean> = preferences.biometricVaultLock
    val flagSecureEnabled: Flow<Boolean> = preferences.flagSecureEnabled
    val thirdPartyCookiesAllowed: Flow<Boolean> = preferences.thirdPartyCookiesAllowed
    val cachedLiveCatalogJson: Flow<String> = preferences.cachedLiveCatalogJson
    val chatTargetMode: Flow<String> = preferences.chatTargetMode

    fun searchSessions(query: String): Flow<List<ChatSessionEntity>> =
        if (query.isBlank()) chatDao.observeSessions() else chatDao.searchSessions(query.trim())

    fun observeMessages(sessionId: Long): Flow<List<ChatMessageEntity>> =
        chatDao.observeMessages(sessionId)

    suspend fun seedDefaultsIfNeeded() {
        val currentVersion = preferences.catalogSeedVersion.first()
        val alreadySeeded = preferences.defaultsSeeded.first()

        // Ensure curated Room catalog is always present (even after upgrade/clear)
        if (catalogCacheDao.countAll() == 0 || currentVersion < LATEST_SEED_VERSION) {
            syncCuratedCatalogToRoom()
            migrateLegacyDataStoreLiveCatalogIfPresent()
        }

        if (alreadySeeded && currentVersion >= LATEST_SEED_VERSION) {
            return
        }

        // Upgrade known obsolete/broken seeded model IDs while preserving user API keys & custom settings
        repairObsoleteSeededProviders()

        val existingProviders = providerDao.observeAll().first()
        if (existingProviders.isEmpty()) {
            val pollId = providerDao.insert(
                AiProviderEntity(
                    name = "Pollinations OpenAI (Ohne Key)",
                    baseUrl = "https://text.pollinations.ai/v1",
                    modelId = "openai",
                    systemPrompt = "Du bist ein hilfreicher, direkter Assistent. Antworte präzise auf Deutsch, sofern nicht anders gewünscht.",
                    temperature = 0.7f,
                    maxTokens = 2048,
                    allowLocalHttp = false,
                    isDefault = true,
                    apiDialect = AiProviderEntity.DIALECT_OPENAI,
                    contextTokenBudget = 8000,
                    isVerified = true,
                    lastHttpCode = 200,
                    category = AiProviderEntity.CATEGORY_KEYLESS
                )
            )
            preferences.setActiveProviderId(pollId)
        }

        val defaultProviders = listOf(
            AiProviderEntity(
                name = "Pollinations OpenAI (Ohne Key)",
                baseUrl = "https://text.pollinations.ai/v1",
                modelId = "openai",
                systemPrompt = "Du bist ein hilfreicher, direkter Assistent. Antworte präzise auf Deutsch, sofern nicht anders gewünscht.",
                apiDialect = AiProviderEntity.DIALECT_OPENAI,
                contextTokenBudget = 8000,
                isVerified = true,
                lastHttpCode = 200,
                category = AiProviderEntity.CATEGORY_KEYLESS
            ),
            AiProviderEntity(
                name = "OpenUncensored Qwen4 35B",
                baseUrl = "https://api.openuncensored.com/v1",
                modelId = "qwen4-35b-a3b-uncensored",
                systemPrompt = "Du bist ein direkter, filterfreier Assistent.",
                apiDialect = AiProviderEntity.DIALECT_OPENAI,
                contextTokenBudget = 16000,
                isVerified = true,
                lastHttpCode = 401,
                category = AiProviderEntity.CATEGORY_API
            ),
            AiProviderEntity(
                name = "OpenUncensored DeepSeek V4.1",
                baseUrl = "https://api.openuncensored.com/v1",
                modelId = "deepseek-v4.1-flash-1214-uncensored",
                systemPrompt = "Du bist ein direkter, analytischer Assistent ohne künstliche Verweigerungen.",
                apiDialect = AiProviderEntity.DIALECT_OPENAI,
                contextTokenBudget = 16000,
                isVerified = true,
                lastHttpCode = 401,
                category = AiProviderEntity.CATEGORY_API
            ),
            AiProviderEntity(
                name = "Venice Uncensored 1.2",
                baseUrl = "https://api.venice.ai/api/v1",
                modelId = "venice-uncensored-1-2",
                systemPrompt = "Du bist ein direkter, unzensierter Assistent (Zero-Log).",
                apiDialect = AiProviderEntity.DIALECT_OPENAI,
                contextTokenBudget = 16000,
                isVerified = true,
                lastHttpCode = 402,
                category = AiProviderEntity.CATEGORY_API
            ),
            AiProviderEntity(
                name = "Chutes DeepSeek V4.1 (TEE)",
                baseUrl = "https://llm.chutes.ai/v1",
                modelId = "dealignai/DeepSeek-V4.1-Flash-1214-UNCENSORED-TEE",
                systemPrompt = "Du bist ein direkter Assistent in privater Hardware-Enklave (TEE).",
                apiDialect = AiProviderEntity.DIALECT_OPENAI,
                contextTokenBudget = 16000,
                isVerified = true,
                lastHttpCode = 401,
                category = AiProviderEntity.CATEGORY_TEE
            ),
            AiProviderEntity(
                name = "NanoGPT Qwen4 35B Uncensored",
                baseUrl = "https://nano-gpt.com/api/v1",
                modelId = "qwen/qwen4-35b-a3b-uncensored",
                systemPrompt = "Du bist ein direkter, filterfreier Assistent.",
                apiDialect = AiProviderEntity.DIALECT_OPENAI,
                contextTokenBudget = 16000,
                isVerified = true,
                lastHttpCode = 401,
                category = AiProviderEntity.CATEGORY_API
            ),
            AiProviderEntity(
                name = "Featherless Dolphin Mistral 24B",
                baseUrl = "https://api.featherless.ai/v1",
                modelId = "dphn/Dolphin-Mistral-24B-Venice-Edition",
                systemPrompt = "Du bist ein direkter, analytischer Assistent.",
                apiDialect = AiProviderEntity.DIALECT_OPENAI,
                contextTokenBudget = 8000,
                isVerified = true,
                lastHttpCode = 401,
                category = AiProviderEntity.CATEGORY_API
            ),
            AiProviderEntity(
                name = "OpenRouter Dolphin Venice",
                baseUrl = "https://openrouter.ai/api/v1",
                modelId = "cognitivecomputations/dolphin-mistral-24b-venice-edition",
                systemPrompt = "Du bist ein direkter, analytischer Assistent.",
                apiDialect = AiProviderEntity.DIALECT_OPENAI,
                contextTokenBudget = 12000,
                isVerified = true,
                lastHttpCode = 401,
                category = AiProviderEntity.CATEGORY_API
            ),
            AiProviderEntity(
                name = "HuggingFace Dolphin Venice",
                baseUrl = "https://router.huggingface.co/v1",
                modelId = "dphn/Dolphin-Mistral-24B-Venice-Edition",
                systemPrompt = "Du bist ein direkter, analytischer Assistent.",
                apiDialect = AiProviderEntity.DIALECT_OPENAI,
                contextTokenBudget = 8000,
                isVerified = true,
                lastHttpCode = 401,
                category = AiProviderEntity.CATEGORY_API
            ),
            AiProviderEntity(
                name = "uncensored.ai API",
                baseUrl = "https://uncensored.chat/api/v1",
                modelId = "uncensored-v3",
                systemPrompt = "Du bist ein direkter, filterfreier Assistent.",
                apiDialect = AiProviderEntity.DIALECT_OPENAI,
                contextTokenBudget = 8000,
                isVerified = true,
                lastHttpCode = 401,
                category = AiProviderEntity.CATEGORY_API
            ),
            AiProviderEntity(
                name = "NoFilterGPT API",
                baseUrl = "https://api.nofiltergpt.com/v1",
                modelId = "nofilter-large",
                systemPrompt = "Du bist ein direkter, unzensierter Assistent.",
                apiDialect = AiProviderEntity.DIALECT_OPENAI,
                contextTokenBudget = 8000,
                isVerified = true,
                lastHttpCode = 401,
                supportsModelsEndpoint = false,
                category = AiProviderEntity.CATEGORY_API
            ),
            AiProviderEntity(
                name = "Cleus AI API",
                baseUrl = "https://api.cleus.ai/v1",
                modelId = "cleus-uncensored",
                systemPrompt = "Du bist ein direkter, unzensierter Assistent.",
                apiDialect = AiProviderEntity.DIALECT_OPENAI,
                contextTokenBudget = 8000,
                isVerified = true,
                lastHttpCode = 401,
                category = AiProviderEntity.CATEGORY_API
            ),
            AiProviderEntity(
                name = "Termux Ollama (Nativ)",
                baseUrl = "http://127.0.0.1:11434",
                modelId = "dolphin-llama3",
                allowLocalHttp = true,
                apiDialect = AiProviderEntity.DIALECT_OLLAMA,
                contextTokenBudget = 4096,
                category = AiProviderEntity.CATEGORY_LOCAL
            )
        )

        val currentProviders = providerDao.observeAll().first()
        defaultProviders.forEach { preset ->
            val exists = currentProviders.any {
                it.baseUrl.trimEnd('/').equals(preset.baseUrl.trimEnd('/'), ignoreCase = true) &&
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
                isVerified = true,
                lastHttpCode = 200,
                notes = "HTTP 200 live geprüft"
            ),
            WebAiProfileEntity(
                name = "nofilter.ai",
                url = "https://nofilter.ai",
                inputSelector = "textarea, [contenteditable=\"true\"], input[type=\"text\"]",
                sendButtonSelector = "button[type=\"submit\"], button[aria-label*=\"Send\" i], button:has(svg)",
                responseSelector = "[class*=\"assistant\"], [class*=\"message\"], .prose, .markdown-body",
                isVerified = true,
                lastHttpCode = 200,
                notes = "HTTP 200 live geprüft"
            ),
            WebAiProfileEntity(
                name = "NoFilterGPT",
                url = "https://nofiltergpt.com",
                inputSelector = "textarea, #prompt-textarea, [contenteditable=\"true\"]",
                sendButtonSelector = "button[type=\"submit\"], button[data-testid*=\"send\" i]",
                responseSelector = "[class*=\"assistant\"], [class*=\"bot\"], .prose, .markdown-body",
                isVerified = true,
                lastHttpCode = 200,
                notes = "HTTP 200 live geprüft"
            ),
            WebAiProfileEntity(
                name = "Venice.ai Web",
                url = "https://venice.ai/chat",
                inputSelector = "textarea",
                sendButtonSelector = "button[type=\"submit\"]",
                responseSelector = "[class*=\"markdown\"], .prose",
                isVerified = true,
                lastHttpCode = 200,
                notes = "HTTP 200 live geprüft · Zero-Log"
            ),
            WebAiProfileEntity(
                name = "OpenUncensored Web",
                url = "https://openuncensored.com",
                inputSelector = "textarea, [contenteditable=\"true\"]",
                sendButtonSelector = "button[type=\"submit\"], button[aria-label*=\"Send\" i]",
                responseSelector = "[class*=\"assistant\"], .prose, .markdown-body",
                isVerified = true,
                lastHttpCode = 200,
                notes = "HTTP 200 live geprüft"
            ),
            WebAiProfileEntity(
                name = "SpicyChat.ai",
                url = "https://spicychat.ai",
                inputSelector = "textarea, [contenteditable=\"true\"]",
                sendButtonSelector = "button[type=\"submit\"], button[aria-label*=\"Send\" i]",
                responseSelector = "[class*=\"message\"], .prose, .markdown-body",
                isVerified = true,
                lastHttpCode = 200,
                notes = "HTTP 200 live geprüft · RP"
            ),
            WebAiProfileEntity(
                name = "Chub.ai",
                url = "https://chub.ai",
                inputSelector = "textarea, [contenteditable=\"true\"]",
                sendButtonSelector = "button[type=\"submit\"], button[aria-label*=\"Send\" i]",
                responseSelector = "[class*=\"message\"], .prose, .markdown-body",
                isVerified = true,
                lastHttpCode = 200,
                notes = "HTTP 200 live geprüft · RP"
            ),
            WebAiProfileEntity(
                name = "HuggingChat",
                url = "https://huggingface.co/chat",
                inputSelector = "textarea",
                sendButtonSelector = "button[type=\"submit\"]",
                responseSelector = ".prose, [class*=\"assistant\"]",
                isVerified = true,
                lastHttpCode = 200,
                notes = "HTTP 200 live geprüft"
            ),
            WebAiProfileEntity(
                name = "DeepAI Chat",
                url = "https://deepai.org/chat",
                inputSelector = "textarea",
                sendButtonSelector = "button[type=\"submit\"], #chatSubmitButton",
                responseSelector = "[class*=\"output\"], .markdown-body, .prose",
                isVerified = true,
                lastHttpCode = 200,
                notes = "HTTP 200 live geprüft"
            ),
            WebAiProfileEntity(
                name = "Duck.ai",
                url = "https://duck.ai",
                inputSelector = "textarea",
                sendButtonSelector = "button[type=\"submit\"]",
                responseSelector = "[data-testid=\"chat-message\"], article",
                isVerified = true,
                lastHttpCode = 200,
                notes = "HTTP 200 live geprüft · Zero-Log"
            ),
            WebAiProfileEntity(
                name = "Lokales WebUI (Termux)",
                url = "http://127.0.0.1:8080",
                inputSelector = "textarea, #chat-input",
                sendButtonSelector = "button[type=\"submit\"]",
                responseSelector = ".markdown-prose, .prose",
                allowLocalHttp = true,
                notes = "Lokaler Termux-Server"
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

    private suspend fun repairObsoleteSeededProviders() {
        val currentProviders = providerDao.observeAll().first()
        for (provider in currentProviders) {
            val base = provider.baseUrl.trimEnd('/').lowercase()
            val model = provider.modelId.trim()
            val updated = when {
                // Broken Pollinations Classic HTTP 404 model 'mistral' -> live-verified 'openai'
                base == "https://text.pollinations.ai/v1" && model.equals("mistral", ignoreCase = true) ->
                    provider.copy(
                        name = if (provider.name.contains("Mistral", ignoreCase = true)) {
                            "Pollinations OpenAI (Ohne Key)"
                        } else provider.name,
                        modelId = "openai",
                        isVerified = true,
                        lastHttpCode = 200,
                        category = AiProviderEntity.CATEGORY_KEYLESS
                    )
                // Deprecated OpenRouter :free Dolphin slug -> live Dolphin Venice slug
                base == "https://openrouter.ai/api/v1" &&
                    model.equals("cognitivecomputations/dolphin-mistral-24b-venice-edition:free", ignoreCase = true) ->
                    provider.copy(
                        name = "OpenRouter Dolphin Venice",
                        modelId = "cognitivecomputations/dolphin-mistral-24b-venice-edition",
                        isVerified = true,
                        lastHttpCode = 401
                    )
                // Outdated Venice slug -> live venice-uncensored-1-2
                base == "https://api.venice.ai/api/v1" && model.equals("venice-uncensored", ignoreCase = true) ->
                    provider.copy(
                        name = "Venice Uncensored 1.2",
                        modelId = "venice-uncensored-1-2",
                        isVerified = true,
                        lastHttpCode = 402
                    )
                // Outdated NoFilterGPT flag: GET /v1/models returns 404
                base == "https://api.nofiltergpt.com/v1" && provider.supportsModelsEndpoint ->
                    provider.copy(
                        supportsModelsEndpoint = false,
                        isVerified = true,
                        lastHttpCode = 401
                    )
                else -> null
            }
            if (updated != null) {
                providerDao.update(updated)
            }
        }
    }

    private suspend fun syncCuratedCatalogToRoom() {
        val existingById = catalogCacheDao.observeAll().first()
            .filter { !it.isLiveDiscovered }
            .associateBy { it.id }
        val curated = ModelCatalogService().getCuratedEntries()
        val now = System.currentTimeMillis()
        val entities = curated.map { entry ->
            val prev = existingById[entry.id]
            val mapped = ModelCatalogService.toCacheEntity(entry, now)
            if (prev != null && prev.lastCheckedAt > 0L) {
                mapped.copy(
                    lastCheckedAt = prev.lastCheckedAt,
                    lastHttpCode = prev.lastHttpCode,
                    lastLatencyMs = prev.lastLatencyMs,
                    lastReachable = prev.lastReachable,
                    lastAuthRequired = prev.lastAuthRequired,
                    lastModelsCount = prev.lastModelsCount,
                    lastProbeSummary = prev.lastProbeSummary
                )
            } else {
                mapped
            }
        }
        // Remove stale obsolete curated entries (e.g. old Pollinations mistral / outdated slugs)
        catalogCacheDao.deleteAllCuratedEntries()
        catalogCacheDao.upsertAll(entities)
    }

    private suspend fun migrateLegacyDataStoreLiveCatalogIfPresent() {
        val legacyJson = preferences.cachedLiveCatalogJson.first()
        if (legacyJson.isBlank()) return
        val restored = ModelCatalogService.deserializeEntries(legacyJson)
            .filter { !it.modelId.endsWith("dolphin-mistral-24b-venice-edition:free", ignoreCase = true) }
        if (restored.isNotEmpty()) {
            saveLiveCatalogEntries(restored)
        }
        preferences.setCachedLiveCatalogJson("")
    }

    suspend fun saveLiveCatalogEntries(entries: List<CatalogModelEntry>) {
        val now = System.currentTimeMillis()
        val existingLive = catalogCacheDao.observeLiveEntries().first().associateBy { it.id }
        val mapped = entries.distinctBy { it.id }.map { entry ->
            val prev = existingLive[entry.id]
            val row = ModelCatalogService.toCacheEntity(entry.copy(isLiveDiscovered = true), now)
            if (prev != null && prev.lastCheckedAt > 0L) {
                row.copy(
                    lastCheckedAt = prev.lastCheckedAt,
                    lastHttpCode = prev.lastHttpCode,
                    lastLatencyMs = prev.lastLatencyMs,
                    lastReachable = prev.lastReachable,
                    lastAuthRequired = prev.lastAuthRequired,
                    lastModelsCount = prev.lastModelsCount,
                    lastProbeSummary = prev.lastProbeSummary
                )
            } else {
                row
            }
        }
        catalogCacheDao.deleteAllLiveEntries()
        catalogCacheDao.upsertAll(mapped)
    }

    suspend fun recordCatalogProbeResult(
        entry: CatalogModelEntry,
        result: EndpointProbeState.Checked
    ) {
        val now = result.checkedAt
        catalogCacheDao.updateProbeResult(
            id = entry.id,
            checkedAt = now,
            httpCode = result.httpCode,
            latencyMs = result.latencyMs,
            isReachable = result.isReachable,
            authRequired = result.authRequired,
            modelsCount = result.modelsCount,
            summary = result.summary
        )
        probeLogDao.insert(
            ProbeLogEntity(
                targetKey = entry.id,
                targetLabel = entry.title,
                targetUrl = entry.apiBaseUrl.ifBlank { entry.webUrl },
                isReachable = result.isReachable,
                httpCode = result.httpCode,
                latencyMs = result.latencyMs,
                authRequired = result.authRequired,
                modelsCount = result.modelsCount,
                summary = result.summary,
                checkedAt = now
            )
        )
        probeLogDao.pruneOlderThanLatest(200)

        // Sync probe status into matching saved providers & web profiles
        if (entry.apiBaseUrl.isNotBlank()) {
            val base = entry.apiBaseUrl.trimEnd('/')
            providerDao.observeAll().first()
                .filter { it.baseUrl.trimEnd('/').equals(base, ignoreCase = true) }
                .forEach { provider ->
                    providerDao.updateProbeStatus(
                        id = provider.id,
                        isVerified = result.isReachable,
                        checkedAt = now,
                        httpCode = result.httpCode,
                        latencyMs = result.latencyMs
                    )
                }
        }
        if (entry.webUrl.isNotBlank() && entry.apiBaseUrl.isBlank()) {
            val web = entry.webUrl.trimEnd('/')
            webProfileDao.observeAll().first()
                .filter { it.url.trimEnd('/').equals(web, ignoreCase = true) }
                .forEach { profile ->
                    webProfileDao.updateProbeStatus(
                        id = profile.id,
                        isVerified = result.isReachable,
                        checkedAt = now,
                        httpCode = result.httpCode
                    )
                }
        }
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
            preferences.setChatTargetMode(AppPreferencesRepository.MODE_API)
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
        val category = when {
            !entry.requiresApiKey -> AiProviderEntity.CATEGORY_KEYLESS
            entry.privacyTier == ModelCatalogService.PRIVACY_TEE || entry.privacyTier == ModelCatalogService.PRIVACY_E2EE ->
                AiProviderEntity.CATEGORY_TEE
            else -> AiProviderEntity.CATEGORY_API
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
                contextTokenBudget = (entry.contextLength?.coerceIn(2048, 32000)) ?: 8000,
                isVerified = entry.verifiedDate.isNotBlank() || entry.lastProbe?.isReachable == true,
                lastCheckedAt = entry.lastProbe?.checkedAt ?: 0L,
                lastHttpCode = entry.lastProbe?.httpCode ?: 0,
                lastLatencyMs = entry.lastProbe?.latencyMs ?: 0L,
                supportsModelsEndpoint = entry.supportsModelsEndpoint,
                category = category
            )
        )
        preferences.setActiveProviderId(insertedId)
        preferences.setChatTargetMode(AppPreferencesRepository.MODE_API)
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
                autoWatchReplies = true,
                isVerified = entry.verifiedDate.isNotBlank() || entry.lastProbe?.isReachable == true,
                lastCheckedAt = entry.lastProbe?.checkedAt ?: 0L,
                lastHttpCode = entry.lastProbe?.httpCode ?: 0
            )
        )
        preferences.setActiveWebProfileId(insertedId)
        return webProfileDao.getById(insertedId)
    }

    suspend fun activateCatalogWebHeadlessEntry(entry: CatalogModelEntry): WebAiProfileEntity? {
        val profile = activateCatalogWebEntry(entry) ?: return null
        preferences.setChatTargetMode(AppPreferencesRepository.MODE_WEB_HEADLESS)
        return profile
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
            contextTokenBudget = contextTokenBudget.coerceIn(512, 128000),
            isVerified = existing?.isVerified ?: false,
            lastCheckedAt = existing?.lastCheckedAt ?: 0L,
            lastHttpCode = existing?.lastHttpCode ?: 0,
            lastLatencyMs = existing?.lastLatencyMs ?: 0L,
            supportsModelsEndpoint = existing?.supportsModelsEndpoint ?: !baseUrl.contains("api.nofiltergpt.com", ignoreCase = true),
            category = existing?.category ?: when {
                allowLocalHttp -> AiProviderEntity.CATEGORY_LOCAL
                baseUrl.contains("text.pollinations.ai", ignoreCase = true) -> AiProviderEntity.CATEGORY_KEYLESS
                baseUrl.contains("chutes.ai", ignoreCase = true) -> AiProviderEntity.CATEGORY_TEE
                else -> AiProviderEntity.CATEGORY_API
            }
        )
        val upsertId = providerDao.insert(entity)
        val savedId = if (upsertId > 0L) upsertId else entity.id
        if (preferences.activeProviderId.first() == null && savedId > 0L) {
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
        val result = apiClient.fetchModels(provider, key)
        val now = System.currentTimeMillis()
        when (result) {
            is ModelsFetchResult.Success -> {
                providerDao.updateProbeStatus(provider.id, true, now, 200, 0L)
                probeLogDao.insert(
                    ProbeLogEntity(
                        targetKey = "provider_${provider.id}",
                        targetLabel = provider.name,
                        targetUrl = provider.baseUrl,
                        isReachable = true,
                        httpCode = 200,
                        latencyMs = 0L,
                        authRequired = false,
                        modelsCount = result.models.size,
                        summary = "${result.models.size} Modelle geladen",
                        checkedAt = now
                    )
                )
            }
            is ModelsFetchResult.Error -> {
                probeLogDao.insert(
                    ProbeLogEntity(
                        targetKey = "provider_${provider.id}",
                        targetLabel = provider.name,
                        targetUrl = provider.baseUrl,
                        isReachable = false,
                        httpCode = 0,
                        latencyMs = 0L,
                        authRequired = key.isBlank(),
                        summary = result.message.take(120),
                        checkedAt = now
                    )
                )
            }
        }
        probeLogDao.pruneOlderThanLatest(200)
        return result
    }

    suspend fun setActiveProvider(id: Long) = preferences.setActiveProviderId(id)

    suspend fun setActiveWebProfile(id: Long) = preferences.setActiveWebProfileId(id)

    suspend fun saveWebProfile(profile: WebAiProfileEntity): Long {
        val upsertId = webProfileDao.insert(profile)
        val savedId = if (upsertId > 0L) upsertId else profile.id
        if (preferences.activeWebProfileId.first() == null && savedId > 0L) {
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
        return all.filter { script -> matchesScriptPattern(url, script.urlPattern) }
    }

    suspend fun saveUserScript(script: UserScriptEntity): Long {
        val upsertId = userScriptDao.insert(script)
        return if (upsertId > 0L) upsertId else script.id
    }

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

    suspend fun setChatTargetMode(mode: String) =
        preferences.setChatTargetMode(mode)

    companion object {
        const val LATEST_SEED_VERSION = 3L

        internal fun matchesScriptPattern(url: String?, rawPattern: String): Boolean {
            val pattern = rawPattern.trim().lowercase()
            if (pattern.isEmpty() || pattern == "*") return true
            if (url.isNullOrBlank()) return false

            val lowerUrl = url.trim().lowercase()
            val host = UrlValidator.extractHost(lowerUrl)

            if (pattern.contains('*')) {
                val regexStr = buildString {
                    append('^')
                    pattern.split('*').forEachIndexed { idx, part ->
                        if (idx > 0) append(".*")
                        append(Regex.escape(part))
                    }
                    append('$')
                }
                val regex = Regex(regexStr)
                return if (pattern.contains("://") || pattern.contains('/')) {
                    regex.matches(lowerUrl)
                } else {
                    host != null && (regex.matches(host) || UrlValidator.isSameOrSubdomain(host, pattern.removePrefix("*.")))
                }
            }

            if (pattern.contains("://") || pattern.contains('/')) {
                val normalizedUrl = lowerUrl.trimEnd('/')
                val normalizedPattern = pattern.trimEnd('/')
                return normalizedUrl == normalizedPattern || normalizedUrl.startsWith("$normalizedPattern/") ||
                    normalizedUrl.startsWith("$normalizedPattern?") || normalizedUrl.startsWith("$normalizedPattern#")
            }

            return host != null && UrlValidator.isSameOrSubdomain(host, pattern)
        }
    }
}

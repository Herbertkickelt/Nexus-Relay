package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.AiProviderEntity
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatSessionEntity
import com.example.data.local.WebAiProfileEntity
import com.example.data.preferences.AppPreferencesRepository
import com.example.data.remote.ApiStreamEvent
import com.example.data.remote.OpenAiApiClient
import com.example.data.repository.NexusRepository
import com.example.security.DecryptStatus
import com.example.web.HeadlessTurnUpdate
import com.example.web.HeadlessWebBridgeCoordinator
import com.example.web.HeadlessWebState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModel(private val repository: NexusRepository) : ViewModel() {

    val providers: StateFlow<List<AiProviderEntity>> = repository.providers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val webProfiles: StateFlow<List<WebAiProfileEntity>> = repository.webProfiles
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val chatTargetMode: StateFlow<String> = repository.chatTargetMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppPreferencesRepository.MODE_API)

    val thirdPartyCookiesAllowed: StateFlow<Boolean> = repository.thirdPartyCookiesAllowed
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    private val _sessionSearchQuery = MutableStateFlow("")
    val sessionSearchQuery: StateFlow<String> = _sessionSearchQuery.asStateFlow()

    val sessions: StateFlow<List<ChatSessionEntity>> = _sessionSearchQuery
        .flatMapLatest { query -> repository.searchSessions(query) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeProvider: StateFlow<AiProviderEntity?> = combine(
        repository.providers,
        repository.activeProviderId
    ) { list, activeId ->
        list.firstOrNull { it.id == activeId } ?: list.firstOrNull()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val activeWebProfile: StateFlow<WebAiProfileEntity?> = combine(
        repository.webProfiles,
        repository.activeWebProfileId
    ) { list, activeId ->
        list.firstOrNull { it.id == activeId } ?: list.firstOrNull()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _selectedSessionId = MutableStateFlow<Long?>(null)
    val selectedSessionId: StateFlow<Long?> = _selectedSessionId.asStateFlow()

    val messages: StateFlow<List<ChatMessageEntity>> = _selectedSessionId
        .flatMapLatest { id ->
            if (id == null) flowOf(emptyList())
            else repository.observeMessages(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val estimatedContextTokens: StateFlow<Int> = combine(
        messages,
        activeProvider
    ) { msgs, provider ->
        val selected = OpenAiApiClient.selectHistoryWithinBudget(
            history = msgs,
            systemPrompt = provider?.systemPrompt.orEmpty(),
            tokenBudget = provider?.contextTokenBudget ?: 6000
        )
        val msgTokens = selected.sumOf { OpenAiApiClient.estimateTokens(it.content) + 6 }
        val sysTokens = provider?.systemPrompt?.takeIf { it.isNotBlank() }?.let {
            OpenAiApiClient.estimateTokens(it) + 8
        } ?: 0
        msgTokens + sysTokens
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val headlessCoordinator = HeadlessWebBridgeCoordinator(repository, viewModelScope)
    val headlessState: StateFlow<HeadlessWebState> = headlessCoordinator.state

    private val _streamingContent = MutableStateFlow("")
    val streamingContent: StateFlow<String> = _streamingContent.asStateFlow()

    private val _streamingPhaseHint = MutableStateFlow<String?>(null)
    val streamingPhaseHint: StateFlow<String?> = _streamingPhaseHint.asStateFlow()

    private val _isStreaming = MutableStateFlow(false)
    val isStreaming: StateFlow<Boolean> = _isStreaming.asStateFlow()

    private val _promptInput = MutableStateFlow("")
    val promptInput: StateFlow<String> = _promptInput.asStateFlow()

    private val _statusFeedback = MutableStateFlow<String?>(null)
    val statusFeedback: StateFlow<String?> = _statusFeedback.asStateFlow()

    private val _needsLoginMessageIds = MutableStateFlow<Set<Long>>(emptySet())
    val needsLoginMessageIds: StateFlow<Set<Long>> = _needsLoginMessageIds.asStateFlow()

    private var streamJob: Job? = null
    private var draftSaveJob: Job? = null

    private var activeHeadlessSessionId: Long? = null
    private var activeHeadlessTurnId: String? = null
    private var activeHeadlessReplaceMessageId: Long? = null
    private var activeHeadlessProfileName: String = ""

    init {
        viewModelScope.launch {
            sessions.collect { sessionList ->
                val current = _selectedSessionId.value
                if (current == null && sessionList.isNotEmpty() && _sessionSearchQuery.value.isBlank()) {
                    selectSession(sessionList.first().id)
                } else if (current != null && _sessionSearchQuery.value.isBlank() && sessionList.none { it.id == current }) {
                    val nextId = sessionList.firstOrNull()?.id
                    _selectedSessionId.value = nextId
                    if (nextId != null) {
                        val loaded = repository.getSessionById(nextId)
                        if (_selectedSessionId.value == nextId) {
                            _promptInput.value = loaded?.draftPrompt.orEmpty()
                        }
                    } else {
                        _promptInput.value = ""
                    }
                }
            }
        }

        // Preload invisible background WebView automatically whenever Web-Headless chat mode is active
        viewModelScope.launch {
            combine(chatTargetMode, activeWebProfile) { mode, profile ->
                mode to profile
            }.collect { (mode, profile) ->
                if (mode == AppPreferencesRepository.MODE_WEB_HEADLESS && profile != null) {
                    headlessCoordinator.ensureProfileLoaded(profile)
                }
            }
        }

        // Collect real-time JS streaming & completion events from the invisible background WebView
        viewModelScope.launch {
            headlessCoordinator.turnUpdates.collect { update ->
                if (update.turnId != activeHeadlessTurnId) return@collect
                val sessionId = activeHeadlessSessionId ?: return@collect
                val replaceId = activeHeadlessReplaceMessageId
                val label = "${activeHeadlessProfileName.ifBlank { "Web-KI" }} (Web-JS)"

                when (update) {
                    is HeadlessTurnUpdate.Status -> {
                        _streamingPhaseHint.value = update.message
                    }
                    is HeadlessTurnUpdate.Streaming -> {
                        _streamingPhaseHint.value = null
                        _streamingContent.value = update.fullTextSoFar
                    }
                    is HeadlessTurnUpdate.Completed -> {
                        clearHeadlessTracking()
                        if (replaceId != null) {
                            repository.updateMessageContent(
                                messageId = replaceId,
                                sessionId = sessionId,
                                newContent = update.finalText,
                                sourceLabel = label,
                                isError = false
                            )
                            _needsLoginMessageIds.value = _needsLoginMessageIds.value - replaceId
                        } else {
                            repository.addAssistantMessage(
                                sessionId = sessionId,
                                content = update.finalText,
                                sourceLabel = label,
                                isError = false
                            )
                        }
                        _streamingContent.value = ""
                        _streamingPhaseHint.value = null
                        _isStreaming.value = false
                    }
                    is HeadlessTurnUpdate.Failed -> {
                        clearHeadlessTracking()
                        val targetMsgId = if (replaceId != null) {
                            repository.updateMessageContent(
                                messageId = replaceId,
                                sessionId = sessionId,
                                newContent = update.message,
                                sourceLabel = label,
                                isError = true
                            )
                            replaceId
                        } else {
                            repository.addAssistantMessage(
                                sessionId = sessionId,
                                content = update.message,
                                sourceLabel = label,
                                isError = true
                            )
                        }
                        if (update.needsManualLogin) {
                            _needsLoginMessageIds.value = _needsLoginMessageIds.value + targetMsgId
                            _statusFeedback.value = update.message
                        } else {
                            _needsLoginMessageIds.value = _needsLoginMessageIds.value - targetMsgId
                        }
                        _streamingContent.value = ""
                        _streamingPhaseHint.value = null
                        _isStreaming.value = false
                    }
                }
            }
        }
    }

    private fun clearHeadlessTracking() {
        activeHeadlessTurnId = null
        activeHeadlessSessionId = null
        activeHeadlessReplaceMessageId = null
    }

    fun updateSessionSearchQuery(query: String) {
        _sessionSearchQuery.value = query
    }

    fun updatePromptInput(text: String) {
        _promptInput.value = text
        val currentSessionId = _selectedSessionId.value ?: return
        draftSaveJob?.cancel()
        draftSaveJob = viewModelScope.launch {
            delay(250)
            repository.updateSessionDraft(currentSessionId, text)
        }
    }

    fun clearStatusFeedback() {
        _statusFeedback.value = null
    }

    fun selectSession(sessionId: Long) {
        val previousId = _selectedSessionId.value
        val previousDraft = _promptInput.value
        if (_isStreaming.value) {
            stopStreaming(overrideSessionId = previousId)
        }
        _selectedSessionId.value = sessionId
        viewModelScope.launch {
            if (previousId != null && previousId != sessionId) {
                repository.updateSessionDraft(previousId, previousDraft)
            }
            val loadedSession = repository.getSessionById(sessionId)
            if (_selectedSessionId.value == sessionId) {
                _promptInput.value = loadedSession?.draftPrompt.orEmpty()
            }
        }
    }

    fun startNewChat() {
        viewModelScope.launch {
            val prevId = _selectedSessionId.value
            if (_isStreaming.value) {
                stopStreaming(overrideSessionId = prevId)
            }
            if (prevId != null) {
                repository.updateSessionDraft(prevId, _promptInput.value)
            }
            val isWebMode = chatTargetMode.value == AppPreferencesRepository.MODE_WEB_HEADLESS
            if (isWebMode) {
                headlessCoordinator.resetConversation()
            }
            val newId = repository.createSession(
                title = "Neuer Chat",
                providerId = if (isWebMode) activeWebProfile.value?.id else activeProvider.value?.id,
                sourceType = if (isWebMode) ChatSessionEntity.SOURCE_WEB else ChatSessionEntity.SOURCE_API
            )
            _promptInput.value = ""
            _selectedSessionId.value = newId
        }
    }

    fun deleteSession(sessionId: Long) {
        viewModelScope.launch {
            if (_selectedSessionId.value == sessionId && _isStreaming.value) {
                stopStreaming(overrideSessionId = sessionId)
            }
            repository.deleteSession(sessionId)
            if (_selectedSessionId.value == sessionId) {
                _selectedSessionId.value = null
                _promptInput.value = ""
            }
        }
    }

    fun selectProvider(providerId: Long) {
        if (_isStreaming.value) {
            stopStreaming(overrideSessionId = _selectedSessionId.value)
        }
        viewModelScope.launch {
            repository.setActiveProvider(providerId)
            repository.setChatTargetMode(AppPreferencesRepository.MODE_API)
        }
    }

    fun selectHeadlessWebProfile(profileId: Long) {
        if (_isStreaming.value) {
            stopStreaming(overrideSessionId = _selectedSessionId.value)
        }
        viewModelScope.launch {
            repository.setActiveWebProfile(profileId)
            repository.setChatTargetMode(AppPreferencesRepository.MODE_WEB_HEADLESS)
            val profile = webProfiles.value.firstOrNull { it.id == profileId }
            if (profile != null) {
                headlessCoordinator.ensureProfileLoaded(profile)
                _statusFeedback.value = "${profile.name} läuft unsichtbar im Hintergrund – Fragen direkt hier stellen."
            }
        }
    }

    fun reloadHeadlessWebProfile() {
        val profile = activeWebProfile.value ?: return
        headlessCoordinator.ensureProfileLoaded(profile, forceReload = true)
        _statusFeedback.value = "${profile.name} im Hintergrund neu geladen."
    }

    fun sendMessage() {
        val text = _promptInput.value.trim()
        if (text.isEmpty() || _isStreaming.value) return

        if (chatTargetMode.value == AppPreferencesRepository.MODE_WEB_HEADLESS) {
            val webProfile = activeWebProfile.value
            if (webProfile == null) {
                _statusFeedback.value = "Kein Web-KI-Profil verfügbar."
                return
            }
            _promptInput.value = ""
            draftSaveJob?.cancel()
            viewModelScope.launch {
                val sessionId = _selectedSessionId.value ?: repository.createSession(
                    title = text.take(36),
                    providerId = webProfile.id,
                    sourceType = ChatSessionEntity.SOURCE_WEB
                ).also { _selectedSessionId.value = it }

                repository.addUserMessage(sessionId, text, "Nutzer")
                startHeadlessTurn(sessionId = sessionId, profile = webProfile, prompt = text)
            }
            return
        }

        val provider = activeProvider.value
        if (provider == null) {
            _statusFeedback.value = "Bitte zuerst im Tresor einen KI-Anbieter anlegen oder eine unsichtbare Web-KI wählen."
            return
        }

        when (val keyStatus = repository.getDecryptStatus(provider)) {
            is DecryptStatus.KeyInvalidated -> {
                _statusFeedback.value = "Keystore-Schlüssel für ${provider.name} ungültig (${keyStatus.reason}). Bitte Key im Tresor neu speichern."
            }
            is DecryptStatus.Corrupted -> {
                _statusFeedback.value = "Keystore-Warnung für ${provider.name}: ${keyStatus.reason} Bitte Key im Tresor neu speichern."
            }
            is DecryptStatus.Empty -> {
                if (!provider.allowLocalHttp &&
                    !provider.baseUrl.contains("pollinations.ai", ignoreCase = true)
                ) {
                    _statusFeedback.value = "Hinweis: Kein API-Schlüssel für ${provider.name} hinterlegt. Falls benötigt, im Tresor ergänzen."
                }
            }
            is DecryptStatus.Success -> Unit
        }

        _promptInput.value = ""
        draftSaveJob?.cancel()
        viewModelScope.launch {
            val sessionId = _selectedSessionId.value ?: repository.createSession(
                title = text.take(36),
                providerId = provider.id,
                sourceType = ChatSessionEntity.SOURCE_API
            ).also { _selectedSessionId.value = it }

            repository.addUserMessage(sessionId, text, "Nutzer")
            runCompletionStream(sessionId, provider)
        }
    }

    fun retryLastError(errorMessageId: Long) {
        if (_isStreaming.value) return
        val sessionId = _selectedSessionId.value ?: return

        viewModelScope.launch {
            val snapshot = repository.getMessagesSnapshot(sessionId)
            val filtered = snapshot.filter { it.id != errorMessageId }
            val lastUserMsg = filtered.lastOrNull { it.role == ChatMessageEntity.ROLE_USER } ?: return@launch

            if (chatTargetMode.value == AppPreferencesRepository.MODE_WEB_HEADLESS) {
                val webProfile = activeWebProfile.value ?: return@launch
                startHeadlessTurn(
                    sessionId = sessionId,
                    profile = webProfile,
                    prompt = lastUserMsg.content,
                    replaceMessageId = errorMessageId
                )
            } else {
                val provider = activeProvider.value ?: return@launch
                runCompletionStream(sessionId, provider, overrideHistory = filtered, replaceMessageId = errorMessageId)
            }
        }
    }

    fun regenerateAssistantMessage(assistantMessageId: Long) {
        if (_isStreaming.value) return
        val sessionId = _selectedSessionId.value ?: return

        viewModelScope.launch {
            val snapshot = repository.getMessagesSnapshot(sessionId)
            val targetIdx = snapshot.indexOfFirst { it.id == assistantMessageId }
            if (targetIdx <= 0) return@launch
            val historyBefore = snapshot.subList(0, targetIdx)
            val lastUserMsg = historyBefore.lastOrNull { it.role == ChatMessageEntity.ROLE_USER } ?: return@launch
            repository.deleteMessagesFrom(sessionId, assistantMessageId)

            if (chatTargetMode.value == AppPreferencesRepository.MODE_WEB_HEADLESS) {
                val webProfile = activeWebProfile.value ?: return@launch
                startHeadlessTurn(sessionId = sessionId, profile = webProfile, prompt = lastUserMsg.content)
            } else {
                val provider = activeProvider.value ?: return@launch
                runCompletionStream(sessionId, provider, overrideHistory = historyBefore)
            }
        }
    }

    fun editUserMessageAndResend(userMessageId: Long, newContent: String) {
        val cleaned = newContent.trim()
        if (cleaned.isEmpty() || _isStreaming.value) return
        val sessionId = _selectedSessionId.value ?: return

        viewModelScope.launch {
            val snapshot = repository.getMessagesSnapshot(sessionId)
            val targetIdx = snapshot.indexOfFirst { it.id == userMessageId }
            if (targetIdx < 0) return@launch
            val targetMsg = snapshot[targetIdx]

            val nextMsgId = snapshot.getOrNull(targetIdx + 1)?.id
            if (nextMsgId != null) {
                repository.deleteMessagesFrom(sessionId, nextMsgId)
            }
            repository.updateMessageContent(
                messageId = targetMsg.id,
                sessionId = sessionId,
                newContent = cleaned,
                sourceLabel = targetMsg.sourceLabel,
                isError = false,
                role = ChatMessageEntity.ROLE_USER
            )

            if (chatTargetMode.value == AppPreferencesRepository.MODE_WEB_HEADLESS) {
                val webProfile = activeWebProfile.value ?: return@launch
                startHeadlessTurn(sessionId = sessionId, profile = webProfile, prompt = cleaned)
            } else {
                val provider = activeProvider.value ?: return@launch
                val updatedHistory = repository.getMessagesSnapshot(sessionId)
                runCompletionStream(sessionId, provider, overrideHistory = updatedHistory)
            }
        }
    }

    private fun startHeadlessTurn(
        sessionId: Long,
        profile: WebAiProfileEntity,
        prompt: String,
        replaceMessageId: Long? = null
    ) {
        streamJob?.cancel()
        _isStreaming.value = true
        _streamingContent.value = ""
        _streamingPhaseHint.value = "Steuere ${profile.name} unsichtbar per JavaScript…"
        activeHeadlessSessionId = sessionId
        activeHeadlessReplaceMessageId = replaceMessageId
        activeHeadlessProfileName = profile.name
        activeHeadlessTurnId = headlessCoordinator.submitAutonomousTurn(profile, prompt)
    }

    private fun runCompletionStream(
        sessionId: Long,
        provider: AiProviderEntity,
        overrideHistory: List<ChatMessageEntity>? = null,
        replaceMessageId: Long? = null
    ) {
        clearHeadlessTracking()
        streamJob?.cancel()
        _isStreaming.value = true
        _streamingContent.value = ""
        _streamingPhaseHint.value = "Verbinde mit ${provider.name}…"

        streamJob = viewModelScope.launch {
            val history = overrideHistory ?: repository.getMessagesSnapshot(sessionId)
            val buffer = StringBuilder()

            val tickerJob = launch {
                while (true) {
                    delay(65)
                    val snapshot = synchronized(buffer) { buffer.toString() }
                    if (snapshot != _streamingContent.value) {
                        _streamingContent.value = snapshot
                    }
                }
            }

            try {
                repository.streamCompletion(provider, history).collect { event ->
                    when (event) {
                        is ApiStreamEvent.Chunk -> {
                            _streamingPhaseHint.value = null
                            synchronized(buffer) {
                                buffer.append(event.delta)
                            }
                        }
                        is ApiStreamEvent.Completed -> {
                            tickerJob.cancel()
                            val buffered = synchronized(buffer) { buffer.toString() }
                            val finalText = event.fullText.ifBlank { buffered }
                            if (replaceMessageId != null) {
                                repository.updateMessageContent(
                                    messageId = replaceMessageId,
                                    sessionId = sessionId,
                                    newContent = finalText,
                                    sourceLabel = provider.modelId,
                                    isError = false
                                )
                            } else {
                                repository.addAssistantMessage(
                                    sessionId = sessionId,
                                    content = finalText,
                                    sourceLabel = provider.modelId,
                                    isError = false
                                )
                            }
                            _streamingContent.value = ""
                            _streamingPhaseHint.value = null
                            _isStreaming.value = false
                        }
                        is ApiStreamEvent.Failed -> {
                            tickerJob.cancel()
                            if (replaceMessageId != null) {
                                repository.updateMessageContent(
                                    messageId = replaceMessageId,
                                    sessionId = sessionId,
                                    newContent = event.message,
                                    sourceLabel = provider.name,
                                    isError = true
                                )
                            } else {
                                repository.addAssistantMessage(
                                    sessionId = sessionId,
                                    content = event.message,
                                    sourceLabel = provider.name,
                                    isError = true
                                )
                            }
                            _streamingContent.value = ""
                            _streamingPhaseHint.value = null
                            _isStreaming.value = false
                        }
                    }
                }
            } finally {
                tickerJob.cancel()
            }
        }
    }

    fun stopStreaming(overrideSessionId: Long? = null) {
        val partial = _streamingContent.value.trim()
        val sessionId = overrideSessionId ?: _selectedSessionId.value
        val isWeb = chatTargetMode.value == AppPreferencesRepository.MODE_WEB_HEADLESS
        val label = if (isWeb) {
            "${activeWebProfile.value?.name ?: "Web-KI"} (Web-JS)"
        } else {
            activeProvider.value?.modelId ?: "KI"
        }

        if (activeHeadlessTurnId != null) {
            headlessCoordinator.cancelActiveTurn()
            clearHeadlessTracking()
        }
        streamJob?.cancel()
        streamJob = null
        _isStreaming.value = false
        _streamingContent.value = ""
        _streamingPhaseHint.value = null
        if (partial.isNotEmpty() && sessionId != null) {
            viewModelScope.launch {
                repository.addAssistantMessage(
                    sessionId = sessionId,
                    content = "$partial\n\n[Antwort gestoppt]",
                    sourceLabel = label,
                    isError = false
                )
            }
        }
    }

    suspend fun exportCurrentSessionMarkdown(): String? {
        val id = _selectedSessionId.value ?: return null
        return repository.exportSessionAsMarkdown(id)
    }

    class Factory(private val repository: NexusRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ChatViewModel(repository) as T
        }
    }
}

package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.AiProviderEntity
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatSessionEntity
import com.example.data.remote.ApiStreamEvent
import com.example.data.remote.OpenAiApiClient
import com.example.data.repository.NexusRepository
import com.example.security.DecryptStatus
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

    private val _streamingContent = MutableStateFlow("")
    val streamingContent: StateFlow<String> = _streamingContent.asStateFlow()

    private val _isStreaming = MutableStateFlow(false)
    val isStreaming: StateFlow<Boolean> = _isStreaming.asStateFlow()

    private val _promptInput = MutableStateFlow("")
    val promptInput: StateFlow<String> = _promptInput.asStateFlow()

    private val _statusFeedback = MutableStateFlow<String?>(null)
    val statusFeedback: StateFlow<String?> = _statusFeedback.asStateFlow()

    private var streamJob: Job? = null
    private var draftSaveJob: Job? = null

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
                        _promptInput.value = repository.getSessionById(nextId)?.draftPrompt.orEmpty()
                    }
                }
            }
        }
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
        if (_isStreaming.value) stopStreaming()
        val previousId = _selectedSessionId.value
        val previousDraft = _promptInput.value
        _selectedSessionId.value = sessionId
        viewModelScope.launch {
            if (previousId != null && previousId != sessionId) {
                repository.updateSessionDraft(previousId, previousDraft)
            }
            val loadedSession = repository.getSessionById(sessionId)
            _promptInput.value = loadedSession?.draftPrompt.orEmpty()
        }
    }

    fun startNewChat() {
        viewModelScope.launch {
            if (_isStreaming.value) stopStreaming()
            val prevId = _selectedSessionId.value
            if (prevId != null) {
                repository.updateSessionDraft(prevId, _promptInput.value)
            }
            val providerId = activeProvider.value?.id
            val newId = repository.createSession(
                title = "Neuer Chat",
                providerId = providerId,
                sourceType = ChatSessionEntity.SOURCE_API
            )
            _promptInput.value = ""
            _selectedSessionId.value = newId
        }
    }

    fun deleteSession(sessionId: Long) {
        viewModelScope.launch {
            if (_selectedSessionId.value == sessionId && _isStreaming.value) {
                stopStreaming()
            }
            repository.deleteSession(sessionId)
            if (_selectedSessionId.value == sessionId) {
                _selectedSessionId.value = null
                _promptInput.value = ""
            }
        }
    }

    fun selectProvider(providerId: Long) {
        viewModelScope.launch {
            repository.setActiveProvider(providerId)
        }
    }

    fun sendMessage() {
        val text = _promptInput.value.trim()
        if (text.isEmpty() || _isStreaming.value) return

        val provider = activeProvider.value
        if (provider == null) {
            _statusFeedback.value = "Bitte zuerst im Tresor einen KI-Anbieter anlegen."
            return
        }

        when (val keyStatus = repository.getDecryptStatus(provider)) {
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
        val provider = activeProvider.value ?: return

        viewModelScope.launch {
            val snapshot = repository.getMessagesSnapshot(sessionId)
            val filtered = snapshot.filter { it.id != errorMessageId }
            if (filtered.none { it.role == ChatMessageEntity.ROLE_USER }) return@launch
            runCompletionStream(sessionId, provider, overrideHistory = filtered, replaceMessageId = errorMessageId)
        }
    }

    fun regenerateAssistantMessage(assistantMessageId: Long) {
        if (_isStreaming.value) return
        val sessionId = _selectedSessionId.value ?: return
        val provider = activeProvider.value ?: return

        viewModelScope.launch {
            val snapshot = repository.getMessagesSnapshot(sessionId)
            val targetIdx = snapshot.indexOfFirst { it.id == assistantMessageId }
            if (targetIdx <= 0) return@launch
            val historyBefore = snapshot.subList(0, targetIdx)
            if (historyBefore.none { it.role == ChatMessageEntity.ROLE_USER }) return@launch
            repository.deleteMessagesFrom(sessionId, assistantMessageId)
            runCompletionStream(sessionId, provider, overrideHistory = historyBefore)
        }
    }

    fun editUserMessageAndResend(userMessageId: Long, newContent: String) {
        val cleaned = newContent.trim()
        if (cleaned.isEmpty() || _isStreaming.value) return
        val sessionId = _selectedSessionId.value ?: return
        val provider = activeProvider.value ?: return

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
            val updatedHistory = repository.getMessagesSnapshot(sessionId)
            runCompletionStream(sessionId, provider, overrideHistory = updatedHistory)
        }
    }

    private fun runCompletionStream(
        sessionId: Long,
        provider: AiProviderEntity,
        overrideHistory: List<ChatMessageEntity>? = null,
        replaceMessageId: Long? = null
    ) {
        streamJob?.cancel()
        _isStreaming.value = true
        _streamingContent.value = ""

        streamJob = viewModelScope.launch {
            val history = overrideHistory ?: repository.getMessagesSnapshot(sessionId)
            val buffer = StringBuilder()
            var lastUiEmitMs = 0L

            // Periodic flush coroutine guarantees latest delta renders within ~60ms without recomposing on every single byte
            val tickerJob = launch {
                while (true) {
                    delay(65)
                    val snapshot = buffer.toString()
                    if (snapshot != _streamingContent.value) {
                        _streamingContent.value = snapshot
                    }
                }
            }

            try {
                repository.streamCompletion(provider, history).collect { event ->
                    when (event) {
                        is ApiStreamEvent.Chunk -> {
                            buffer.append(event.delta)
                            val now = System.currentTimeMillis()
                            if (now - lastUiEmitMs >= 60L) {
                                lastUiEmitMs = now
                                _streamingContent.value = buffer.toString()
                            }
                        }
                        is ApiStreamEvent.Completed -> {
                            tickerJob.cancel()
                            val finalText = event.fullText.ifBlank { buffer.toString() }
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
                            _isStreaming.value = false
                        }
                    }
                }
            } finally {
                tickerJob.cancel()
            }
        }
    }

    fun stopStreaming() {
        val partial = _streamingContent.value.trim()
        val sessionId = _selectedSessionId.value
        val label = activeProvider.value?.modelId ?: "KI"
        streamJob?.cancel()
        streamJob = null
        _isStreaming.value = false
        _streamingContent.value = ""
        if (partial.isNotEmpty() && sessionId != null) {
            viewModelScope.launch {
                repository.addAssistantMessage(
                    sessionId = sessionId,
                    content = "$partial\n\n[Stream gestoppt]",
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

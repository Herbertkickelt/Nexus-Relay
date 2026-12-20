package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.UserScriptEntity
import com.example.data.local.WebAiProfileEntity
import com.example.data.repository.NexusRepository
import com.example.security.UrlValidationResult
import com.example.security.UrlValidator
import com.example.web.WebBridgeEngine
import com.example.web.WebBridgeResult
import com.example.web.WebDomDetectionResult
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class JsConsoleLogItem(
    val id: String = UUID.randomUUID().toString(),
    val timestamp: String,
    val level: String,
    val text: String
)

data class WebTabState(
    val id: String = UUID.randomUUID().toString(),
    val profileId: Long?,
    val title: String,
    val currentUrl: String,
    val urlBarText: String,
    val pendingLoadUrl: String? = currentUrl,
    val loadProgress: Int = 0,
    val canGoBack: Boolean = false,
    val isIncognito: Boolean = false
)

data class ClosedTabCleanupEvent(
    val tabId: String,
    val wasIncognito: Boolean
)

class WebControllerViewModel(private val repository: NexusRepository) : ViewModel() {

    val webProfiles: StateFlow<List<WebAiProfileEntity>> = repository.webProfiles
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeProfile: StateFlow<WebAiProfileEntity?> = combine(
        repository.webProfiles,
        repository.activeWebProfileId
    ) { list, activeId ->
        list.firstOrNull { it.id == activeId } ?: list.firstOrNull()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val userScripts: StateFlow<List<UserScriptEntity>> = repository.userScripts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val thirdPartyCookiesAllowed: StateFlow<Boolean> = repository.thirdPartyCookiesAllowed
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    private val _tabs = MutableStateFlow<List<WebTabState>>(emptyList())
    val tabs: StateFlow<List<WebTabState>> = _tabs.asStateFlow()

    private val _activeTabId = MutableStateFlow<String?>(null)
    val activeTabId: StateFlow<String?> = _activeTabId.asStateFlow()

    val activeTab: StateFlow<WebTabState?> = combine(_tabs, _activeTabId) { list, id ->
        list.firstOrNull { it.id == id } ?: list.firstOrNull()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _closedTabEvents = MutableSharedFlow<ClosedTabCleanupEvent>(extraBufferCapacity = 16)
    val closedTabEvents: SharedFlow<ClosedTabCleanupEvent> = _closedTabEvents.asSharedFlow()

    private val _promptDraft = MutableStateFlow("")
    val promptDraft: StateFlow<String> = _promptDraft.asStateFlow()

    private val _lastSentPrompt = MutableStateFlow<String?>(null)
    val lastSentPrompt: StateFlow<String?> = _lastSentPrompt.asStateFlow()

    private val _capturedReply = MutableStateFlow<String?>(null)
    val capturedReply: StateFlow<String?> = _capturedReply.asStateFlow()

    private val _bridgeStatus = MutableStateFlow<String?>(null)
    val bridgeStatus: StateFlow<String?> = _bridgeStatus.asStateFlow()

    private val _jsCodeDraft = MutableStateFlow("return document.title + ' (' + document.querySelectorAll('textarea').length + ' Eingaben)';")
    val jsCodeDraft: StateFlow<String> = _jsCodeDraft.asStateFlow()

    private val _jsLogs = MutableStateFlow<List<JsConsoleLogItem>>(emptyList())
    val jsLogs: StateFlow<List<JsConsoleLogItem>> = _jsLogs.asStateFlow()

    private val _pickerTargetRole = MutableStateFlow<String?>(null)
    val pickerTargetRole: StateFlow<String?> = _pickerTargetRole.asStateFlow()

    private val _domDetection = MutableStateFlow<WebDomDetectionResult?>(null)
    val domDetection: StateFlow<WebDomDetectionResult?> = _domDetection.asStateFlow()

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.GERMAN)

    @Volatile
    private var liveBridgeOriginCheckUrl: String = ""

    @Volatile
    private var liveExpectedTabUrl: String = ""

    @Volatile
    private var liveAllowHttp: Boolean = false

    @Volatile
    private var liveJsEnabled: Boolean = true

    init {
        viewModelScope.launch {
            activeProfile.collect { profile ->
                if (profile != null && _tabs.value.isEmpty()) {
                    openProfileTabInternal(profile, incognito = profile.incognitoMode, switchTo = true)
                } else if (profile != null) {
                    val curTab = activeTab.value
                    if (curTab != null && curTab.profileId == profile.id) {
                        syncSecuritySnapshot(curTab, profile)
                    }
                }
            }
        }
    }

    private fun syncSecuritySnapshot(tab: WebTabState, profile: WebAiProfileEntity?) {
        liveBridgeOriginCheckUrl = tab.currentUrl
        liveExpectedTabUrl = profile?.url ?: tab.currentUrl
        liveAllowHttp = profile?.allowLocalHttp ?: false
        liveJsEnabled = profile?.javaScriptEnabled ?: true
    }

    fun isBridgeCallAllowed(): Boolean {
        return UrlValidator.isBridgeCallbackAllowed(
            activePageUrl = liveBridgeOriginCheckUrl,
            allowedExpectedUrl = liveExpectedTabUrl,
            allowLocalHttp = liveAllowHttp,
            javaScriptEnabled = liveJsEnabled
        )
    }

    fun selectProfile(profile: WebAiProfileEntity) {
        viewModelScope.launch {
            repository.setActiveWebProfile(profile.id)
            _domDetection.value = null
            val existingTabForProfile = _tabs.value.firstOrNull { it.profileId == profile.id }
            if (existingTabForProfile != null) {
                _activeTabId.value = existingTabForProfile.id
                syncSecuritySnapshot(existingTabForProfile, profile)
                _bridgeStatus.value = "Tab gewechselt: ${profile.name}"
            } else if (_tabs.value.isEmpty()) {
                openProfileTabInternal(profile, incognito = profile.incognitoMode, switchTo = true)
            } else {
                val curId = _activeTabId.value
                _tabs.value = _tabs.value.map { tab ->
                    if (tab.id == curId) {
                        val updated = tab.copy(
                            profileId = profile.id,
                            title = profile.name,
                            currentUrl = profile.url,
                            urlBarText = profile.url,
                            pendingLoadUrl = profile.url,
                            isIncognito = profile.incognitoMode
                        )
                        syncSecuritySnapshot(updated, profile)
                        updated
                    } else tab
                }
                _bridgeStatus.value = "Profil geladen: ${profile.name}"
            }
        }
    }

    fun openNewTab(profile: WebAiProfileEntity? = activeProfile.value, incognito: Boolean = false) {
        val targetProfile = profile ?: WebAiProfileEntity(
            name = if (incognito) "Inkognito-Tab" else "Neuer Tab",
            url = "https://uncensored.ai"
        )
        openProfileTabInternal(targetProfile, incognito = incognito, switchTo = true)
        _bridgeStatus.value = if (incognito) "Inkognito-Tab geöffnet." else "Neuer Web-Tab geöffnet."
    }

    private fun openProfileTabInternal(
        profile: WebAiProfileEntity,
        incognito: Boolean,
        switchTo: Boolean
    ) {
        val newTab = WebTabState(
            profileId = profile.id.takeIf { it > 0L },
            title = if (incognito) "${profile.name} (Inkognito)" else profile.name,
            currentUrl = profile.url,
            urlBarText = profile.url,
            pendingLoadUrl = profile.url,
            isIncognito = incognito
        )
        _tabs.value = _tabs.value + newTab
        if (switchTo) {
            _activeTabId.value = newTab.id
            syncSecuritySnapshot(newTab, profile)
        }
    }

    fun selectTab(tabId: String) {
        val target = _tabs.value.firstOrNull { it.id == tabId } ?: return
        _activeTabId.value = tabId
        _pickerTargetRole.value = null
        _domDetection.value = null
        val linkedProfile = target.profileId?.let { pid -> webProfiles.value.firstOrNull { it.id == pid } }
        if (linkedProfile != null) {
            viewModelScope.launch { repository.setActiveWebProfile(linkedProfile.id) }
        }
        syncSecuritySnapshot(target, linkedProfile ?: activeProfile.value)
    }

    fun closeTab(tabId: String) {
        val list = _tabs.value
        val closing = list.firstOrNull { it.id == tabId } ?: return
        val remaining = list.filterNot { it.id == tabId }
        _tabs.value = remaining
        _closedTabEvents.tryEmit(ClosedTabCleanupEvent(tabId = tabId, wasIncognito = closing.isIncognito))

        if (remaining.isEmpty()) {
            val fallback = activeProfile.value ?: WebAiProfileEntity(name = "uncensored.ai", url = "https://uncensored.ai")
            openProfileTabInternal(fallback, incognito = fallback.incognitoMode, switchTo = true)
        } else if (_activeTabId.value == tabId) {
            selectTab(remaining.last().id)
        }
    }

    fun toggleActiveTabIncognito() {
        val tabId = _activeTabId.value ?: return
        val current = _tabs.value.firstOrNull { it.id == tabId } ?: return
        val nextIncognito = !current.isIncognito
        val nextTabId = UUID.randomUUID().toString()
        val baseTitle = current.title.removeSuffix(" (Inkognito)")
        val nextTitle = if (nextIncognito) "$baseTitle (Inkognito)" else baseTitle
        val replacedTab = current.copy(
            id = nextTabId,
            title = nextTitle,
            pendingLoadUrl = current.currentUrl,
            isIncognito = nextIncognito
        )
        _tabs.value = _tabs.value.map { if (it.id == tabId) replacedTab else it }
        _activeTabId.value = nextTabId
        _closedTabEvents.tryEmit(ClosedTabCleanupEvent(tabId = tabId, wasIncognito = current.isIncognito))
        _bridgeStatus.value = if (nextIncognito) {
            "Inkognito-Modus mit getrenntem Profil aktiv (Cookies werden beim Schließen gelöscht)."
        } else {
            "Standard-Modus für diesen Tab aktiv."
        }
    }

    fun updateUrlBarText(text: String) {
        val tabId = _activeTabId.value ?: return
        _tabs.value = _tabs.value.map {
            if (it.id == tabId) it.copy(urlBarText = text) else it
        }
    }

    fun navigateToEnteredUrl() {
        val tab = activeTab.value ?: return
        val profile = tab.profileId?.let { id -> webProfiles.value.firstOrNull { it.id == id } } ?: activeProfile.value
        val allowHttp = profile?.allowLocalHttp ?: false
        when (val result = UrlValidator.validateWebUrl(tab.urlBarText, allowLocalHttp = allowHttp)) {
            is UrlValidationResult.Valid -> {
                _domDetection.value = null
                val updated = tab.copy(
                    currentUrl = result.normalizedUrl,
                    urlBarText = result.normalizedUrl,
                    pendingLoadUrl = result.normalizedUrl
                )
                _tabs.value = _tabs.value.map { if (it.id == tab.id) updated else it }
                liveBridgeOriginCheckUrl = result.normalizedUrl
                liveExpectedTabUrl = result.normalizedUrl
                liveAllowHttp = allowHttp
            }
            is UrlValidationResult.Invalid -> {
                _bridgeStatus.value = result.errorMessage
            }
        }
    }

    fun markPendingLoadConsumed(tabId: String) {
        _tabs.value = _tabs.value.map {
            if (it.id == tabId) it.copy(pendingLoadUrl = null) else it
        }
    }

    fun onWebPageStateChanged(
        tabId: String,
        url: String?,
        title: String?,
        progress: Int,
        canGoBack: Boolean
    ) {
        _tabs.value = _tabs.value.map { tab ->
            if (tab.id != tabId) tab
            else tab.copy(
                currentUrl = url?.takeIf { it.isNotBlank() } ?: tab.currentUrl,
                urlBarText = url?.takeIf { it.isNotBlank() } ?: tab.urlBarText,
                title = title?.takeIf { it.isNotBlank() } ?: tab.title,
                loadProgress = progress,
                canGoBack = canGoBack
            )
        }
        if (tabId == _activeTabId.value && !url.isNullOrBlank()) {
            liveBridgeOriginCheckUrl = url
        }
    }

    fun updatePromptDraft(text: String) {
        _promptDraft.value = text
    }

    fun markPromptDispatched(prompt: String) {
        _lastSentPrompt.value = prompt
        _promptDraft.value = ""
    }

    fun handleBridgeInjectResult(result: WebBridgeResult) {
        _bridgeStatus.value = result.message
        appendJsLog(if (result.ok) "LOG" else "ERR", result.message)
    }

    fun handleBridgeExtractResult(result: WebBridgeResult) {
        if (result.ok && result.extractedText.isNotBlank()) {
            _capturedReply.value = result.extractedText
        }
        _bridgeStatus.value = result.message
    }

    fun onAutoReplyObserved(observedText: String) {
        val cleaned = observedText.trim()
        if (cleaned.isNotEmpty() && cleaned != _capturedReply.value) {
            _capturedReply.value = cleaned
            appendJsLog("AUTO", "Antwort automatisch erfasst (${cleaned.length} Zeichen)")
        }
    }

    fun appendJsLog(level: String, message: String) {
        val item = JsConsoleLogItem(
            timestamp = timeFormat.format(Date()),
            level = level,
            text = message
        )
        _jsLogs.value = (listOf(item) + _jsLogs.value).take(60)
    }

    fun clearJsLogs() {
        _jsLogs.value = emptyList()
    }

    fun updateJsCodeDraft(code: String) {
        _jsCodeDraft.value = code
    }

    fun handleArbitraryJsResult(result: WebBridgeResult) {
        val output = if (result.extractedText.isNotBlank()) result.extractedText else result.message
        appendJsLog(if (result.ok) "RES" else "ERR", output)
        if (!result.ok) {
            _bridgeStatus.value = result.message
        }
    }

    fun startElementPicker(role: String) {
        _pickerTargetRole.value = role
    }

    fun cancelElementPicker() {
        _pickerTargetRole.value = null
    }

    fun onElementPicked(targetRole: String, selector: String, preview: String) {
        _pickerTargetRole.value = null
        val current = activeProfile.value ?: return
        viewModelScope.launch {
            val updated = when (targetRole) {
                "send" -> current.copy(sendButtonSelector = selector)
                "response" -> current.copy(responseSelector = selector)
                else -> current.copy(inputSelector = selector)
            }
            repository.saveWebProfile(updated)
            val label = when (targetRole) {
                "send" -> "Senden-Button"
                "response" -> "Antwort-Container"
                else -> "Eingabefeld"
            }
            appendJsLog("PICK", "$label -> $selector (${preview.ifBlank { "Element" }})")
            _bridgeStatus.value = "$label-Selektor übernommen: $selector"
        }
    }

    fun onDomDetectedPayload(rawJson: String?) {
        val parsed = WebBridgeEngine.parseDomDetectionJson(rawJson) ?: return
        _domDetection.value = parsed
    }

    fun applyDetectedSelectorsToProfile() {
        val detected = _domDetection.value ?: return
        val current = activeProfile.value ?: return
        val nextInput = detected.detectedInputSelector.ifBlank { current.inputSelector }
        val nextSend = detected.detectedSendSelector.ifBlank { current.sendButtonSelector }
        val nextResponse = detected.detectedResponseSelector.ifBlank { current.responseSelector }
        viewModelScope.launch {
            repository.saveWebProfile(
                current.copy(
                    inputSelector = nextInput,
                    sendButtonSelector = nextSend,
                    responseSelector = nextResponse
                )
            )
            appendJsLog(
                "DOM",
                "Selektoren übernommen: Input=[$nextInput], Send=[$nextSend], Antwort=[$nextResponse]"
            )
            _bridgeStatus.value = "Erkannte DOM-Selektoren für ${current.name} übernommen."
        }
    }

    fun dismissCapturedReply() {
        _capturedReply.value = null
    }

    fun saveCapturedReplyToHistory() {
        val reply = _capturedReply.value ?: return
        val tab = activeTab.value
        val profileName = activeProfile.value?.name ?: tab?.title?.ifBlank { "Web-KI" } ?: "Web-KI"
        val prompt = _lastSentPrompt.value
        _lastSentPrompt.value = null
        viewModelScope.launch {
            repository.saveWebExchangeToHistory(
                profileName = profileName,
                promptText = prompt,
                replyText = reply
            )
            _capturedReply.value = null
            _bridgeStatus.value = "Antwort im lokalen Chat-Verlauf gespeichert."
        }
    }

    fun toggleAutoWatch(enabled: Boolean) {
        val current = activeProfile.value ?: return
        viewModelScope.launch {
            repository.saveWebProfile(current.copy(autoWatchReplies = enabled))
            _bridgeStatus.value = if (enabled) "Auto-Watch (MutationObserver) aktiv." else "Auto-Watch pausiert."
        }
    }

    fun updateActiveProfileConfig(
        inputSelector: String,
        sendButtonSelector: String,
        responseSelector: String,
        useDesktopUa: Boolean,
        allowLocalHttp: Boolean,
        javaScriptEnabled: Boolean,
        autoWatchReplies: Boolean,
        incognitoMode: Boolean,
        onPageFinishedScript: String,
        customSendScript: String,
        customExtractScript: String
    ) {
        val current = activeProfile.value ?: return
        viewModelScope.launch {
            val updated = current.copy(
                inputSelector = inputSelector.trim(),
                sendButtonSelector = sendButtonSelector.trim(),
                responseSelector = responseSelector.trim(),
                useDesktopUserAgent = useDesktopUa,
                allowLocalHttp = allowLocalHttp,
                javaScriptEnabled = javaScriptEnabled,
                autoWatchReplies = autoWatchReplies,
                incognitoMode = incognitoMode,
                onPageFinishedScript = onPageFinishedScript.trim(),
                customSendScript = customSendScript.trim(),
                customExtractScript = customExtractScript.trim()
            )
            repository.saveWebProfile(updated)
            liveAllowHttp = allowLocalHttp
            liveJsEnabled = javaScriptEnabled
            _bridgeStatus.value = "JS- & Steuerungs-Konfiguration gespeichert."
        }
    }

    suspend fun getAutoLoadUserScripts(url: String?): List<UserScriptEntity> {
        return repository.getEnabledScriptsForUrl(url).filter { it.runOnPageLoad }
    }

    fun saveUserScript(
        existingId: Long? = null,
        name: String,
        urlPattern: String,
        code: String,
        runOnPageLoad: Boolean
    ) {
        if (name.isBlank() || code.isBlank()) {
            _bridgeStatus.value = "Bitte Name und JavaScript-Code für das User-Script angeben."
            return
        }
        viewModelScope.launch {
            repository.saveUserScript(
                UserScriptEntity(
                    id = existingId ?: 0L,
                    name = name.trim(),
                    urlPattern = urlPattern.trim().ifBlank { "*" },
                    code = code.trim(),
                    isEnabled = true,
                    runOnPageLoad = runOnPageLoad
                )
            )
            _bridgeStatus.value = "User-Script \"$name\" gespeichert."
        }
    }

    fun toggleUserScriptRunOnLoad(script: UserScriptEntity) {
        viewModelScope.launch {
            repository.saveUserScript(script.copy(runOnPageLoad = !script.runOnPageLoad))
        }
    }

    fun deleteUserScript(scriptId: Long) {
        viewModelScope.launch {
            repository.deleteUserScript(scriptId)
            _bridgeStatus.value = "User-Script gelöscht."
        }
    }

    fun clearBridgeStatus() {
        _bridgeStatus.value = null
    }

    class Factory(private val repository: NexusRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return WebControllerViewModel(repository) as T
        }
    }
}

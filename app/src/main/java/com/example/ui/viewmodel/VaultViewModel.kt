package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.AiProviderEntity
import com.example.data.local.WebAiProfileEntity
import com.example.data.remote.ModelsFetchResult
import com.example.data.repository.NexusRepository
import com.example.security.DecryptStatus
import com.example.security.UrlValidationResult
import com.example.security.UrlValidator
import com.example.ui.theme.ThemePreference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface ConnectionTestState {
    data object Idle : ConnectionTestState
    data class Testing(val providerId: Long) : ConnectionTestState
    data class Success(val providerId: Long, val models: List<String>) : ConnectionTestState
    data class Failure(val providerId: Long, val error: String) : ConnectionTestState
}

class VaultViewModel(private val repository: NexusRepository) : ViewModel() {

    val providers: StateFlow<List<AiProviderEntity>> = repository.providers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val webProfiles: StateFlow<List<WebAiProfileEntity>> = repository.webProfiles
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val themePreference: StateFlow<ThemePreference> = repository.themePreference
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ThemePreference.SYSTEM)

    val dynamicColorEnabled: StateFlow<Boolean> = repository.dynamicColorEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val biometricVaultLock: StateFlow<Boolean> = repository.biometricVaultLock
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val flagSecureEnabled: StateFlow<Boolean> = repository.flagSecureEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val thirdPartyCookiesAllowed: StateFlow<Boolean> = repository.thirdPartyCookiesAllowed
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    private val _isVaultUnlocked = MutableStateFlow(true)
    val isVaultUnlocked: StateFlow<Boolean> = _isVaultUnlocked.asStateFlow()

    private val _testState = MutableStateFlow<ConnectionTestState>(ConnectionTestState.Idle)
    val testState: StateFlow<ConnectionTestState> = _testState.asStateFlow()

    private val _feedbackMessage = MutableStateFlow<String?>(null)
    val feedbackMessage: StateFlow<String?> = _feedbackMessage.asStateFlow()

    init {
        viewModelScope.launch {
            val lockEnabled = repository.biometricVaultLock.first()
            _isVaultUnlocked.value = !lockEnabled
        }
    }

    fun unlockVault() {
        _isVaultUnlocked.value = true
    }

    fun lockVaultIfEnabled() {
        if (biometricVaultLock.value) {
            _isVaultUnlocked.value = false
        }
    }

    fun decryptStatusFor(provider: AiProviderEntity): DecryptStatus =
        repository.getDecryptStatus(provider)

    fun saveProvider(
        existingId: Long? = null,
        name: String,
        baseUrl: String,
        modelId: String,
        systemPrompt: String,
        temperature: Float,
        maxTokens: Int,
        allowLocalHttp: Boolean,
        plainApiKey: String,
        apiDialect: String = AiProviderEntity.DIALECT_OPENAI,
        topP: Float = 0.95f,
        contextTokenBudget: Int = 6000
    ): Boolean {
        if (name.isBlank()) {
            _feedbackMessage.value = "Bitte einen Anbieternamen angeben."
            return false
        }
        if (modelId.isBlank()) {
            _feedbackMessage.value = "Bitte eine Modell-ID angeben."
            return false
        }
        val urlValidation = UrlValidator.validateApiBaseUrl(baseUrl, allowLocalHttp)
        if (urlValidation is UrlValidationResult.Invalid) {
            _feedbackMessage.value = urlValidation.errorMessage
            return false
        }
        val validUrl = (urlValidation as UrlValidationResult.Valid).normalizedUrl

        viewModelScope.launch {
            repository.saveProvider(
                existingId = existingId,
                name = name,
                baseUrl = validUrl,
                modelId = modelId,
                systemPrompt = systemPrompt,
                temperature = temperature,
                maxTokens = maxTokens,
                allowLocalHttp = allowLocalHttp,
                plainApiKey = plainApiKey,
                keepExistingKeyIfBlank = true,
                apiDialect = apiDialect,
                topP = topP,
                contextTokenBudget = contextTokenBudget
            )
            _feedbackMessage.value = "Anbieter \"$name\" verschlüsselt gespeichert."
        }
        return true
    }

    fun clearApiKey(providerId: Long) {
        viewModelScope.launch {
            repository.clearProviderApiKey(providerId)
            _feedbackMessage.value = "API-Schlüssel entfernt."
        }
    }

    fun deleteProvider(providerId: Long) {
        viewModelScope.launch {
            repository.deleteProvider(providerId)
            _feedbackMessage.value = "Anbieter gelöscht."
        }
    }

    fun testProviderConnection(provider: AiProviderEntity) {
        viewModelScope.launch {
            _testState.value = ConnectionTestState.Testing(provider.id)
            when (val res = repository.testAndFetchModels(provider)) {
                is ModelsFetchResult.Success -> {
                    _testState.value = ConnectionTestState.Success(provider.id, res.models)
                }
                is ModelsFetchResult.Error -> {
                    _testState.value = ConnectionTestState.Failure(provider.id, res.message)
                }
            }
        }
    }

    fun applyDiscoveredModel(provider: AiProviderEntity, modelId: String) {
        viewModelScope.launch {
            repository.saveProvider(
                existingId = provider.id,
                name = provider.name,
                baseUrl = provider.baseUrl,
                modelId = modelId,
                systemPrompt = provider.systemPrompt,
                temperature = provider.temperature,
                maxTokens = provider.maxTokens,
                allowLocalHttp = provider.allowLocalHttp,
                plainApiKey = null,
                keepExistingKeyIfBlank = true,
                apiDialect = provider.apiDialect,
                topP = provider.topP,
                contextTokenBudget = provider.contextTokenBudget
            )
            _testState.value = ConnectionTestState.Idle
            _feedbackMessage.value = "Modell auf \"$modelId\" aktualisiert."
        }
    }

    fun dismissTestState() {
        _testState.value = ConnectionTestState.Idle
    }

    fun saveWebProfile(
        existingId: Long? = null,
        name: String,
        url: String,
        inputSelector: String,
        sendButtonSelector: String,
        responseSelector: String,
        useDesktopUa: Boolean,
        allowLocalHttp: Boolean,
        incognitoMode: Boolean = false
    ): Boolean {
        if (name.isBlank()) {
            _feedbackMessage.value = "Bitte einen Profilnamen angeben."
            return false
        }
        val validation = UrlValidator.validateWebUrl(url, allowLocalHttp)
        if (validation is UrlValidationResult.Invalid) {
            _feedbackMessage.value = validation.errorMessage
            return false
        }
        val normalizedUrl = (validation as UrlValidationResult.Valid).normalizedUrl

        viewModelScope.launch {
            val existing = existingId?.let { id -> webProfiles.value.firstOrNull { it.id == id } }
            repository.saveWebProfile(
                WebAiProfileEntity(
                    id = existingId ?: 0L,
                    name = name.trim(),
                    url = normalizedUrl,
                    inputSelector = inputSelector.trim(),
                    sendButtonSelector = sendButtonSelector.trim(),
                    responseSelector = responseSelector.trim(),
                    useDesktopUserAgent = useDesktopUa,
                    allowLocalHttp = allowLocalHttp,
                    createdAt = existing?.createdAt ?: System.currentTimeMillis(),
                    javaScriptEnabled = existing?.javaScriptEnabled ?: true,
                    autoWatchReplies = existing?.autoWatchReplies ?: true,
                    incognitoMode = incognitoMode,
                    onPageFinishedScript = existing?.onPageFinishedScript.orEmpty(),
                    customSendScript = existing?.customSendScript.orEmpty(),
                    customExtractScript = existing?.customExtractScript.orEmpty()
                )
            )
            _feedbackMessage.value = "Web-Profil \"$name\" gespeichert."
        }
        return true
    }

    fun deleteWebProfile(profileId: Long) {
        viewModelScope.launch {
            repository.deleteWebProfile(profileId)
            _feedbackMessage.value = "Web-Profil gelöscht."
        }
    }

    fun setThemePreference(preference: ThemePreference) {
        viewModelScope.launch {
            repository.setThemePreference(preference)
        }
    }

    fun setDynamicColorEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.setDynamicColorEnabled(enabled)
        }
    }

    fun setBiometricVaultLock(enabled: Boolean) {
        viewModelScope.launch {
            repository.setBiometricVaultLock(enabled)
            if (!enabled) _isVaultUnlocked.value = true
            _feedbackMessage.value = if (enabled) {
                "Biometrie-Sperre für den Tresor aktiviert."
            } else {
                "Biometrie-Sperre deaktiviert."
            }
        }
    }

    fun setFlagSecureEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.setFlagSecureEnabled(enabled)
        }
    }

    fun setThirdPartyCookiesAllowed(allowed: Boolean) {
        viewModelScope.launch {
            repository.setThirdPartyCookiesAllowed(allowed)
        }
    }

    fun clearAllChats() {
        viewModelScope.launch {
            repository.clearAllChats()
            _feedbackMessage.value = "Alle lokalen Chatverläufe wurden gelöscht."
        }
    }

    fun clearFeedback() {
        _feedbackMessage.value = null
    }

    class Factory(private val repository: NexusRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return VaultViewModel(repository) as T
        }
    }
}

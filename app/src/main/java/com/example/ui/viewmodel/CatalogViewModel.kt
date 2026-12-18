package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.catalog.CatalogCategory
import com.example.data.catalog.CatalogModelEntry
import com.example.data.catalog.EndpointProbeState
import com.example.data.catalog.LiveCatalogFetchResult
import com.example.data.catalog.ModelCatalogService
import com.example.data.local.AiProviderEntity
import com.example.data.repository.NexusRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

class CatalogViewModel(
    private val repository: NexusRepository,
    private val catalogService: ModelCatalogService = ModelCatalogService()
) : ViewModel() {

    private val _curatedEntries = MutableStateFlow(catalogService.getCuratedEntries())
    private val _liveEntries = MutableStateFlow<List<CatalogModelEntry>>(emptyList())

    private val _selectedCategory = MutableStateFlow(CatalogCategory.ALL)
    val selectedCategory: StateFlow<CatalogCategory> = _selectedCategory.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _isRefreshingLive = MutableStateFlow(false)
    val isRefreshingLive: StateFlow<Boolean> = _isRefreshingLive.asStateFlow()

    private val _isProbingAll = MutableStateFlow(false)
    val isProbingAll: StateFlow<Boolean> = _isProbingAll.asStateFlow()

    private val _probeStates = MutableStateFlow<Map<String, EndpointProbeState>>(emptyMap())
    val probeStates: StateFlow<Map<String, EndpointProbeState>> = _probeStates.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _pendingKeyEntry = MutableStateFlow<Pair<CatalogModelEntry, AiProviderEntity>?>(null)
    val pendingKeyEntry: StateFlow<Pair<CatalogModelEntry, AiProviderEntity>?> = _pendingKeyEntry.asStateFlow()

    init {
        viewModelScope.launch {
            val cachedJson = repository.cachedLiveCatalogJson.first()
            if (cachedJson.isNotBlank()) {
                val restored = ModelCatalogService.deserializeEntries(cachedJson)
                if (restored.isNotEmpty()) {
                    _liveEntries.value = restored
                }
            }
        }
    }

    val filteredEntries: StateFlow<List<CatalogModelEntry>> = combine(
        _curatedEntries,
        _liveEntries,
        _selectedCategory,
        _searchQuery
    ) { curated, live, category, query ->
        val all = curated + live
        val q = query.trim().lowercase()

        all.filter { entry ->
            val matchesCat = when (category) {
                CatalogCategory.ALL -> true
                CatalogCategory.UNCENSORED -> entry.isUncensored
                CatalogCategory.KEYLESS -> !entry.requiresApiKey || entry.isFreeTier
                CatalogCategory.WEB_PORTALS -> entry.webUrl.isNotBlank()
                CatalogCategory.LIVE -> entry.isLiveDiscovered
            }
            val matchesQuery = if (q.isEmpty()) true else {
                entry.title.lowercase().contains(q) ||
                    entry.providerName.lowercase().contains(q) ||
                    entry.modelId.lowercase().contains(q) ||
                    entry.description.lowercase().contains(q) ||
                    entry.tags.any { it.lowercase().contains(q) }
            }
            matchesCat && matchesQuery
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), catalogService.getCuratedEntries())

    fun selectCategory(category: CatalogCategory) {
        _selectedCategory.value = category
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    fun probeEndpoint(entry: CatalogModelEntry) {
        viewModelScope.launch {
            probeEntrySuspend(entry)
        }
    }

    fun probeVisibleEndpoints() {
        if (_isProbingAll.value) return
        val targets = filteredEntries.value.take(15)
        if (targets.isEmpty()) return

        viewModelScope.launch {
            _isProbingAll.value = true
            val limiter = Semaphore(4)
            val results = targets.map { entry ->
                async {
                    limiter.withPermit {
                        entry.id to probeEntrySuspend(entry)
                    }
                }
            }.awaitAll()
            val onlineCount = results.count { it.second.isReachable }
            _statusMessage.value = "Live-Check abgeschlossen: $onlineCount von ${results.size} Endpunkten erreichbar."
            _isProbingAll.value = false
        }
    }

    private suspend fun probeEntrySuspend(entry: CatalogModelEntry): EndpointProbeState.Checked {
        _probeStates.value = _probeStates.value + (entry.id to EndpointProbeState.Checking)
        val storedKey = findStoredKeyForEntry(entry)
        val result = catalogService.probeCatalogEntry(entry, storedKey)
        _probeStates.value = _probeStates.value + (entry.id to result)
        return result
    }

    private suspend fun findStoredKeyForEntry(entry: CatalogModelEntry): String {
        if (entry.apiBaseUrl.isBlank()) return ""
        val targetBase = entry.apiBaseUrl.trim().trimEnd('/')
        val existing = repository.providers.first()
        val match = existing.firstOrNull {
            it.baseUrl.trimEnd('/').equals(targetBase, ignoreCase = true) && it.encryptedApiKey.isNotBlank()
        } ?: return ""
        return repository.getDecryptedApiKey(match)
    }

    fun refreshLiveModels() {
        if (_isRefreshingLive.value) return
        viewModelScope.launch {
            _isRefreshingLive.value = true
            when (val res = catalogService.fetchLiveUncensoredModels()) {
                is LiveCatalogFetchResult.Success -> {
                    _liveEntries.value = res.entries
                    repository.saveCachedLiveCatalogJson(ModelCatalogService.serializeEntries(res.entries))
                    _statusMessage.value =
                        "${res.entries.size} Live-Modelle geladen (${res.pollinationsCount} ohne Key, ${res.openRouterCount} OpenRouter)."
                    if (_selectedCategory.value == CatalogCategory.ALL && res.entries.isNotEmpty()) {
                        _selectedCategory.value = CatalogCategory.LIVE
                    }
                }
                is LiveCatalogFetchResult.Error -> {
                    _statusMessage.value = res.message
                }
            }
            _isRefreshingLive.value = false
        }
    }

    fun activateInChat(entry: CatalogModelEntry, onActivated: () -> Unit) {
        viewModelScope.launch {
            val provider = repository.activateCatalogApiEntry(entry)
            if (provider != null) {
                val hasKey = repository.getDecryptedApiKey(provider).isNotBlank()
                if (entry.requiresApiKey && !hasKey) {
                    _pendingKeyEntry.value = entry to provider
                } else {
                    _statusMessage.value = "${entry.title} direkt im Chat aktiviert."
                    onActivated()
                }
            } else {
                _statusMessage.value = "Dieser Eintrag besitzt keinen API-Endpunkt – bitte Web-Portal nutzen."
            }
        }
    }

    fun saveQuickApiKeyAndContinue(provider: AiProviderEntity, plainKey: String, onActivated: () -> Unit) {
        viewModelScope.launch {
            if (plainKey.isNotBlank()) {
                repository.saveProvider(
                    existingId = provider.id,
                    name = provider.name,
                    baseUrl = provider.baseUrl,
                    modelId = provider.modelId,
                    systemPrompt = provider.systemPrompt,
                    temperature = provider.temperature,
                    maxTokens = provider.maxTokens,
                    allowLocalHttp = provider.allowLocalHttp,
                    plainApiKey = plainKey.trim(),
                    keepExistingKeyIfBlank = true,
                    apiDialect = provider.apiDialect,
                    topP = provider.topP,
                    contextTokenBudget = provider.contextTokenBudget
                )
                _statusMessage.value = "API-Schlüssel verschlüsselt gespeichert & ${provider.name} aktiviert."
            }
            _pendingKeyEntry.value = null
            onActivated()
        }
    }

    fun dismissQuickKeyDialog(continueToChat: Boolean, onActivated: () -> Unit) {
        _pendingKeyEntry.value = null
        if (continueToChat) {
            onActivated()
        }
    }

    fun openInWebControl(entry: CatalogModelEntry, onOpened: () -> Unit) {
        viewModelScope.launch {
            val web = repository.activateCatalogWebEntry(entry)
            if (web != null) {
                _statusMessage.value = "Öffne ${web.name} in der Web-Steuerung."
                onOpened()
            } else {
                _statusMessage.value = "Für dieses Modell ist keine Web-URL hinterlegt."
            }
        }
    }

    class Factory(private val repository: NexusRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return CatalogViewModel(repository) as T
        }
    }
}

package com.example.data.catalog

import com.example.security.UrlValidationResult
import com.example.security.UrlValidator
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

enum class CatalogCategory(val label: String) {
    ALL("Alle"),
    UNCENSORED("Filterlos / Abliterated"),
    KEYLESS("Sofort ohne Key"),
    WEB_PORTALS("Web-Portale"),
    LIVE("Live entdeckt")
}

@JsonClass(generateAdapter = true)
data class CatalogModelEntry(
    val id: String,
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
    val tags: List<String> = emptyList()
)

sealed interface LiveCatalogFetchResult {
    data class Success(
        val entries: List<CatalogModelEntry>,
        val openRouterCount: Int,
        val pollinationsCount: Int
    ) : LiveCatalogFetchResult

    data class Error(val message: String) : LiveCatalogFetchResult
}

sealed interface EndpointProbeState {
    data object Idle : EndpointProbeState
    data object Checking : EndpointProbeState
    data class Checked(
        val isReachable: Boolean,
        val httpCode: Int,
        val latencyMs: Long,
        val authRequired: Boolean,
        val modelsCount: Int? = null,
        val summary: String
    ) : EndpointProbeState
}

class ModelCatalogService {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    fun getCuratedEntries(): List<CatalogModelEntry> = listOf(
        CatalogModelEntry(
            id = "curated_uncensored_ai_v3",
            title = "Uncensored AI (v3 + Web)",
            providerName = "uncensored.ai",
            description = "Ungefilterter Chat- & Assistenten-Dienst. Direkt im Browser über uncensored.ai oder per API über uncensored.chat nutzbar.",
            apiBaseUrl = "https://uncensored.chat/api/v1",
            modelId = "uncensored-v3",
            webUrl = "https://uncensored.ai",
            requiresApiKey = true,
            isUncensored = true,
            tags = listOf("uncensored.ai", "Web + API", "Reasoning & RP")
        ),
        CatalogModelEntry(
            id = "curated_nofilter_gpt",
            title = "NoFilter AI / NoFilterGPT",
            providerName = "nofilter.ai",
            description = "Filterlose Antworten per NoFilterGPT-API (nofilter-large) sowie direkte Browser-Steuerung für nofiltergpt.com und nofilter.ai.",
            apiBaseUrl = "https://api.nofiltergpt.com/v1",
            modelId = "nofilter-large",
            webUrl = "https://nofiltergpt.com",
            requiresApiKey = true,
            isUncensored = true,
            tags = listOf("nofilter.ai", "Web + API", "OpenAI-kompatibel")
        ),
        CatalogModelEntry(
            id = "curated_nofilter_web",
            title = "nofilter.ai Portal",
            providerName = "nofilter.ai",
            description = "Direktes Web-Steuerungs-Profil für nofilter.ai mit JavaScript-Prompt-Injektion und Auto-Watch.",
            apiBaseUrl = "https://api.nofiltergpt.com/v1",
            modelId = "nofilter-large",
            webUrl = "https://nofilter.ai",
            requiresApiKey = true,
            isUncensored = true,
            tags = listOf("nofilter.ai", "Web-Portal")
        ),
        CatalogModelEntry(
            id = "curated_pollinations_mistral",
            title = "Pollinations Mistral (Sofort ohne Key)",
            providerName = "Pollinations.ai",
            description = "OpenAI-kompatibler Endpunkt ohne verpflichtenden API-Schlüssel. Ideal für sofortigen API-Chat ab dem ersten Start.",
            apiBaseUrl = "https://text.pollinations.ai/v1",
            modelId = "mistral",
            requiresApiKey = false,
            isFreeTier = true,
            isUncensored = true,
            tags = listOf("Ohne API-Key", "Sofort nutzbar", "Kostenlos")
        ),
        CatalogModelEntry(
            id = "curated_pollinations_openai",
            title = "Pollinations OpenAI-Alias (Sofort ohne Key)",
            providerName = "Pollinations.ai",
            description = "Schneller Allround-Endpunkt ohne Registrierung oder Schlüssel im Tresor.",
            apiBaseUrl = "https://text.pollinations.ai/v1",
            modelId = "openai",
            requiresApiKey = false,
            isFreeTier = true,
            isUncensored = false,
            tags = listOf("Ohne API-Key", "Kostenlos")
        ),
        CatalogModelEntry(
            id = "curated_venice_uncensored",
            title = "Venice Uncensored",
            providerName = "Venice.ai",
            description = "Datenschutzorientierte, unzensierte Plattform ohne Prompt-Logging. Als Web-Chat und API nutzbar.",
            apiBaseUrl = "https://api.venice.ai/api/v1",
            modelId = "venice-uncensored",
            webUrl = "https://venice.ai/chat",
            requiresApiKey = true,
            isUncensored = true,
            tags = listOf("Zero-Logging", "Web + API")
        ),
        CatalogModelEntry(
            id = "curated_openrouter_dolphin_venice",
            title = "Dolphin Mistral 24B Venice (:free)",
            providerName = "OpenRouter",
            description = "Gemeinschaftliches Refusal-Free Fine-Tune von Cognitive Computations & Venice über OpenRouter Free-Tier.",
            apiBaseUrl = "https://openrouter.ai/api/v1",
            modelId = "cognitivecomputations/dolphin-mistral-24b-venice-edition:free",
            requiresApiKey = true,
            isFreeTier = true,
            isUncensored = true,
            tags = listOf("Dolphin", "Free-Tier", "OpenRouter")
        ),
        CatalogModelEntry(
            id = "curated_hf_dolphin3",
            title = "Dolphin 3.0 Llama 3.1 8B",
            providerName = "HuggingFace Router",
            description = "Bewährtes filterloses Open-Weights-Modell für Coding, Analyse und freie Instruktionen über HuggingFace.",
            apiBaseUrl = "https://router.huggingface.co/v1",
            modelId = "cognitivecomputations/Dolphin3.0-Llama3.1-8B",
            requiresApiKey = true,
            isUncensored = true,
            tags = listOf("Dolphin", "Open-Weights")
        ),
        CatalogModelEntry(
            id = "curated_hf_qwen_abliterated",
            title = "Qwen 2.5 72B Abliterated",
            providerName = "HuggingFace Router",
            description = "Starkes Open-Weights-Modell mit chirurgisch entfernten Refusal-Vektoren (Abliteration) bei voller Intelligenz.",
            apiBaseUrl = "https://router.huggingface.co/v1",
            modelId = "huihui-ai/Qwen2.5-72B-Instruct-abliterated",
            requiresApiKey = true,
            isUncensored = true,
            tags = listOf("Abliterated", "72B")
        ),
        CatalogModelEntry(
            id = "curated_openuncensored",
            title = "OpenUncensored Qwen 35B (Web + API)",
            providerName = "OpenUncensored",
            description = "Spezialisierter Gateway-Dienst für unzensierte Chat-Completions und direkte Web-Nutzung.",
            apiBaseUrl = "https://api.openuncensored.com/v1",
            modelId = "qwen4-35b-a3b-uncensored",
            webUrl = "https://openuncensored.com",
            requiresApiKey = true,
            isUncensored = true,
            tags = listOf("Web + API", "Filterlos")
        ),
        CatalogModelEntry(
            id = "curated_cleus_ai",
            title = "Cleus AI Gateway (API)",
            providerName = "Cleus.ai",
            description = "OpenAI-kompatibler Endpunkt für unzensierte Chat-Completions über api.cleus.ai.",
            apiBaseUrl = "https://api.cleus.ai/v1",
            modelId = "cleus-uncensored",
            webUrl = "https://cleus.ai",
            requiresApiKey = true,
            isUncensored = true,
            tags = listOf("Web + API", "OpenAI-kompatibel")
        ),
        CatalogModelEntry(
            id = "curated_duck_ai_web",
            title = "Duck.ai (Anonymes Web-Portal)",
            providerName = "DuckDuckGo",
            description = "Datenschutzfreundlicher Web-Chat ohne Konto direkt im WebView-Controller mit JS-Brücke.",
            webUrl = "https://duck.ai",
            requiresApiKey = false,
            isFreeTier = true,
            isUncensored = false,
            tags = listOf("Web-Portal", "Ohne Konto")
        )
    )

    suspend fun probeCatalogEntry(
        entry: CatalogModelEntry,
        apiKey: String = ""
    ): EndpointProbeState.Checked = withContext(Dispatchers.IO) {
        if (entry.apiBaseUrl.isNotBlank()) {
            val validation = UrlValidator.validateApiBaseUrl(entry.apiBaseUrl, allowLocalHttp = false)
            if (validation is UrlValidationResult.Invalid) {
                return@withContext EndpointProbeState.Checked(
                    isReachable = false,
                    httpCode = 0,
                    latencyMs = 0L,
                    authRequired = entry.requiresApiKey,
                    summary = validation.errorMessage
                )
            }
            val base = (validation as UrlValidationResult.Valid).normalizedUrl
            val probeUrl = if (base.contains("text.pollinations.ai", ignoreCase = true)) {
                "https://text.pollinations.ai/models"
            } else {
                "$base/models"
            }
            val reqBuilder = Request.Builder()
                .url(probeUrl)
                .get()
                .addHeader("Accept", "application/json")
            if (apiKey.isNotBlank()) {
                reqBuilder.addHeader("Authorization", "Bearer ${apiKey.trim()}")
            }

            val startNs = System.nanoTime()
            return@withContext try {
                client.newCall(reqBuilder.build()).execute().use { res ->
                    val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                    val code = res.code
                    val raw = res.body?.string().orEmpty()
                    when {
                        res.isSuccessful -> {
                            val count = countModelsInPayload(raw)
                            val detail = if (count > 0) " · $count Modelle" else ""
                            EndpointProbeState.Checked(
                                isReachable = true,
                                httpCode = code,
                                latencyMs = latencyMs,
                                authRequired = false,
                                modelsCount = count.takeIf { it > 0 },
                                summary = "Online (HTTP $code · ${latencyMs}ms$detail)"
                            )
                        }
                        code == 401 || code == 403 -> {
                            EndpointProbeState.Checked(
                                isReachable = true,
                                httpCode = code,
                                latencyMs = latencyMs,
                                authRequired = true,
                                summary = "Erreichbar (HTTP $code · ${latencyMs}ms · API-Key nötig)"
                            )
                        }
                        else -> {
                            EndpointProbeState.Checked(
                                isReachable = false,
                                httpCode = code,
                                latencyMs = latencyMs,
                                authRequired = entry.requiresApiKey,
                                summary = "HTTP $code (${latencyMs}ms)"
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                EndpointProbeState.Checked(
                    isReachable = false,
                    httpCode = 0,
                    latencyMs = latencyMs,
                    authRequired = entry.requiresApiKey,
                    summary = e.localizedMessage?.take(72) ?: "Verbindungsfehler"
                )
            }
        }

        if (entry.webUrl.isNotBlank()) {
            val validation = UrlValidator.validateWebUrl(entry.webUrl, allowLocalHttp = false)
            if (validation is UrlValidationResult.Invalid) {
                return@withContext EndpointProbeState.Checked(
                    isReachable = false,
                    httpCode = 0,
                    latencyMs = 0L,
                    authRequired = false,
                    summary = validation.errorMessage
                )
            }
            val req = Request.Builder()
                .url((validation as UrlValidationResult.Valid).normalizedUrl)
                .get()
                .addHeader("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36")
                .build()
            val startNs = System.nanoTime()
            return@withContext try {
                client.newCall(req).execute().use { res ->
                    val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                    val code = res.code
                    val ok = code in 200..399 || code == 403
                    EndpointProbeState.Checked(
                        isReachable = ok,
                        httpCode = code,
                        latencyMs = latencyMs,
                        authRequired = false,
                        summary = if (ok) {
                            "Portal online (HTTP $code · ${latencyMs}ms)"
                        } else {
                            "Portal HTTP $code (${latencyMs}ms)"
                        }
                    )
                }
            } catch (e: Exception) {
                val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                EndpointProbeState.Checked(
                    isReachable = false,
                    httpCode = 0,
                    latencyMs = latencyMs,
                    authRequired = false,
                    summary = e.localizedMessage?.take(72) ?: "Portal nicht erreichbar"
                )
            }
        }

        EndpointProbeState.Checked(
            isReachable = false,
            httpCode = 0,
            latencyMs = 0L,
            authRequired = false,
            summary = "Keine Ziel-URL hinterlegt"
        )
    }

    internal fun countModelsInPayload(rawJson: String): Int {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return 0
        return runCatching {
            when {
                trimmed.startsWith("[") -> {
                    val type = Types.newParameterizedType(List::class.java, Any::class.java)
                    val list = moshi.adapter<List<Any?>>(type).fromJson(trimmed)
                    list?.size ?: 0
                }
                trimmed.startsWith("{") -> {
                    val type = Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
                    val map = moshi.adapter<Map<String, Any?>>(type).fromJson(trimmed) ?: return@runCatching 0
                    val data = map["data"] as? List<*> ?: map["models"] as? List<*>
                    data?.size ?: 0
                }
                else -> 0
            }
        }.getOrDefault(0)
    }

    suspend fun fetchLiveUncensoredModels(): LiveCatalogFetchResult = withContext(Dispatchers.IO) {
        try {
            coroutineScope {
                val openRouterDeferred = async { fetchOpenRouterPublicModels() }
                val pollinationsDeferred = async { fetchPollinationsPublicModels() }

                val openRouterList = openRouterDeferred.await()
                val pollinationsList = pollinationsDeferred.await()

                val combined = (pollinationsList + openRouterList)
                if (combined.isEmpty()) {
                    LiveCatalogFetchResult.Error(
                        "Keine Live-Modelle empfangen. Bitte Internetverbindung prüfen."
                    )
                } else {
                    LiveCatalogFetchResult.Success(
                        entries = combined,
                        openRouterCount = openRouterList.size,
                        pollinationsCount = pollinationsList.size
                    )
                }
            }
        } catch (e: Exception) {
            LiveCatalogFetchResult.Error(
                e.localizedMessage ?: "Fehler beim Abrufen der Live-Modelle."
            )
        }
    }

    private fun fetchOpenRouterPublicModels(): List<CatalogModelEntry> {
        val req = Request.Builder()
            .url("https://openrouter.ai/api/v1/models")
            .get()
            .build()

        return runCatching {
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use emptyList()
                val body = res.body?.string().orEmpty()
                val root = JSONObject(body)
                val data = root.optJSONArray("data") ?: return@use emptyList()

                val priorityRegex = Regex(
                    "dolphin|venice|uncensored|abliterated|euryale|cydonia|mythomax|hermes|l3-.*-rp",
                    RegexOption.IGNORE_CASE
                )
                val results = mutableListOf<CatalogModelEntry>()

                for (i in 0 until data.length()) {
                    val obj = data.optJSONObject(i) ?: continue
                    val id = obj.optString("id")
                    if (id.isBlank()) continue
                    val name = obj.optString("name", id)
                    val desc = obj.optString("description", "")
                    val contextLen = obj.optInt("context_length", 0).takeIf { it > 0 }
                    val pricing = obj.optJSONObject("pricing")
                    val promptPrice = pricing?.optString("prompt", "") ?: ""
                    val isFree = id.endsWith(":free") || promptPrice == "0" || promptPrice == "0.0"

                    val matchesUncensored = priorityRegex.containsMatchIn(id) ||
                        priorityRegex.containsMatchIn(name) ||
                        priorityRegex.containsMatchIn(desc)

                    if (matchesUncensored || isFree) {
                        val tags = buildList {
                            add("OpenRouter")
                            if (matchesUncensored) add("Filterlos / RP")
                            if (isFree) add("Free-Tier")
                            if (contextLen != null) add("${contextLen / 1000}k Ctx")
                        }
                        results.add(
                            CatalogModelEntry(
                                id = "live_or_$id",
                                title = name,
                                providerName = "OpenRouter",
                                description = desc.ifBlank { "Live über OpenRouter abrufbares Modell ($id)." }
                                    .take(180),
                                apiBaseUrl = "https://openrouter.ai/api/v1",
                                modelId = id,
                                requiresApiKey = true,
                                isFreeTier = isFree,
                                isUncensored = matchesUncensored,
                                isLiveDiscovered = true,
                                contextLength = contextLen,
                                tags = tags
                            )
                        )
                    }
                }

                results
                    .sortedWith(
                        compareByDescending<CatalogModelEntry> { it.isUncensored && it.isFreeTier }
                            .thenByDescending { it.isUncensored }
                            .thenByDescending { it.isFreeTier }
                            .thenBy { it.title }
                    )
                    .take(80)
            }
        }.getOrDefault(emptyList())
    }

    private fun fetchPollinationsPublicModels(): List<CatalogModelEntry> {
        val req = Request.Builder()
            .url("https://text.pollinations.ai/models")
            .get()
            .build()

        return runCatching {
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use emptyList()
                val raw = res.body?.string()?.trim().orEmpty()
                val arr = when {
                    raw.startsWith("[") -> JSONArray(raw)
                    raw.startsWith("{") -> JSONObject(raw).optJSONArray("data") ?: JSONArray()
                    else -> JSONArray()
                }
                buildList {
                    for (i in 0 until arr.length()) {
                        val item = arr.opt(i)
                        val id: String
                        val desc: String
                        val uncensored: Boolean
                        when (item) {
                            is JSONObject -> {
                                id = item.optString("name").ifBlank { item.optString("id") }
                                desc = item.optString("description", "Pollinations Live-Modell ohne API-Schlüssel.")
                                uncensored = item.optBoolean("uncensored", false) ||
                                    id.contains("mistral", true) ||
                                    id.contains("dolphin", true) ||
                                    id.contains("evil", true)
                            }
                            is String -> {
                                id = item
                                desc = "Pollinations Live-Modell ohne API-Schlüssel."
                                uncensored = id.contains("mistral", true) || id.contains("dolphin", true)
                            }
                            else -> continue
                        }
                        if (id.isNotBlank()) {
                            add(
                                CatalogModelEntry(
                                    id = "live_poll_$id",
                                    title = "Pollinations: $id",
                                    providerName = "Pollinations.ai",
                                    description = desc.take(160),
                                    apiBaseUrl = "https://text.pollinations.ai/v1",
                                    modelId = id,
                                    requiresApiKey = false,
                                    isFreeTier = true,
                                    isUncensored = uncensored,
                                    isLiveDiscovered = true,
                                    tags = buildList {
                                        add("Ohne API-Key")
                                        add("Kostenlos")
                                        if (uncensored) add("Filterarm")
                                    }
                                )
                            )
                        }
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    companion object {
        private val moshi: Moshi = Moshi.Builder()
            .addLast(KotlinJsonAdapterFactory())
            .build()
        private val listType = Types.newParameterizedType(List::class.java, CatalogModelEntry::class.java)
        private val listAdapter = moshi.adapter<List<CatalogModelEntry>>(listType)

        fun serializeEntries(entries: List<CatalogModelEntry>): String {
            return runCatching { listAdapter.toJson(entries) }.getOrDefault("")
        }

        fun deserializeEntries(json: String): List<CatalogModelEntry> {
            if (json.isBlank()) return emptyList()
            return runCatching { listAdapter.fromJson(json).orEmpty() }.getOrDefault(emptyList())
        }
    }
}

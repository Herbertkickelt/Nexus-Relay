package com.example.data.catalog

import com.example.data.local.CatalogCacheEntity
import com.example.data.remote.OpenAiApiClient
import com.example.security.UrlValidationResult
import com.example.security.UrlValidator
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

enum class CatalogCategory(val label: String) {
    ALL("Alle"),
    UNCENSORED("Filterlos / Abliterated"),
    KEYLESS("Sofort ohne Key"),
    PRIVACY_TEE("TEE / E2EE / Zero-Log"),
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
    val tags: List<String> = emptyList(),
    val privacyTier: String = "",
    val verifiedDate: String = "",
    val supportsModelsEndpoint: Boolean = true,
    @Transient val lastProbe: EndpointProbeState.Checked? = null
)

sealed interface LiveCatalogFetchResult {
    data class Success(
        val entries: List<CatalogModelEntry>,
        val openRouterCount: Int,
        val pollinationsCount: Int,
        val sourceCounts: Map<String, Int> = emptyMap()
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
        val summary: String,
        val checkedAt: Long = System.currentTimeMillis()
    ) : EndpointProbeState
}

class ModelCatalogService {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .addNetworkInterceptor { chain ->
            val request = chain.request()
            val url = request.url
            if (url.scheme == "http" && !UrlValidator.isLocalOrLanHost(url.host)) {
                throw IOException("Unsichere HTTP-Weiterleitung auf öffentlichen Host blockiert: ${url.host}")
            }
            chain.proceed(request)
        }
        .build()

    fun getCuratedEntries(): List<CatalogModelEntry> = listOf(
        // --- Sofort ohne API-Key (live geprüft: HTTP 200) ---
        CatalogModelEntry(
            id = "curated_pollinations_openai",
            title = "Pollinations OpenAI (Sofort ohne Key)",
            providerName = "Pollinations.ai",
            description = "Einziger live bestätigter keyless OpenAI-kompatibler /v1/chat/completions-Endpunkt (HTTP 200). Hinweis: Ohne Key ca. 1 Anfrage / 45s pro IP.",
            apiBaseUrl = "https://text.pollinations.ai/v1",
            modelId = "openai",
            requiresApiKey = false,
            isFreeTier = true,
            isUncensored = false,
            privacyTier = PRIVACY_KEYLESS,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("Ohne API-Key", "Sofort nutzbar", "HTTP 200 OK")
        ),
        CatalogModelEntry(
            id = "curated_pollinations_gen_rp",
            title = "Pollinations Gen: Humanish Roleplay 8B",
            providerName = "Pollinations Gen",
            description = "Community-Roleplay-Modell (Llama 3.1 8B) aus dem live geprüften gen.pollinations.ai/v1/models-Katalog.",
            apiBaseUrl = "https://gen.pollinations.ai/v1",
            modelId = "community/tomdacatto/Humanish-Roleplay-Llama-3.1-8B",
            requiresApiKey = true,
            isUncensored = true,
            contextLength = 32768,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("Roleplay", "Llama 3.1", "Pollinations Gen")
        ),

        // --- OpenUncensored (68 Modelle live, 46 filterlos/abliterated) ---
        CatalogModelEntry(
            id = "curated_openuncensored_qwen4",
            title = "OpenUncensored Qwen4 35B A3B",
            providerName = "OpenUncensored",
            description = "Spezialisiertes unzensiertes Gateway (46+ abliterated/heretic Modelle, 1M Kontext). Direkt als Web-Portal und API nutzbar.",
            apiBaseUrl = "https://api.openuncensored.com/v1",
            modelId = "qwen4-35b-a3b-uncensored",
            webUrl = "https://openuncensored.com",
            requiresApiKey = true,
            isUncensored = true,
            contextLength = 1_000_000,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("Filterlos", "1M Ctx", "Web + API")
        ),
        CatalogModelEntry(
            id = "curated_openuncensored_ds_v41",
            title = "OpenUncensored DeepSeek V4.1 Flash",
            providerName = "OpenUncensored",
            description = "Abliteriertes DeepSeek-V4.1-Flash-1214 mit 1M Kontextfenster für schnelles Reasoning ohne künstliche Refusals.",
            apiBaseUrl = "https://api.openuncensored.com/v1",
            modelId = "deepseek-v4.1-flash-1214-uncensored",
            webUrl = "https://openuncensored.com",
            requiresApiKey = true,
            isUncensored = true,
            contextLength = 1_000_000,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("Abliterated", "DeepSeek", "1M Ctx")
        ),
        CatalogModelEntry(
            id = "curated_openuncensored_glm53",
            title = "OpenUncensored GLM 5.3 Flash Apex",
            providerName = "OpenUncensored",
            description = "Abliterierte Apex-Variante von GLM 5.3 Flash mit 1M Kontext für lange Dokumente und freie Analyse.",
            apiBaseUrl = "https://api.openuncensored.com/v1",
            modelId = "glm-5.3-flash-apex-abliterated",
            requiresApiKey = true,
            isUncensored = true,
            contextLength = 1_000_000,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("Abliterated", "GLM 5.3", "1M Ctx")
        ),
        CatalogModelEntry(
            id = "curated_openuncensored_kimi",
            title = "OpenUncensored Kimi K3.1 Pro",
            providerName = "OpenUncensored",
            description = "Unzensierte Pro-Variante mit 1M Kontext für Coding, Recherche und komplexe Dialoge.",
            apiBaseUrl = "https://api.openuncensored.com/v1",
            modelId = "kimi-k3.1-pro-uncensored",
            requiresApiKey = true,
            isUncensored = true,
            contextLength = 1_000_000,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("Filterlos", "Kimi", "1M Ctx")
        ),
        CatalogModelEntry(
            id = "curated_openuncensored_ablit_large",
            title = "Abliterated Large v2",
            providerName = "OpenUncensored",
            description = "Großes Flaggschiff-Modell mit chirurgischer Abliteration (Refusal-Vektoren entfernt, 1M Kontext).",
            apiBaseUrl = "https://api.openuncensored.com/v1",
            modelId = "abliterated-large-v2",
            requiresApiKey = true,
            isUncensored = true,
            contextLength = 1_000_000,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("Abliterated", "1M Ctx", "Flaggschiff")
        ),
        CatalogModelEntry(
            id = "curated_openuncensored_gemma4",
            title = "Gemma 4 31B Heretic Uncensored",
            providerName = "OpenUncensored",
            description = "Per Heretic-Methode entfiltertes Gemma 4 31B mit 262k Kontextfenster.",
            apiBaseUrl = "https://api.openuncensored.com/v1",
            modelId = "gemma-4-31b-gembrain-uncensored-heretic",
            requiresApiKey = true,
            isUncensored = true,
            contextLength = 262_144,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("Heretic", "Gemma 4", "262k Ctx")
        ),

        // --- Venice.ai (144 Modelle live, Zero-Log & E2EE) ---
        CatalogModelEntry(
            id = "curated_venice_uncensored_12",
            title = "Venice Uncensored 1.2",
            providerName = "Venice.ai",
            description = "Offizielles Flaggschiff mit Trait \"most_uncensored\". Keine Prompt-Speicherung (Zero-Log). Web-Chat & API.",
            apiBaseUrl = "https://api.venice.ai/api/v1",
            modelId = "venice-uncensored-1-2",
            webUrl = "https://venice.ai/chat",
            requiresApiKey = true,
            isUncensored = true,
            contextLength = 128_000,
            privacyTier = PRIVACY_ZERO_LOG,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("Zero-Log", "Most Uncensored", "Web + API")
        ),
        CatalogModelEntry(
            id = "curated_venice_rp",
            title = "Venice Uncensored Role-Play",
            providerName = "Venice.ai",
            description = "Auf kreatives Schreiben und Rollenspiel abgestimmte Venice-Variante ohne Prompt-Logging.",
            apiBaseUrl = "https://api.venice.ai/api/v1",
            modelId = "venice-uncensored-role-play",
            webUrl = "https://venice.ai/chat",
            requiresApiKey = true,
            isUncensored = true,
            contextLength = 128_000,
            privacyTier = PRIVACY_ZERO_LOG,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("Zero-Log", "Roleplay", "128k Ctx")
        ),
        CatalogModelEntry(
            id = "curated_venice_ds_v41",
            title = "Venice DeepSeek V4.1 Flash Uncensored",
            providerName = "Venice.ai",
            description = "Venice-Standardmodell (default) mit 1M Kontext und privater Inferenz.",
            apiBaseUrl = "https://api.venice.ai/api/v1",
            modelId = "deepseek-v4-1-flash-1017-uncensored",
            requiresApiKey = true,
            isUncensored = true,
            contextLength = 1_000_000,
            privacyTier = PRIVACY_ZERO_LOG,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("Zero-Log", "DeepSeek", "1M Ctx")
        ),
        CatalogModelEntry(
            id = "curated_venice_e2ee_ds",
            title = "Venice E2EE DeepSeek V4.1 Abliterated",
            providerName = "Venice.ai",
            description = "Ende-zu-Ende-verschlüsselte Inferenz (E2EE) eines abliterierten DeepSeek-Modells mit 1M Kontext.",
            apiBaseUrl = "https://api.venice.ai/api/v1",
            modelId = "e2ee-deepseek-v4-1-flash-1017-abliterated",
            requiresApiKey = true,
            isUncensored = true,
            contextLength = 1_000_000,
            privacyTier = PRIVACY_E2EE,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("E2EE", "Abliterated", "1M Ctx")
        ),
        CatalogModelEntry(
            id = "curated_venice_e2ee_gemma",
            title = "Venice E2EE Gemma 4 26B Uncensored",
            providerName = "Venice.ai",
            description = "Ende-zu-Ende-verschlüsseltes Gemma 4 26B A4B ohne Zensurfilter (64k Kontext).",
            apiBaseUrl = "https://api.venice.ai/api/v1",
            modelId = "e2ee-gemma-4-26b-a4b-uncensored-p",
            requiresApiKey = true,
            isUncensored = true,
            contextLength = 64_000,
            privacyTier = PRIVACY_E2EE,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("E2EE", "Gemma 4", "64k Ctx")
        ),

        // --- Chutes.ai (TEE Confidential Compute, live geprüft) ---
        CatalogModelEntry(
            id = "curated_chutes_ds_tee",
            title = "Chutes DeepSeek V4.1 Flash (TEE)",
            providerName = "Chutes.ai",
            description = "In Hardware-Enklave (Confidential Compute / TEE) ausgeführtes unzensiertes DeepSeek-Modell mit 1M Kontext.",
            apiBaseUrl = "https://llm.chutes.ai/v1",
            modelId = "dealignai/DeepSeek-V4.1-Flash-1214-UNCENSORED-TEE",
            webUrl = "https://chutes.ai",
            requiresApiKey = true,
            isUncensored = true,
            contextLength = 1_048_576,
            privacyTier = PRIVACY_TEE,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("TEE", "DeepSeek", "1M Ctx")
        ),
        CatalogModelEntry(
            id = "curated_chutes_glm_tee",
            title = "Chutes GLM 5.3 Flash (TEE)",
            providerName = "Chutes.ai",
            description = "Unzensiertes GLM 5.3 Flash in geschützter TEE-Umgebung (1M Kontext).",
            apiBaseUrl = "https://llm.chutes.ai/v1",
            modelId = "dealignai/GLM-5.3-Flash-UNCENSORED-TEE",
            webUrl = "https://chutes.ai",
            requiresApiKey = true,
            isUncensored = true,
            contextLength = 1_048_576,
            privacyTier = PRIVACY_TEE,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("TEE", "GLM 5.3", "1M Ctx")
        ),
        CatalogModelEntry(
            id = "curated_chutes_qwen_tee",
            title = "Chutes Qwen3.8 27B Uncensored (TEE)",
            providerName = "Chutes.ai",
            description = "Schnelles 27B-Modell ohne Refusal-Filter in Confidential Compute (262k Kontext).",
            apiBaseUrl = "https://llm.chutes.ai/v1",
            modelId = "orcarouter/Qwen3.8-27B-Uncensored-TEE",
            requiresApiKey = true,
            isUncensored = true,
            contextLength = 262_144,
            privacyTier = PRIVACY_TEE,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("TEE", "Qwen", "262k Ctx")
        ),
        CatalogModelEntry(
            id = "curated_chutes_gemma_tee",
            title = "Chutes Gemma 4 31B Heretic (TEE)",
            providerName = "Chutes.ai",
            description = "Heretic-entfiltertes Gemma 4 31B in hardware-geschützter TEE-Enklave.",
            apiBaseUrl = "https://llm.chutes.ai/v1",
            modelId = "coder3101/gemma-4-31B-it-heretic-TEE",
            requiresApiKey = true,
            isUncensored = true,
            contextLength = 131_072,
            privacyTier = PRIVACY_TEE,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("TEE", "Heretic", "131k Ctx")
        ),

        // --- NanoGPT (588 Modelle live, 67+ filterlos) ---
        CatalogModelEntry(
            id = "curated_nanogpt_qwen4",
            title = "NanoGPT Qwen4 35B Uncensored",
            providerName = "NanoGPT",
            description = "Pay-per-Prompt-Gateway ohne Abo-Zwang mit 67+ filterlosen/abliterierten Live-Modellen.",
            apiBaseUrl = "https://nano-gpt.com/api/v1",
            modelId = "qwen/qwen4-35b-a3b-uncensored",
            webUrl = "https://nano-gpt.com",
            requiresApiKey = true,
            isUncensored = true,
            privacyTier = PRIVACY_ZERO_LOG,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("Pay-per-Prompt", "Filterlos", "Web + API")
        ),
        CatalogModelEntry(
            id = "curated_nanogpt_ds_ablit",
            title = "NanoGPT DeepSeek V4.1 Abliterated",
            providerName = "NanoGPT",
            description = "Abliteriertes DeepSeek-V4.1-Flash über die OpenAI-kompatible NanoGPT-API.",
            apiBaseUrl = "https://nano-gpt.com/api/v1",
            modelId = "deepseek/deepseek-v4.1-flash-abliterated",
            webUrl = "https://nano-gpt.com",
            requiresApiKey = true,
            isUncensored = true,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("Abliterated", "DeepSeek", "NanoGPT")
        ),
        CatalogModelEntry(
            id = "curated_nanogpt_glm53",
            title = "NanoGPT GLM 5.3 Flash Apex Abliterated",
            providerName = "NanoGPT",
            description = "Starkes abliteriertes GLM-Modell auf Abruf über NanoGPT (588 Modelle gesamt).",
            apiBaseUrl = "https://nano-gpt.com/api/v1",
            modelId = "z-ai/glm-5.3-flash-apex-abliterated",
            requiresApiKey = true,
            isUncensored = true,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("Abliterated", "GLM 5.3", "NanoGPT")
        ),

        // --- Featherless.ai (live geprüft) ---
        CatalogModelEntry(
            id = "curated_featherless_dolphin",
            title = "Featherless Dolphin Mistral 24B Venice",
            providerName = "Featherless.ai",
            description = "Gemeinschaftliches Refusal-Free Fine-Tune von Dolphin & Venice über Featherless API.",
            apiBaseUrl = "https://api.featherless.ai/v1",
            modelId = "dphn/Dolphin-Mistral-24B-Venice-Edition",
            webUrl = "https://featherless.ai",
            requiresApiKey = true,
            isUncensored = true,
            contextLength = 32_768,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("Dolphin", "Open-Weights", "Web + API")
        ),
        CatalogModelEntry(
            id = "curated_featherless_muse",
            title = "Featherless Muse Glimmer 1.5 30B",
            providerName = "Featherless.ai",
            description = "Unzensiertes 30B-Modell von OpenUncensored auf Featherless mit 131k Kontextfenster.",
            apiBaseUrl = "https://api.featherless.ai/v1",
            modelId = "OpenUncensored/Muse-Glimmer-1.5-30B-Uncensored",
            webUrl = "https://featherless.ai",
            requiresApiKey = true,
            isUncensored = true,
            contextLength = 131_072,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("Filterlos", "30B", "131k Ctx")
        ),

        // --- OpenRouter (479 Modelle live) ---
        CatalogModelEntry(
            id = "curated_openrouter_dolphin_venice",
            title = "Dolphin Mistral 24B Venice",
            providerName = "OpenRouter",
            description = "Live geprüfte Paid-ID (alter :free-Slug wurde entfernt). Refusal-Free Fine-Tune mit 128k Kontext.",
            apiBaseUrl = "https://openrouter.ai/api/v1",
            modelId = "cognitivecomputations/dolphin-mistral-24b-venice-edition",
            requiresApiKey = true,
            isUncensored = true,
            contextLength = 128_000,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("Dolphin", "OpenRouter", "128k Ctx")
        ),
        CatalogModelEntry(
            id = "curated_openrouter_cydonia",
            title = "TheDrummer Cydonia 24B v4.1",
            providerName = "OpenRouter",
            description = "Beliebtes kreatives / filterarmes Fine-Tune mit 131k Kontext auf OpenRouter.",
            apiBaseUrl = "https://openrouter.ai/api/v1",
            modelId = "thedrummer/cydonia-24b-v4.1",
            requiresApiKey = true,
            isUncensored = true,
            contextLength = 131_072,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("Roleplay", "OpenRouter", "131k Ctx")
        ),
        CatalogModelEntry(
            id = "curated_openrouter_hermes4",
            title = "NousResearch Hermes 4 405B",
            providerName = "OpenRouter",
            description = "Großes, instruktionstreues Open-Weights-Modell ohne künstliche Moralisierungen (131k Kontext).",
            apiBaseUrl = "https://openrouter.ai/api/v1",
            modelId = "nousresearch/hermes-4-405b",
            requiresApiKey = true,
            isUncensored = true,
            contextLength = 131_072,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("Hermes", "405B", "OpenRouter")
        ),

        // --- HuggingFace Router (109 Modelle live) ---
        CatalogModelEntry(
            id = "curated_hf_dolphin_venice",
            title = "Dolphin Mistral 24B Venice (HF)",
            providerName = "HuggingFace Router",
            description = "Direkt im live geprüften HuggingFace-Router-Katalog gelistetes Refusal-Free Open-Weights-Modell.",
            apiBaseUrl = "https://router.huggingface.co/v1",
            modelId = "dphn/Dolphin-Mistral-24B-Venice-Edition",
            requiresApiKey = true,
            isUncensored = true,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("Dolphin", "Open-Weights", "HF Router")
        ),
        CatalogModelEntry(
            id = "curated_hf_hermes4",
            title = "Hermes 4 405B (HF)",
            providerName = "HuggingFace Router",
            description = "Live verfügbares 405B-Modell von NousResearch über router.huggingface.co.",
            apiBaseUrl = "https://router.huggingface.co/v1",
            modelId = "NousResearch/Hermes-4-405B",
            requiresApiKey = true,
            isUncensored = true,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("Hermes", "405B", "HF Router")
        ),
        CatalogModelEntry(
            id = "curated_hf_mythomax",
            title = "MythoMax L2 13B (HF)",
            providerName = "HuggingFace Router",
            description = "Klassischer filterarmer Rollenspiel- & Story-Klassiker von Gryphe über HuggingFace Router.",
            apiBaseUrl = "https://router.huggingface.co/v1",
            modelId = "Gryphe/MythoMax-L2-13b",
            requiresApiKey = true,
            isUncensored = true,
            contextLength = 4096,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("Roleplay", "13B", "HF Router")
        ),

        // --- Spezialisierte Gateways (Key nötig, live erreichbar) ---
        CatalogModelEntry(
            id = "curated_uncensored_ai_v3",
            title = "Uncensored AI (v3 + Web)",
            providerName = "uncensored.ai",
            description = "Ungefilterter Chat-Dienst. Per API über uncensored.chat (HTTP 401 mit Auth) oder direkt im Web über uncensored.ai (HTTP 200).",
            apiBaseUrl = "https://uncensored.chat/api/v1",
            modelId = "uncensored-v3",
            webUrl = "https://uncensored.ai",
            requiresApiKey = true,
            isUncensored = true,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("uncensored.ai", "Web + API", "Filterlos")
        ),
        CatalogModelEntry(
            id = "curated_nofilter_gpt",
            title = "NoFilterGPT (Web + API)",
            providerName = "nofilter.ai",
            description = "Filterloser Chat (POST /chat/completions HTTP 401 Auth; kein öffentliches /models) & schnelles Web-Portal nofiltergpt.com (HTTP 200).",
            apiBaseUrl = "https://api.nofiltergpt.com/v1",
            modelId = "nofilter-large",
            webUrl = "https://nofiltergpt.com",
            requiresApiKey = true,
            isUncensored = true,
            supportsModelsEndpoint = false,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("nofilter.ai", "Web + API", "Kein /models")
        ),
        CatalogModelEntry(
            id = "curated_cleus_ai",
            title = "Cleus AI Gateway (Web + API)",
            providerName = "Cleus.ai",
            description = "OpenAI-kompatibler Endpunkt (HTTP 401 Auth) und Web-Portal cleus.ai (HTTP 200).",
            apiBaseUrl = "https://api.cleus.ai/v1",
            modelId = "cleus-uncensored",
            webUrl = "https://cleus.ai",
            requiresApiKey = true,
            isUncensored = true,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("Web + API", "OpenAI-kompatibel")
        ),
        CatalogModelEntry(
            id = "curated_arliai",
            title = "ArliAI Gateway (Web + API)",
            providerName = "ArliAI",
            description = "Spezialisierter RP- & Uncensored-API-Anbieter (HTTP 401 mit Auth). Modellliste nach API-Key-Eingabe live abrufbar.",
            apiBaseUrl = "https://api.arliai.com/v1",
            modelId = "",
            webUrl = "https://www.arliai.com",
            requiresApiKey = true,
            isUncensored = true,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("Web + API", "Modell per Key")
        ),

        // --- Geprüfte HTTP-200 Web-Portale ---
        CatalogModelEntry(
            id = "curated_nofilter_web",
            title = "nofilter.ai Portal",
            providerName = "nofilter.ai",
            description = "Geprüftes Web-Portal (HTTP 200) für direkten Browser- & unsichtbaren Headless-WebView-Chat.",
            webUrl = "https://nofilter.ai",
            requiresApiKey = false,
            isFreeTier = true,
            isUncensored = true,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("Web-Portal", "HTTP 200 OK")
        ),
        CatalogModelEntry(
            id = "curated_uncensored_chat_web",
            title = "uncensored.chat Portal",
            providerName = "uncensored.chat",
            description = "Geprüfte Weboberfläche (HTTP 200) von uncensored.chat mit automatischer DOM-Steuerung.",
            webUrl = "https://uncensored.chat",
            requiresApiKey = false,
            isUncensored = true,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("Web-Portal", "HTTP 200 OK")
        ),
        CatalogModelEntry(
            id = "curated_spicychat_web",
            title = "SpicyChat.ai (Charaktere & RP)",
            providerName = "SpicyChat",
            description = "Geprüftes Roleplay-Web-Portal (HTTP 200) für freie Dialoge und Charaktere im WebView.",
            webUrl = "https://spicychat.ai",
            requiresApiKey = false,
            isFreeTier = true,
            isUncensored = true,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("Web-Portal", "Roleplay", "HTTP 200 OK")
        ),
        CatalogModelEntry(
            id = "curated_chub_web",
            title = "Chub.ai Portal",
            providerName = "Chub.ai",
            description = "Geprüftes Character- & Uncensored-RP-Portal (HTTP 200) für direkte Web-Nutzung.",
            webUrl = "https://chub.ai",
            requiresApiKey = false,
            isFreeTier = true,
            isUncensored = true,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("Web-Portal", "Roleplay", "HTTP 200 OK")
        ),
        CatalogModelEntry(
            id = "curated_huggingchat_web",
            title = "HuggingChat (Open-Weights Web)",
            providerName = "HuggingFace",
            description = "Geprüftes Open-Weights-Portal (HTTP 200) mit wechselnden freien Community-Modellen.",
            webUrl = "https://huggingface.co/chat",
            requiresApiKey = false,
            isFreeTier = true,
            isUncensored = false,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("Web-Portal", "Open-Weights", "HTTP 200 OK")
        ),
        CatalogModelEntry(
            id = "curated_deepai_web",
            title = "DeepAI Chat",
            providerName = "DeepAI",
            description = "Schnelles geprüftes Web-Portal (HTTP 200, ~25ms) ohne Anmeldezwang für den Basis-Chat.",
            webUrl = "https://deepai.org/chat",
            requiresApiKey = false,
            isFreeTier = true,
            isUncensored = false,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("Web-Portal", "Ohne Konto", "HTTP 200 OK")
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
            privacyTier = PRIVACY_ZERO_LOG,
            verifiedDate = VERIFIED_DATE,
            tags = listOf("Zero-Log", "Web-Portal", "Ohne Konto")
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

            if (!entry.supportsModelsEndpoint) {
                return@withContext probeChatEndpointMinimal(base, entry, apiKey)
            }

            val probeUrl = when {
                base.contains("text.pollinations.ai", ignoreCase = true) ->
                    "https://text.pollinations.ai/models"
                base.contains("anthropic.com", ignoreCase = true) ->
                    OpenAiApiClient.normalizeAnthropicRoot(base) + "/v1/models"
                base.contains(":11434") ->
                    OpenAiApiClient.normalizeOllamaRoot(base) + "/api/tags"
                else -> "${base.removeSuffix("/chat/completions")}/models"
            }
            val reqBuilder = Request.Builder()
                .url(probeUrl)
                .get()
                .addHeader("Accept", "application/json")
            if (base.contains("anthropic.com", ignoreCase = true)) {
                reqBuilder.addHeader("anthropic-version", "2023-06-01")
                if (apiKey.isNotBlank()) {
                    reqBuilder.addHeader("x-api-key", apiKey.trim())
                }
            } else if (apiKey.isNotBlank()) {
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
                        code == 401 || code == 402 || code == 403 -> {
                            val hint = if (code == 402) "API-Key / Guthaben nötig" else "API-Key nötig"
                            EndpointProbeState.Checked(
                                isReachable = true,
                                httpCode = code,
                                latencyMs = latencyMs,
                                authRequired = true,
                                summary = "Erreichbar (HTTP $code · ${latencyMs}ms · $hint)"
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

    private fun probeChatEndpointMinimal(
        base: String,
        entry: CatalogModelEntry,
        apiKey: String
    ): EndpointProbeState.Checked {
        val chatUrl = if (base.endsWith("/chat/completions")) base else "$base/chat/completions"
        val payload = anyJsonAdapter.toJson(
            mapOf(
                "model" to entry.modelId.ifBlank { "default" },
                "messages" to listOf(mapOf("role" to "user", "content" to "ping")),
                "max_tokens" to 1
            )
        )
        val reqBuilder = Request.Builder()
            .url(chatUrl)
            .post(payload.toRequestBody("application/json".toMediaType()))
            .addHeader("Accept", "application/json")
        if (apiKey.isNotBlank()) {
            reqBuilder.addHeader("Authorization", "Bearer ${apiKey.trim()}")
        }
        val startNs = System.nanoTime()
        return try {
            client.newCall(reqBuilder.build()).execute().use { res ->
                val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                val code = res.code
                when {
                    res.isSuccessful -> EndpointProbeState.Checked(
                        isReachable = true,
                        httpCode = code,
                        latencyMs = latencyMs,
                        authRequired = false,
                        summary = "Chat-API online (HTTP $code · ${latencyMs}ms)"
                    )
                    code == 401 || code == 402 || code == 403 -> EndpointProbeState.Checked(
                        isReachable = true,
                        httpCode = code,
                        latencyMs = latencyMs,
                        authRequired = true,
                        summary = "Chat-API erreichbar (HTTP $code · ${latencyMs}ms · API-Key nötig)"
                    )
                    else -> EndpointProbeState.Checked(
                        isReachable = false,
                        httpCode = code,
                        latencyMs = latencyMs,
                        authRequired = entry.requiresApiKey,
                        summary = "Chat-API HTTP $code (${latencyMs}ms)"
                    )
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

    internal fun countModelsInPayload(rawJson: String): Int {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return 0
        return runCatching {
            when (val parsed = anyJsonAdapter.fromJson(trimmed)) {
                is List<*> -> parsed.size
                is Map<*, *> -> {
                    (parsed["data"] as? List<*>)?.size
                        ?: (parsed["models"] as? List<*>)?.size
                        ?: 0
                }
                else -> 0
            }
        }.getOrDefault(0)
    }

    suspend fun fetchLiveUncensoredModels(): LiveCatalogFetchResult = withContext(Dispatchers.IO) {
        try {
            coroutineScope {
                val pollClassicDeferred = async { fetchJsonAndParse("https://text.pollinations.ai/models", ::parsePollinationsModelsPayload) }
                val pollGenDeferred = async { fetchJsonAndParse("https://gen.pollinations.ai/v1/models", ::parsePollinationsGenModelsPayload) }
                val openUncensoredDeferred = async { fetchJsonAndParse("https://api.openuncensored.com/v1/models", ::parseOpenUncensoredModelsPayload) }
                val veniceDeferred = async { fetchJsonAndParse("https://api.venice.ai/api/v1/models", ::parseVeniceModelsPayload) }
                val chutesDeferred = async { fetchJsonAndParse("https://llm.chutes.ai/v1/models", ::parseChutesModelsPayload) }
                val nanoGptDeferred = async { fetchJsonAndParse("https://nano-gpt.com/api/v1/models", ::parseNanoGptModelsPayload) }
                val featherlessDeferred = async { fetchJsonAndParse("https://api.featherless.ai/v1/models", ::parseFeatherlessModelsPayload) }
                val hfRouterDeferred = async { fetchJsonAndParse("https://router.huggingface.co/v1/models", ::parseHuggingFaceRouterModelsPayload) }
                val openRouterDeferred = async { fetchJsonAndParse("https://openrouter.ai/api/v1/models", ::parseOpenRouterModelsPayload) }

                val pollClassic = pollClassicDeferred.await()
                val pollGen = pollGenDeferred.await()
                val openUncensored = openUncensoredDeferred.await()
                val venice = veniceDeferred.await()
                val chutes = chutesDeferred.await()
                val nanoGpt = nanoGptDeferred.await()
                val featherless = featherlessDeferred.await()
                val hfRouter = hfRouterDeferred.await()
                val openRouter = openRouterDeferred.await()

                val combined = (
                    pollClassic +
                        pollGen +
                        chutes +
                        venice +
                        openUncensored +
                        featherless +
                        hfRouter +
                        openRouter +
                        nanoGpt
                    ).distinctBy { it.id }

                val counts = linkedMapOf(
                    "Pollinations" to (pollClassic.size + pollGen.size),
                    "OpenUncensored" to openUncensored.size,
                    "Venice" to venice.size,
                    "Chutes TEE" to chutes.size,
                    "NanoGPT" to nanoGpt.size,
                    "Featherless" to featherless.size,
                    "OpenRouter" to openRouter.size,
                    "HuggingFace" to hfRouter.size
                )

                if (combined.isEmpty()) {
                    LiveCatalogFetchResult.Error(
                        "Keine Live-Modelle empfangen. Bitte Internetverbindung prüfen."
                    )
                } else {
                    LiveCatalogFetchResult.Success(
                        entries = combined,
                        openRouterCount = openRouter.size,
                        pollinationsCount = pollClassic.size + pollGen.size,
                        sourceCounts = counts
                    )
                }
            }
        } catch (e: Exception) {
            LiveCatalogFetchResult.Error(
                e.localizedMessage ?: "Fehler beim Abrufen der Live-Modelle."
            )
        }
    }

    private fun fetchJsonAndParse(
        url: String,
        parser: (String) -> List<CatalogModelEntry>
    ): List<CatalogModelEntry> {
        val req = Request.Builder()
            .url(url)
            .get()
            .addHeader("Accept", "application/json")
            .build()
        return runCatching {
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use emptyList()
                parser(res.body?.string().orEmpty())
            }
        }.getOrDefault(emptyList())
    }

    internal fun parseOpenRouterModelsPayload(rawJson: String): List<CatalogModelEntry> {
        val data = extractDataArray(rawJson) ?: return emptyList()
        val results = mutableListOf<CatalogModelEntry>()

        for (item in data) {
            val obj = item as? Map<*, *> ?: continue
            val id = (obj["id"] as? String).orEmpty()
            if (id.isBlank()) continue
            val name = (obj["name"] as? String)?.takeIf { it.isNotBlank() } ?: id
            val desc = (obj["description"] as? String).orEmpty()
            val contextLen = (obj["context_length"] as? Number)?.toInt()?.takeIf { it > 0 }
            val pricing = obj["pricing"] as? Map<*, *>
            val promptPrice = pricing?.get("prompt")?.toString().orEmpty()
            val isFree = id.endsWith(":free") || promptPrice == "0" || promptPrice == "0.0"

            val matchesUncensored = UNCENSORED_REGEX.containsMatchIn(id) ||
                UNCENSORED_REGEX.containsMatchIn(name) ||
                UNCENSORED_REGEX.containsMatchIn(desc)

            if (matchesUncensored || isFree) {
                val tags = buildList {
                    add("OpenRouter")
                    if (matchesUncensored) add("Filterlos / RP")
                    if (isFree) add("Free-Tier")
                    contextLen?.let { add(formatContextTag(it)) }
                }
                results.add(
                    CatalogModelEntry(
                        id = "live_or_$id",
                        title = name,
                        providerName = "OpenRouter",
                        description = desc.ifBlank { "Live über OpenRouter abrufbares Modell ($id)." }.take(180),
                        apiBaseUrl = "https://openrouter.ai/api/v1",
                        modelId = id,
                        requiresApiKey = true,
                        isFreeTier = isFree,
                        isUncensored = matchesUncensored,
                        isLiveDiscovered = true,
                        contextLength = contextLen,
                        verifiedDate = VERIFIED_DATE,
                        tags = tags
                    )
                )
            }
        }
        return sortAndCap(results, 40)
    }

    internal fun parseOpenUncensoredModelsPayload(rawJson: String): List<CatalogModelEntry> {
        val data = extractDataArray(rawJson) ?: return emptyList()
        val results = mutableListOf<CatalogModelEntry>()

        for (item in data) {
            val obj = item as? Map<*, *> ?: continue
            val id = (obj["id"] as? String).orEmpty()
            if (id.isBlank()) continue
            val method = (obj["abliteration_method"] as? String).orEmpty()
            val baseModel = (obj["base_model"] as? String).orEmpty()
            val contextLen = (obj["context_length"] as? Number)?.toInt()?.takeIf { it > 0 }
            val isUncensored = method.isNotBlank() || UNCENSORED_REGEX.containsMatchIn(id)
            if (!isUncensored) continue

            val methodLabel = method.replaceFirstChar { it.uppercaseChar() }.ifBlank { "Uncensored" }
            val tags = buildList {
                add("OpenUncensored")
                add(methodLabel)
                contextLen?.let { add(formatContextTag(it)) }
            }
            val desc = buildString {
                append("Live-Modell auf OpenUncensored ($methodLabel)")
                if (baseModel.isNotBlank()) append(" · Basis: $baseModel")
                append(".")
            }
            results.add(
                CatalogModelEntry(
                    id = "live_ou_$id",
                    title = id,
                    providerName = "OpenUncensored",
                    description = desc.take(180),
                    apiBaseUrl = "https://api.openuncensored.com/v1",
                    modelId = id,
                    webUrl = "https://openuncensored.com",
                    requiresApiKey = true,
                    isUncensored = true,
                    isLiveDiscovered = true,
                    contextLength = contextLen,
                    verifiedDate = VERIFIED_DATE,
                    tags = tags
                )
            )
        }
        return sortAndCap(results, 40)
    }

    internal fun parseVeniceModelsPayload(rawJson: String): List<CatalogModelEntry> {
        val data = extractDataArray(rawJson) ?: return emptyList()
        val results = mutableListOf<CatalogModelEntry>()

        for (item in data) {
            val obj = item as? Map<*, *> ?: continue
            val id = (obj["id"] as? String).orEmpty()
            if (id.isBlank()) continue
            val spec = obj["model_spec"] as? Map<*, *>
            val name = (spec?.get("name") as? String)?.takeIf { it.isNotBlank() } ?: id
            val desc = (spec?.get("description") as? String).orEmpty()
            val traits = (spec?.get("traits") as? List<*>)?.mapNotNull { it as? String }.orEmpty()
            val privacyRaw = (spec?.get("privacy") as? String).orEmpty()
            val contextLen = (spec?.get("availableContextTokens") as? Number)?.toInt()?.takeIf { it > 0 }
                ?: (obj["context_length"] as? Number)?.toInt()?.takeIf { it > 0 }

            val isE2ee = id.startsWith("e2ee-", ignoreCase = true)
            val isUncensored = UNCENSORED_REGEX.containsMatchIn(id) ||
                traits.any { it.contains("uncensored", ignoreCase = true) }
            if (!isUncensored && !isE2ee) continue

            val privacyTier = when {
                isE2ee -> PRIVACY_E2EE
                privacyRaw.equals("private", ignoreCase = true) -> PRIVACY_ZERO_LOG
                else -> ""
            }
            val tags = buildList {
                if (isE2ee) add("E2EE") else if (privacyTier == PRIVACY_ZERO_LOG) add("Zero-Log")
                if (traits.contains("most_uncensored")) add("Most Uncensored") else if (isUncensored) add("Filterlos")
                contextLen?.let { add(formatContextTag(it)) }
            }
            results.add(
                CatalogModelEntry(
                    id = "live_venice_$id",
                    title = name,
                    providerName = "Venice.ai",
                    description = desc.ifBlank { "Live über Venice.ai verfügbares Modell ($id)." }.take(180),
                    apiBaseUrl = "https://api.venice.ai/api/v1",
                    modelId = id,
                    webUrl = "https://venice.ai/chat",
                    requiresApiKey = true,
                    isUncensored = isUncensored,
                    isLiveDiscovered = true,
                    contextLength = contextLen,
                    privacyTier = privacyTier,
                    verifiedDate = VERIFIED_DATE,
                    tags = tags
                )
            )
        }
        return sortAndCap(results, 25)
    }

    internal fun parseChutesModelsPayload(rawJson: String): List<CatalogModelEntry> {
        val data = extractDataArray(rawJson) ?: return emptyList()
        val results = mutableListOf<CatalogModelEntry>()

        for (item in data) {
            val obj = item as? Map<*, *> ?: continue
            val id = (obj["id"] as? String).orEmpty()
            if (id.isBlank()) continue
            val isConfidential = obj["confidential_compute"] as? Boolean ?: false
            val isUncensored = UNCENSORED_REGEX.containsMatchIn(id)
            if (!isUncensored && !isConfidential) continue

            val contextLen = (obj["context_length"] as? Number)?.toInt()?.takeIf { it > 0 }
                ?: (obj["max_model_len"] as? Number)?.toInt()?.takeIf { it > 0 }
            val privacyTier = if (isConfidential || id.contains("-TEE", ignoreCase = true)) PRIVACY_TEE else ""
            val tags = buildList {
                add("Chutes")
                if (privacyTier == PRIVACY_TEE) add("TEE")
                if (isUncensored) add("Filterlos")
                contextLen?.let { add(formatContextTag(it)) }
            }
            results.add(
                CatalogModelEntry(
                    id = "live_chutes_$id",
                    title = id.substringAfterLast('/'),
                    providerName = "Chutes.ai",
                    description = if (privacyTier == PRIVACY_TEE) {
                        "Hardware-geschützte Confidential-Compute-Enklave (TEE): $id."
                    } else {
                        "Live-Modell auf Chutes.ai: $id."
                    },
                    apiBaseUrl = "https://llm.chutes.ai/v1",
                    modelId = id,
                    webUrl = "https://chutes.ai",
                    requiresApiKey = true,
                    isUncensored = isUncensored,
                    isLiveDiscovered = true,
                    contextLength = contextLen,
                    privacyTier = privacyTier,
                    verifiedDate = VERIFIED_DATE,
                    tags = tags
                )
            )
        }
        return sortAndCap(results, 20)
    }

    internal fun parseNanoGptModelsPayload(rawJson: String): List<CatalogModelEntry> {
        val data = extractDataArray(rawJson) ?: return emptyList()
        val results = mutableListOf<CatalogModelEntry>()

        for (item in data) {
            val obj = item as? Map<*, *> ?: continue
            val id = (obj["id"] as? String).orEmpty()
            if (id.isBlank()) continue
            if (!UNCENSORED_REGEX.containsMatchIn(id)) continue
            val contextLen = (obj["context_length"] as? Number)?.toInt()?.takeIf { it > 0 }
            val tags = buildList {
                add("NanoGPT")
                add("Filterlos")
                contextLen?.let { add(formatContextTag(it)) }
            }
            results.add(
                CatalogModelEntry(
                    id = "live_nano_$id",
                    title = id.substringAfterLast('/'),
                    providerName = "NanoGPT",
                    description = "Pay-per-Prompt-Modell über NanoGPT ($id).",
                    apiBaseUrl = "https://nano-gpt.com/api/v1",
                    modelId = id,
                    webUrl = "https://nano-gpt.com",
                    requiresApiKey = true,
                    isUncensored = true,
                    isLiveDiscovered = true,
                    contextLength = contextLen,
                    privacyTier = PRIVACY_ZERO_LOG,
                    verifiedDate = VERIFIED_DATE,
                    tags = tags
                )
            )
        }
        return sortAndCap(results, 35)
    }

    internal fun parseFeatherlessModelsPayload(rawJson: String): List<CatalogModelEntry> {
        val data = extractDataArray(rawJson) ?: return emptyList()
        val results = mutableListOf<CatalogModelEntry>()

        for (item in data) {
            val obj = item as? Map<*, *> ?: continue
            val id = (obj["id"] as? String).orEmpty()
            if (id.isBlank() || !UNCENSORED_REGEX.containsMatchIn(id)) continue
            val contextLen = (obj["context_length"] as? Number)?.toInt()?.takeIf { it > 0 }
            val tags = buildList {
                add("Featherless")
                add("Filterlos")
                contextLen?.let { add(formatContextTag(it)) }
            }
            results.add(
                CatalogModelEntry(
                    id = "live_fl_$id",
                    title = id.substringAfterLast('/'),
                    providerName = "Featherless.ai",
                    description = "Open-Weights-Modell über Featherless.ai ($id).",
                    apiBaseUrl = "https://api.featherless.ai/v1",
                    modelId = id,
                    webUrl = "https://featherless.ai",
                    requiresApiKey = true,
                    isUncensored = true,
                    isLiveDiscovered = true,
                    contextLength = contextLen,
                    verifiedDate = VERIFIED_DATE,
                    tags = tags
                )
            )
        }
        return sortAndCap(results, 20)
    }

    internal fun parseHuggingFaceRouterModelsPayload(rawJson: String): List<CatalogModelEntry> {
        val data = extractDataArray(rawJson) ?: return emptyList()
        val results = mutableListOf<CatalogModelEntry>()

        for (item in data) {
            val obj = item as? Map<*, *> ?: continue
            val id = (obj["id"] as? String).orEmpty()
            if (id.isBlank() || !UNCENSORED_REGEX.containsMatchIn(id)) continue
            val tags = listOf("HF Router", "Open-Weights", "Filterlos / RP")
            results.add(
                CatalogModelEntry(
                    id = "live_hf_$id",
                    title = id.substringAfterLast('/'),
                    providerName = "HuggingFace Router",
                    description = "Live über router.huggingface.co verfügbares Open-Weights-Modell ($id).",
                    apiBaseUrl = "https://router.huggingface.co/v1",
                    modelId = id,
                    requiresApiKey = true,
                    isUncensored = true,
                    isLiveDiscovered = true,
                    verifiedDate = VERIFIED_DATE,
                    tags = tags
                )
            )
        }
        return sortAndCap(results, 20)
    }

    internal fun parsePollinationsModelsPayload(rawJson: String): List<CatalogModelEntry> {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return emptyList()
        return runCatching {
            val arr: List<*> = when (val parsed = anyJsonAdapter.fromJson(trimmed)) {
                is List<*> -> parsed
                is Map<*, *> -> (parsed["data"] as? List<*>) ?: emptyList<Any?>()
                else -> emptyList<Any?>()
            }
            buildList {
                for (item in arr) {
                    val id: String
                    val desc: String
                    val uncensored: Boolean
                    when (item) {
                        is Map<*, *> -> {
                            id = (item["name"] as? String).orEmpty().ifBlank { (item["id"] as? String).orEmpty() }
                            desc = (item["description"] as? String)
                                ?.takeIf { it.isNotBlank() }
                                ?: "Pollinations Live-Modell ohne API-Schlüssel."
                            val explicitUncensored = item["uncensored"] as? Boolean ?: false
                            uncensored = explicitUncensored || UNCENSORED_REGEX.containsMatchIn(id)
                        }
                        is String -> {
                            id = item
                            desc = "Pollinations Live-Modell ohne API-Schlüssel."
                            uncensored = UNCENSORED_REGEX.containsMatchIn(id)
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
                                privacyTier = PRIVACY_KEYLESS,
                                verifiedDate = VERIFIED_DATE,
                                tags = buildList {
                                    add("Ohne API-Key")
                                    add("Kostenlos")
                                    if (uncensored) add("Filterarm")
                                }
                            )
                        )
                    }
                }
            }.distinctBy { it.id }
        }.getOrDefault(emptyList())
    }

    internal fun parsePollinationsGenModelsPayload(rawJson: String): List<CatalogModelEntry> {
        val data = extractDataArray(rawJson) ?: return emptyList()
        val results = mutableListOf<CatalogModelEntry>()

        for (item in data) {
            val obj = item as? Map<*, *> ?: continue
            val category = (obj["category"] as? String).orEmpty()
            if (category.isNotBlank() && !category.equals("text", ignoreCase = true)) continue
            val id = (obj["id"] as? String).orEmpty()
            if (id.isBlank()) continue
            val title = (obj["title"] as? String)?.takeIf { it.isNotBlank() } ?: id
            val desc = (obj["description"] as? String).orEmpty()
            val paidOnly = obj["paid_only"] as? Boolean ?: false
            val matchesUncensored = UNCENSORED_REGEX.containsMatchIn(id) ||
                UNCENSORED_REGEX.containsMatchIn(title) ||
                UNCENSORED_REGEX.containsMatchIn(desc)
            if (!matchesUncensored) continue

            results.add(
                CatalogModelEntry(
                    id = "live_pg_$id",
                    title = title,
                    providerName = "Pollinations Gen",
                    description = desc.ifBlank { "Community-Textmodell auf gen.pollinations.ai ($id)." }.take(180),
                    apiBaseUrl = "https://gen.pollinations.ai/v1",
                    modelId = id,
                    requiresApiKey = paidOnly,
                    isFreeTier = !paidOnly,
                    isUncensored = true,
                    isLiveDiscovered = true,
                    verifiedDate = VERIFIED_DATE,
                    tags = buildList {
                        add("Pollinations Gen")
                        if (!paidOnly) add("Free-Tier")
                        add("Filterlos / RP")
                    }
                )
            )
        }
        return sortAndCap(results, 15)
    }

    private fun extractDataArray(rawJson: String): List<*>? {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return null
        return runCatching {
            val root = anyJsonAdapter.fromJson(trimmed) as? Map<*, *> ?: return null
            root["data"] as? List<*>
        }.getOrNull()
    }

    private fun sortAndCap(list: List<CatalogModelEntry>, limit: Int): List<CatalogModelEntry> {
        return list
            .distinctBy { it.id }
            .sortedWith(
                compareByDescending<CatalogModelEntry> { !it.requiresApiKey }
                    .thenByDescending { it.privacyTier == PRIVACY_TEE || it.privacyTier == PRIVACY_E2EE }
                    .thenByDescending { it.isUncensored && it.isFreeTier }
                    .thenByDescending { it.isUncensored }
                    .thenByDescending { it.contextLength ?: 0 }
                    .thenBy { it.title }
            )
            .take(limit)
    }

    companion object {
        const val VERIFIED_DATE = "2026-12-19"
        const val PRIVACY_TEE = "TEE"
        const val PRIVACY_E2EE = "E2EE"
        const val PRIVACY_ZERO_LOG = "Zero-Log"
        const val PRIVACY_KEYLESS = "Keyless"

        private val UNCENSORED_REGEX = Regex(
            "dolphin|venice|uncensored|abliter|heretic|euryale|cydonia|mythomax|hermes|roleplay|l3-.*-rp|evil",
            RegexOption.IGNORE_CASE
        )

        private val moshi: Moshi = Moshi.Builder()
            .addLast(KotlinJsonAdapterFactory())
            .build()
        private val anyJsonAdapter = moshi.adapter(Any::class.java)
        private val listType = Types.newParameterizedType(List::class.java, CatalogModelEntry::class.java)
        private val listAdapter = moshi.adapter<List<CatalogModelEntry>>(listType)

        fun formatContextTag(contextLength: Int): String = when {
            contextLength >= 1_000_000 -> "${contextLength / 1_000_000}M Ctx"
            contextLength >= 1_000 -> "${contextLength / 1_000}k Ctx"
            else -> "$contextLength Ctx"
        }

        fun serializeEntries(entries: List<CatalogModelEntry>): String {
            return runCatching { listAdapter.toJson(entries) }.getOrDefault("")
        }

        fun deserializeEntries(json: String): List<CatalogModelEntry> {
            if (json.isBlank()) return emptyList()
            return runCatching { listAdapter.fromJson(json).orEmpty() }.getOrDefault(emptyList())
        }

        fun toCacheEntity(entry: CatalogModelEntry, now: Long = System.currentTimeMillis()): CatalogCacheEntity {
            val probe = entry.lastProbe
            return CatalogCacheEntity(
                id = entry.id,
                title = entry.title,
                providerName = entry.providerName,
                description = entry.description,
                apiBaseUrl = entry.apiBaseUrl,
                modelId = entry.modelId,
                webUrl = entry.webUrl,
                requiresApiKey = entry.requiresApiKey,
                isFreeTier = entry.isFreeTier,
                isUncensored = entry.isUncensored,
                isLiveDiscovered = entry.isLiveDiscovered,
                contextLength = entry.contextLength,
                tagsCsv = entry.tags.joinToString("|"),
                privacyTier = entry.privacyTier,
                verifiedDate = entry.verifiedDate,
                supportsModelsEndpoint = entry.supportsModelsEndpoint,
                lastCheckedAt = probe?.checkedAt ?: 0L,
                lastHttpCode = probe?.httpCode ?: 0,
                lastLatencyMs = probe?.latencyMs ?: 0L,
                lastReachable = probe?.isReachable,
                lastAuthRequired = probe?.authRequired ?: false,
                lastModelsCount = probe?.modelsCount,
                lastProbeSummary = probe?.summary.orEmpty(),
                updatedAt = now
            )
        }

        fun fromCacheEntity(entity: CatalogCacheEntity): CatalogModelEntry {
            val probe = if (entity.lastCheckedAt > 0L && entity.lastReachable != null) {
                EndpointProbeState.Checked(
                    isReachable = entity.lastReachable,
                    httpCode = entity.lastHttpCode,
                    latencyMs = entity.lastLatencyMs,
                    authRequired = entity.lastAuthRequired,
                    modelsCount = entity.lastModelsCount,
                    summary = entity.lastProbeSummary,
                    checkedAt = entity.lastCheckedAt
                )
            } else {
                null
            }
            return CatalogModelEntry(
                id = entity.id,
                title = entity.title,
                providerName = entity.providerName,
                description = entity.description,
                apiBaseUrl = entity.apiBaseUrl,
                modelId = entity.modelId,
                webUrl = entity.webUrl,
                requiresApiKey = entity.requiresApiKey,
                isFreeTier = entity.isFreeTier,
                isUncensored = entity.isUncensored,
                isLiveDiscovered = entity.isLiveDiscovered,
                contextLength = entity.contextLength,
                tags = entity.tagsCsv.split("|").map { it.trim() }.filter { it.isNotEmpty() },
                privacyTier = entity.privacyTier,
                verifiedDate = entity.verifiedDate,
                supportsModelsEndpoint = entity.supportsModelsEndpoint,
                lastProbe = probe
            )
        }
    }
}

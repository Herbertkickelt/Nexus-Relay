package com.example.data.remote

import com.example.data.local.AiProviderEntity
import com.example.data.local.ChatMessageEntity
import com.example.security.UrlValidationResult
import com.example.security.UrlValidator
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

sealed interface ApiStreamEvent {
    data class Chunk(val delta: String) : ApiStreamEvent
    data class Completed(val fullText: String) : ApiStreamEvent
    data class Failed(val message: String) : ApiStreamEvent
}

sealed interface ModelsFetchResult {
    data class Success(val models: List<String>) : ModelsFetchResult
    data class Error(val message: String) : ModelsFetchResult
}

class OpenAiApiClient {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .addNetworkInterceptor { chain ->
            val request = chain.request()
            val url = request.url
            if (url.scheme == "http" && !UrlValidator.isLocalOrLanHost(url.host)) {
                throw IOException("Unsichere HTTP-Weiterleitung auf öffentlichen Host blockiert: ${url.host}")
            }
            chain.proceed(request)
        }
        .build()

    fun streamChatCompletion(
        provider: AiProviderEntity,
        apiKey: String,
        history: List<ChatMessageEntity>
    ): Flow<ApiStreamEvent> = callbackFlow {
        val urlValidation = UrlValidator.validateApiBaseUrl(provider.baseUrl, provider.allowLocalHttp)
        if (urlValidation is UrlValidationResult.Invalid) {
            trySend(ApiStreamEvent.Failed(urlValidation.errorMessage))
            close()
            return@callbackFlow
        }
        val normalizedBase = (urlValidation as UrlValidationResult.Valid).normalizedUrl
        val budgetedHistory = selectHistoryWithinBudget(
            history = history,
            systemPrompt = provider.systemPrompt,
            tokenBudget = provider.contextTokenBudget,
            maxOutputTokens = provider.maxTokens
        )

        val request = when (provider.apiDialect) {
            AiProviderEntity.DIALECT_OLLAMA -> buildOllamaRequest(normalizedBase, provider, apiKey, budgetedHistory)
            AiProviderEntity.DIALECT_ANTHROPIC -> buildAnthropicRequest(normalizedBase, provider, apiKey, budgetedHistory)
            else -> buildOpenAiRequest(normalizedBase, provider, apiKey, budgetedHistory)
        }

        val call = client.newCall(request)
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!call.isCanceled()) {
                    trySend(
                        ApiStreamEvent.Failed(
                            e.localizedMessage ?: "Netzwerkfehler bei der Verbindung zum Endpunkt."
                        )
                    )
                }
                close()
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { res ->
                    val body = res.body
                    if (!res.isSuccessful || body == null) {
                        val rawErr = runCatching { body?.string().orEmpty() }.getOrDefault("")
                        trySend(ApiStreamEvent.Failed(extractApiError(rawErr, res.code)))
                        close()
                        return
                    }

                    if (!provider.allowLocalHttp && res.request.url.scheme == "http") {
                        trySend(ApiStreamEvent.Failed("Unsichere HTTP-Weiterleitung wurde blockiert."))
                        close()
                        return
                    }

                    val contentType = res.header("Content-Type")?.lowercase().orEmpty()
                    if (provider.apiDialect != AiProviderEntity.DIALECT_OLLAMA &&
                        contentType.contains("application/json") &&
                        !contentType.contains("text/event-stream")
                    ) {
                        val fullJson = runCatching { body.string() }.getOrDefault("")
                        val text = when (provider.apiDialect) {
                            AiProviderEntity.DIALECT_ANTHROPIC -> extractAnthropicNonStreaming(fullJson)
                            else -> extractOpenAiNonStreaming(fullJson)
                        }
                        if (!text.isNullOrBlank()) {
                            trySend(ApiStreamEvent.Completed(text))
                        } else {
                            trySend(ApiStreamEvent.Failed(extractApiError(fullJson, res.code)))
                        }
                        close()
                        return
                    }

                    val accumulated = StringBuilder()
                    var reasoningOpened = false
                    var streamError: String? = null
                    val source = body.source()
                    try {
                        while (!source.exhausted() && !call.isCanceled()) {
                            val line = source.readUtf8Line() ?: break
                            val trimmed = line.trim()
                            if (trimmed.isEmpty() || trimmed.startsWith(":") || trimmed.startsWith("event:")) continue

                            when {
                                provider.apiDialect == AiProviderEntity.DIALECT_OLLAMA && trimmed.startsWith("{") -> {
                                    val chunk = extractOllamaNdjsonDelta(trimmed)
                                    if (!chunk.errorMessage.isNullOrBlank()) {
                                        streamError = chunk.errorMessage
                                        break
                                    }
                                    if (chunk.thinkingDelta.isNotEmpty()) {
                                        if (!reasoningOpened) {
                                            reasoningOpened = true
                                            val openTag = "<think>\n"
                                            accumulated.append(openTag)
                                            trySend(ApiStreamEvent.Chunk(openTag))
                                        }
                                        accumulated.append(chunk.thinkingDelta)
                                        trySend(ApiStreamEvent.Chunk(chunk.thinkingDelta))
                                    }
                                    if (chunk.contentDelta.isNotEmpty()) {
                                        if (reasoningOpened) {
                                            reasoningOpened = false
                                            val closeTag = "\n</think>\n\n"
                                            accumulated.append(closeTag)
                                            trySend(ApiStreamEvent.Chunk(closeTag))
                                        }
                                        accumulated.append(chunk.contentDelta)
                                        trySend(ApiStreamEvent.Chunk(chunk.contentDelta))
                                    }
                                    if (chunk.done) break
                                }
                                trimmed.startsWith("data:") -> {
                                    val data = trimmed.removePrefix("data:").trim()
                                    if (data == "[DONE]") break
                                    val chunk = if (provider.apiDialect == AiProviderEntity.DIALECT_ANTHROPIC) {
                                        extractAnthropicSseDelta(data)
                                    } else {
                                        extractOpenAiSseDelta(data)
                                    }
                                    if (!chunk.errorMessage.isNullOrBlank()) {
                                        streamError = chunk.errorMessage
                                        break
                                    }
                                    if (chunk.thinkingDelta.isNotEmpty()) {
                                        if (!reasoningOpened) {
                                            reasoningOpened = true
                                            val openTag = "<think>\n"
                                            accumulated.append(openTag)
                                            trySend(ApiStreamEvent.Chunk(openTag))
                                        }
                                        accumulated.append(chunk.thinkingDelta)
                                        trySend(ApiStreamEvent.Chunk(chunk.thinkingDelta))
                                    }
                                    if (chunk.contentDelta.isNotEmpty()) {
                                        if (reasoningOpened) {
                                            reasoningOpened = false
                                            val closeTag = "\n</think>\n\n"
                                            accumulated.append(closeTag)
                                            trySend(ApiStreamEvent.Chunk(closeTag))
                                        }
                                        accumulated.append(chunk.contentDelta)
                                        trySend(ApiStreamEvent.Chunk(chunk.contentDelta))
                                    }
                                    if (chunk.done) break
                                }
                                trimmed.startsWith("{") && accumulated.isEmpty() -> {
                                    val errInBody = extractJsonErrorMessage(trimmed)
                                    if (!errInBody.isNullOrBlank()) {
                                        streamError = errInBody
                                        break
                                    }
                                    val fallback = when (provider.apiDialect) {
                                        AiProviderEntity.DIALECT_ANTHROPIC -> extractAnthropicNonStreaming(trimmed)
                                        else -> extractOpenAiNonStreaming(trimmed)
                                    }
                                    if (!fallback.isNullOrEmpty()) {
                                        accumulated.append(fallback)
                                    }
                                }
                            }
                        }
                        if (reasoningOpened) {
                            accumulated.append("\n</think>")
                        }
                        if (!call.isCanceled()) {
                            when {
                                !streamError.isNullOrBlank() && accumulated.isEmpty() -> {
                                    trySend(ApiStreamEvent.Failed(streamError))
                                }
                                !streamError.isNullOrBlank() -> {
                                    trySend(
                                        ApiStreamEvent.Completed(
                                            accumulated.toString() + "\n\n⚠️ [Stream-Fehler: $streamError]"
                                        )
                                    )
                                }
                                accumulated.isEmpty() -> {
                                    trySend(ApiStreamEvent.Failed("Der Endpunkt hat eine leere Antwort zurückgegeben."))
                                }
                                else -> {
                                    trySend(ApiStreamEvent.Completed(accumulated.toString()))
                                }
                            }
                        }
                    } catch (e: Exception) {
                        if (!call.isCanceled()) {
                            if (accumulated.isNotEmpty()) {
                                if (reasoningOpened) accumulated.append("\n</think>")
                                val reason = e.localizedMessage ?: "Verbindungsabbruch"
                                trySend(
                                    ApiStreamEvent.Completed(
                                        accumulated.toString() + "\n\n⚠️ [Stream unterbrochen: $reason]"
                                    )
                                )
                            } else {
                                trySend(
                                    ApiStreamEvent.Failed(
                                        e.localizedMessage ?: "Fehler beim Lesen des Datenstroms."
                                    )
                                )
                            }
                        }
                    } finally {
                        close()
                    }
                }
            }
        })

        awaitClose {
            call.cancel()
        }
    }

    suspend fun fetchModels(provider: AiProviderEntity, apiKey: String): ModelsFetchResult =
        withContext(Dispatchers.IO) {
            val validation = UrlValidator.validateApiBaseUrl(provider.baseUrl, provider.allowLocalHttp)
            if (validation is UrlValidationResult.Invalid) {
                return@withContext ModelsFetchResult.Error(validation.errorMessage)
            }
            val normalizedBase = (validation as UrlValidationResult.Valid).normalizedUrl

            val modelsUrl: String
            val requestBuilder = Request.Builder().get()

            when (provider.apiDialect) {
                AiProviderEntity.DIALECT_OLLAMA -> {
                    val root = normalizeOllamaRoot(normalizedBase)
                    modelsUrl = "$root/api/tags"
                    if (apiKey.isNotBlank()) {
                        requestBuilder.addHeader("Authorization", "Bearer ${apiKey.trim()}")
                    }
                }
                AiProviderEntity.DIALECT_ANTHROPIC -> {
                    val root = normalizeAnthropicRoot(normalizedBase)
                    modelsUrl = "$root/v1/models"
                    if (apiKey.isNotBlank()) {
                        requestBuilder.addHeader("x-api-key", apiKey.trim())
                    }
                    requestBuilder.addHeader("anthropic-version", ANTHROPIC_VERSION)
                }
                else -> {
                    modelsUrl = normalizedBase.removeSuffix("/chat/completions") + "/models"
                    if (apiKey.isNotBlank()) {
                        requestBuilder.addHeader("Authorization", "Bearer ${apiKey.trim()}")
                    }
                }
            }

            requestBuilder.url(modelsUrl)

            return@withContext try {
                client.newCall(requestBuilder.build()).execute().use { res ->
                    val raw = res.body?.string().orEmpty()
                    if (!res.isSuccessful) {
                        return@use ModelsFetchResult.Error(extractApiError(raw, res.code))
                    }
                    val ids = parseModelsResponse(provider.apiDialect, raw)
                    if (ids.isEmpty()) {
                        ModelsFetchResult.Error("Verbindung erfolgreich, aber keine Modell-Liste erhalten.")
                    } else {
                        ModelsFetchResult.Success(ids)
                    }
                }
            } catch (e: Exception) {
                ModelsFetchResult.Error(e.localizedMessage ?: "Verbindung fehlgeschlagen.")
            }
        }

    internal fun parseModelsResponse(dialect: String, rawJson: String): List<String> {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return emptyList()
        return runCatching {
            val parsed = anyJsonAdapter.fromJson(trimmed)
            val ids = when (parsed) {
                is List<*> -> parsed.mapNotNull { item ->
                    when (item) {
                        is Map<*, *> -> (item["name"] as? String)?.takeIf { it.isNotBlank() }
                            ?: (item["id"] as? String)?.takeIf { it.isNotBlank() }
                        is String -> item.takeIf { it.isNotBlank() }
                        else -> null
                    }
                }
                is Map<*, *> -> {
                    val ollamaModels = parsed["models"] as? List<*>
                    val dataModels = parsed["data"] as? List<*>
                    if (dialect == AiProviderEntity.DIALECT_OLLAMA && ollamaModels != null) {
                        ollamaModels.mapNotNull { item ->
                            (item as? Map<*, *>)?.get("name")?.let { it as? String }?.takeIf { it.isNotBlank() }
                                ?: (item as? Map<*, *>)?.get("id")?.let { it as? String }?.takeIf { it.isNotBlank() }
                        }
                    } else {
                        (dataModels ?: ollamaModels).orEmpty().mapNotNull { item ->
                            val map = item as? Map<*, *>
                            (map?.get("id") as? String)?.takeIf { it.isNotBlank() }
                                ?: (map?.get("name") as? String)?.takeIf { it.isNotBlank() }
                                ?: (item as? String)?.takeIf { it.isNotBlank() }
                        }
                    }
                }
                else -> emptyList()
            }
            ids.distinct().sorted()
        }.getOrDefault(emptyList())
    }

    private fun buildOpenAiRequest(
        normalizedBase: String,
        provider: AiProviderEntity,
        apiKey: String,
        history: List<ChatMessageEntity>
    ): Request {
        val endpoint = if (normalizedBase.endsWith("/chat/completions")) {
            normalizedBase
        } else {
            "$normalizedBase/chat/completions"
        }

        val messages = buildList<Map<String, Any>> {
            if (provider.systemPrompt.isNotBlank()) {
                add(mapOf("role" to "system", "content" to provider.systemPrompt.trim()))
            }
            history.forEach { msg ->
                add(mapOf("role" to msg.role, "content" to msg.content))
            }
        }

        val payload = mapOf(
            "model" to provider.modelId.trim(),
            "messages" to messages,
            "temperature" to provider.temperature.toDouble(),
            "top_p" to provider.topP.toDouble(),
            "max_tokens" to provider.maxTokens,
            "stream" to true
        )

        val builder = Request.Builder()
            .url(endpoint)
            .addHeader("Accept", "text/event-stream, application/json")
            .addHeader("Content-Type", "application/json")
            .addHeader("X-Title", "NexusRelay")
            .post(jsonMapAdapter.toJson(payload).toRequestBody(JSON_MEDIA_TYPE))

        if (apiKey.isNotBlank()) {
            builder.addHeader("Authorization", "Bearer ${apiKey.trim()}")
        }
        return builder.build()
    }

    private fun buildOllamaRequest(
        normalizedBase: String,
        provider: AiProviderEntity,
        apiKey: String,
        history: List<ChatMessageEntity>
    ): Request {
        val root = normalizeOllamaRoot(normalizedBase)
        val endpoint = "$root/api/chat"

        val messages = buildList<Map<String, Any>> {
            if (provider.systemPrompt.isNotBlank()) {
                add(mapOf("role" to "system", "content" to provider.systemPrompt.trim()))
            }
            history.forEach { msg ->
                add(mapOf("role" to msg.role, "content" to msg.content))
            }
        }

        val payload = mapOf(
            "model" to provider.modelId.trim(),
            "messages" to messages,
            "options" to mapOf(
                "temperature" to provider.temperature.toDouble(),
                "top_p" to provider.topP.toDouble(),
                "num_predict" to provider.maxTokens
            ),
            "stream" to true
        )

        val builder = Request.Builder()
            .url(endpoint)
            .addHeader("Accept", "application/x-ndjson, application/json")
            .addHeader("Content-Type", "application/json")
            .post(jsonMapAdapter.toJson(payload).toRequestBody(JSON_MEDIA_TYPE))

        if (apiKey.isNotBlank()) {
            builder.addHeader("Authorization", "Bearer ${apiKey.trim()}")
        }
        return builder.build()
    }

    private fun buildAnthropicRequest(
        normalizedBase: String,
        provider: AiProviderEntity,
        apiKey: String,
        history: List<ChatMessageEntity>
    ): Request {
        val root = normalizeAnthropicRoot(normalizedBase)
        val endpoint = "$root/v1/messages"

        val messages = normalizeAnthropicMessages(history).map { (role, content) ->
            mapOf("role" to role, "content" to content)
        }

        val payload = buildMap<String, Any> {
            put("model", provider.modelId.trim())
            put("messages", messages)
            put("max_tokens", provider.maxTokens)
            put("temperature", provider.temperature.toDouble().coerceIn(0.0, 1.0))
            put("top_p", provider.topP.toDouble().coerceIn(0.0, 1.0))
            put("stream", true)
            if (provider.systemPrompt.isNotBlank()) {
                put("system", provider.systemPrompt.trim())
            }
        }

        val builder = Request.Builder()
            .url(endpoint)
            .addHeader("Accept", "text/event-stream, application/json")
            .addHeader("Content-Type", "application/json")
            .addHeader("anthropic-version", ANTHROPIC_VERSION)
            .post(jsonMapAdapter.toJson(payload).toRequestBody(JSON_MEDIA_TYPE))

        if (apiKey.isNotBlank()) {
            builder.addHeader("x-api-key", apiKey.trim())
        }
        return builder.build()
    }

    internal data class ParsedDelta(
        val contentDelta: String = "",
        val thinkingDelta: String = "",
        val done: Boolean = false,
        val errorMessage: String? = null
    )

    private fun parseJsonObjectMap(jsonPayload: String): Map<*, *>? {
        return runCatching { jsonMapAdapter.fromJson(jsonPayload) }.getOrNull()
    }

    private fun extractJsonErrorMessage(jsonPayload: String): String? {
        val obj = parseJsonObjectMap(jsonPayload) ?: return null
        return extractErrorFromMap(obj)
    }

    private fun extractErrorFromMap(obj: Map<*, *>): String? {
        return when (val err = obj["error"]) {
            is Map<*, *> -> (err["message"] as? String)?.takeIf { it.isNotBlank() }
                ?: (err["type"] as? String)?.takeIf { it.isNotBlank() }
            is String -> err.takeIf { it.isNotBlank() }
            else -> null
        }
    }

    internal fun extractOpenAiSseDelta(jsonPayload: String): ParsedDelta {
        val obj = parseJsonObjectMap(jsonPayload) ?: return ParsedDelta()
        val err = extractErrorFromMap(obj)
        if (!err.isNullOrBlank()) {
            return ParsedDelta(done = true, errorMessage = err)
        }
        val choices = obj["choices"] as? List<*> ?: return ParsedDelta()
        val first = choices.firstOrNull() as? Map<*, *> ?: return ParsedDelta()
        val delta = first["delta"] as? Map<*, *>
        if (delta != null) {
            val content = (delta["content"] as? String).orEmpty()
            val reasoning = (delta["reasoning_content"] as? String).orEmpty()
                .ifEmpty { (delta["reasoning"] as? String).orEmpty() }
            return ParsedDelta(contentDelta = content, thinkingDelta = reasoning)
        }
        val message = first["message"] as? Map<*, *>
        val msgContent = (message?.get("content") as? String).orEmpty()
        return ParsedDelta(contentDelta = msgContent)
    }

    internal fun extractOllamaNdjsonDelta(jsonPayload: String): ParsedDelta {
        val obj = parseJsonObjectMap(jsonPayload) ?: return ParsedDelta()
        val err = extractErrorFromMap(obj)
        if (!err.isNullOrBlank()) {
            return ParsedDelta(done = true, errorMessage = err)
        }
        val done = obj["done"] as? Boolean ?: false
        val msg = obj["message"] as? Map<*, *>
        val content = (msg?.get("content") as? String).orEmpty()
            .ifEmpty { (obj["response"] as? String).orEmpty() }
        val thinking = (msg?.get("thinking") as? String).orEmpty()
        return ParsedDelta(contentDelta = content, thinkingDelta = thinking, done = done)
    }

    internal fun extractAnthropicSseDelta(jsonPayload: String): ParsedDelta {
        val obj = parseJsonObjectMap(jsonPayload) ?: return ParsedDelta()
        val topErr = extractErrorFromMap(obj)
        if (!topErr.isNullOrBlank()) {
            return ParsedDelta(done = true, errorMessage = topErr)
        }
        return when (obj["type"] as? String) {
            "error" -> {
                val msg = extractErrorFromMap(obj)
                    ?: (obj["message"] as? String)?.takeIf { it.isNotBlank() }
                    ?: "Anthropic Stream-Fehler"
                ParsedDelta(done = true, errorMessage = msg)
            }
            "content_block_delta" -> {
                val delta = obj["delta"] as? Map<*, *> ?: return ParsedDelta()
                when (delta["type"] as? String) {
                    "thinking_delta" -> ParsedDelta(thinkingDelta = (delta["thinking"] as? String).orEmpty())
                    else -> ParsedDelta(contentDelta = (delta["text"] as? String).orEmpty())
                }
            }
            "message_stop" -> ParsedDelta(done = true)
            else -> ParsedDelta()
        }
    }

    private fun extractOpenAiNonStreaming(jsonPayload: String): String? {
        val obj = parseJsonObjectMap(jsonPayload) ?: return null
        val choices = obj["choices"] as? List<*> ?: return null
        val first = choices.firstOrNull() as? Map<*, *> ?: return null
        val message = first["message"] as? Map<*, *>
        return (message?.get("content") as? String)?.takeIf { it.isNotEmpty() }
            ?: (first["text"] as? String)?.takeIf { it.isNotEmpty() }
    }

    private fun extractAnthropicNonStreaming(jsonPayload: String): String? {
        val obj = parseJsonObjectMap(jsonPayload) ?: return null
        val contentArr = obj["content"] as? List<*> ?: return null
        return buildString {
            for (item in contentArr) {
                val block = item as? Map<*, *> ?: continue
                when (block["type"] as? String) {
                    "thinking" -> {
                        val think = (block["thinking"] as? String).orEmpty()
                        if (think.isNotBlank()) {
                            append("<think>\n").append(think).append("\n</think>\n\n")
                        }
                    }
                    "text" -> {
                        append((block["text"] as? String).orEmpty())
                    }
                }
            }
        }.takeIf { it.isNotBlank() }
    }

    private fun extractApiError(rawBody: String, statusCode: Int): String {
        val obj = parseJsonObjectMap(rawBody)
        val parsedMsg = if (obj != null) {
            extractErrorFromMap(obj) ?: (obj["message"] as? String)?.takeIf { it.isNotBlank() }
        } else {
            null
        }
        return if (!parsedMsg.isNullOrBlank()) {
            "HTTP $statusCode: $parsedMsg"
        } else {
            "Serverfehler (HTTP $statusCode). Bitte Endpunkt, Modell-ID und API-Schlüssel prüfen."
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val ANTHROPIC_VERSION = "2023-06-01"
        private val moshi: Moshi = Moshi.Builder().build()
        private val anyJsonAdapter = moshi.adapter(Any::class.java)
        private val mapType = Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
        private val jsonMapAdapter = moshi.adapter<Map<String, Any?>>(mapType)

        fun estimateTokens(text: String): Int {
            if (text.isBlank()) return 0
            return (text.length + 3) / 4
        }

        fun selectHistoryWithinBudget(
            history: List<ChatMessageEntity>,
            systemPrompt: String,
            tokenBudget: Int,
            maxOutputTokens: Int = 0
        ): List<ChatMessageEntity> {
            val valid = history.filter { !it.isError && it.content.isNotBlank() }
            if (valid.isEmpty()) return emptyList()

            val budget = tokenBudget.coerceAtLeast(512)
            val outputReserve = maxOutputTokens.coerceAtLeast(0).coerceAtMost(budget / 3)
            val systemCost = if (systemPrompt.isNotBlank()) estimateTokens(systemPrompt) + 8 else 0
            var remaining = (budget - outputReserve - systemCost).coerceAtLeast(256)

            val chosen = ArrayList<ChatMessageEntity>(valid.size)
            for (i in valid.indices.reversed()) {
                val msg = valid[i]
                val msgCost = estimateTokens(msg.content) + 6
                if (chosen.isEmpty() || msgCost <= remaining) {
                    chosen.add(msg)
                    remaining -= msgCost
                } else {
                    break
                }
            }
            return chosen.asReversed()
        }

        internal fun normalizeAnthropicMessages(history: List<ChatMessageEntity>): List<Pair<String, String>> {
            val merged = mutableListOf<Pair<String, String>>()
            for (msg in history) {
                if (msg.content.isBlank()) continue
                val role = if (msg.role == ChatMessageEntity.ROLE_ASSISTANT) "assistant" else "user"
                val last = merged.lastOrNull()
                if (last != null && last.first == role) {
                    merged[merged.lastIndex] = role to (last.second + "\n\n" + msg.content.trim())
                } else {
                    merged.add(role to msg.content.trim())
                }
            }
            if (merged.isNotEmpty() && merged.first().first != "user") {
                merged.add(0, "user" to "(Kontext fortgesetzt)")
            }
            return merged
        }

        internal fun normalizeOllamaRoot(baseUrl: String): String {
            return baseUrl.trimEnd('/')
                .removeSuffix("/api/chat")
                .removeSuffix("/api/tags")
                .removeSuffix("/v1")
                .trimEnd('/')
        }

        internal fun normalizeAnthropicRoot(baseUrl: String): String {
            return baseUrl.trimEnd('/')
                .removeSuffix("/v1/messages")
                .removeSuffix("/v1/models")
                .removeSuffix("/v1")
                .trimEnd('/')
        }
    }
}

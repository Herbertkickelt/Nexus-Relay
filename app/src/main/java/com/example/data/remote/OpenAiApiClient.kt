package com.example.data.remote

import com.example.data.local.AiProviderEntity
import com.example.data.local.ChatMessageEntity
import com.example.security.UrlValidationResult
import com.example.security.UrlValidator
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
import org.json.JSONArray
import org.json.JSONObject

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
        .readTimeout(180, TimeUnit.SECONDS)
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
            tokenBudget = provider.contextTokenBudget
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
                    val source = body.source()
                    try {
                        while (!source.exhausted() && !call.isCanceled()) {
                            val line = source.readUtf8Line() ?: break
                            val trimmed = line.trim()
                            if (trimmed.isEmpty() || trimmed.startsWith(":") || trimmed.startsWith("event:")) continue

                            when {
                                provider.apiDialect == AiProviderEntity.DIALECT_OLLAMA && trimmed.startsWith("{") -> {
                                    val chunk = extractOllamaNdjsonDelta(trimmed)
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
                            if (accumulated.isEmpty()) {
                                trySend(ApiStreamEvent.Failed("Der Endpunkt hat eine leere Antwort zurückgegeben."))
                            } else {
                                trySend(ApiStreamEvent.Completed(accumulated.toString()))
                            }
                        }
                    } catch (e: Exception) {
                        if (!call.isCanceled()) {
                            if (accumulated.isNotEmpty()) {
                                if (reasoningOpened) accumulated.append("\n</think>")
                                trySend(ApiStreamEvent.Completed(accumulated.toString()))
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
                    val root = JSONObject(raw)
                    val ids = if (provider.apiDialect == AiProviderEntity.DIALECT_OLLAMA && root.has("models")) {
                        val arr = root.optJSONArray("models") ?: JSONArray()
                        buildList {
                            for (i in 0 until arr.length()) {
                                val name = arr.optJSONObject(i)?.optString("name").orEmpty()
                                if (name.isNotBlank()) add(name)
                            }
                        }.sorted()
                    } else {
                        val dataArray = root.optJSONArray("data") ?: JSONArray()
                        buildList {
                            for (i in 0 until dataArray.length()) {
                                val id = dataArray.optJSONObject(i)?.optString("id").orEmpty()
                                if (id.isNotBlank()) add(id)
                            }
                        }.sorted()
                    }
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

        val messagesJson = JSONArray()
        if (provider.systemPrompt.isNotBlank()) {
            messagesJson.put(
                JSONObject()
                    .put("role", "system")
                    .put("content", provider.systemPrompt.trim())
            )
        }
        history.forEach { msg ->
            messagesJson.put(
                JSONObject()
                    .put("role", msg.role)
                    .put("content", msg.content)
            )
        }

        val bodyJson = JSONObject()
            .put("model", provider.modelId.trim())
            .put("messages", messagesJson)
            .put("temperature", provider.temperature.toDouble())
            .put("top_p", provider.topP.toDouble())
            .put("max_tokens", provider.maxTokens)
            .put("stream", true)

        val builder = Request.Builder()
            .url(endpoint)
            .addHeader("Accept", "text/event-stream, application/json")
            .addHeader("Content-Type", "application/json")
            .addHeader("X-Title", "NexusRelay")
            .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))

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

        val messagesJson = JSONArray()
        if (provider.systemPrompt.isNotBlank()) {
            messagesJson.put(
                JSONObject()
                    .put("role", "system")
                    .put("content", provider.systemPrompt.trim())
            )
        }
        history.forEach { msg ->
            messagesJson.put(
                JSONObject()
                    .put("role", msg.role)
                    .put("content", msg.content)
            )
        }

        val optionsJson = JSONObject()
            .put("temperature", provider.temperature.toDouble())
            .put("top_p", provider.topP.toDouble())
            .put("num_predict", provider.maxTokens)

        val bodyJson = JSONObject()
            .put("model", provider.modelId.trim())
            .put("messages", messagesJson)
            .put("options", optionsJson)
            .put("stream", true)

        val builder = Request.Builder()
            .url(endpoint)
            .addHeader("Accept", "application/x-ndjson, application/json")
            .addHeader("Content-Type", "application/json")
            .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))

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

        val messagesJson = JSONArray()
        history.forEach { msg ->
            val role = if (msg.role == ChatMessageEntity.ROLE_ASSISTANT) "assistant" else "user"
            messagesJson.put(
                JSONObject()
                    .put("role", role)
                    .put("content", msg.content)
            )
        }

        val bodyJson = JSONObject()
            .put("model", provider.modelId.trim())
            .put("messages", messagesJson)
            .put("max_tokens", provider.maxTokens)
            .put("temperature", provider.temperature.toDouble().coerceIn(0.0, 1.0))
            .put("top_p", provider.topP.toDouble().coerceIn(0.0, 1.0))
            .put("stream", true)

        if (provider.systemPrompt.isNotBlank()) {
            bodyJson.put("system", provider.systemPrompt.trim())
        }

        val builder = Request.Builder()
            .url(endpoint)
            .addHeader("Accept", "text/event-stream, application/json")
            .addHeader("Content-Type", "application/json")
            .addHeader("anthropic-version", ANTHROPIC_VERSION)
            .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))

        if (apiKey.isNotBlank()) {
            builder.addHeader("x-api-key", apiKey.trim())
        }
        return builder.build()
    }

    private data class ParsedDelta(
        val contentDelta: String = "",
        val thinkingDelta: String = "",
        val done: Boolean = false
    )

    private fun extractOpenAiSseDelta(jsonPayload: String): ParsedDelta {
        return runCatching {
            val obj = JSONObject(jsonPayload)
            val choices = obj.optJSONArray("choices") ?: return ParsedDelta()
            if (choices.length() == 0) return ParsedDelta()
            val first = choices.optJSONObject(0) ?: return ParsedDelta()
            val delta = first.optJSONObject("delta")
            if (delta != null) {
                val content = delta.optString("content", "")
                val reasoning = delta.optString("reasoning_content", "")
                    .ifEmpty { delta.optString("reasoning", "") }
                return ParsedDelta(contentDelta = content, thinkingDelta = reasoning)
            }
            val message = first.optJSONObject("message")
            val msgContent = message?.optString("content", "").orEmpty()
            ParsedDelta(contentDelta = msgContent)
        }.getOrDefault(ParsedDelta())
    }

    private fun extractOllamaNdjsonDelta(jsonPayload: String): ParsedDelta {
        return runCatching {
            val obj = JSONObject(jsonPayload)
            val done = obj.optBoolean("done", false)
            val msg = obj.optJSONObject("message")
            val content = msg?.optString("content", "").orEmpty()
                .ifEmpty { obj.optString("response", "") }
            val thinking = msg?.optString("thinking", "").orEmpty()
            ParsedDelta(contentDelta = content, thinkingDelta = thinking, done = done)
        }.getOrDefault(ParsedDelta())
    }

    private fun extractAnthropicSseDelta(jsonPayload: String): ParsedDelta {
        return runCatching {
            val obj = JSONObject(jsonPayload)
            when (obj.optString("type")) {
                "content_block_delta" -> {
                    val delta = obj.optJSONObject("delta") ?: return ParsedDelta()
                    when (delta.optString("type")) {
                        "thinking_delta" -> ParsedDelta(thinkingDelta = delta.optString("thinking", ""))
                        else -> ParsedDelta(contentDelta = delta.optString("text", ""))
                    }
                }
                "message_stop" -> ParsedDelta(done = true)
                else -> ParsedDelta()
            }
        }.getOrDefault(ParsedDelta())
    }

    private fun extractOpenAiNonStreaming(jsonPayload: String): String? {
        return runCatching {
            val obj = JSONObject(jsonPayload)
            val choices = obj.optJSONArray("choices") ?: return null
            if (choices.length() == 0) return null
            val first = choices.optJSONObject(0) ?: return null
            val message = first.optJSONObject("message")
            message?.optString("content", "")?.takeIf { it.isNotEmpty() }
                ?: first.optString("text", "").takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    private fun extractAnthropicNonStreaming(jsonPayload: String): String? {
        return runCatching {
            val obj = JSONObject(jsonPayload)
            val contentArr = obj.optJSONArray("content") ?: return null
            buildString {
                for (i in 0 until contentArr.length()) {
                    val block = contentArr.optJSONObject(i) ?: continue
                    val type = block.optString("type")
                    if (type == "thinking") {
                        val think = block.optString("thinking")
                        if (think.isNotBlank()) {
                            append("<think>\n").append(think).append("\n</think>\n\n")
                        }
                    } else if (type == "text") {
                        append(block.optString("text"))
                    }
                }
            }.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private fun extractApiError(rawBody: String, statusCode: Int): String {
        val parsedMsg = runCatching {
            val obj = JSONObject(rawBody)
            when (val err = obj.opt("error")) {
                is JSONObject -> err.optString("message").takeIf { it.isNotBlank() }
                is String -> err.takeIf { it.isNotBlank() }
                else -> obj.optString("message").takeIf { it.isNotBlank() }
            }
        }.getOrNull()
        return if (!parsedMsg.isNullOrBlank()) {
            "HTTP $statusCode: $parsedMsg"
        } else {
            "Serverfehler (HTTP $statusCode). Bitte Endpunkt, Modell-ID und API-Schlüssel prüfen."
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val ANTHROPIC_VERSION = "2023-06-01"

        fun estimateTokens(text: String): Int {
            if (text.isBlank()) return 0
            return (text.length + 3) / 4
        }

        fun selectHistoryWithinBudget(
            history: List<ChatMessageEntity>,
            systemPrompt: String,
            tokenBudget: Int
        ): List<ChatMessageEntity> {
            val valid = history.filter { !it.isError && it.content.isNotBlank() }
            if (valid.isEmpty()) return emptyList()

            val budget = tokenBudget.coerceAtLeast(512)
            val systemCost = if (systemPrompt.isNotBlank()) estimateTokens(systemPrompt) + 8 else 0
            var remaining = (budget - systemCost).coerceAtLeast(256)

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

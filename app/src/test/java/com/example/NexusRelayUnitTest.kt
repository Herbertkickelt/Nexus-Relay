package com.example

import com.example.data.catalog.CatalogModelEntry
import com.example.data.catalog.ModelCatalogService
import com.example.data.local.AiProviderEntity
import com.example.data.local.ChatMessageEntity
import com.example.data.remote.OpenAiApiClient
import com.example.data.repository.NexusRepository
import com.example.export.TermuxScriptExporter
import com.example.security.UrlValidationResult
import com.example.security.UrlValidator
import com.example.ui.screens.MarkdownBlock
import com.example.ui.screens.parseMarkdownBlocks
import com.example.web.WebBridgeEngine
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NexusRelayUnitTest {

    @Test
    fun `url validator blocks javascript and file schemes`() {
        assertFalse(UrlValidator.isSafeWebNavigationUri("javascript:alert(1)", allowLocalHttp = true))
        assertFalse(UrlValidator.isSafeWebNavigationUri("file:///etc/passwd", allowLocalHttp = true))
        assertFalse(UrlValidator.isSafeWebNavigationUri("content://media/external", allowLocalHttp = true))
        assertTrue(UrlValidator.isSafeWebNavigationUri("https://venice.ai/chat", allowLocalHttp = false))
    }

    @Test
    fun `url validator enforces https unless local http is enabled for lan hosts`() {
        val rejected = UrlValidator.validateApiBaseUrl("http://127.0.0.1:11434/v1", allowLocalHttp = false)
        assertTrue(rejected is UrlValidationResult.Invalid)

        val accepted = UrlValidator.validateApiBaseUrl("http://127.0.0.1:11434/v1/", allowLocalHttp = true)
        assertTrue(accepted is UrlValidationResult.Valid)
        assertEquals("http://127.0.0.1:11434/v1", (accepted as UrlValidationResult.Valid).normalizedUrl)

        val publicHttpRejected = UrlValidator.validateApiBaseUrl("http://example.com/v1", allowLocalHttp = true)
        assertTrue(publicHttpRejected is UrlValidationResult.Invalid)
        assertFalse(UrlValidator.isSafeWebNavigationUri("http://evil-example.org", allowLocalHttp = true))
    }

    @Test
    fun `url validator identifies local and lan hosts accurately`() {
        assertTrue(UrlValidator.isLocalOrLanHost("localhost"))
        assertTrue(UrlValidator.isLocalOrLanHost("127.0.0.1"))
        assertTrue(UrlValidator.isLocalOrLanHost("192.168.1.42"))
        assertTrue(UrlValidator.isLocalOrLanHost("10.0.2.2"))
        assertTrue(UrlValidator.isLocalOrLanHost("172.20.0.5"))
        assertTrue(UrlValidator.isLocalOrLanHost("ollama.local"))
        assertFalse(UrlValidator.isLocalOrLanHost("api.openai.com"))
        assertFalse(UrlValidator.isLocalOrLanHost("172.32.0.1"))
    }

    @Test
    fun `bridge callback guard checks js flag and origin host`() {
        assertTrue(
            UrlValidator.isBridgeCallbackAllowed(
                activePageUrl = "https://chat.uncensored.ai/thread/1",
                allowedExpectedUrl = "https://uncensored.ai",
                allowLocalHttp = false,
                javaScriptEnabled = true
            )
        )
        assertFalse(
            UrlValidator.isBridgeCallbackAllowed(
                activePageUrl = "https://evil-phish.example/login",
                allowedExpectedUrl = "https://uncensored.ai",
                allowLocalHttp = false,
                javaScriptEnabled = true
            )
        )
        assertFalse(
            UrlValidator.isBridgeCallbackAllowed(
                activePageUrl = "https://uncensored.ai",
                allowedExpectedUrl = "https://uncensored.ai",
                allowLocalHttp = false,
                javaScriptEnabled = false
            )
        )
    }

    @Test
    fun `web bridge safely quotes prompt and parses evaluation json`() {
        val script = WebBridgeEngine.buildInjectAndSendScript(
            prompt = "Hallo \"KI\"\nZeile 2",
            inputSelector = "textarea",
            sendButtonSelector = ""
        )
        assertTrue(script.contains("Hallo \\\"KI\\\"\\nZeile 2"))
        assertTrue(script.contains("querySelectorAllDeep"))
        assertTrue(script.contains("execCommand"))

        val parsed = WebBridgeEngine.parseEvaluateResult(
            "\"{\\\"ok\\\":true,\\\"message\\\":\\\"Erfasst\\\",\\\"text\\\":\\\"Antworttext\\\"}\""
        )
        assertTrue(parsed.ok)
        assertEquals("Antworttext", parsed.extractedText)
    }

    @Test
    fun `web bridge generates element picker and debounced mutation watcher scripts`() {
        val pickerScript = WebBridgeEngine.buildElementPickerScript("input")
        assertTrue(pickerScript.contains("onElementPicked"))
        assertTrue(pickerScript.contains("buildUniqueSelector"))

        val watcherScript = WebBridgeEngine.buildMutationWatcherScript(".assistant-msg")
        assertTrue(watcherScript.contains("MutationObserver"))
        assertTrue(watcherScript.contains("1250"))
        assertTrue(watcherScript.contains("isGeneratingNow"))

        val inspectorScript = WebBridgeEngine.buildDomInspectorScript()
        assertTrue(inspectorScript.contains("onConsoleOutput"))
    }

    @Test
    fun `openai client sliding window respects token budget and keeps latest turns`() {
        val longOld = "A".repeat(4000) // ~1000 tokens
        val recentUser = "Kurze Frage?"
        val recentAssistant = "Kurze Antwort."
        val history = listOf(
            ChatMessageEntity(id = 1, sessionId = 1, role = ChatMessageEntity.ROLE_USER, content = longOld),
            ChatMessageEntity(id = 2, sessionId = 1, role = ChatMessageEntity.ROLE_ASSISTANT, content = longOld),
            ChatMessageEntity(id = 3, sessionId = 1, role = ChatMessageEntity.ROLE_USER, content = recentUser),
            ChatMessageEntity(id = 4, sessionId = 1, role = ChatMessageEntity.ROLE_ASSISTANT, content = recentAssistant),
            ChatMessageEntity(id = 5, sessionId = 1, role = ChatMessageEntity.ROLE_ASSISTANT, content = "Error", isError = true)
        )

        val selected = OpenAiApiClient.selectHistoryWithinBudget(
            history = history,
            systemPrompt = "System",
            tokenBudget = 512
        )
        assertEquals(2, selected.size)
        assertEquals(recentUser, selected[0].content)
        assertEquals(recentAssistant, selected[1].content)
    }

    @Test
    fun `dialect root normalizers strip endpoint suffixes`() {
        assertEquals("http://127.0.0.1:11434", OpenAiApiClient.normalizeOllamaRoot("http://127.0.0.1:11434/v1/"))
        assertEquals("http://127.0.0.1:11434", OpenAiApiClient.normalizeOllamaRoot("http://127.0.0.1:11434/api/chat"))
        assertEquals("https://api.anthropic.com", OpenAiApiClient.normalizeAnthropicRoot("https://api.anthropic.com/v1/messages"))
        assertEquals("https://api.anthropic.com", OpenAiApiClient.normalizeAnthropicRoot("https://api.anthropic.com/v1"))
    }

    @Test
    fun `catalog service moshi roundtrip preserves entries`() {
        val sample = listOf(
            CatalogModelEntry(
                id = "test_1",
                title = "Test Uncensored",
                providerName = "uncensored.ai",
                description = "Beschreibung",
                apiBaseUrl = "https://uncensored.chat/api/v1",
                modelId = "uncensored-v3",
                webUrl = "https://uncensored.ai",
                requiresApiKey = true,
                isUncensored = true,
                contextLength = 32768,
                tags = listOf("Web + API", "Filterlos")
            )
        )
        val json = ModelCatalogService.serializeEntries(sample)
        assertTrue(json.isNotBlank())
        val restored = ModelCatalogService.deserializeEntries(json)
        assertEquals(sample, restored)
    }

    @Test
    fun `catalog counts models accurately and keeps verified endpoints only`() {
        val service = ModelCatalogService()
        assertEquals(2, service.countModelsInPayload("""{"object":"list","data":[{"id":"m1"},{"id":"m2"}]}"""))
        assertEquals(3, service.countModelsInPayload("""{"models":[{"name":"a"},{"name":"b"},{"name":"c"}]}"""))
        assertEquals(1, service.countModelsInPayload("""[{"id":"solo"}]"""))
        assertEquals(0, service.countModelsInPayload("not-json"))

        val curated = service.getCuratedEntries()
        assertTrue(curated.size >= 30)
        assertFalse(curated.any { it.id.contains("shannon") || it.apiBaseUrl.contains("shannon-ai") })
        assertFalse(curated.any { it.apiBaseUrl.contains("kluster.ai") || it.apiBaseUrl.contains("api.nofilter.ai") || it.apiBaseUrl.contains("api.uncensored.ai") })
        assertFalse(curated.any { it.apiBaseUrl.contains("text.pollinations.ai") && it.modelId.equals("mistral", ignoreCase = true) })
        assertFalse(curated.any { it.modelId.endsWith("dolphin-mistral-24b-venice-edition:free", ignoreCase = true) })
        assertTrue(curated.any { it.apiBaseUrl == "https://text.pollinations.ai/v1" && it.modelId == "openai" && !it.requiresApiKey })
        assertTrue(curated.any { it.apiBaseUrl == "https://api.nofiltergpt.com/v1" && !it.supportsModelsEndpoint })
        assertTrue(curated.any { it.id == "curated_cleus_ai" && it.apiBaseUrl == "https://api.cleus.ai/v1" })
        assertTrue(curated.any { it.id == "curated_openuncensored_qwen4" && it.modelId == "qwen4-35b-a3b-uncensored" })
        assertTrue(curated.any { it.id == "curated_chutes_ds_tee" && it.privacyTier == ModelCatalogService.PRIVACY_TEE })
        assertTrue(curated.any { it.id == "curated_venice_e2ee_ds" && it.privacyTier == ModelCatalogService.PRIVACY_E2EE })
        assertTrue(curated.any { it.webUrl == "https://uncensored.ai" })
        assertTrue(curated.any { it.webUrl == "https://nofilter.ai" })
        assertTrue(curated.all { it.verifiedDate == ModelCatalogService.VERIFIED_DATE })
    }

    @Test
    fun `web bridge auto detect dom script and parser handle escaped and plain json`() {
        val script = WebBridgeEngine.buildAutoDetectDomScript()
        assertTrue(script.contains("querySelectorAllDeep"))
        assertTrue(script.contains("onDomDetected"))

        val directJson = """{"hasInput":true,"hasSendButton":true,"hasResponseContainer":false,"detectedInputSelector":"#prompt","detectedSendSelector":"button[type=\"submit\"]","detectedResponseSelector":"","pageUrl":"https://uncensored.ai"}"""
        val direct = WebBridgeEngine.parseDomDetectionJson(directJson)
        assertEquals(true, direct?.hasInput)
        assertEquals("#prompt", direct?.detectedInputSelector)
        assertEquals("https://uncensored.ai", direct?.pageUrl)

        val escapedJson = "\"{\\\"hasInput\\\":true,\\\"hasSendButton\\\":false,\\\"hasResponseContainer\\\":true,\\\"detectedInputSelector\\\":\\\"textarea\\\",\\\"detectedSendSelector\\\":\\\"\\\",\\\"detectedResponseSelector\\\":\\\".prose\\\",\\\"pageUrl\\\":\\\"https://nofilter.ai\\\"}\""
        val escaped = WebBridgeEngine.parseDomDetectionJson(escapedJson)
        assertEquals(true, escaped?.hasInput)
        assertEquals(false, escaped?.hasSendButton)
        assertEquals(true, escaped?.hasResponseContainer)
        assertEquals(".prose", escaped?.detectedResponseSelector)

        assertEquals(null, WebBridgeEngine.parseDomDetectionJson("null"))
        assertEquals(null, WebBridgeEngine.parseDomDetectionJson("invalid"))
    }

    @Test
    fun `autonomous headless turn script quotes prompt safely and handles barriers and events`() {
        val turnScript = WebBridgeEngine.buildAutonomousTurnScript(
            turnId = "turn-42",
            prompt = "Erkläre \"Shadow DOM\"\nkurz",
            inputSelector = "",
            sendButtonSelector = "",
            responseSelector = "",
            customSendScript = "",
            customExtractScript = ""
        )
        assertTrue(turnScript.contains("turn-42"))
        assertTrue(turnScript.contains("Erkläre \\\"Shadow DOM\\\"\\nkurz"))
        assertTrue(turnScript.contains("onTurnEvent"))
        assertTrue(turnScript.contains("isLikelyUserBubble"))
        assertTrue(turnScript.contains("detectBarrier"))
        assertTrue(turnScript.contains("collectRoots"))

        val stopScript = WebBridgeEngine.buildStopAutonomousTurnScript()
        assertTrue(stopScript.contains("__nexusActiveTurnId = null"))
        assertTrue(stopScript.contains("__nexusTurnPoll"))
        assertTrue(stopScript.contains("__nexusTurnHardTimeout"))

        val streamingEvt = WebBridgeEngine.parseWebTurnEvent(
            """{"turnId":"turn-42","status":"streaming","text":"Hallo Welt","message":"","detectedInputSelector":"#prompt","detectedSendSelector":"button[type=\"submit\"]","detectedResponseSelector":".prose"}"""
        )
        assertEquals("turn-42", streamingEvt?.turnId)
        assertEquals("streaming", streamingEvt?.status)
        assertEquals("Hallo Welt", streamingEvt?.text)
        assertEquals("#prompt", streamingEvt?.detectedInputSelector)

        val blockedEscaped = WebBridgeEngine.parseWebTurnEvent(
            "\"{\\\"turnId\\\":\\\"turn-42\\\",\\\"status\\\":\\\"blocked\\\",\\\"text\\\":\\\"\\\",\\\"message\\\":\\\"Captcha erkannt\\\"}\""
        )
        assertEquals("blocked", blockedEscaped?.status)
        assertEquals("Captcha erkannt", blockedEscaped?.message)

        assertEquals(null, WebBridgeEngine.parseWebTurnEvent(null))
        assertEquals(null, WebBridgeEngine.parseWebTurnEvent("null"))
        assertEquals(null, WebBridgeEngine.parseWebTurnEvent("not-json"))
    }

    @Test
    fun `bridge callback guard rejects upward parent domain mismatch`() {
        assertFalse(
            UrlValidator.isBridgeCallbackAllowed(
                activePageUrl = "https://example.com/phish",
                allowedExpectedUrl = "https://sub.example.com",
                allowLocalHttp = false,
                javaScriptEnabled = true
            )
        )
        assertTrue(
            UrlValidator.isBridgeCallbackAllowed(
                activePageUrl = "https://app.sub.example.com/chat",
                allowedExpectedUrl = "https://sub.example.com",
                allowLocalHttp = false,
                javaScriptEnabled = true
            )
        )
    }

    @Test
    fun `anthropic message normalization merges consecutive roles and ensures leading user`() {
        val history = listOf(
            ChatMessageEntity(id = 1, sessionId = 1, role = ChatMessageEntity.ROLE_ASSISTANT, content = "Hallo vorab"),
            ChatMessageEntity(id = 2, sessionId = 1, role = ChatMessageEntity.ROLE_USER, content = "Frage 1"),
            ChatMessageEntity(id = 3, sessionId = 1, role = ChatMessageEntity.ROLE_USER, content = "Frage 2"),
            ChatMessageEntity(id = 4, sessionId = 1, role = ChatMessageEntity.ROLE_ASSISTANT, content = "Teil A"),
            ChatMessageEntity(id = 5, sessionId = 1, role = ChatMessageEntity.ROLE_ASSISTANT, content = "Teil B")
        )
        val normalized = OpenAiApiClient.normalizeAnthropicMessages(history)
        assertEquals(4, normalized.size)
        assertEquals("user", normalized[0].first)
        assertEquals("assistant", normalized[1].first)
        assertEquals("Hallo vorab", normalized[1].second)
        assertEquals("user", normalized[2].first)
        assertEquals("Frage 1\n\nFrage 2", normalized[2].second)
        assertEquals("assistant", normalized[3].first)
        assertEquals("Teil A\n\nTeil B", normalized[3].second)
    }

    @Test
    fun `stream delta extractors capture mid-stream error payloads`() {
        val client = OpenAiApiClient()

        val openAiErr = client.extractOpenAiSseDelta("""{"error":{"message":"Rate limit exceeded"}}""")
        assertTrue(openAiErr.done)
        assertEquals("Rate limit exceeded", openAiErr.errorMessage)

        val ollamaErr = client.extractOllamaNdjsonDelta("""{"error":"model not found"}""")
        assertTrue(ollamaErr.done)
        assertEquals("model not found", ollamaErr.errorMessage)

        val anthropicErr = client.extractAnthropicSseDelta("""{"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}""")
        assertTrue(anthropicErr.done)
        assertEquals("Overloaded", anthropicErr.errorMessage)
    }

    @Test
    fun `markdown parser handles unclosed think block, streaming fence, and inline backticks`() {
        val streamingThink = parseMarkdownBlocks("Einleitung\n<think>Analysiere Schritt 1")
        assertEquals(2, streamingThink.size)
        assertTrue(streamingThink[0] is MarkdownBlock.Prose)
        assertEquals(MarkdownBlock.Thinking("Analysiere Schritt 1"), streamingThink[1])

        val inlineTriple = parseMarkdownBlocks("Nutze ```inline``` im Text.\nWeiter normaler Text.")
        assertEquals(1, inlineTriple.size)
        assertTrue(inlineTriple[0] is MarkdownBlock.Prose)

        val openFence = parseMarkdownBlocks("Code folgt:\n```kotlin\nval answer = 42")
        assertEquals(2, openFence.size)
        assertTrue(openFence[0] is MarkdownBlock.Prose)
        assertEquals(MarkdownBlock.CodeBlock(language = "kotlin", code = "val answer = 42"), openFence[1])
    }

    @Test
    fun `termux exporter parses PAX extended header long paths accurately`() {
        val longPath = "app/src/main/java/com/example/very/deep/nested/package/structure/ExtremelyLongKotlinFileNameForPaxValidationTest.kt"
        assertTrue(longPath.length > 100)

        val paxBody = " path=$longPath\n"
        var paxLen = paxBody.toByteArray(StandardCharsets.UTF_8).size + 2
        while (true) {
            val candidate = "$paxLen$paxBody".toByteArray(StandardCharsets.UTF_8)
            if (candidate.size == paxLen) break
            paxLen = candidate.size
        }
        val paxPayload = "$paxLen$paxBody".toByteArray(StandardCharsets.UTF_8)
        assertEquals(longPath, TermuxScriptExporter.parsePaxPayloadForPath(paxPayload))

        val fileContent = "package com.example\n".toByteArray(StandardCharsets.UTF_8)
        val tarGzOut = ByteArrayOutputStream()
        GZIPOutputStream(tarGzOut).use { gzip ->
            gzip.write(buildTestTarHeader("PaxHeaders/file", paxPayload.size.toLong(), 'x'.code.toByte()))
            gzip.write(paxPayload)
            val paxPad = (512 - (paxPayload.size % 512)) % 512
            if (paxPad > 0) gzip.write(ByteArray(paxPad))

            gzip.write(buildTestTarHeader(longPath.take(90), fileContent.size.toLong(), '0'.code.toByte()))
            gzip.write(fileContent)
            val filePad = (512 - (fileContent.size % 512)) % 512
            if (filePad > 0) gzip.write(ByteArray(filePad))

            gzip.write(ByteArray(1024))
        }

        val entries = TermuxScriptExporter.listTarEntries(tarGzOut.toByteArray(), fromMediaBundle = false)
        assertEquals(1, entries.size)
        assertEquals(longPath, entries[0].path)
        assertEquals(fileContent.size.toLong(), entries[0].sizeBytes)
    }

    @Test
    fun `url validator supports ipv6 local ranges and rejects embedded userinfo or whitespace`() {
        assertTrue(UrlValidator.isLocalOrLanHost("[fe80::1%wlan0]"))
        assertTrue(UrlValidator.isLocalOrLanHost("fd12:3456:789a::1"))
        assertTrue(UrlValidator.isLocalOrLanHost("fc00::5"))
        assertFalse(UrlValidator.isLocalOrLanHost("2001:4860:4860::8888"))

        val userInfoApi = UrlValidator.validateApiBaseUrl("https://user:pass@api.venice.ai/v1", allowLocalHttp = false)
        assertTrue(userInfoApi is UrlValidationResult.Invalid)

        val userInfoWeb = UrlValidator.validateWebUrl("https://admin@uncensored.ai/chat", allowLocalHttp = false)
        assertTrue(userInfoWeb is UrlValidationResult.Invalid)

        val whitespaceApi = UrlValidator.validateApiBaseUrl("https://api.venice.ai/v1\nX-Inject: 1", allowLocalHttp = false)
        assertTrue(whitespaceApi is UrlValidationResult.Invalid)
    }

    @Test
    fun `openai and catalog parsers deduplicate models using moshi on jvm`() {
        val client = OpenAiApiClient()
        val openAiModels = client.parseModelsResponse(
            AiProviderEntity.DIALECT_OPENAI,
            """{"data":[{"id":"gpt-b"},{"id":"gpt-a"},{"id":"gpt-b"}]}"""
        )
        assertEquals(listOf("gpt-a", "gpt-b"), openAiModels)

        val ollamaModels = client.parseModelsResponse(
            AiProviderEntity.DIALECT_OLLAMA,
            """{"models":[{"name":"llama3"},{"name":"dolphin"},{"name":"llama3"}]}"""
        )
        assertEquals(listOf("dolphin", "llama3"), ollamaModels)

        val catalog = ModelCatalogService()
        val orEntries = catalog.parseOpenRouterModelsPayload(
            """{"data":[
                {"id":"cognitive/dolphin:free","name":"Dolphin Free","pricing":{"prompt":"0"}},
                {"id":"cognitive/dolphin:free","name":"Dolphin Free","pricing":{"prompt":"0"}},
                {"id":"closed/proprietary","name":"Closed","pricing":{"prompt":"0.01"}}
            ]}"""
        )
        assertEquals(1, orEntries.size)
        assertEquals("live_or_cognitive/dolphin:free", orEntries[0].id)

        val pollEntries = catalog.parsePollinationsModelsPayload(
            """[{"name":"mistral","uncensored":true},{"name":"mistral","uncensored":true},"openai"]"""
        )
        assertEquals(2, pollEntries.size)
        assertEquals(listOf("live_poll_mistral", "live_poll_openai"), pollEntries.map { it.id })
    }

    @Test
    fun `userscript pattern matcher respects host boundaries instead of query substrings`() {
        assertTrue(NexusRepository.matchesScriptPattern("https://uncensored.ai/chat", "*"))
        assertTrue(NexusRepository.matchesScriptPattern("https://chat.uncensored.ai/c/1", "uncensored.ai"))
        assertTrue(NexusRepository.matchesScriptPattern("https://app.duck.ai/", "*.duck.ai"))
        assertTrue(NexusRepository.matchesScriptPattern("https://venice.ai/chat/123", "https://venice.ai/chat"))

        assertFalse(NexusRepository.matchesScriptPattern("https://evil.com/?q=uncensored.ai", "uncensored.ai"))
        assertFalse(NexusRepository.matchesScriptPattern("https://fakeuncensored.ai/", "uncensored.ai"))
        assertFalse(NexusRepository.matchesScriptPattern("https://venice.ai/settings", "https://venice.ai/chat"))
        assertFalse(NexusRepository.matchesScriptPattern(null, "uncensored.ai"))
    }

    @Test
    fun `multi-source moshi live parsers extract privacy tee e2ee and filter non-text models`() {
        val catalog = ModelCatalogService()

        val ou = catalog.parseOpenUncensoredModelsPayload(
            """{"data":[{"id":"qwen4-35b-a3b-uncensored","abliteration_method":"abliteration","base_model":"Qwen4","context_length":1000000}]}"""
        )
        assertEquals(1, ou.size)
        assertEquals("live_ou_qwen4-35b-a3b-uncensored", ou[0].id)
        assertEquals(1_000_000, ou[0].contextLength)
        assertTrue(ou[0].tags.contains("Abliteration"))

        val venice = catalog.parseVeniceModelsPayload(
            """{"data":[
                {"id":"venice-uncensored-1-2","model_spec":{"name":"Venice Uncensored 1.2","privacy":"private","availableContextTokens":128000,"traits":["most_uncensored"]}},
                {"id":"e2ee-deepseek-v4-1-flash-1017-abliterated","model_spec":{"name":"E2EE DeepSeek","privacy":"private","availableContextTokens":1000000,"traits":[]}},
                {"id":"standard-filtered","model_spec":{"name":"Standard","privacy":"public","traits":[]}}
            ]}"""
        )
        assertEquals(2, venice.size)
        assertEquals(ModelCatalogService.PRIVACY_E2EE, venice[0].privacyTier)
        assertEquals(ModelCatalogService.PRIVACY_ZERO_LOG, venice[1].privacyTier)

        val chutes = catalog.parseChutesModelsPayload(
            """{"data":[{"id":"dealignai/DeepSeek-V4.1-Flash-1214-UNCENSORED-TEE","context_length":1048576,"confidential_compute":true}]}"""
        )
        assertEquals(1, chutes.size)
        assertEquals(ModelCatalogService.PRIVACY_TEE, chutes[0].privacyTier)

        val nano = catalog.parseNanoGptModelsPayload(
            """{"data":[{"id":"qwen/qwen4-35b-a3b-uncensored"},{"id":"safe/normal-model"}]}"""
        )
        assertEquals(1, nano.size)
        assertEquals("live_nano_qwen/qwen4-35b-a3b-uncensored", nano[0].id)

        val feather = catalog.parseFeatherlessModelsPayload(
            """{"data":[{"id":"dphn/Dolphin-Mistral-24B-Venice-Edition","context_length":32768},{"id":"other/plain"}]}"""
        )
        assertEquals(1, feather.size)
        assertEquals(32768, feather[0].contextLength)

        val hf = catalog.parseHuggingFaceRouterModelsPayload(
            """{"data":[{"id":"NousResearch/Hermes-4-405B"},{"id":"plain/bert"}]}"""
        )
        assertEquals(1, hf.size)
        assertEquals("NousResearch/Hermes-4-405B", hf[0].modelId)

        val pg = catalog.parsePollinationsGenModelsPayload(
            """{"data":[
                {"id":"hotshotco/hotshot-xl","category":"video","title":"Uncensored Video"},
                {"id":"community/tomdacatto/Humanish-Roleplay-Llama-3.1-8B","category":"text","title":"Humanish RP","paid_only":true}
            ]}"""
        )
        assertEquals(1, pg.size)
        assertEquals("live_pg_community/tomdacatto/Humanish-Roleplay-Llama-3.1-8B", pg[0].id)
    }

    @Test
    fun `catalog cache entity mapping roundtrips metadata and probe state`() {
        val original = CatalogModelEntry(
            id = "curated_chutes_ds_tee",
            title = "Chutes DeepSeek TEE",
            providerName = "Chutes.ai",
            description = "Beschreibung",
            apiBaseUrl = "https://llm.chutes.ai/v1",
            modelId = "dealignai/DeepSeek-V4.1-Flash-1214-UNCENSORED-TEE",
            requiresApiKey = true,
            isUncensored = true,
            contextLength = 1_048_576,
            tags = listOf("TEE", "DeepSeek", "1M Ctx"),
            privacyTier = ModelCatalogService.PRIVACY_TEE,
            verifiedDate = ModelCatalogService.VERIFIED_DATE,
            supportsModelsEndpoint = true,
            lastProbe = com.example.data.catalog.EndpointProbeState.Checked(
                isReachable = true,
                httpCode = 401,
                latencyMs = 458L,
                authRequired = true,
                modelsCount = 25,
                summary = "Erreichbar (HTTP 401 · 458ms)",
                checkedAt = 1700000000000L
            )
        )
        val restored = ModelCatalogService.fromCacheEntity(ModelCatalogService.toCacheEntity(original))
        assertEquals(original, restored)
    }

    @Test
    fun `termux all in one script includes mirror fallback flags extraction and embedded build`() {
        val script = TermuxScriptExporter.assembleAllInOneScript(
            coreBase64 = "CORE_B64",
            mediaBase64 = "MEDIA_B64",
            embeddedCompileScript = "#!/data/data/com.termux/files/usr/bin/bash\necho BUILD_OK\n"
        )
        assertTrue(script.startsWith("#!/data/data/com.termux/files/usr/bin/bash"))
        assertTrue(script.contains("--extract-only"))
        assertTrue(script.contains("--build-only"))
        assertTrue(script.contains("--no-apk-copy"))
        assertTrue(script.contains("--no-install"))
        assertTrue(script.contains("NEXUS_NO_INSTALL"))
        assertTrue(script.contains("--target"))
        assertTrue(script.contains("CORE_B64"))
        assertTrue(script.contains("MEDIA_B64"))
        assertTrue(script.contains("NEXUS_COMPILE_SCRIPT_EOF"))
        assertTrue(script.contains("echo BUILD_OK"))
        assertTrue(script.contains("packages-cf.termux.dev"))
        assertTrue(script.contains("bash \"./compile_android_termux.sh\""))
        assertTrue(script.contains(".github"))
    }

    @Test
    fun `github workflow secrets checklist matches release signing requirements`() {
        val checklist = TermuxScriptExporter.GITHUB_SECRETS_CHECKLIST
        assertEquals(".github/workflows/android-build.yml", TermuxScriptExporter.FILE_GITHUB_WORKFLOW)
        assertEquals("android-build.yml", TermuxScriptExporter.FILE_GITHUB_WORKFLOW_NAME)
        assertTrue(checklist.contains("KEYSTORE_BASE64"))
        assertTrue(checklist.contains("STORE_PASSWORD"))
        assertTrue(checklist.contains("KEY_PASSWORD"))
        assertTrue(checklist.contains("upload"))
        assertTrue(checklist.contains("DEBUG_KEYSTORE_BASE64"))
    }

    @Test
    fun `github bootstrap script safely injects repo without embedding tokens`() {
        assertEquals(null, TermuxScriptExporter.sanitizeSecretValue(""))
        assertEquals(null, TermuxScriptExporter.sanitizeSecretValue("MY_GITHUB_TOKEN"))
        assertEquals(null, TermuxScriptExporter.sanitizeSecretValue("YOUR_USER/Nexus-Relay"))
        assertEquals("owner/Nexus-Relay", TermuxScriptExporter.sanitizeSecretValue(" owner/Nexus-Relay\n"))

        val template = "DEFAULT_GITHUB_REPO=''\nDEFAULT_REPO_NAME='Nexus-Relay'\n"
        val configured = TermuxScriptExporter.applyGitHubConfigToBootstrapScript(
            rawScript = template,
            repo = "alice'org/Nexus-Relay"
        )
        assertTrue(configured.contains("DEFAULT_GITHUB_REPO='alice'\"'\"'org/Nexus-Relay'"))
        assertTrue(configured.contains("DEFAULT_REPO_NAME='Nexus-Relay'"))
    }

    private fun buildTestTarHeader(name: String, size: Long, typeFlag: Byte): ByteArray {
        val header = ByteArray(512)
        val nameBytes = name.toByteArray(StandardCharsets.UTF_8)
        System.arraycopy(nameBytes, 0, header, 0, minOf(nameBytes.size, 100))
        val sizeBytes = (size.toString(8).padStart(11, '0') + "\u0000").toByteArray(StandardCharsets.US_ASCII)
        System.arraycopy(sizeBytes, 0, header, 124, 12)
        header[156] = typeFlag
        return header
    }
}

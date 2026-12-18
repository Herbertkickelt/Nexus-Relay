package com.example

import com.example.data.catalog.CatalogModelEntry
import com.example.data.catalog.ModelCatalogService
import com.example.data.local.ChatMessageEntity
import com.example.data.remote.OpenAiApiClient
import com.example.security.UrlValidationResult
import com.example.security.UrlValidator
import com.example.web.WebBridgeEngine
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
        assertFalse(curated.any { it.id.contains("shannon") || it.apiBaseUrl.contains("shannon-ai") })
        assertTrue(curated.any { it.id == "curated_cleus_ai" && it.apiBaseUrl == "https://api.cleus.ai/v1" })
        assertTrue(curated.any { it.id == "curated_openuncensored" && it.modelId == "qwen4-35b-a3b-uncensored" })
        assertTrue(curated.any { it.webUrl == "https://uncensored.ai" })
        assertTrue(curated.any { it.webUrl == "https://nofilter.ai" })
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
}

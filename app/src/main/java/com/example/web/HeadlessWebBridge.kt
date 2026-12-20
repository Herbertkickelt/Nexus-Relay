package com.example.web

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.http.SslError
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.WebAiProfileEntity
import com.example.data.repository.NexusRepository
import com.example.security.UrlValidator
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

data class HeadlessWebState(
    val profileId: Long? = null,
    val profileName: String = "",
    val targetUrl: String = "",
    val currentUrl: String = "",
    val loadProgress: Int = 0,
    val isPageReady: Boolean = false,
    val domDetection: WebDomDetectionResult? = null,
    val activeTurnId: String? = null,
    val phaseLabel: String = "Bereit"
)

sealed interface HeadlessTurnUpdate {
    val turnId: String

    data class Status(override val turnId: String, val message: String) : HeadlessTurnUpdate
    data class Streaming(override val turnId: String, val fullTextSoFar: String) : HeadlessTurnUpdate
    data class Completed(override val turnId: String, val finalText: String) : HeadlessTurnUpdate
    data class Failed(
        override val turnId: String,
        val message: String,
        val needsManualLogin: Boolean = false
    ) : HeadlessTurnUpdate
}

private data class PendingHeadlessTurn(
    val turnId: String,
    val profile: WebAiProfileEntity,
    val prompt: String
)

class HeadlessWebBridgeCoordinator(
    private val repository: NexusRepository,
    private val scope: CoroutineScope
) {
    private val _state = MutableStateFlow(HeadlessWebState())
    val state: StateFlow<HeadlessWebState> = _state.asStateFlow()

    private val _turnUpdates = MutableSharedFlow<HeadlessTurnUpdate>(extraBufferCapacity = 64)
    val turnUpdates: SharedFlow<HeadlessTurnUpdate> = _turnUpdates.asSharedFlow()

    private var desiredProfile: WebAiProfileEntity? = null
    private var pendingTurn: PendingHeadlessTurn? = null
    private var pendingTimeoutJob: Job? = null
    private var evalJs: ((String) -> Unit)? = null
    private var evalJsWithResult: ((String, (String?) -> Unit) -> Unit)? = null
    private var loadUrlAction: ((WebAiProfileEntity) -> Unit)? = null

    @Volatile
    private var liveCurrentUrl: String = ""

    @Volatile
    private var liveExpectedUrl: String = ""

    @Volatile
    private var liveAllowHttp: Boolean = false

    @Volatile
    private var liveJsEnabled: Boolean = true

    @Volatile
    private var hasMainFrameError: Boolean = false

    internal fun attachWebViewCallbacks(
        runJs: (String) -> Unit,
        runJsWithResult: (String, (String?) -> Unit) -> Unit,
        loadProfileUrl: (WebAiProfileEntity) -> Unit
    ) {
        evalJs = runJs
        evalJsWithResult = runJsWithResult
        loadUrlAction = loadProfileUrl
        desiredProfile?.let { profile ->
            if (!_state.value.isPageReady && _state.value.currentUrl.isBlank()) {
                ensureProfileLoaded(profile)
            }
        }
    }

    internal fun detachWebViewCallbacks() {
        evalJs = null
        evalJsWithResult = null
        loadUrlAction = null
    }

    fun isBridgeCallAllowed(): Boolean {
        return UrlValidator.isBridgeCallbackAllowed(
            activePageUrl = liveCurrentUrl,
            allowedExpectedUrl = liveExpectedUrl,
            allowLocalHttp = liveAllowHttp,
            javaScriptEnabled = liveJsEnabled
        )
    }

    fun isNavigationUrlAllowed(url: String?): Boolean {
        return UrlValidator.isSafeWebNavigationUri(url, liveAllowHttp)
    }

    fun ensureProfileLoaded(profile: WebAiProfileEntity, forceReload: Boolean = false) {
        val currentState = _state.value
        val sameProfileAndUrl = currentState.profileId == profile.id &&
            hostMatches(currentState.targetUrl, profile.url)
        desiredProfile = profile
        liveExpectedUrl = profile.url
        liveAllowHttp = profile.allowLocalHttp
        liveJsEnabled = profile.javaScriptEnabled

        if (forceReload || !sameProfileAndUrl || (!currentState.isPageReady && currentState.loadProgress == 0)) {
            liveCurrentUrl = profile.url
            _state.value = HeadlessWebState(
                profileId = profile.id,
                profileName = profile.name,
                targetUrl = profile.url,
                currentUrl = profile.url,
                loadProgress = 5,
                isPageReady = false,
                phaseLabel = "Lade ${profile.name} unsichtbar…"
            )
            loadUrlAction?.invoke(profile)
        }
    }

    fun submitAutonomousTurn(profile: WebAiProfileEntity, prompt: String): String {
        val turnId = UUID.randomUUID().toString()
        desiredProfile = profile
        liveExpectedUrl = profile.url
        liveAllowHttp = profile.allowLocalHttp
        liveJsEnabled = profile.javaScriptEnabled

        if (!profile.javaScriptEnabled) {
            _turnUpdates.tryEmit(
                HeadlessTurnUpdate.Failed(
                    turnId = turnId,
                    message = "JavaScript ist für ${profile.name} deaktiviert. Bitte im Profil aktivieren."
                )
            )
            return turnId
        }

        val currentState = _state.value
        val profileReady = currentState.profileId == profile.id &&
            hostMatches(currentState.targetUrl, profile.url) &&
            currentState.isPageReady &&
            evalJs != null

        _state.value = currentState.copy(
            activeTurnId = turnId,
            phaseLabel = if (profileReady) "Erkenne Textfeld & sende…" else "Lade ${profile.name} im Hintergrund…"
        )

        val turn = PendingHeadlessTurn(turnId = turnId, profile = profile, prompt = prompt)
        if (profileReady) {
            pendingTurn = null
            dispatchTurnScript(turn)
        } else {
            pendingTurn = turn
            ensureProfileLoaded(profile)
            schedulePendingLoadTimeout(turnId, profile.name)
        }
        return turnId
    }

    private fun schedulePendingLoadTimeout(turnId: String, profileName: String) {
        pendingTimeoutJob?.cancel()
        pendingTimeoutJob = scope.launch {
            delay(30_000L)
            val queued = pendingTurn
            if (queued != null && queued.turnId == turnId) {
                pendingTurn = null
                if (_state.value.activeTurnId == turnId) {
                    _state.value = _state.value.copy(activeTurnId = null, phaseLabel = "Zeitüberschreitung beim Laden")
                    _turnUpdates.tryEmit(
                        HeadlessTurnUpdate.Failed(
                            turnId = turnId,
                            message = "$profileName hat im Hintergrund nicht rechtzeitig geantwortet. Bitte Verbindung oder Web-Tab prüfen.",
                            needsManualLogin = true
                        )
                    )
                }
            }
        }
    }

    fun cancelActiveTurn() {
        pendingTimeoutJob?.cancel()
        pendingTurn = null
        val prevTurn = _state.value.activeTurnId
        if (prevTurn != null) {
            evalJs?.invoke(WebBridgeEngine.buildStopAutonomousTurnScript())
        }
        _state.value = _state.value.copy(
            activeTurnId = null,
            phaseLabel = "Bereit"
        )
    }

    fun resetConversation() {
        cancelActiveTurn()
        val profile = desiredProfile ?: return
        val runner = evalJsWithResult
        if (_state.value.isPageReady && profile.javaScriptEnabled && runner != null) {
            runner(WebBridgeEngine.buildResetWebChatScript()) { raw ->
                val res = WebBridgeEngine.parseEvaluateResult(raw)
                if (!res.ok) {
                    ensureProfileLoaded(profile, forceReload = true)
                }
            }
        } else if (evalJs != null) {
            ensureProfileLoaded(profile, forceReload = true)
        }
    }

    internal fun onRenderProcessCrashed() {
        pendingTimeoutJob?.cancel()
        pendingTurn = null
        val activeTurn = _state.value.activeTurnId
        _state.value = _state.value.copy(
            activeTurnId = null,
            isPageReady = false,
            loadProgress = 0,
            phaseLabel = "WebView wird wiederhergestellt…"
        )
        if (activeTurn != null) {
            _turnUpdates.tryEmit(
                HeadlessTurnUpdate.Failed(
                    turnId = activeTurn,
                    message = "Hintergrund-WebView wurde vom System neu gestartet. Bitte Anfrage erneut senden."
                )
            )
        }
    }

    internal fun onPageStarted(url: String?) {
        val isErrorPage = url?.startsWith("chrome-error://", ignoreCase = true) == true
        hasMainFrameError = isErrorPage
        if (!url.isNullOrBlank() && !isErrorPage) {
            liveCurrentUrl = url
        }
        val cur = _state.value
        _state.value = cur.copy(
            currentUrl = url?.takeIf { it.isNotBlank() && !isErrorPage } ?: cur.currentUrl,
            loadProgress = 15,
            isPageReady = false,
            domDetection = null,
            phaseLabel = "Lade ${cur.profileName}…"
        )
    }

    internal fun onProgressChanged(progress: Int, url: String?) {
        val isErrorPage = url?.startsWith("chrome-error://", ignoreCase = true) == true
        if (!url.isNullOrBlank() && !isErrorPage) {
            liveCurrentUrl = url
        }
        val cur = _state.value
        _state.value = cur.copy(
            currentUrl = url?.takeIf { it.isNotBlank() && !isErrorPage } ?: cur.currentUrl,
            loadProgress = progress
        )
    }

    internal fun onPageFinished(url: String?, onRunJs: (String) -> Unit) {
        val isErrorPage = url?.startsWith("chrome-error://", ignoreCase = true) == true
        if (hasMainFrameError || isErrorPage) {
            _state.value = _state.value.copy(
                loadProgress = 100,
                isPageReady = false
            )
            return
        }
        if (!url.isNullOrBlank()) {
            liveCurrentUrl = url
        }
        val cur = _state.value
        _state.value = cur.copy(
            currentUrl = url?.takeIf { it.isNotBlank() } ?: cur.currentUrl,
            loadProgress = 100,
            isPageReady = true,
            phaseLabel = "Textfeld-Erkennung aktiv…"
        )

        val profile = desiredProfile ?: return
        if (profile.javaScriptEnabled) {
            if (profile.onPageFinishedScript.isNotBlank()) {
                onRunJs(WebBridgeEngine.buildArbitraryJsScript(profile.onPageFinishedScript))
            }
            scope.launch {
                val autoScripts = repository.getEnabledScriptsForUrl(url).filter { it.runOnPageLoad }
                autoScripts.forEach { script ->
                    onRunJs(WebBridgeEngine.buildArbitraryJsScript(script.code))
                }
            }
            onRunJs(WebBridgeEngine.buildAutoDetectDomScript())
        }

        val queued = pendingTurn
        if (queued != null && queued.profile.id == profile.id) {
            pendingTurn = null
            pendingTimeoutJob?.cancel()
            // Brief SPA hydration delay so React/Next.js mounts textareas cleanly
            scope.launch {
                delay(450L)
                if (_state.value.activeTurnId == queued.turnId) {
                    dispatchTurnScript(queued)
                }
            }
        }
    }

    internal fun onPageError(description: String) {
        hasMainFrameError = true
        val queued = pendingTurn
        val activeTurn = queued?.turnId ?: _state.value.activeTurnId
        pendingTurn = null
        pendingTimeoutJob?.cancel()
        _state.value = _state.value.copy(
            activeTurnId = null,
            isPageReady = false,
            phaseLabel = "Ladefehler: $description"
        )
        if (activeTurn != null) {
            _turnUpdates.tryEmit(
                HeadlessTurnUpdate.Failed(
                    turnId = activeTurn,
                    message = "Hintergrund-Webseite konnte nicht geladen werden: $description"
                )
            )
        }
    }

    internal fun onDomDetectedPayload(rawJson: String) {
        val parsed = WebBridgeEngine.parseDomDetectionJson(rawJson) ?: return
        val cur = _state.value
        val label = when {
            parsed.hasInput && parsed.hasSendButton -> "Textfeld & Senden bereit ✓"
            parsed.hasInput -> "Textfeld erkannt ✓"
            else -> "Suche Textfeld…"
        }
        _state.value = cur.copy(domDetection = parsed, phaseLabel = label)
        persistDetectedSelectorsIfHelpful(
            detectedInput = parsed.detectedInputSelector,
            detectedSend = parsed.detectedSendSelector,
            detectedResponse = parsed.detectedResponseSelector
        )
    }

    internal fun onTurnEventPayload(rawJson: String) {
        val event = WebBridgeEngine.parseWebTurnEvent(rawJson) ?: return
        val activeTurn = _state.value.activeTurnId
        if (event.turnId.isBlank() || (activeTurn != null && event.turnId != activeTurn)) return

        persistDetectedSelectorsIfHelpful(
            detectedInput = event.detectedInputSelector,
            detectedSend = event.detectedSendSelector,
            detectedResponse = event.detectedResponseSelector
        )

        when (event.status) {
            "streaming" -> {
                if (event.message.isNotBlank()) {
                    _state.value = _state.value.copy(phaseLabel = event.message)
                    _turnUpdates.tryEmit(HeadlessTurnUpdate.Status(event.turnId, event.message))
                }
                if (event.text.isNotBlank()) {
                    _state.value = _state.value.copy(phaseLabel = "Empfange Antwort aus Web-KI…")
                    _turnUpdates.tryEmit(HeadlessTurnUpdate.Streaming(event.turnId, event.text))
                }
            }
            "completed" -> {
                pendingTimeoutJob?.cancel()
                _state.value = _state.value.copy(
                    activeTurnId = null,
                    phaseLabel = "Bereit ✓"
                )
                _turnUpdates.tryEmit(HeadlessTurnUpdate.Completed(event.turnId, event.text))
            }
            "blocked" -> {
                pendingTimeoutJob?.cancel()
                _state.value = _state.value.copy(
                    activeTurnId = null,
                    phaseLabel = "Anmeldung/Prüfung nötig"
                )
                _turnUpdates.tryEmit(
                    HeadlessTurnUpdate.Failed(
                        turnId = event.turnId,
                        message = event.message.ifBlank { "Anmeldung oder Captcha im Web-Tab erforderlich." },
                        needsManualLogin = true
                    )
                )
            }
            "error" -> {
                pendingTimeoutJob?.cancel()
                _state.value = _state.value.copy(
                    activeTurnId = null,
                    phaseLabel = "Fehler bei Erkennung"
                )
                _turnUpdates.tryEmit(
                    HeadlessTurnUpdate.Failed(
                        turnId = event.turnId,
                        message = event.message.ifBlank { "Web-KI konnte keine Antwort erfassen." },
                        needsManualLogin = false
                    )
                )
            }
        }
    }

    private fun dispatchTurnScript(turn: PendingHeadlessTurn) {
        val runJs = evalJs
        if (runJs == null) {
            _state.value = _state.value.copy(activeTurnId = null, phaseLabel = "WebView nicht bereit")
            _turnUpdates.tryEmit(
                HeadlessTurnUpdate.Failed(turn.turnId, "Hintergrund-WebView nicht initialisiert.")
            )
            return
        }
        val script = WebBridgeEngine.buildAutonomousTurnScript(
            turnId = turn.turnId,
            prompt = turn.prompt,
            inputSelector = turn.profile.inputSelector,
            sendButtonSelector = turn.profile.sendButtonSelector,
            responseSelector = turn.profile.responseSelector,
            customSendScript = turn.profile.customSendScript,
            customExtractScript = turn.profile.customExtractScript
        )
        runJs(script)
    }

    private fun persistDetectedSelectorsIfHelpful(
        detectedInput: String,
        detectedSend: String,
        detectedResponse: String
    ) {
        val profile = desiredProfile ?: return
        val newInput = if (profile.inputSelector.isBlank() && detectedInput.isNotBlank()) detectedInput else profile.inputSelector
        val newSend = if (profile.sendButtonSelector.isBlank() && detectedSend.isNotBlank()) detectedSend else profile.sendButtonSelector
        val newResp = if (profile.responseSelector.isBlank() && detectedResponse.isNotBlank()) detectedResponse else profile.responseSelector

        if (newInput != profile.inputSelector || newSend != profile.sendButtonSelector || newResp != profile.responseSelector) {
            val updated = profile.copy(
                inputSelector = newInput,
                sendButtonSelector = newSend,
                responseSelector = newResp
            )
            desiredProfile = updated
            scope.launch {
                repository.saveWebProfile(updated)
            }
        }
    }

    private fun hostMatches(urlA: String, urlB: String): Boolean {
        val cleanA = urlA.trim().trimEnd('/')
        val cleanB = urlB.trim().trimEnd('/')
        if (cleanA.equals(cleanB, ignoreCase = true)) return true
        val hostA = runCatching { java.net.URI(cleanA).host.orEmpty() }.getOrDefault("")
        val hostB = runCatching { java.net.URI(cleanB).host.orEmpty() }.getOrDefault("")
        return hostA.isNotBlank() && hostA.equals(hostB, ignoreCase = true)
    }
}

@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
fun HeadlessWebViewHost(
    coordinator: HeadlessWebBridgeCoordinator,
    profileId: Long?,
    targetUrl: String,
    thirdPartyCookiesAllowed: Boolean,
    useDesktopUa: Boolean,
    incognitoMode: Boolean,
    allowLocalHttp: Boolean,
    javaScriptEnabled: Boolean,
    hasActiveStandardWebViews: Boolean = true
) {
    val context = LocalContext.current
    var rendererGeneration by remember { mutableIntStateOf(0) }

    val jsBridge = remember(coordinator) {
        NexusJsBridge(
            isOriginAllowed = coordinator::isBridgeCallAllowed,
            onReplyObservedCallback = {},
            onConsoleLogCallback = { _, _ -> },
            onElementPickedCallback = { _, _, _ -> },
            onDomDetectedCallback = coordinator::onDomDetectedPayload,
            onTurnEventCallback = coordinator::onTurnEventPayload
        )
    }

    val backgroundWebView = remember(rendererGeneration, incognitoMode) {
        runCatching {
            object : WebView(context) {
                override fun onTouchEvent(event: MotionEvent?): Boolean = false
                override fun onCheckIsTextEditor(): Boolean = false
            }.apply {
                isFocusable = false
                isFocusableInTouchMode = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                layoutParams = ViewGroup.LayoutParams(1080, 1920)
                if (rendererGeneration > 0) {
                    setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                }
                val profileName = if (incognitoMode) "HeadlessIncognito_${profileId ?: 0L}" else "Default"
                WebProfileHelper.applyProfile(this, profileName)
                settings.apply {
                    this.javaScriptEnabled = true
                    domStorageEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                    useWideViewPort = true
                    loadWithOverviewMode = true
                    javaScriptCanOpenWindowsAutomatically = false
                    setSupportMultipleWindows(false)
                    userAgentString = WebProfileHelper.resolveUserAgent(context, useDesktopUa)
                }
            }
        }.getOrNull()
    }

    LaunchedEffect(
        backgroundWebView,
        targetUrl,
        javaScriptEnabled,
        allowLocalHttp,
        thirdPartyCookiesAllowed,
        incognitoMode,
        useDesktopUa,
        hasActiveStandardWebViews
    ) {
        val view = backgroundWebView ?: return@LaunchedEffect
        view.settings.javaScriptEnabled = javaScriptEnabled
        val isHttpTarget = targetUrl.startsWith("http://", ignoreCase = true)
        view.settings.mixedContentMode = if (allowLocalHttp && isHttpTarget) {
            WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        } else {
            WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        view.settings.cacheMode = if (incognitoMode) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT
        val targetUa = WebProfileHelper.resolveUserAgent(context, useDesktopUa)
        if (view.settings.userAgentString != targetUa) {
            view.settings.userAgentString = targetUa
        }
        if (javaScriptEnabled) {
            view.removeJavascriptInterface("NexusBridge")
            view.addJavascriptInterface(jsBridge, "NexusBridge")
        } else {
            view.removeJavascriptInterface("NexusBridge")
        }
        WebProfileHelper.configureCookiePolicy(
            webView = view,
            isIncognito = incognitoMode,
            thirdPartyCookiesAllowed = thirdPartyCookiesAllowed,
            hasActiveStandardWebViews = hasActiveStandardWebViews
        )
    }

    DisposableEffect(backgroundWebView) {
        val view = backgroundWebView
        if (view != null) {
            coordinator.attachWebViewCallbacks(
                runJs = { script ->
                    view.post {
                        view.evaluateJavascript(script, null)
                    }
                },
                runJsWithResult = { script, callback ->
                    view.post {
                        view.evaluateJavascript(script) { res -> callback(res) }
                    }
                },
                loadProfileUrl = { profile ->
                    view.post {
                        val desiredUa = WebProfileHelper.resolveUserAgent(context, profile.useDesktopUserAgent)
                        if (view.settings.userAgentString != desiredUa) {
                            view.settings.userAgentString = desiredUa
                        }
                        if (UrlValidator.isSafeWebNavigationUri(profile.url, profile.allowLocalHttp)) {
                            view.loadUrl(profile.url)
                        }
                    }
                }
            )
        }
        onDispose {
            coordinator.detachWebViewCallbacks()
            if (incognitoMode) {
                WebProfileHelper.cleanupIncognitoSession(
                    webView = view,
                    profileName = "HeadlessIncognito_${profileId ?: 0L}",
                    hasActiveStandardWebViews = hasActiveStandardWebViews
                )
            }
            view?.removeJavascriptInterface("NexusBridge")
            view?.stopLoading()
            view?.destroy()
        }
    }

    if (backgroundWebView != null) {
        Box(
            modifier = Modifier
                .size(1.dp)
                .clipToBounds()
                .alpha(0f)
        ) {
            androidx.compose.runtime.key(rendererGeneration, incognitoMode) {
                AndroidView(
                    factory = {
                        (backgroundWebView.parent as? ViewGroup)?.removeView(backgroundWebView)
                        backgroundWebView.apply {
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean {
                                    val target = request?.url?.toString()
                                    return !coordinator.isNavigationUrlAllowed(target)
                                }

                                override fun shouldInterceptRequest(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): WebResourceResponse? {
                                    val urlStr = request?.url?.toString() ?: return null
                                    if (request.url.scheme.equals("http", ignoreCase = true) &&
                                        !coordinator.isNavigationUrlAllowed(urlStr)
                                    ) {
                                        return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                                    }
                                    return super.shouldInterceptRequest(view, request)
                                }

                                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                    coordinator.onPageStarted(url)
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    val v = view ?: return
                                    coordinator.onPageFinished(url) { script ->
                                        v.evaluateJavascript(script, null)
                                    }
                                    v.postDelayed({
                                        v.evaluateJavascript(WebBridgeEngine.buildAutoDetectDomScript(), null)
                                    }, 950L)
                                }

                                override fun onReceivedError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    error: WebResourceError?
                                ) {
                                    if (request?.isForMainFrame == true) {
                                        val desc = error?.description?.toString().orEmpty().ifBlank { "Verbindungsfehler" }
                                        coordinator.onPageError(desc)
                                    }
                                }

                                override fun onReceivedSslError(
                                    view: WebView?,
                                    handler: SslErrorHandler?,
                                    error: SslError?
                                ) {
                                    handler?.cancel()
                                    coordinator.onPageError("SSL-Zertifikatsfehler (Verbindung blockiert)")
                                }

                                override fun onRenderProcessGone(
                                    view: WebView?,
                                    detail: RenderProcessGoneDetail?
                                ): Boolean {
                                    coordinator.onRenderProcessCrashed()
                                    rendererGeneration++
                                    return true
                                }
                            }
                            webChromeClient = object : android.webkit.WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    coordinator.onProgressChanged(newProgress, view?.url)
                                }
                            }
                        }
                    },
                    modifier = Modifier.requiredSize(390.dp, 760.dp)
                )
            }
        }
    }
}

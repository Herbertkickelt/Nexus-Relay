package com.example.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import java.io.ByteArrayInputStream
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.security.ClipboardHelper
import com.example.security.UrlValidator
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.viewmodel.WebControllerViewModel
import com.example.web.NexusJsBridge
import com.example.web.WebBridgeEngine
import com.example.web.WebProfileHelper
import kotlinx.coroutines.launch

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebControlScreen(
    viewModel: WebControllerViewModel,
    webViewPool: MutableMap<String, WebView>,
    snackbarHostState: SnackbarHostState,
    modifier: Modifier = Modifier
) {
    val profiles by viewModel.webProfiles.collectAsStateWithLifecycle()
    val activeProfile by viewModel.activeProfile.collectAsStateWithLifecycle()
    val tabs by viewModel.tabs.collectAsStateWithLifecycle()
    val activeTab by viewModel.activeTab.collectAsStateWithLifecycle()
    val userScripts by viewModel.userScripts.collectAsStateWithLifecycle()
    val thirdPartyCookiesAllowed by viewModel.thirdPartyCookiesAllowed.collectAsStateWithLifecycle()
    val promptDraft by viewModel.promptDraft.collectAsStateWithLifecycle()
    val capturedReply by viewModel.capturedReply.collectAsStateWithLifecycle()
    val bridgeStatus by viewModel.bridgeStatus.collectAsStateWithLifecycle()
    val jsCodeDraft by viewModel.jsCodeDraft.collectAsStateWithLifecycle()
    val jsLogs by viewModel.jsLogs.collectAsStateWithLifecycle()
    val pickerTargetRole by viewModel.pickerTargetRole.collectAsStateWithLifecycle()
    val domDetection by viewModel.domDetection.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showSelectorDialog by remember { mutableStateOf(false) }
    var showJsConsole by remember { mutableStateOf(false) }
    var webViewInitError by remember { mutableStateOf<String?>(null) }
    var renderRecoveryCount by remember { mutableIntStateOf(0) }
    var popupWebView by remember { mutableStateOf<WebView?>(null) }
    var pendingFileCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }

    val fileChooserLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        pendingFileCallback?.onReceiveValue(uris.toTypedArray())
        pendingFileCallback = null
    }

    LaunchedEffect(bridgeStatus) {
        bridgeStatus?.let {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(it)
            viewModel.clearBridgeStatus()
        }
    }

    val jsBridge = remember(viewModel) {
        NexusJsBridge(
            isOriginAllowed = viewModel::isBridgeCallAllowed,
            onReplyObservedCallback = viewModel::onAutoReplyObserved,
            onConsoleLogCallback = viewModel::appendJsLog,
            onElementPickedCallback = viewModel::onElementPicked,
            onDomDetectedCallback = viewModel::onDomDetectedPayload
        )
    }

    val currentTabId = activeTab?.id
    val currentTabUrl = activeTab?.currentUrl.orEmpty()
    val pendingLoadUrl = activeTab?.pendingLoadUrl
    val isCurrentIncognito = activeTab?.isIncognito == true
    val hasStandardTabs = tabs.any { !it.isIncognito }

    val latestProfile by rememberUpdatedState(activeProfile)
    val latestTabId by rememberUpdatedState(currentTabId)
    val latestIsIncognito by rememberUpdatedState(isCurrentIncognito)

    DisposableEffect(Unit) {
        onDispose {
            popupWebView?.stopLoading()
            popupWebView?.destroy()
            popupWebView = null
        }
    }

    val currentWebView = remember(currentTabId, renderRecoveryCount, isCurrentIncognito) {
        if (currentTabId == null) null
        else {
            val existing = webViewPool[currentTabId]
            if (existing != null && renderRecoveryCount == 0) {
                (existing.parent as? ViewGroup)?.removeView(existing)
                val targetProfileName = if (isCurrentIncognito) "Incognito_$currentTabId" else "Default"
                WebProfileHelper.applyProfile(existing, targetProfileName)
                existing
            } else {
                existing?.let {
                    (it.parent as? ViewGroup)?.removeView(it)
                    it.destroy()
                    webViewPool.remove(currentTabId)
                }
                runCatching {
                    WebView(context).apply {
                        if (renderRecoveryCount > 0) {
                            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                        }
                        val targetProfileName = if (isCurrentIncognito) "Incognito_$currentTabId" else "Default"
                        WebProfileHelper.applyProfile(this, targetProfileName)
                        settings.apply {
                            javaScriptEnabled = latestProfile?.javaScriptEnabled ?: true
                            domStorageEnabled = true
                            allowFileAccess = false
                            allowContentAccess = false
                            setSupportZoom(true)
                            builtInZoomControls = true
                            displayZoomControls = false
                            loadWithOverviewMode = true
                            useWideViewPort = true
                            setSupportMultipleWindows(true)
                            javaScriptCanOpenWindowsAutomatically = true
                            userAgentString = WebProfileHelper.resolveUserAgent(
                                context = context,
                                useDesktopUa = latestProfile?.useDesktopUserAgent ?: false
                            )
                        }
                        webViewPool[currentTabId] = this
                    }
                }.onFailure { err ->
                    webViewInitError = err.localizedMessage ?: "WebView konnte nicht initialisiert werden."
                }.getOrNull()
            }
        }
    }

    BackHandler(enabled = currentWebView?.canGoBack() == true || activeTab?.canGoBack == true) {
        if (currentWebView?.canGoBack() == true) {
            currentWebView.goBack()
        }
    }

    LaunchedEffect(
        currentWebView,
        activeProfile?.javaScriptEnabled,
        activeProfile?.allowLocalHttp,
        thirdPartyCookiesAllowed,
        isCurrentIncognito,
        currentTabUrl,
        hasStandardTabs
    ) {
        val view = currentWebView ?: return@LaunchedEffect
        val profile = activeProfile
        val jsOn = profile?.javaScriptEnabled ?: true
        val allowHttp = profile?.allowLocalHttp ?: false
        val isHttpUrl = currentTabUrl.startsWith("http://", ignoreCase = true)

        view.settings.javaScriptEnabled = jsOn
        view.settings.mixedContentMode = if (allowHttp && isHttpUrl) {
            WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        } else {
            WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        view.settings.cacheMode = if (isCurrentIncognito) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT
        if (jsOn) {
            view.removeJavascriptInterface("NexusBridge")
            view.addJavascriptInterface(jsBridge, "NexusBridge")
        } else {
            view.removeJavascriptInterface("NexusBridge")
        }
        WebProfileHelper.configureCookiePolicy(
            webView = view,
            isIncognito = isCurrentIncognito,
            thirdPartyCookiesAllowed = thirdPartyCookiesAllowed,
            hasActiveStandardWebViews = hasStandardTabs
        )
    }

    LaunchedEffect(currentWebView, activeProfile?.useDesktopUserAgent) {
        val view = currentWebView ?: return@LaunchedEffect
        val targetUa = WebProfileHelper.resolveUserAgent(
            context = context,
            useDesktopUa = activeProfile?.useDesktopUserAgent == true
        )
        if (view.settings.userAgentString != targetUa) {
            view.settings.userAgentString = targetUa
        }
    }

    LaunchedEffect(currentWebView, activeProfile?.autoWatchReplies, activeProfile?.responseSelector) {
        val view = currentWebView ?: return@LaunchedEffect
        val profile = activeProfile ?: return@LaunchedEffect
        if (!profile.javaScriptEnabled) return@LaunchedEffect
        val script = if (profile.autoWatchReplies) {
            WebBridgeEngine.buildMutationWatcherScript(profile.responseSelector)
        } else {
            WebBridgeEngine.buildStopWatcherScript()
        }
        view.evaluateJavascript(script, null)
    }

    LaunchedEffect(currentWebView, currentTabId, pendingLoadUrl) {
        val view = currentWebView ?: return@LaunchedEffect
        val tabId = currentTabId ?: return@LaunchedEffect
        val urlToLoad = pendingLoadUrl ?: return@LaunchedEffect
        val targetUa = WebProfileHelper.resolveUserAgent(
            context = context,
            useDesktopUa = activeProfile?.useDesktopUserAgent == true
        )
        if (view.settings.userAgentString != targetUa) {
            view.settings.userAgentString = targetUa
        }
        val allowHttp = activeProfile?.allowLocalHttp ?: false
        if (UrlValidator.isSafeWebNavigationUri(urlToLoad, allowHttp)) {
            view.loadUrl(urlToLoad)
        }
        viewModel.markPendingLoadConsumed(tabId)
    }

    LaunchedEffect(currentWebView, pickerTargetRole) {
        val view = currentWebView ?: return@LaunchedEffect
        val role = pickerTargetRole
        if (role != null) {
            view.evaluateJavascript(WebBridgeEngine.buildElementPickerScript(role)) { raw ->
                val res = WebBridgeEngine.parseEvaluateResult(raw)
                if (!res.ok) viewModel.handleArbitraryJsResult(res)
            }
        }
    }

    val runAutoDetectDom: () -> Unit = {
        val view = currentWebView
        if (view != null && activeProfile?.javaScriptEnabled != false) {
            view.evaluateJavascript(WebBridgeEngine.buildAutoDetectDomScript()) { raw ->
                viewModel.onDomDetectedPayload(raw)
            }
        }
    }

    LaunchedEffect(currentWebView, currentTabId, activeTab?.loadProgress) {
        val view = currentWebView ?: return@LaunchedEffect
        if (activeTab?.loadProgress == 100 && domDetection == null && activeProfile?.javaScriptEnabled != false) {
            view.evaluateJavascript(WebBridgeEngine.buildAutoDetectDomScript()) { raw ->
                viewModel.onDomDetectedPayload(raw)
            }
        }
    }

    val runDomInspector: () -> Unit = {
        val view = currentWebView
        if (view != null && activeProfile?.javaScriptEnabled != false) {
            view.evaluateJavascript(WebBridgeEngine.buildDomInspectorScript()) { raw ->
                val res = WebBridgeEngine.parseEvaluateResult(raw)
                viewModel.handleArbitraryJsResult(res)
                showJsConsole = true
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = 2.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // Multi-Tab Strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    tabs.forEach { tab ->
                        InputChip(
                            selected = tab.id == activeTab?.id,
                            onClick = { viewModel.selectTab(tab.id) },
                            leadingIcon = if (tab.isIncognito) {
                                { Icon(Icons.Default.VisibilityOff, contentDescription = "Inkognito", modifier = Modifier.size(16.dp)) }
                            } else null,
                            label = {
                                Text(
                                    text = tab.title.take(18),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            trailingIcon = if (tabs.size > 1) {
                                {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .clickable { viewModel.closeTab(tab.id) }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Tab schließen",
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            } else null,
                            modifier = Modifier.testTag("web_tab_${tab.id}")
                        )
                    }

                    IconButton(
                        onClick = { viewModel.openNewTab(activeProfile, incognito = false) },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("web_new_tab_button")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Neuer Web-Tab")
                    }

                    IconButton(
                        onClick = { viewModel.openNewTab(activeProfile, incognito = true) },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("web_new_incognito_tab_button")
                    ) {
                        Icon(Icons.Default.VisibilityOff, contentDescription = "Neuer Inkognito-Tab")
                    }
                }

                // Web-Profile Quick-Switcher
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    profiles.forEach { profile ->
                        FilterChip(
                            selected = profile.id == activeProfile?.id,
                            onClick = { viewModel.selectProfile(profile) },
                            label = { Text(profile.name) },
                            modifier = Modifier.testTag("web_profile_chip_${profile.id}")
                        )
                    }
                }

                // Address Bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = { if (currentWebView?.canGoBack() == true) currentWebView.goBack() },
                        enabled = (activeTab?.canGoBack == true) && currentWebView != null,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("web_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_navigate_back)
                        )
                    }

                    OutlinedTextField(
                        value = activeTab?.urlBarText.orEmpty(),
                        onValueChange = viewModel::updateUrlBarText,
                        singleLine = true,
                        placeholder = { Text("https://...") },
                        textStyle = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = JetBrainsMonoFontFamily
                        ),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { viewModel.navigateToEnteredUrl() }),
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("web_url_input")
                    )

                    val isLoading = (activeTab?.loadProgress ?: 100) in 1..99
                    IconButton(
                        onClick = {
                            if (isLoading) currentWebView?.stopLoading()
                            else currentWebView?.reload()
                        },
                        enabled = currentWebView != null,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("web_reload_button")
                    ) {
                        Icon(
                            imageVector = if (isLoading) Icons.Default.Close else Icons.Default.Refresh,
                            contentDescription = stringResource(R.string.cd_reload_page)
                        )
                    }

                    IconButton(
                        onClick = viewModel::toggleActiveTabIncognito,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("web_incognito_toggle")
                    ) {
                        Icon(
                            imageVector = Icons.Default.VisibilityOff,
                            contentDescription = "Tab-Inkognito umschalten",
                            tint = if (activeTab?.isIncognito == true) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    IconButton(
                        onClick = { showSelectorDialog = true },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("web_selectors_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = "Selektoren und JS-Hooks konfigurieren"
                        )
                    }
                }
            }
        }

        val loadProgress = activeTab?.loadProgress ?: 0
        if (loadProgress in 1..99) {
            LinearProgressIndicator(
                progress = { loadProgress / 100f },
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (pickerTargetRole != null) {
            Surface(color = MaterialTheme.colorScheme.tertiaryContainer) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Tippe auf das Ziel-Element für \"$pickerTargetRole\" auf der Webseite.",
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                    TextButton(
                        onClick = {
                            currentWebView?.evaluateJavascript(WebBridgeEngine.buildCancelElementPickerScript(), null)
                            viewModel.cancelElementPicker()
                        }
                    ) {
                        Text("Abbrechen")
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            if (currentWebView == null || webViewInitError != null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = "WebView-Engine nicht verfügbar",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = webViewInitError ?: "Der System-WebView konnte nicht gestartet werden.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = {
                                    webViewInitError = null
                                    renderRecoveryCount++
                                }
                            ) {
                                Text("Neu initialisieren")
                            }
                        }
                    }
                }
            } else {
                androidx.compose.runtime.key(currentTabId, renderRecoveryCount, isCurrentIncognito) {
                    AndroidView(
                        factory = {
                            (currentWebView.parent as? ViewGroup)?.removeView(currentWebView)
                            currentWebView.apply {
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): Boolean {
                                        val target = request?.url?.toString()
                                        val allowHttp = latestProfile?.allowLocalHttp ?: false
                                        return !UrlValidator.isSafeWebNavigationUri(target, allowHttp)
                                    }

                                    override fun shouldInterceptRequest(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): WebResourceResponse? {
                                        val urlStr = request?.url?.toString() ?: return null
                                        val allowHttp = latestProfile?.allowLocalHttp ?: false
                                        if (request.url.scheme.equals("http", ignoreCase = true) &&
                                            !UrlValidator.isSafeWebNavigationUri(urlStr, allowHttp)
                                        ) {
                                            return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                                        }
                                        return super.shouldInterceptRequest(view, request)
                                    }

                                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                        val tabId = latestTabId ?: return
                                        viewModel.onWebPageStateChanged(
                                            tabId = tabId,
                                            url = url,
                                            title = view?.title,
                                            progress = 15,
                                            canGoBack = view?.canGoBack() ?: false
                                        )
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        val tabId = latestTabId ?: return
                                        viewModel.onWebPageStateChanged(
                                            tabId = tabId,
                                            url = url,
                                            title = view?.title,
                                            progress = 100,
                                            canGoBack = view?.canGoBack() ?: false
                                        )
                                        val profile = latestProfile
                                        if (view != null && profile != null && profile.javaScriptEnabled &&
                                            url?.startsWith("chrome-error://", ignoreCase = true) != true
                                        ) {
                                            if (profile.onPageFinishedScript.isNotBlank()) {
                                                val initJs = WebBridgeEngine.buildArbitraryJsScript(profile.onPageFinishedScript)
                                                view.evaluateJavascript(initJs) { raw ->
                                                    viewModel.handleArbitraryJsResult(WebBridgeEngine.parseEvaluateResult(raw))
                                                }
                                            }
                                            scope.launch {
                                                val autoScripts = viewModel.getAutoLoadUserScripts(url)
                                                autoScripts.forEach { script ->
                                                    view.evaluateJavascript(WebBridgeEngine.buildArbitraryJsScript(script.code), null)
                                                }
                                            }
                                            if (profile.autoWatchReplies) {
                                                view.evaluateJavascript(
                                                    WebBridgeEngine.buildMutationWatcherScript(profile.responseSelector),
                                                    null
                                                )
                                            }
                                            val detectScript = WebBridgeEngine.buildAutoDetectDomScript()
                                            view.evaluateJavascript(detectScript) { raw ->
                                                viewModel.onDomDetectedPayload(raw)
                                            }
                                            view.postDelayed({
                                                view.evaluateJavascript(detectScript) { raw ->
                                                    viewModel.onDomDetectedPayload(raw)
                                                }
                                            }, 900L)
                                        }
                                    }

                                    override fun onReceivedError(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                        error: WebResourceError?
                                    ) {
                                        if (request?.isForMainFrame == true) {
                                            val desc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                                error?.description?.toString()
                                            } else null
                                            scope.launch {
                                                snackbarHostState.showSnackbar(
                                                    "Seite konnte nicht geladen werden: ${desc ?: "Verbindungsfehler"}"
                                                )
                                            }
                                        }
                                    }

                                    override fun onReceivedSslError(
                                        view: WebView?,
                                        handler: SslErrorHandler?,
                                        error: SslError?
                                    ) {
                                        handler?.cancel()
                                        scope.launch {
                                            snackbarHostState.showSnackbar(
                                                "SSL-Zertifikatsfehler: Verbindung aus Sicherheitsgründen blockiert."
                                            )
                                        }
                                    }

                                    override fun onRenderProcessGone(
                                        view: WebView?,
                                        detail: RenderProcessGoneDetail?
                                    ): Boolean {
                                        renderRecoveryCount++
                                        scope.launch {
                                            snackbarHostState.showSnackbar(
                                                "WebView-Renderer im Software-Modus neu gestartet."
                                            )
                                        }
                                        return true
                                    }
                                }
                                webChromeClient = object : WebChromeClient() {
                                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                        val tabId = latestTabId ?: return
                                        viewModel.onWebPageStateChanged(
                                            tabId = tabId,
                                            url = view?.url,
                                            title = view?.title,
                                            progress = newProgress,
                                            canGoBack = view?.canGoBack() ?: false
                                        )
                                    }

                                    override fun onShowFileChooser(
                                        webView: WebView?,
                                        filePathCallback: ValueCallback<Array<Uri>>?,
                                        fileChooserParams: FileChooserParams?
                                    ): Boolean {
                                        pendingFileCallback?.onReceiveValue(null)
                                        pendingFileCallback = filePathCallback
                                        val accept = fileChooserParams?.acceptTypes
                                            ?.map { it.trim() }
                                            ?.filter { it.isNotBlank() && it.contains("/") }
                                            ?.takeIf { it.isNotEmpty() }
                                            ?.toTypedArray()
                                            ?: arrayOf("*/*")
                                        runCatching {
                                            fileChooserLauncher.launch(accept)
                                        }.onFailure {
                                            pendingFileCallback?.onReceiveValue(null)
                                            pendingFileCallback = null
                                        }
                                        return true
                                    }

                                    override fun onCreateWindow(
                                        view: WebView?,
                                        isDialog: Boolean,
                                        isUserGesture: Boolean,
                                        resultMsg: Message?
                                    ): Boolean {
                                        val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                                        popupWebView?.destroy()
                                        val tabIdForPopup = latestTabId ?: "popup"
                                        val isIncogPopup = latestIsIncognito
                                        val child = WebView(context).apply {
                                            val profName = if (isIncogPopup) "Incognito_$tabIdForPopup" else "Default"
                                            WebProfileHelper.applyProfile(this, profName)
                                            settings.apply {
                                                javaScriptEnabled = latestProfile?.javaScriptEnabled ?: true
                                                domStorageEnabled = true
                                                allowFileAccess = false
                                                allowContentAccess = false
                                                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                                javaScriptCanOpenWindowsAutomatically = false
                                                setSupportMultipleWindows(false)
                                            }
                                            webViewClient = object : WebViewClient() {
                                                override fun shouldOverrideUrlLoading(v: WebView?, req: WebResourceRequest?): Boolean {
                                                    val allowHttp = latestProfile?.allowLocalHttp ?: false
                                                    return !UrlValidator.isSafeWebNavigationUri(req?.url?.toString(), allowHttp)
                                                }

                                                override fun onReceivedSslError(
                                                    v: WebView?,
                                                    handler: SslErrorHandler?,
                                                    error: SslError?
                                                ) {
                                                    handler?.cancel()
                                                }
                                            }
                                            webChromeClient = object : WebChromeClient() {
                                                override fun onCloseWindow(window: WebView?) {
                                                    popupWebView?.destroy()
                                                    popupWebView = null
                                                }
                                            }
                                        }
                                        transport.webView = child
                                        resultMsg.sendToTarget()
                                        popupWebView = child
                                        return true
                                    }
                                }
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            androidx.compose.animation.AnimatedVisibility(
                visible = !capturedReply.isNullOrBlank(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(12.dp)
            ) {
                capturedReply?.let { replyText ->
                    Card(
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest
                        ),
                        elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Erfasste Web-KI-Antwort",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.tertiary
                                )
                                IconButton(
                                    onClick = viewModel::dismissCapturedReply,
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = "Schließen")
                                }
                            }
                            Spacer(Modifier.size(4.dp))
                            Text(
                                text = replyText,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 180.dp)
                                    .verticalScroll(rememberScrollState())
                            )
                            Spacer(Modifier.size(10.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        val res = ClipboardHelper.copyText(
                                            context = context,
                                            label = "NexusRelay Web-Antwort",
                                            text = replyText,
                                            isSensitive = false
                                        )
                                        scope.launch {
                                            snackbarHostState.showSnackbar(
                                                res.fold(
                                                    onSuccess = { "Antwort kopiert." },
                                                    onFailure = { it.message ?: "Kopieren fehlgeschlagen." }
                                                )
                                            )
                                        }
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("copy_captured_reply_button")
                                ) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Kopieren")
                                }
                                Button(
                                    onClick = viewModel::saveCapturedReplyToHistory,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("save_captured_reply_button")
                                ) {
                                    Icon(Icons.Default.BookmarkAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("In Chat sichern")
                                }
                            }
                        }
                    }
                }
            }
        }

        // Bottom Web-Bridge & JavaScript Automation Dock
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = 4.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val det = domDetection
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.FactCheck,
                            contentDescription = null,
                            tint = if (det?.hasInput == true) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (det != null) {
                                "DOM: Eingabe ${if (det.hasInput) "✓" else "✗"} · Button ${if (det.hasSendButton) "✓" else "✗"} · Antwort ${if (det.hasResponseContainer) "✓" else "✗"}"
                            } else {
                                "DOM-Erkennung bereit"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = runAutoDetectDom,
                            enabled = currentWebView != null && activeProfile?.javaScriptEnabled != false,
                            modifier = Modifier.testTag("web_detect_dom_button")
                        ) {
                            Text("Prüfen", style = MaterialTheme.typography.labelSmall)
                        }
                        if (det != null && (det.detectedInputSelector.isNotBlank() || det.detectedSendSelector.isNotBlank() || det.detectedResponseSelector.isNotBlank())) {
                            TextButton(
                                onClick = viewModel::applyDetectedSelectorsToProfile,
                                modifier = Modifier.testTag("web_apply_detected_dom_button")
                            ) {
                                Text("Übernehmen", style = MaterialTheme.typography.labelSmall)
                            }
                        } else if (det != null && !det.hasInput) {
                            TextButton(
                                onClick = { viewModel.startElementPicker("input") },
                                modifier = Modifier.testTag("web_quick_picker_button")
                            ) {
                                Text("Picker", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = promptDraft,
                        onValueChange = viewModel::updatePromptDraft,
                        placeholder = {
                            Text(
                                text = "Prompt per JS an Web-KI senden…",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        maxLines = 3,
                        shape = MaterialTheme.shapes.large,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("web_bridge_prompt_input")
                    )

                    FilledIconButton(
                        onClick = {
                            val prompt = promptDraft.trim()
                            val view = currentWebView
                            val profile = activeProfile
                            if (prompt.isNotEmpty() && view != null) {
                                if (profile?.javaScriptEnabled == false) {
                                    scope.launch {
                                        snackbarHostState.showSnackbar("JavaScript ist für dieses Profil deaktiviert.")
                                    }
                                    return@FilledIconButton
                                }
                                val script = WebBridgeEngine.buildInjectAndSendScript(
                                    prompt = prompt,
                                    inputSelector = profile?.inputSelector.orEmpty(),
                                    sendButtonSelector = profile?.sendButtonSelector.orEmpty(),
                                    customSendScript = profile?.customSendScript.orEmpty()
                                )
                                viewModel.markPromptDispatched(prompt)
                                view.evaluateJavascript(script) { raw ->
                                    viewModel.handleBridgeInjectResult(
                                        WebBridgeEngine.parseEvaluateResult(raw)
                                    )
                                }
                            }
                        },
                        enabled = promptDraft.isNotBlank() && currentWebView != null,
                        modifier = Modifier
                            .size(52.dp)
                            .testTag("web_bridge_send_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = stringResource(R.string.cd_send_message)
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = activeProfile?.autoWatchReplies == true,
                        onClick = {
                            val current = activeProfile?.autoWatchReplies ?: true
                            viewModel.toggleAutoWatch(!current)
                        },
                        leadingIcon = {
                            Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text("Auto-Watch") },
                        modifier = Modifier.testTag("web_autowatch_chip")
                    )

                    OutlinedButton(
                        onClick = { showJsConsole = true },
                        enabled = currentWebView != null && activeProfile?.javaScriptEnabled != false,
                        modifier = Modifier.testTag("web_open_js_console_button")
                    ) {
                        Icon(Icons.Default.Code, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("JS-Konsole")
                    }

                    FilledTonalButton(
                        onClick = {
                            val view = currentWebView ?: return@FilledTonalButton
                            val profile = activeProfile
                            if (profile?.javaScriptEnabled == false) {
                                scope.launch {
                                    snackbarHostState.showSnackbar("JavaScript ist für dieses Profil deaktiviert.")
                                }
                                return@FilledTonalButton
                            }
                            val script = WebBridgeEngine.buildExtractReplyScript(
                                responseSelector = profile?.responseSelector.orEmpty(),
                                customExtractScript = profile?.customExtractScript.orEmpty()
                            )
                            view.evaluateJavascript(script) { raw ->
                                viewModel.handleBridgeExtractResult(
                                    WebBridgeEngine.parseEvaluateResult(raw)
                                )
                            }
                        },
                        enabled = currentWebView != null,
                        modifier = Modifier.testTag("web_bridge_extract_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = stringResource(R.string.cd_capture_reply),
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Antwort erfassen")
                    }
                }
            }
        }
    }

    if (showJsConsole) {
        JsConsoleBottomSheet(
            jsCode = jsCodeDraft,
            logs = jsLogs,
            userScripts = userScripts,
            currentUrl = currentTabUrl,
            onCodeChange = viewModel::updateJsCodeDraft,
            onRunJs = {
                val view = currentWebView ?: return@JsConsoleBottomSheet
                val wrapped = WebBridgeEngine.buildArbitraryJsScript(jsCodeDraft)
                view.evaluateJavascript(wrapped) { raw ->
                    viewModel.handleArbitraryJsResult(WebBridgeEngine.parseEvaluateResult(raw))
                }
            },
            onRunScriptCode = { code ->
                val view = currentWebView ?: return@JsConsoleBottomSheet
                val wrapped = WebBridgeEngine.buildArbitraryJsScript(code)
                view.evaluateJavascript(wrapped) { raw ->
                    viewModel.handleArbitraryJsResult(WebBridgeEngine.parseEvaluateResult(raw))
                }
            },
            onSaveUserScript = { name, pattern, code, runOnLoad ->
                viewModel.saveUserScript(null, name, pattern, code, runOnLoad)
            },
            onToggleScriptRunOnLoad = viewModel::toggleUserScriptRunOnLoad,
            onDeleteUserScript = viewModel::deleteUserScript,
            onRunDomInspector = runDomInspector,
            onClearLogs = viewModel::clearJsLogs,
            onCopyFeedback = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } },
            onDismiss = { showJsConsole = false }
        )
    }

    if (showSelectorDialog && activeProfile != null) {
        WebProfileConfigDialog(
            profile = activeProfile!!,
            onRunDomInspector = runDomInspector,
            onPickElement = viewModel::startElementPicker,
            onSave = viewModel::updateActiveProfileConfig,
            onDismiss = { showSelectorDialog = false }
        )
    }

    popupWebView?.let { childView ->
        AlertDialog(
            onDismissRequest = {
                childView.destroy()
                popupWebView = null
            },
            title = { Text("Anmelde-/Popup-Fenster") },
            text = {
                AndroidView(
                    factory = { childView },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 320.dp, max = 440.dp)
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        childView.destroy()
                        popupWebView = null
                    }
                ) {
                    Text("Schließen")
                }
            }
        )
    }
}

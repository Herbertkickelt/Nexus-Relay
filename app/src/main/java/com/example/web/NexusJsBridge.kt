package com.example.web

import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface

class NexusJsBridge(
    private val isOriginAllowed: () -> Boolean,
    private val onReplyObservedCallback: (String) -> Unit,
    private val onConsoleLogCallback: (level: String, message: String) -> Unit,
    private val onElementPickedCallback: (targetRole: String, selector: String, preview: String) -> Unit,
    private val onDomDetectedCallback: (jsonPayload: String) -> Unit = {},
    private val onTurnEventCallback: (jsonPayload: String) -> Unit = {}
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun onReplyObserved(text: String?) {
        if (!isOriginAllowed()) return
        val cleaned = text?.trim().orEmpty()
        if (cleaned.isNotEmpty()) {
            mainHandler.post { onReplyObservedCallback(cleaned) }
        }
    }

    @JavascriptInterface
    fun onConsoleOutput(level: String?, message: String?) {
        if (!isOriginAllowed()) return
        val lvl = level?.trim().orEmpty().ifBlank { "LOG" }
        val msg = message?.trim().orEmpty()
        if (msg.isNotEmpty()) {
            mainHandler.post { onConsoleLogCallback(lvl, msg) }
        }
    }

    @JavascriptInterface
    fun onElementPicked(targetRole: String?, selector: String?, preview: String?) {
        if (!isOriginAllowed()) return
        val role = targetRole?.trim().orEmpty().ifBlank { "input" }
        val sel = selector?.trim().orEmpty()
        val prev = preview?.trim().orEmpty()
        if (sel.isNotEmpty()) {
            mainHandler.post { onElementPickedCallback(role, sel, prev) }
        }
    }

    @JavascriptInterface
    fun onDomDetected(jsonPayload: String?) {
        if (!isOriginAllowed()) return
        val raw = jsonPayload?.trim().orEmpty()
        if (raw.isNotEmpty()) {
            mainHandler.post { onDomDetectedCallback(raw) }
        }
    }

    @JavascriptInterface
    fun onTurnEvent(jsonPayload: String?) {
        if (!isOriginAllowed()) return
        val raw = jsonPayload?.trim().orEmpty()
        if (raw.isNotEmpty()) {
            mainHandler.post { onTurnEventCallback(raw) }
        }
    }

    companion object {
        const val INTERFACE_NAME = "NexusBridge"

        fun attach(view: android.webkit.WebView, bridge: NexusJsBridge) {
            view.removeJavascriptInterface(INTERFACE_NAME)
            view.addJavascriptInterface(bridge, INTERFACE_NAME)
        }

        fun detach(view: android.webkit.WebView) {
            view.removeJavascriptInterface(INTERFACE_NAME)
        }
    }
}

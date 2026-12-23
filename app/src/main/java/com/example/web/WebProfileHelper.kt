package com.example.web

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

object WebProfileHelper {

    fun isMultiProfileSupported(): Boolean =
        runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) }.getOrDefault(false)

    fun applyProfile(webView: WebView, profileName: String): Boolean {
        return runCatching {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) return@runCatching false
            val store = ProfileStore.getInstance()
            store.getOrCreateProfile(profileName)
            WebViewCompat.setProfile(webView, profileName)
            true
        }.getOrDefault(false)
    }

    fun deleteProfileIfSupported(profileName: String) {
        runCatching {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) return@runCatching
            ProfileStore.getInstance().deleteProfile(profileName)
        }
    }

    fun configureCookiePolicy(
        webView: WebView,
        isIncognito: Boolean,
        thirdPartyCookiesAllowed: Boolean,
        hasActiveStandardWebViews: Boolean
    ) {
        val cm = CookieManager.getInstance()
        val isolated = isMultiProfileSupported()
        if (isolated) {
            // Isolated per-profile CookieManager when MULTI_PROFILE is supported
            runCatching {
                cm.setAcceptCookie(!isIncognito)
                cm.setAcceptThirdPartyCookies(webView, !isIncognito && thirdPartyCookiesAllowed)
            }
        } else {
            // Fallback: CookieManager is process-global, so do not disable cookies globally
            // while standard non-incognito WebViews rely on them.
            val allowCookies = !isIncognito || hasActiveStandardWebViews
            cm.setAcceptCookie(allowCookies)
            cm.setAcceptThirdPartyCookies(webView, !isIncognito && thirdPartyCookiesAllowed)
        }
    }

    fun cleanupIncognitoSession(
        webView: WebView?,
        profileName: String,
        hasActiveStandardWebViews: Boolean
    ) {
        webView?.clearCache(true)
        webView?.clearHistory()
        webView?.clearFormData()
        if (isMultiProfileSupported()) {
            deleteProfileIfSupported(profileName)
        } else if (!hasActiveStandardWebViews) {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            WebStorage.getInstance().deleteAllData()
        }
    }

    fun resolveUserAgent(context: Context, useDesktopUa: Boolean): String {
        return if (useDesktopUa) {
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        } else {
            WebSettings.getDefaultUserAgent(context)
        }
    }
}

package com.example.security

import java.net.URI
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

sealed interface UrlValidationResult {
    data class Valid(val normalizedUrl: String) : UrlValidationResult
    data class Invalid(val errorMessage: String) : UrlValidationResult
}

object UrlValidator {

    private val blockedSchemes = setOf("javascript", "file", "content", "data", "intent", "vbscript")

    fun isLocalOrLanHost(rawHost: String): Boolean {
        val host = rawHost.trim().trimStart('[').trimEnd(']').lowercase()
        if (host.isEmpty()) return false
        if (host == "localhost" || host == "127.0.0.1" || host == "::1" || host == "10.0.2.2" || host == "0.0.0.0") {
            return true
        }
        if (host.contains(':')) {
            val normalizedIpv6 = host.substringBefore('%')
            if (normalizedIpv6 == "::1" || normalizedIpv6 == "::") return true
            if (normalizedIpv6.startsWith("fe80:") ||
                normalizedIpv6.startsWith("fc") ||
                normalizedIpv6.startsWith("fd")
            ) {
                return true
            }
        }
        if (host.endsWith(".local") || host.endsWith(".lan") || host.endsWith(".home")) {
            return true
        }
        val parts = host.split('.')
        if (parts.size == 4) {
            val octets = parts.mapNotNull { it.toIntOrNull() }
            if (octets.size == 4 && octets.all { it in 0..255 }) {
                val (a, b, _, _) = octets
                if (a == 10 || a == 127) return true
                if (a == 192 && b == 168) return true
                if (a == 172 && b in 16..31) return true
            }
        }
        return false
    }

    fun validateApiBaseUrl(rawUrl: String, allowLocalHttp: Boolean): UrlValidationResult {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) {
            return UrlValidationResult.Invalid("Bitte eine Basis-URL angeben.")
        }
        if (trimmed.any { it.isISOControl() || it.isWhitespace() }) {
            return UrlValidationResult.Invalid("URL darf keine Leer- oder Steuerzeichen enthalten.")
        }

        val schemeCheck = trimmed.substringBefore(":", missingDelimiterValue = "").lowercase()
        if (schemeCheck in blockedSchemes) {
            return UrlValidationResult.Invalid("Unsicheres URL-Schema blockiert.")
        }

        val withScheme = if (trimmed.contains("://")) trimmed else "https://$trimmed"
        val parsed = withScheme.toHttpUrlOrNull()
            ?: return UrlValidationResult.Invalid("Ungültige URL-Syntax.")

        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) {
            return UrlValidationResult.Invalid("Eingebettete Zugangsdaten in der URL sind nicht erlaubt.")
        }
        if (parsed.host.isBlank()) {
            return UrlValidationResult.Invalid("Kein gültiger Hostname gefunden.")
        }

        if (parsed.scheme == "http") {
            if (!allowLocalHttp) {
                return UrlValidationResult.Invalid(
                    "Unverschlüsseltes HTTP erfordert die Option \"Lokales HTTP erlauben\"."
                )
            }
            if (!isLocalOrLanHost(parsed.host)) {
                return UrlValidationResult.Invalid(
                    "Klartext-HTTP ist aus Sicherheitsgründen nur für localhost, 127.0.0.1 oder LAN-IPs zulässig."
                )
            }
        }

        if (parsed.scheme != "https" && parsed.scheme != "http") {
            return UrlValidationResult.Invalid("Nur HTTPS- oder lokale HTTP-Verbindungen zulässig.")
        }

        val normalized = withScheme.trimEnd('/')
        return UrlValidationResult.Valid(normalized)
    }

    fun validateWebUrl(rawUrl: String, allowLocalHttp: Boolean = false): UrlValidationResult {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) {
            return UrlValidationResult.Invalid("Bitte eine Web-URL eingeben.")
        }
        if (trimmed.any { it.isISOControl() || it.isWhitespace() }) {
            return UrlValidationResult.Invalid("Web-URL darf keine Leer- oder Steuerzeichen enthalten.")
        }

        val lower = trimmed.lowercase()
        val schemePrefix = lower.substringBefore(":", missingDelimiterValue = "")
        if (lower.contains(":") && schemePrefix in blockedSchemes) {
            return UrlValidationResult.Invalid("Blockiertes URI-Schema.")
        }

        val candidate = if (trimmed.contains("://")) trimmed else "https://$trimmed"
        val uri = runCatching { URI(candidate) }.getOrNull()
            ?: return UrlValidationResult.Invalid("Ungültige Webadresse.")

        if (!uri.userInfo.isNullOrEmpty()) {
            return UrlValidationResult.Invalid("Eingebettete Zugangsdaten in der Web-URL sind blockiert.")
        }

        val scheme = uri.scheme?.lowercase() ?: ""
        val host = uri.host ?: ""
        if (host.isBlank()) {
            return UrlValidationResult.Invalid("Ungültiger Hostname in der Adresse.")
        }

        if (scheme == "http") {
            if (!allowLocalHttp) {
                return UrlValidationResult.Invalid(
                    "HTTP ist deaktiviert. Aktiviere \"Lokales HTTP erlauben\" für lokale Web-UIs."
                )
            }
            if (!isLocalOrLanHost(host)) {
                return UrlValidationResult.Invalid(
                    "Klartext-HTTP ist im Browser nur für localhost oder LAN-Adressen erlaubt."
                )
            }
        }

        if (scheme != "https" && scheme != "http") {
            return UrlValidationResult.Invalid("Nur http:// oder https:// Webadressen werden unterstützt.")
        }

        return UrlValidationResult.Valid(candidate)
    }

    fun isSafeWebNavigationUri(urlString: String?, allowLocalHttp: Boolean): Boolean {
        if (urlString.isNullOrBlank()) return false
        val uri = runCatching { URI(urlString) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme in blockedSchemes) return false
        val host = uri.host ?: return false
        if (host.isBlank()) return false
        return when (scheme) {
            "https" -> true
            "http" -> allowLocalHttp && isLocalOrLanHost(host)
            else -> false
        }
    }

    fun extractHost(urlString: String?): String? {
        if (urlString.isNullOrBlank()) return null
        return runCatching { URI(urlString).host?.lowercase() }.getOrNull()
    }

    fun isSameOrSubdomain(candidateHost: String?, expectedHost: String?): Boolean {
        if (candidateHost.isNullOrBlank() || expectedHost.isNullOrBlank()) return false
        val c = candidateHost.lowercase().removePrefix("www.")
        val e = expectedHost.lowercase().removePrefix("www.")
        return c == e || c.endsWith(".$e")
    }

    fun isBridgeCallbackAllowed(
        activePageUrl: String?,
        allowedExpectedUrl: String?,
        allowLocalHttp: Boolean,
        javaScriptEnabled: Boolean
    ): Boolean {
        if (!javaScriptEnabled) return false
        if (!isSafeWebNavigationUri(activePageUrl, allowLocalHttp)) return false
        if (allowedExpectedUrl.isNullOrBlank()) return true
        val activeHost = extractHost(activePageUrl) ?: return false
        val expectedHost = extractHost(allowedExpectedUrl) ?: return true
        return isSameOrSubdomain(activeHost, expectedHost)
    }
}

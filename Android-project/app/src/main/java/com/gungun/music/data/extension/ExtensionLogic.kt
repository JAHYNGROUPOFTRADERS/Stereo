package com.gungun.music.data.extension

import java.net.URLDecoder

/**
 * Pure, JVM-testable decision logic for extension sign-in and playback.
 *
 * Kept free of Android/Echo types so sign-in regressions (loopback OAuth
 * callback, Google WebView block, silent Connect stream) can be covered by
 * unit tests without a device.
 */

/** OAuth redirect / WebView sign-in URL decisions. */
object OAuthCallbackLogic {

    data class CallbackParams(
        val code: String?,
        val state: String?,
        val error: String?
    ) {
        val hasCodeOrError: Boolean get() = !code.isNullOrBlank() || !error.isNullOrBlank()
    }

    /** Parses `code` / `state` / `error` query params from a redirect URL. */
    fun parseCallbackParams(url: String): CallbackParams {
        val query = url.substringAfter('?', "").substringBefore('#')
        if (query.isBlank()) return CallbackParams(null, null, null)
        val params = HashMap<String, String>()
        for (pair in query.split('&')) {
            if (pair.isBlank()) continue
            val key = decode(pair.substringBefore('='))
            if (key.isBlank()) continue
            params[key] = decode(pair.substringAfter('=', ""))
        }
        return CallbackParams(
            code = params["code"]?.takeIf { it.isNotBlank() },
            state = params["state"]?.takeIf { it.isNotBlank() },
            error = params["error"]?.takeIf { it.isNotBlank() }
        )
    }

    private fun decode(value: String): String =
        runCatching { URLDecoder.decode(value, Charsets.UTF_8.name()) }.getOrDefault(value)

    /** Host part of [url] in lowercase, or null when it cannot be determined. */
    fun hostOf(url: String): String? {
        val afterScheme = url.substringAfter("://", "")
        if (afterScheme.isBlank()) return null
        val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        val hostPort = authority.substringAfterLast('@')
        val host = if (hostPort.startsWith("[")) {
            hostPort.substringBefore(']').removePrefix("[")
        } else {
            hostPort.substringBefore(':')
        }
        return host.lowercase().takeIf { it.isNotBlank() }
    }

    /** True for `http://127.0.0.1:8898/callback?...`-style loopback redirects. */
    fun isLoopbackCallback(url: String): Boolean {
        val host = hostOf(url) ?: return false
        if (host != "127.0.0.1" && host != "localhost" && host != "::1") return false
        val path = url.substringAfter("://", "").substringAfter('/', "")
            .substringBefore('?').substringBefore('#')
        return path.contains("callback", ignoreCase = true) ||
            parseCallbackParams(url).hasCodeOrError
    }

    /**
     * True when sign-in completion must not wait for cookies: the redirect
     * itself carries the OAuth result (code/error), typically on a loopback
     * URL that never has cookies. Waiting for cookies there hangs forever.
     */
    fun shouldSkipCookieGate(url: String): Boolean =
        isLoopbackCallback(url) || parseCallbackParams(url).hasCodeOrError
}

/**
 * Google sign-in inside an app WebView.
 *
 * Google blocks its sign-in page in embedded WebViews ("This browser or app
 * may not be secure" / `disallowed_useragent`). YouTube sources sign in
 * through Google, so Stereo must (a) present a normal Chrome user agent
 * without WebView markers, and (b) detect Google's block page and offer the
 * cookie-paste route instead of leaving the user stuck on the error page.
 */
object GoogleAuthLogic {

    /** True when [url] is a Google sign-in page. */
    fun isGoogleAuthUrl(url: String): Boolean {
        val host = OAuthCallbackLogic.hostOf(url) ?: return false
        return host == "accounts.google.com" ||
            host.endsWith(".accounts.google.com") ||
            host == "accounts.youtube.com" ||
            host == "myaccount.google.com"
    }

    /**
     * True when this WebView sign-in flow goes through Google (YouTube /
     * YouTube Music sources). Detected from the initial URL, the stop-URL
     * pattern, or the dialog title.
     */
    fun isGoogleFlow(initialUrl: String, stopUrlPattern: String, title: String = ""): Boolean {
        val host = OAuthCallbackLogic.hostOf(initialUrl)
        if (host != null && (isGoogleAuthUrl(initialUrl) ||
                host == "youtube.com" || host.endsWith(".youtube.com"))
        ) return true
        val haystack = "$initialUrl $stopUrlPattern $title".lowercase()
        return "accounts.google" in haystack || "youtube" in haystack
    }

    /** True when page text is Google's embedded-WebView block page. */
    fun looksLikeBlockedPage(pageText: String?): Boolean {
        val text = pageText?.lowercase() ?: return false
        return "may not be secure" in text ||
            "disallowed_useragent" in text ||
            "couldn't sign you in" in text ||
            "could not sign you in" in text ||
            "this browser or app" in text
    }

    /**
     * Removes WebView markers (`; wv`) from a user agent so sign-in pages see
     * a normal Chrome browser. Falls back to a current Chrome Mobile UA when
     * the platform UA is missing or still identifies as a WebView.
     */
    fun chromeLikeUserAgent(platformUserAgent: String?): String {
        val cleaned = platformUserAgent.orEmpty()
            .replace("; wv)", ")")
            .replace(" wv)", ")")
            .trim()
        return if (cleaned.contains("Chrome/") && !cleaned.contains("; wv")) {
            cleaned
        } else {
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/137.0.0.0 Mobile Safari/537.36"
        }
    }
}

/**
 * Manual cookie-paste sign-in fallback.
 *
 * When Google blocks WebView sign-in, the user can sign in in a normal
 * browser and paste the site's cookies into Stereo. Accepts either a raw
 * `Cookie:` header value (`name=value; name2=value2`) or a Cookie-Editor
 * style JSON export (`[{"name":"...","value":"..."}, ...]`), and normalises
 * both to a single cookie header string for the extension's `onStop`.
 */
object CookiePasteLogic {

    /** Cookie names that prove a Google/YouTube session is present. */
    private val AUTH_COOKIE_NAMES = setOf(
        "SAPISID", "__Secure-3PAPISID", "__Secure-1PAPISID", "APISID",
        "SID", "__Secure-3PSID", "__Secure-1PSID", "HSID", "SSID",
        "LOGIN_INFO", "SIDCC", "__Secure-3PSIDCC"
    )

    /** Normalises pasted cookies to `name=value; ...`, or null if unusable. */
    fun normalize(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val pairs = LinkedHashMap<String, String>()
        if (text.startsWith("[") || text.startsWith("{")) {
            // Cookie-Editor JSON export: parse each cookie object on its own
            // so extra fields (domain, path, secure, ...) between "name" and
            // "value", or either field order, still parse correctly.
            val nameField = Regex("\"name\"\\s*:\\s*\"([^\"]+)\"")
            val valueField = Regex("\"value\"\\s*:\\s*\"([^\"]*)\"")
            Regex("\\{[^{}]*\\}").findAll(text).forEach { obj ->
                val name = nameField.find(obj.value)?.groupValues?.get(1)?.trim()
                val value = valueField.find(obj.value)?.groupValues?.get(1)
                if (!name.isNullOrEmpty() && value != null) pairs[name] = value
            }
        } else {
            // Raw header, optionally with a leading "Cookie:" label or
            // newline-separated pairs copied from browser dev tools.
            val body = text.removePrefix("Cookie:").removePrefix("cookie:")
            body.split(';', '\n').forEach { part ->
                val trimmed = part.trim().trim(',')
                val eq = trimmed.indexOf('=')
                if (eq > 0) {
                    val name = trimmed.substring(0, eq).trim()
                    val value = trimmed.substring(eq + 1).trim().trim('"')
                    if (name.isNotEmpty() && !name.contains(' ') && value.isNotEmpty()) {
                        pairs[name] = value
                    }
                }
            }
        }
        val usable = pairs.filterKeys { it.isNotBlank() }
        if (usable.isEmpty()) return null
        return usable.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    /**
     * True when [cookieHeader] carries the exact `SAPISID` cookie the
     * YouTube source requires (not only `__Secure-3PAPISID`).
     */
    fun hasSapisid(cookieHeader: String?): Boolean {
        val header = cookieHeader ?: return false
        return header.split(';').any { part ->
            part.substringBefore('=').trim() == "SAPISID" &&
                part.substringAfter('=', "").trim().isNotEmpty()
        }
    }

    /** True when [cookieHeader] carries at least one Google auth cookie. */
    fun hasAuthCookies(cookieHeader: String?): Boolean {
        val header = cookieHeader ?: return false
        return header.split(';').any { part ->
            part.substringBefore('=').trim() in AUTH_COOKIE_NAMES &&
                part.substringAfter('=', "").trim().isNotEmpty()
        }
    }
}

/** Guard so tapping Sign in with missing configuration never crashes. */
object LoginGuard {
    /** True when [message] from an extension means "configure me first". */
    fun looksLikeMissingConfig(message: String?): Boolean {
        val text = message?.lowercase() ?: return false
        return "client id" in text || "client_id" in text
    }
}

/** Streamable ordering so audible audio wins over a silent Connect stream. */
object StreamSelectionLogic {

    data class Candidate(
        val id: String,
        val title: String?,
        val quality: Int
    )

    /** Connect-device streamable: silent locally, plays on another device. */
    fun isConnectCandidate(candidate: Candidate): Boolean =
        candidate.id.startsWith("connect-", ignoreCase = true) ||
            candidate.title?.contains("connect", ignoreCase = true) == true

    fun isPreviewCandidate(candidate: Candidate): Boolean =
        candidate.id.startsWith("preview-", ignoreCase = true) ||
            candidate.title?.contains("preview", ignoreCase = true) == true

    /**
     * Order in which streamables should be loaded/tried: audible streams
     * first (best quality first), silent Connect-device streams last so
     * they are never loaded when an audible stream exists.
     */
    fun orderCandidates(candidates: List<Candidate>): List<Candidate> {
        val byQuality = compareByDescending<Candidate> { it.quality }
        val connect = candidates.filter { isConnectCandidate(it) }.sortedWith(byQuality)
        val audible = candidates.filter { !isConnectCandidate(it) }.sortedWith(byQuality)
        return audible + connect
    }

    enum class SourceKind { HTTPS, RAW }

    data class SourceCandidate(val kind: SourceKind, val quality: Int)

    /**
     * Picks the best source across every loaded streamable: any playable
     * HTTPS source beats a Raw source (which may be silent Connect audio),
     * regardless of the Raw source's higher nominal quality.
     */
    fun chooseSource(candidates: List<SourceCandidate>): SourceCandidate? =
        candidates.filter { it.kind == SourceKind.HTTPS }.maxByOrNull { it.quality }
            ?: candidates.maxByOrNull { it.quality }
}

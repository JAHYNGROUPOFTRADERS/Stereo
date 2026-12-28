package com.gungun.music.data.extension

import java.net.URLDecoder

/**
 * Pure, JVM-testable decision logic for extension sign-in and playback.
 *
 * Kept free of Android/Echo types so the 2.8.0 regressions (extension id
 * mismatch, loopback OAuth callback, silent Connect stream, empty Client ID
 * crash) can be covered by unit tests without a device.
 */

/** Single source of truth for which installed extension ids are "Spotify". */
object SpotifySourceIds {
    /** Id declared by the maintained echo-spotify-connect-extension (.eapk). */
    const val PRIMARY_ID = "spotify_connect"

    /** Id used by the older Stereo-Sources spotify package; still recognised. */
    const val LEGACY_ID = "spotify"

    val ALL: Set<String> = setOf(PRIMARY_ID, LEGACY_ID)

    fun isSpotifyId(id: String?): Boolean = id != null && id.lowercase() in ALL

    /**
     * Picks the installed Spotify extension id, preferring [PRIMARY_ID] when
     * both packages are installed. Returns null when neither is installed.
     */
    fun findInstalledId(installedIds: Collection<String>): String? {
        val byLower = installedIds.associateBy { it.lowercase() }
        return byLower[PRIMARY_ID] ?: byLower[LEGACY_ID]
    }
}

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

    /**
     * True when this WebView flow is a Spotify sign-in. Detected from the
     * initial URL host (accounts.spotify.com) or the dialog title, not only
     * from the stop-URL regex — the Spotify Connect extension stops on a
     * 127.0.0.1 callback, so its regex never mentions "spotify".
     */
    fun isSpotifyFlow(initialUrl: String, stopUrlPattern: String, title: String = ""): Boolean {
        val host = hostOf(initialUrl)
        if (host != null && (host == "spotify.com" || host.endsWith(".spotify.com"))) return true
        if (initialUrl.contains("spotify.com", ignoreCase = true)) return true
        if (stopUrlPattern.contains("spotify", ignoreCase = true)) return true
        return title.contains("spotify", ignoreCase = true)
    }
}

/** Guard so tapping Sign in with missing configuration never crashes. */
object LoginGuard {
    const val CLIENT_ID_KEY = "client_id"

    /**
     * Returns a user-visible explanation when sign-in cannot start yet, or
     * null when it can. Spotify needs the user's own Client ID in source
     * settings before the OAuth page can even be built.
     */
    fun missingConfigMessage(extensionId: String, clientId: String?): String? {
        if (!SpotifySourceIds.isSpotifyId(extensionId)) return null
        if (!clientId.isNullOrBlank()) return null
        return "Add your Spotify Client ID first: open Settings for this source, " +
            "paste the Client ID from your Spotify developer app, save, then sign in."
    }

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

    /** Spotify Connect streamable: silent locally, plays on a Connect device. */
    fun isConnectCandidate(candidate: Candidate): Boolean =
        candidate.id.startsWith("connect-", ignoreCase = true) ||
            candidate.title?.contains("spotify connect", ignoreCase = true) == true

    fun isPreviewCandidate(candidate: Candidate): Boolean =
        candidate.id.startsWith("preview-", ignoreCase = true) ||
            candidate.title?.contains("preview", ignoreCase = true) == true

    /**
     * Order in which streamables should be loaded/tried.
     *
     * Loading a Connect streamable can start playback on the user's Spotify
     * device (when the extension's start-on-load option is on), so it must
     * not even be loaded when an audible preview/HTTPS streamable exists and
     * the user has not opted into start-on-load. With start-on-load on, the
     * user explicitly wants Connect playback, so Connect goes first.
     */
    fun orderCandidates(
        candidates: List<Candidate>,
        connectStartEnabled: Boolean
    ): List<Candidate> {
        val byQuality = compareByDescending<Candidate> { it.quality }
        val connect = candidates.filter { isConnectCandidate(it) }.sortedWith(byQuality)
        val audible = candidates.filter { !isConnectCandidate(it) }.sortedWith(byQuality)
        return if (connectStartEnabled) connect + audible else audible + connect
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

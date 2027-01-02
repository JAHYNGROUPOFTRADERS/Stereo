package com.gungun.music.data.extension

/**
 * Silent upgrade migration for sources Stereo no longer ships or supports.
 *
 * This is the ONLY place in the app that still names the removed source:
 * on upgrade, any previously installed copy (package file, signer pin,
 * stored credentials, WebView cookies) is purged before anything loads, so
 * existing users do not keep a dead source in their Sources list. Nothing
 * here is user-visible, and installing the removed source again is refused
 * with a generic "no longer supported" message.
 */
object RemovedSources {

    /** Extension ids removed from Stereo in 2.10.0. */
    private val REMOVED_IDS = setOf("spotify", "spotify_connect")

    /** WebView cookie origins belonging to the removed source. */
    val COOKIE_ORIGINS = listOf(
        "https://accounts.spotify.com",
        "https://open.spotify.com",
        "https://www.spotify.com"
    )

    fun isRemovedId(id: String?): Boolean = id != null && id.lowercase() in REMOVED_IDS
}

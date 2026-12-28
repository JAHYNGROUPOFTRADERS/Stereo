package com.gungun.music.data.extension

/** Single source of truth for official Stereo-Sources repository and extension release URLs. */
object StereoSources {
    const val REPO_OWNER = "JAHYNGROUPOFTRADERS"
    const val REPO_NAME = "Stereo-Sources"
    const val REPO_DISPLAY = "github.com/$REPO_OWNER/$REPO_NAME"
    const val RELEASES_URL = "https://github.com/$REPO_OWNER/$REPO_NAME/releases"
    const val RELEASE_DOWNLOAD_BASE = "$RELEASES_URL/latest/download"

    const val DOWNLOAD_SOURCE_URL = "$RELEASE_DOWNLOAD_BASE/download-source.eapk"
    const val YOUTUBE_SOURCE_URL = "$RELEASE_DOWNLOAD_BASE/youtube-source.eapk"
    const val JIOSAAVN_SOURCE_URL = "$RELEASE_DOWNLOAD_BASE/jiosaavn-source.eapk"
    /**
     * Spotify is the maintained Spotify Connect extension (id
     * `spotify_connect`), published from its own repository — not the older
     * Stereo-Sources `spotify-source.eapk` package (id `spotify`).
     */
    const val SPOTIFY_CONNECT_REPO_DISPLAY =
        "github.com/$REPO_OWNER/echo-spotify-connect-extension"
    const val SPOTIFY_SOURCE_URL =
        "https://github.com/$REPO_OWNER/echo-spotify-connect-extension" +
            "/releases/latest/download/spotify_connect.eapk"
}

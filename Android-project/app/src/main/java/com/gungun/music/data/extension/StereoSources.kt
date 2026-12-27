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
    const val SPOTIFY_SOURCE_URL = "$RELEASE_DOWNLOAD_BASE/spotify-source.eapk"
}

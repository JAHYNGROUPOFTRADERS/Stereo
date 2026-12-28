package com.gungun.music.data.extension

import com.gungun.music.data.security.ExtensionSecurityVerifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class StereoSourcesTest {

    @Test
    fun allSourceUrls_useStereoSourcesAndStrictHttps() {
        val urls = listOf(
            StereoSources.RELEASES_URL,
            StereoSources.RELEASE_DOWNLOAD_BASE,
            StereoSources.DOWNLOAD_SOURCE_URL,
            StereoSources.YOUTUBE_SOURCE_URL,
            StereoSources.JIOSAAVN_SOURCE_URL
        )
        for (url in urls) {
            assertTrue("Expected Stereo-Sources in $url", url.contains("Stereo-Sources"))
            assertFalse("Unexpected Gungun-Sources in $url", url.contains("Gungun-Sources", ignoreCase = true))
            ExtensionSecurityVerifier.validateDownloadUrl(url, requireGitHubHost = true)
        }
        assertEquals("github.com/JAHYNGROUPOFTRADERS/Stereo-Sources", StereoSources.REPO_DISPLAY)
    }

    @Test
    fun spotifySourceUrl_isMaintainedConnectPackage() {
        // "Add source -> Spotify" must install the spotify_connect extension
        // Stereo recognises, not the older spotify-source.eapk package.
        assertTrue(StereoSources.SPOTIFY_SOURCE_URL.endsWith("/spotify_connect.eapk"))
        assertTrue(StereoSources.SPOTIFY_SOURCE_URL.contains("echo-spotify-connect-extension"))
        ExtensionSecurityVerifier.validateDownloadUrl(
            StereoSources.SPOTIFY_SOURCE_URL, requireGitHubHost = true
        )
    }

    @Test
    fun roomSchemaV2Export_containsAllExpectedTables() {
        val schemaFile = File("schemas/com.gungun.music.data.local.db.GungunDatabase/2.json")
        assertTrue("Expected exported Room schema v2 at ${schemaFile.path}", schemaFile.isFile)
        val json = schemaFile.readText()
        for (table in listOf("tracks", "playlists", "playlist_tracks", "favorites", "listening_history", "queue_entries", "extensions")) {
            assertTrue("Missing table $table in Room v2 schema", json.contains("\"tableName\": \"$table\""))
        }
        assertTrue(json.contains("\"version\": 2"))
    }
}

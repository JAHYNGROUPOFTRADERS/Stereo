package com.gungun.music.data.extension

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for the Stereo 2.8.0 extension-flow failures fixed in 2.8.1.
 * Pure JVM: no Android, no Echo types, no network.
 */
class ExtensionLogicTest {

    // ---- P0-1: extension id contract -------------------------------------

    @Test
    fun spotifyPrimaryId_matchesShippedExtensionId() {
        // echo-spotify-connect-extension declares extId=spotify_connect.
        assertEquals("spotify_connect", SpotifySourceIds.PRIMARY_ID)
        assertTrue(SpotifySourceIds.isSpotifyId("spotify_connect"))
        // Older Stereo-Sources package keeps working.
        assertTrue(SpotifySourceIds.isSpotifyId("spotify"))
        assertFalse(SpotifySourceIds.isSpotifyId("youtube_music"))
        assertFalse(SpotifySourceIds.isSpotifyId(null))
    }

    @Test
    fun findInstalledSpotifyId_prefersConnectPackage() {
        assertEquals(
            "spotify_connect",
            SpotifySourceIds.findInstalledId(listOf("spotify", "spotify_connect", "saavn_music"))
        )
        assertEquals("spotify", SpotifySourceIds.findInstalledId(listOf("saavn_music", "spotify")))
        assertNull(SpotifySourceIds.findInstalledId(listOf("saavn_music", "youtube_music")))
        assertNull(SpotifySourceIds.findInstalledId(emptyList()))
    }

    // ---- P0-2: loopback OAuth callback -----------------------------------

    @Test
    fun loopbackCallback_parsesCodeAndState() {
        val url = "http://127.0.0.1:8898/callback?code=AQBx%2F123&state=xyz-789"
        val params = OAuthCallbackLogic.parseCallbackParams(url)
        assertEquals("AQBx/123", params.code)
        assertEquals("xyz-789", params.state)
        assertNull(params.error)
        assertTrue(OAuthCallbackLogic.isLoopbackCallback(url))
        // No cookies exist for 127.0.0.1: completion must not wait for them.
        assertTrue(OAuthCallbackLogic.shouldSkipCookieGate(url))
    }

    @Test
    fun loopbackCallback_errorIsSurfacedNotHung() {
        val url = "http://127.0.0.1:8898/callback?error=access_denied&state=xyz"
        val params = OAuthCallbackLogic.parseCallbackParams(url)
        assertEquals("access_denied", params.error)
        assertTrue(OAuthCallbackLogic.shouldSkipCookieGate(url))
    }

    @Test
    fun cookieFlowPage_stillWaitsForCookies() {
        // A normal post-login page without an OAuth code keeps the cookie gate.
        val url = "https://open.spotify.com/"
        assertFalse(OAuthCallbackLogic.isLoopbackCallback(url))
        assertFalse(OAuthCallbackLogic.shouldSkipCookieGate(url))
        assertFalse(OAuthCallbackLogic.shouldSkipCookieGate("https://www.youtube.com/"))
    }

    @Test
    fun spotifyFlow_detectedFromInitialHostNotStopRegex() {
        // The Connect extension stops on 127.0.0.1, so its regex has no "spotify".
        assertTrue(
            OAuthCallbackLogic.isSpotifyFlow(
                initialUrl = "https://accounts.spotify.com/authorize?client_id=x",
                stopUrlPattern = ".*127\\.0\\.0\\.1.*/callback.*"
            )
        )
        // Legacy cookie-based Spotify source: regex mentions spotify.
        assertTrue(
            OAuthCallbackLogic.isSpotifyFlow(
                initialUrl = "data:text/html;base64,AAAA",
                stopUrlPattern = ".*spotify\\.com.*"
            )
        )
        assertFalse(
            OAuthCallbackLogic.isSpotifyFlow(
                initialUrl = "https://accounts.google.com/signin",
                stopUrlPattern = ".*youtube\\.com.*",
                title = "Sign in to YouTube"
            )
        )
    }

    // ---- P0-3: empty Client ID guard --------------------------------------

    @Test
    fun emptyClientId_blocksSpotifyLoginWithGuidance() {
        val message = LoginGuard.missingConfigMessage("spotify_connect", null)
        assertTrue(message!!.contains("Client ID"))
        assertTrue(LoginGuard.missingConfigMessage("spotify_connect", "  ") != null)
        assertTrue(LoginGuard.missingConfigMessage("spotify", "") != null)
        assertNull(LoginGuard.missingConfigMessage("spotify_connect", "abc123"))
        // Other sources are not blocked by a Spotify-specific guard.
        assertNull(LoginGuard.missingConfigMessage("youtube_music", null))
        assertTrue(LoginGuard.looksLikeMissingConfig("Add your Spotify Client ID in settings"))
        assertFalse(LoginGuard.looksLikeMissingConfig("Network timed out"))
    }

    // ---- P0-4: Raw Connect vs HTTPS preview selection ---------------------

    private val connect = StreamSelectionLogic.Candidate("connect-track1", "Spotify Connect", 320)
    private val preview = StreamSelectionLogic.Candidate("preview-track1", "Spotify Preview (30s)", 96)

    @Test
    fun previewWinsOverSilentConnect_byDefault() {
        val ordered = StreamSelectionLogic.orderCandidates(
            listOf(connect, preview),
            connectStartEnabled = false
        )
        assertEquals(listOf(preview, connect), ordered)
    }

    @Test
    fun connectFirst_whenUserEnabledStartOnLoad() {
        val ordered = StreamSelectionLogic.orderCandidates(
            listOf(preview, connect),
            connectStartEnabled = true
        )
        assertEquals(listOf(connect, preview), ordered)
    }

    @Test
    fun genericStreamables_keepQualityOrder() {
        val low = StreamSelectionLogic.Candidate("a", "Audio", 128)
        val high = StreamSelectionLogic.Candidate("b", "Audio", 320)
        assertEquals(
            listOf(high, low),
            StreamSelectionLogic.orderCandidates(listOf(low, high), connectStartEnabled = false)
        )
        assertEquals(
            listOf(connect),
            StreamSelectionLogic.orderCandidates(listOf(connect), connectStartEnabled = false)
        )
    }

    @Test
    fun httpsSourceBeatsRaw_regardlessOfQuality() {
        val raw = StreamSelectionLogic.SourceCandidate(StreamSelectionLogic.SourceKind.RAW, 320)
        val https = StreamSelectionLogic.SourceCandidate(StreamSelectionLogic.SourceKind.HTTPS, 96)
        assertEquals(https, StreamSelectionLogic.chooseSource(listOf(raw, https)))
        assertEquals(raw, StreamSelectionLogic.chooseSource(listOf(raw)))
        assertNull(StreamSelectionLogic.chooseSource(emptyList()))
    }
}

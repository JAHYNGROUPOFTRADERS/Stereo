package com.gungun.music.data.extension

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for extension sign-in / stream-selection logic.
 * Pure JVM: no Android, no Echo types, no network.
 */
class ExtensionLogicTest {

    // ---- Removed-source migration ----------------------------------------

    @Test
    fun removedSourceIds_areRecognisedForPurge() {
        assertTrue(RemovedSources.isRemovedId("spotify"))
        assertTrue(RemovedSources.isRemovedId("spotify_connect"))
        assertTrue(RemovedSources.isRemovedId("Spotify_Connect"))
        assertFalse(RemovedSources.isRemovedId("saavn_music"))
        assertFalse(RemovedSources.isRemovedId("youtube_music"))
        assertFalse(RemovedSources.isRemovedId(null))
    }

    @Test
    fun officialSourceIds_matchShippedPackages() {
        // Exact ids declared by the Stereo-Sources packages (case-sensitive).
        assertEquals("saavn_music", ExtensionManager.DEFAULT_SOURCE_ID)
        assertEquals("youtube_music", ExtensionManager.YOUTUBE_SOURCE_ID)
    }

    // ---- Loopback OAuth callback ------------------------------------------

    @Test
    fun loopbackCallback_parsesCodeAndState() {
        val url = "http://127.0.0.1:8898/callback?code=AQBx%2F123&state=xyz-789"
        val params = OAuthCallbackLogic.parseCallbackParams(url)
        assertEquals("AQBx/123", params.code)
        assertEquals("xyz-789", params.state)
        assertNull(params.error)
        assertTrue(OAuthCallbackLogic.isLoopbackCallback(url))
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
        assertFalse(OAuthCallbackLogic.shouldSkipCookieGate("https://music.youtube.com/"))
        assertFalse(OAuthCallbackLogic.shouldSkipCookieGate("https://www.youtube.com/"))
    }

    // ---- Google / YouTube sign-in ------------------------------------------

    @Test
    fun googleFlow_detectedForYouTubeLogin() {
        assertTrue(
            GoogleAuthLogic.isGoogleFlow(
                initialUrl = "https://accounts.google.com/v3/signin/identifier?service=youtube",
                stopUrlPattern = "https://music\\.youtube\\.com/.*",
                title = "Sign in to Youtube Music"
            )
        )
        assertTrue(GoogleAuthLogic.isGoogleAuthUrl("https://accounts.google.com/ServiceLogin"))
        assertFalse(GoogleAuthLogic.isGoogleAuthUrl("https://music.youtube.com/"))
        assertFalse(
            GoogleAuthLogic.isGoogleFlow(
                initialUrl = "https://www.jiosaavn.com/login",
                stopUrlPattern = ".*jiosaavn.*",
                title = "Sign in to Saavn Music"
            )
        )
    }

    @Test
    fun googleBlockedPage_isDetected() {
        assertTrue(
            GoogleAuthLogic.looksLikeBlockedPage(
                "Couldn't sign you in. This browser or app may not be secure."
            )
        )
        assertTrue(GoogleAuthLogic.looksLikeBlockedPage("Error: disallowed_useragent"))
        assertFalse(GoogleAuthLogic.looksLikeBlockedPage("Sign in with your Google Account"))
        assertFalse(GoogleAuthLogic.looksLikeBlockedPage(null))
    }

    // ---- Cookie paste fallback ----------------------------------------------

    @Test
    fun cookiePaste_normalisesHeaderString() {
        val normalized = CookiePasteLogic.normalize(
            "Cookie: SID=abc; SAPISID=xyz123; __Secure-3PAPISID=zzz; LOGIN_INFO=qq"
        )
        assertEquals("SID=abc; SAPISID=xyz123; __Secure-3PAPISID=zzz; LOGIN_INFO=qq", normalized)
        assertTrue(CookiePasteLogic.hasSapisid(normalized))
        assertTrue(CookiePasteLogic.hasAuthCookies(normalized))
    }

    @Test
    fun cookiePaste_normalisesCookieEditorJson() {
        val json = """[{"name":"SAPISID","value":"xyz123","domain":".youtube.com"},
            {"name":"SID","value":"abc","domain":".youtube.com"}]"""
        val normalized = CookiePasteLogic.normalize(json)
        assertEquals("SAPISID=xyz123; SID=abc", normalized)
        assertTrue(CookiePasteLogic.hasSapisid(normalized))
    }

    @Test
    fun cookiePaste_cookieEditorJsonWithFieldsBetweenNameAndValue() {
        // Real Cookie-Editor exports put domain/path/secure between the
        // name and value fields, and field order is not guaranteed.
        val json = """[{"domain":".youtube.com","name":"SAPISID","path":"/","secure":true,"value":"xyz123"},
            {"value":"abc","hostOnly":false,"name":"SID","domain":".youtube.com"}]"""
        val normalized = CookiePasteLogic.normalize(json)
        assertEquals("SAPISID=xyz123; SID=abc", normalized)
        assertTrue(CookiePasteLogic.hasSapisid(normalized))
    }

    @Test
    fun cookiePaste_rejectsMissingSapisid() {
        // __Secure-3PAPISID alone is not enough for the YouTube source.
        val normalized = CookiePasteLogic.normalize("__Secure-3PAPISID=zzz; SID=abc")
        assertFalse(CookiePasteLogic.hasSapisid(normalized))
        assertNull(CookiePasteLogic.normalize(""))
        assertNull(CookiePasteLogic.normalize("not a cookie"))
        assertNull(CookiePasteLogic.normalize(null))
    }

    // ---- Stream selection ----------------------------------------------------

    private val connect = StreamSelectionLogic.Candidate("connect-track1", "Connect device", 320)
    private val preview = StreamSelectionLogic.Candidate("preview-track1", "Preview (30s)", 96)

    @Test
    fun audibleWinsOverSilentConnect() {
        assertEquals(
            listOf(preview, connect),
            StreamSelectionLogic.orderCandidates(listOf(connect, preview))
        )
    }

    @Test
    fun genericStreamables_keepQualityOrder() {
        val low = StreamSelectionLogic.Candidate("a", "Audio", 128)
        val high = StreamSelectionLogic.Candidate("b", "Audio", 320)
        assertEquals(
            listOf(high, low),
            StreamSelectionLogic.orderCandidates(listOf(low, high))
        )
        assertEquals(
            listOf(connect),
            StreamSelectionLogic.orderCandidates(listOf(connect))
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

    @Test
    fun missingConfigMessage_isDetected() {
        assertTrue(LoginGuard.looksLikeMissingConfig("Add your Client ID in settings"))
        assertFalse(LoginGuard.looksLikeMissingConfig("Network timed out"))
    }
}

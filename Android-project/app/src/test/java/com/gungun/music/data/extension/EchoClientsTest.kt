package com.gungun.music.data.extension

import com.gungun.music.domain.model.SourceType
import com.gungun.music.domain.model.Track
import dev.brahmkshatriya.echo.common.clients.LikeClient
import dev.brahmkshatriya.echo.common.clients.LyricsClient
import dev.brahmkshatriya.echo.common.clients.ShareClient
import dev.brahmkshatriya.echo.common.clients.TrackChapterClient
import dev.brahmkshatriya.echo.common.helpers.PagedData
import dev.brahmkshatriya.echo.common.models.Chapter
import dev.brahmkshatriya.echo.common.models.EchoMediaItem
import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.Lyrics
import dev.brahmkshatriya.echo.common.settings.Setting
import dev.brahmkshatriya.echo.common.settings.Settings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import dev.brahmkshatriya.echo.common.models.Track as EchoTrack

class EchoClientsTest {

    private class FakeClient : LyricsClient, LikeClient, ShareClient, TrackChapterClient {
        var liked: Boolean? = null
        override suspend fun getSettingItems(): List<Setting> = emptyList()
        override fun setSettings(settings: Settings) = Unit

        override suspend fun searchTrackLyrics(clientId: String, track: EchoTrack): Feed<Lyrics> {
            val item = Lyrics(
                id = "l1",
                title = track.title,
                subtitle = "Fake",
                lyrics = Lyrics.Timed(
                    listOf(
                        Lyrics.Item("first line", 0L, 1000L),
                        Lyrics.Item("second line", 1000L, 2000L)
                    )
                )
            )
            return Feed(emptyList()) { Feed.Data(PagedData.Single { listOf(item) }) }
        }

        override suspend fun loadLyrics(lyrics: Lyrics): Lyrics = lyrics
        override suspend fun likeItem(item: EchoMediaItem, shouldLike: Boolean) {
            liked = shouldLike
        }

        override suspend fun isItemLiked(item: EchoMediaItem): Boolean = liked == true
        override suspend fun onShare(item: EchoMediaItem): String = "https://example.test/${item.id}"
        override suspend fun getChapters(track: EchoTrack): List<Chapter> =
            listOf(Chapter("Intro", 0L), Chapter("Chorus", 60_000L))
    }

    private fun track() = Track(
        id = "ext_fake_t1",
        sourceType = SourceType.EXTENSION,
        extensionId = "fake",
        externalId = "t1",
        title = "Song",
        artist = "Artist",
        album = "",
        mediaUri = "gungun-extension://fake/t1"
    )

    @Test
    fun adapter_supportsAndLoadsLyricsLikeShareChapters() = runBlocking {
        val fake = FakeClient()
        val adapter = EchoExtensionAdapter("fake", "Fake", fake)
        assertTrue(adapter.supportsLyrics)
        assertTrue(adapter.supportsLike)
        assertTrue(adapter.supportsShare)
        assertTrue(adapter.supportsChapters)
        assertFalse(adapter.supportsRadio)
        assertFalse(adapter.supportsQuickSearch)

        val lyrics = adapter.loadLyrics(track())
        assertEquals("first line\nsecond line", lyrics?.plainText)
        assertEquals(2, lyrics?.lines?.size)
        assertEquals(1000L, lyrics?.lines?.get(1)?.startTimeMs)

        adapter.likeTrack(track(), true)
        assertEquals(true, fake.liked)
        assertEquals(true, adapter.isTrackLiked(track()))
        assertEquals("https://example.test/t1", adapter.shareText(track()))

        val chapters = adapter.loadChapters(track())
        assertEquals(listOf("Intro", "Chorus"), chapters.map { it.name })
    }
}

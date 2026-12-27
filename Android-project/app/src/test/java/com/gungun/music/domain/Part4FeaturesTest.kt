package com.gungun.music.domain

import com.gungun.music.domain.library.DuplicateDetector
import com.gungun.music.domain.lyrics.LrcParser
import com.gungun.music.domain.model.SourceType
import com.gungun.music.domain.model.Track
import com.gungun.music.domain.playback.AudioEffectsConfig
import com.gungun.music.domain.playlist.M3uCodec
import com.gungun.music.domain.stats.ListeningStatsCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Part4FeaturesTest {

    private fun track(
        id: String,
        title: String,
        artist: String = "Artist A",
        durationMs: Long = 180_000L,
        sizeBytes: Long = 4_000_000L,
        playCount: Int = 0,
        skipCount: Int = 0
    ) = Track(
        id = id,
        sourceType = SourceType.LOCAL,
        title = title,
        artist = artist,
        album = "Album",
        artworkUri = null,
        durationMs = durationMs,
        mediaUri = "content://media/external/audio/media/$id",
        folderName = "Music",
        genre = "Pop",
        mimeType = "audio/mpeg",
        dateAddedSec = 1L,
        sizeBytes = sizeBytes,
        playCount = playCount,
        skipCount = skipCount
    )

    @Test
    fun lrcParser_parsesMetadataMultipleTimestampsAndActiveLine() {
        val raw = """
            [ti:Starlight]
            [ar:Stereo Artist]
            [offset:500]
            [00:10.00][00:30.00]Chorus line
            [00:05.50]Opening line
        """.trimIndent()

        val doc = LrcParser.parse(raw)
        assertEquals("Starlight", doc.title)
        assertEquals("Stereo Artist", doc.artist)
        assertEquals(500L, doc.offsetMs)
        assertEquals(3, doc.lines.size)
        assertEquals("Opening line", doc.lines[0].text)
        assertEquals(5_500L, doc.lines[0].timestampMs)
        assertEquals(-1, doc.activeLineIndex(1_000L))
        assertEquals(0, doc.activeLineIndex(5_000L)) // +500 offset = 5500
        assertEquals(1, doc.activeLineIndex(10_000L))
        assertEquals(2, doc.activeLineIndex(35_000L))
    }

    @Test
    fun m3uCodec_roundTripsAndSanitizesNewlines() {
        val tracks = listOf(
            track("1", "Song\nOne", "Artist\rA", durationMs = 200_000L),
            track("2", "Song Two", "Artist B", durationMs = 150_000L)
        )
        val exported = M3uCodec.export(tracks)
        assertTrue(exported.startsWith("#EXTM3U\n"))
        assertFalse(exported.contains("Song\nOne"))

        val imported = M3uCodec.parse(exported)
        assertEquals(2, imported.size)
        assertEquals(200L, imported[0].durationSeconds)
        assertEquals("Artist A - Song One", imported[0].displayTitle)
        assertEquals("content://media/external/audio/media/2", imported[1].uriOrPath)
    }

    @Test
    fun duplicateDetector_groupsMatchingNormalizedTracksBySize() {
        val tracks = listOf(
            track("1", "Night Drive", "Synthwave", durationMs = 180_000L, sizeBytes = 3_000_000L),
            track("2", "night drive!", "synthwave", durationMs = 181_500L, sizeBytes = 8_000_000L),
            track("3", "Unique Song", "Other", durationMs = 210_000L, sizeBytes = 5_000_000L)
        )
        val groups = DuplicateDetector.findDuplicates(tracks)
        assertEquals(1, groups.size)
        assertEquals(listOf("2", "1"), groups[0].tracks.map { it.id })
    }

    @Test
    fun listeningStatsCalculator_aggregatesPlaysSkipsFavoritesAndTopLists() {
        val tracks = listOf(
            track("1", "Alpha", "Artist A", durationMs = 100_000L, playCount = 5, skipCount = 1),
            track("2", "Beta", "Artist A", durationMs = 200_000L, playCount = 3, skipCount = 0),
            track("3", "Gamma", "Artist B", durationMs = 150_000L, playCount = 10, skipCount = 2)
        )
        val stats = ListeningStatsCalculator.compute(tracks, favoriteIds = setOf("1", "3"))
        assertEquals(3, stats.totalTracks)
        assertEquals(450_000L, stats.totalDurationMs)
        assertEquals(18, stats.totalPlays)
        assertEquals(3, stats.totalSkips)
        assertEquals(2, stats.favoriteCount)
        assertEquals("Artist B", stats.topArtists.first().artist)
        assertEquals(10, stats.topArtists.first().playCount)
        assertEquals("Gamma", stats.topTracks.first().title)
    }

    @Test
    fun audioEffectsConfig_clampsOutOfRangeValuesSafely() {
        val raw = AudioEffectsConfig(
            equalizerEnabled = true,
            bandGainsMb = listOf(-5000, 300, 9999),
            loudnessGainMb = 4000,
            speed = 5.0f,
            pitch = 0.1f,
            skipSilenceEnabled = true
        ).normalized()
        assertEquals(listOf<Short>(-1500, 300, 1500), raw.bandGainsMb)
        assertEquals(1000, raw.loudnessGainMb)
        assertEquals(2.0f, raw.speed, 0.001f)
        assertEquals(0.5f, raw.pitch, 0.001f)
        assertTrue(raw.skipSilenceEnabled)
    }
}

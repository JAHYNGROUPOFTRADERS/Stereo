package com.gungun.music.data.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class StereoBackupCodecTest {

    @Test
    fun roundTrip_preservesPlaylistsFavoritesAndSettings() {
        val backup = StereoBackup(
            exportedAtMs = 123L,
            playlists = listOf(
                BackupPlaylist(
                    name = "Morning",
                    description = "Chai time",
                    createdAtMs = 100L,
                    tracks = listOf(
                        BackupTrack(id = "t1", title = "Song", artist = "Artist", album = "Album")
                    )
                )
            ),
            favorites = listOf(BackupTrack(id = "t2", title = "Fav", artist = "A", album = "B")),
            settings = BackupSettings(themeMode = "LIGHT", userName = "Yathartha")
        )
        val json = StereoBackupCodec.encode(backup)
        assertFalse(json.contains("password", ignoreCase = true))
        assertFalse(json.contains("cookie", ignoreCase = true))
        val decoded = StereoBackupCodec.decode(json)
        assertEquals("Morning", decoded.playlists.single().name)
        assertEquals("t1", decoded.playlists.single().tracks.single().id)
        assertEquals("t2", decoded.favorites.single().id)
        assertEquals("LIGHT", decoded.settings.themeMode)
    }

    @Test
    fun decode_rejectsForeignJson() {
        assertThrows(IllegalArgumentException::class.java) {
            StereoBackupCodec.decode("""{"schema":"something-else"}""")
        }
    }

    @Test
    fun decode_dropsBlankTracks() {
        val json = StereoBackupCodec.encode(
            StereoBackup(
                favorites = listOf(
                    BackupTrack(id = "", title = "No id"),
                    BackupTrack(id = "ok", title = "Ok")
                )
            )
        )
        assertEquals(listOf("ok"), StereoBackupCodec.decode(json).favorites.map { it.id })
    }
}

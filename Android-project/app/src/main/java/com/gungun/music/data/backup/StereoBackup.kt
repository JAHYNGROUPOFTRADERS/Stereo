package com.gungun.music.data.backup

import com.google.gson.GsonBuilder
import com.google.gson.JsonParser

/**
 * Local, user-initiated backup of playlists, favorites and non-sensitive
 * settings. Credentials, cookies, tokens and extension packages are NEVER
 * included, so the file is safe to keep before uninstalling an old
 * debug-signed build and installing the production-signed release.
 */
data class BackupTrack(
    val id: String = "",
    val sourceType: String = "LOCAL",
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val artworkUri: String? = null,
    val durationMs: Long = 0L,
    val mediaUri: String = "",
    val folderName: String = "Music",
    val genre: String = "Unknown",
    val mimeType: String = "audio/mpeg"
)

data class BackupPlaylist(
    val name: String = "",
    val description: String = "",
    val createdAtMs: Long = 0L,
    val tracks: List<BackupTrack> = emptyList()
)

data class BackupSettings(
    val themeMode: String = "DARK",
    val accentPreset: String = "CHAMPAGNE",
    val glassIntensity: Float = 0.7f,
    val glassStyle: String = "FROSTED",
    val reducedMotion: Boolean = false,
    val glassTexture: Boolean = true,
    val sliderSections: Boolean = true,
    val keepScreenOn: Boolean = true,
    val dynamicAlbumTint: Boolean = true,
    val shuffleMode: String = "SMART",
    val avoidRecentHours: Int = 24,
    val artistSpacingEnabled: Boolean = true,
    val favoriteBoostEnabled: Boolean = true,
    val skipPenaltyEnabled: Boolean = true,
    val gaplessPlayback: Boolean = true,
    val crossfadeSeconds: Int = 0,
    val playbackSpeed: Float = 1.0f,
    val userName: String = "",
    val userBio: String = "",
    val activeSourceId: String = "saavn_music"
)

data class StereoBackup(
    val schema: String = SCHEMA,
    val exportedAtMs: Long = 0L,
    val playlists: List<BackupPlaylist> = emptyList(),
    val favorites: List<BackupTrack> = emptyList(),
    val settings: BackupSettings = BackupSettings()
) {
    companion object {
        const val SCHEMA = "stereo-backup-v1"
        const val MAX_BACKUP_BYTES = 20L * 1024L * 1024L
    }
}

object StereoBackupCodec {
    private val gson = GsonBuilder().setPrettyPrinting().create()

    fun encode(backup: StereoBackup): String = gson.toJson(backup)

    fun decode(json: String): StereoBackup {
        require(json.length <= StereoBackup.MAX_BACKUP_BYTES) { "Backup file is too large." }
        val root = JsonParser.parseString(json)
        require(root.isJsonObject) { "Not a Stereo backup file." }
        val schema = root.asJsonObject.get("schema")?.takeIf { it.isJsonPrimitive }?.asString
        require(schema == StereoBackup.SCHEMA) { "Not a Stereo backup file." }
        val backup = gson.fromJson(json, StereoBackup::class.java)
            ?: error("Not a Stereo backup file.")
        // Defensive caps against hostile/corrupt files.
        require(backup.playlists.size <= 500) { "Backup has too many playlists." }
        require(backup.favorites.size <= 10_000) { "Backup has too many favorites." }
        backup.playlists.forEach { playlist ->
            require(playlist.tracks.size <= 10_000) { "Backup playlist is too large." }
        }
        return backup.copy(
            playlists = backup.playlists.map { playlist ->
                playlist.copy(
                    name = playlist.name.take(200).ifBlank { "Playlist" },
                    description = playlist.description.take(1000),
                    tracks = playlist.tracks.filter { it.id.isNotBlank() && it.title.isNotBlank() }
                )
            },
            favorites = backup.favorites.filter { it.id.isNotBlank() && it.title.isNotBlank() }
        )
    }
}

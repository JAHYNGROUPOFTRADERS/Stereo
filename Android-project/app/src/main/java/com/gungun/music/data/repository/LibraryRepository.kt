package com.gungun.music.data.repository

import com.gungun.music.data.local.db.FavoriteEntity
import com.gungun.music.data.local.db.GungunDatabase
import com.gungun.music.data.local.db.ListeningHistoryEntity
import com.gungun.music.data.local.db.PlaylistEntity
import com.gungun.music.data.local.db.PlaylistTrackEntity
import com.gungun.music.data.local.db.TrackEntity
import com.gungun.music.data.local.media.MediaStoreScanner
import com.gungun.music.data.backup.BackupPlaylist
import com.gungun.music.data.backup.BackupSettings
import com.gungun.music.data.backup.BackupTrack
import com.gungun.music.data.backup.StereoBackup
import com.gungun.music.data.backup.StereoBackupCodec
import com.gungun.music.domain.model.AppSettings
import com.gungun.music.domain.model.PlaylistInfo
import com.gungun.music.domain.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class LibraryRepository(
    private val database: GungunDatabase,
    private val scanner: MediaStoreScanner
) {
    private val trackDao = database.trackDao()
    private val favoriteDao = database.favoriteDao()
    private val playlistDao = database.playlistDao()
    private val historyDao = database.historyDao()
    private val queueDao = database.queueDao()

    val allTracks: Flow<List<Track>> =
        trackDao.observeAllTracks().map { list -> list.map(TrackEntity::toDomain) }

    val recentlyAdded: Flow<List<Track>> =
        trackDao.observeRecentlyAdded().map { list -> list.map(TrackEntity::toDomain) }

    val recentlyPlayed: Flow<List<Track>> =
        trackDao.observeRecentlyPlayed().map { list -> list.map(TrackEntity::toDomain) }

    val mostPlayed: Flow<List<Track>> =
        trackDao.observeMostPlayed().map { list -> list.map(TrackEntity::toDomain) }

    val favoriteIds: Flow<Set<String>> =
        favoriteDao.observeFavoriteIds().map { it.toSet() }

    val favoriteTracks: Flow<List<Track>> =
        favoriteDao.observeFavoriteTracks().map { list -> list.map(TrackEntity::toDomain) }

    val totalSizeBytes: Flow<Long> = trackDao.observeTotalSizeBytes()
    val trackCount: Flow<Int> = trackDao.observeTrackCount()

    val playlists: Flow<List<PlaylistInfo>> = combine(
        playlistDao.observePlaylists(),
        playlistDao.observeAllPlaylistRefs(),
        allTracks
    ) { playlistEntities, refs, tracks ->
        val trackMap = tracks.associateBy { it.id }
        val refsByPlaylist = refs.groupBy { it.playlistId }
        playlistEntities.map { pl ->
            val plTracks = refsByPlaylist[pl.id]
                .orEmpty()
                .sortedBy { it.position }
                .mapNotNull { trackMap[it.trackId] }
            PlaylistInfo(
                id = pl.id,
                name = pl.name,
                description = pl.description,
                trackCount = plTracks.size,
                totalDurationMs = plTracks.sumOf { it.durationMs },
                artworkUri = plTracks.firstOrNull { !it.artworkUri.isNullOrBlank() }?.artworkUri,
                createdAtMs = pl.createdAtMs
            )
        }
    }

    fun observeTracksForPlaylist(playlistId: Long): Flow<List<Track>> =
        playlistDao.observeTracksForPlaylist(playlistId).map { list -> list.map(TrackEntity::toDomain) }

    fun searchLocalTracks(query: String): Flow<List<Track>> =
        trackDao.searchTracks(query.trim()).map { list -> list.map(TrackEntity::toDomain) }

    suspend fun scanAndSyncLocalMusic(): Int = withContext(Dispatchers.IO) {
        val scanned = scanner.scanLocalAudio()
        if (scanned.isEmpty()) {
            trackDao.markAllLocalTracksUnavailable()
            return@withContext 0
        }
        val entities = scanned.map(TrackEntity::fromDomain)
        trackDao.insertTracksIgnore(entities)
        for (t in entities) {
            trackDao.refreshMetadata(
                id = t.id,
                title = t.title,
                artist = t.artist,
                album = t.album,
                artworkUri = t.artworkUri,
                durationMs = t.durationMs,
                mediaUri = t.mediaUri,
                folderName = t.folderName,
                genre = t.genre,
                mimeType = t.mimeType,
                dateAddedSec = t.dateAddedSec,
                sizeBytes = t.sizeBytes
            )
        }
        trackDao.markMissingLocalTracks(scanned.map { it.id })
        scanned.size
    }

    suspend fun toggleFavorite(trackId: String) = withContext(Dispatchers.IO) {
        if (favoriteDao.isFavorite(trackId)) {
            favoriteDao.removeFavorite(trackId)
        } else {
            favoriteDao.addFavorite(FavoriteEntity(trackId))
        }
    }

    suspend fun createPlaylist(name: String, description: String = ""): Long =
        withContext(Dispatchers.IO) {
            playlistDao.createPlaylist(
                PlaylistEntity(
                    name = name.trim().ifEmpty { "New Playlist" },
                    description = description.trim()
                )
            )
        }

    suspend fun renamePlaylist(id: Long, name: String, description: String = "") =
        withContext(Dispatchers.IO) {
            playlistDao.updatePlaylist(id, name.trim().ifEmpty { "Playlist" }, description.trim())
        }

    suspend fun deletePlaylist(id: Long) = withContext(Dispatchers.IO) {
        playlistDao.deletePlaylist(id)
    }

    suspend fun addTrackToPlaylist(playlistId: Long, trackId: String) =
        withContext(Dispatchers.IO) {
            val nextPos = playlistDao.getMaxPosition(playlistId) + 1
            playlistDao.addTrackToPlaylist(
                PlaylistTrackEntity(playlistId = playlistId, trackId = trackId, position = nextPos)
            )
        }

    suspend fun removeTrackFromPlaylist(playlistId: Long, trackId: String) =
        withContext(Dispatchers.IO) {
            playlistDao.removeTrackFromPlaylist(playlistId, trackId)
        }

    suspend fun reorderPlaylist(playlistId: Long, orderedTrackIds: List<String>) =
        withContext(Dispatchers.IO) {
            playlistDao.reorderPlaylistTracks(playlistId, orderedTrackIds)
        }

    suspend fun recordPlay(trackId: String) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        trackDao.recordPlay(trackId, now)
        historyDao.insert(ListeningHistoryEntity(trackId = trackId, playedAtMs = now, completed = true))
    }

    suspend fun recordSkip(trackId: String) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        trackDao.recordSkip(trackId, now)
        historyDao.insert(ListeningHistoryEntity(trackId = trackId, playedAtMs = now, completed = false))
    }

    suspend fun clearListeningHistory() = withContext(Dispatchers.IO) {
        historyDao.clearHistory()
    }

    suspend fun saveQueue(trackIds: List<String>) = withContext(Dispatchers.IO) {
        queueDao.replaceQueue(trackIds)
    }

    private fun TrackEntity.toBackup() = BackupTrack(
        id = id, sourceType = sourceType, title = title, artist = artist, album = album,
        artworkUri = artworkUri, durationMs = durationMs, mediaUri = mediaUri,
        folderName = folderName, genre = genre, mimeType = mimeType
    )

    private fun BackupTrack.toEntity() = TrackEntity(
        id = id, sourceType = sourceType, title = title, artist = artist, album = album,
        artworkUri = artworkUri, durationMs = durationMs, mediaUri = mediaUri,
        folderName = folderName, genre = genre, mimeType = mimeType,
        dateAddedSec = System.currentTimeMillis() / 1000, sizeBytes = 0L, isAvailable = true
    )

    /** Exports playlists, favorites and non-sensitive settings. No credentials, ever. */
    suspend fun exportBackupJson(settings: AppSettings): String = withContext(Dispatchers.IO) {
        val tracksById = trackDao.getAllTracks().associateBy { it.id }
        val refsByPlaylist = playlistDao.getAllPlaylistRefs().groupBy { it.playlistId }
        val backup = StereoBackup(
            exportedAtMs = System.currentTimeMillis(),
            playlists = playlistDao.getAllPlaylists().map { playlist ->
                BackupPlaylist(
                    name = playlist.name,
                    description = playlist.description,
                    createdAtMs = playlist.createdAtMs,
                    tracks = refsByPlaylist[playlist.id].orEmpty()
                        .sortedBy { it.position }
                        .mapNotNull { tracksById[it.trackId]?.toBackup() }
                )
            },
            favorites = favoriteDao.getAllFavorites()
                .mapNotNull { tracksById[it.trackId]?.toBackup() },
            settings = BackupSettings(
                themeMode = settings.themeMode.name,
                accentPreset = settings.accentPreset.name,
                glassIntensity = settings.glassIntensity,
                glassStyle = settings.glassStyle.name,
                reducedMotion = settings.reducedMotion,
                glassTexture = settings.glassTexture,
                sliderSections = settings.sliderSections,
                keepScreenOn = settings.keepScreenOn,
                dynamicAlbumTint = settings.dynamicAlbumTint,
                shuffleMode = settings.shuffleMode.name,
                avoidRecentHours = settings.avoidRecentHours,
                artistSpacingEnabled = settings.artistSpacingEnabled,
                favoriteBoostEnabled = settings.favoriteBoostEnabled,
                skipPenaltyEnabled = settings.skipPenaltyEnabled,
                gaplessPlayback = settings.gaplessPlayback,
                crossfadeSeconds = settings.crossfadeSeconds,
                playbackSpeed = settings.playbackSpeed,
                userName = settings.userName,
                userBio = settings.userBio,
                activeSourceId = settings.activeSourceId
            )
        )
        StereoBackupCodec.encode(backup)
    }

    data class ImportResult(val playlists: Int, val favorites: Int, val settings: BackupSettings)

    /** Imports a backup created by [exportBackupJson]. Existing data is kept (merge). */
    suspend fun importBackupJson(json: String): ImportResult = withContext(Dispatchers.IO) {
        val backup = StereoBackupCodec.decode(json)
        val allBackupTracks = (backup.playlists.flatMap { it.tracks } + backup.favorites)
            .distinctBy { it.id }
        if (allBackupTracks.isNotEmpty()) {
            trackDao.insertTracksIgnore(allBackupTracks.map { it.toEntity() })
        }
        var importedPlaylists = 0
        for (playlist in backup.playlists) {
            val newId = playlistDao.createPlaylist(
                PlaylistEntity(
                    name = playlist.name,
                    description = playlist.description,
                    createdAtMs = if (playlist.createdAtMs > 0) playlist.createdAtMs
                    else System.currentTimeMillis()
                )
            )
            playlistDao.insertPlaylistTracks(
                playlist.tracks.mapIndexed { index, track ->
                    PlaylistTrackEntity(playlistId = newId, trackId = track.id, position = index)
                }
            )
            importedPlaylists++
        }
        for (favorite in backup.favorites) {
            favoriteDao.addFavorite(FavoriteEntity(favorite.id))
        }
        ImportResult(importedPlaylists, backup.favorites.size, backup.settings)
    }

    suspend fun loadSavedQueue(): List<Track> = withContext(Dispatchers.IO) {
        val entries = queueDao.getQueueEntries()
        if (entries.isEmpty()) return@withContext emptyList()
        val allMap = trackDao.getAllAvailableTracks().associateBy { it.id }
        entries.mapNotNull { allMap[it.trackId]?.toDomain() }
    }
}

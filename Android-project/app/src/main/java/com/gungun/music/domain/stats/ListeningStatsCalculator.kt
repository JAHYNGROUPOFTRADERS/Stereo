package com.gungun.music.domain.stats

import com.gungun.music.domain.model.Track

data class ArtistPlayStat(
    val artist: String,
    val playCount: Int,
    val trackCount: Int
)

/** Aggregated strictly on-device listening statistics. */
data class LocalListeningStats(
    val totalTracks: Int,
    val totalDurationMs: Long,
    val totalPlays: Int,
    val totalSkips: Int,
    val favoriteCount: Int,
    val topArtists: List<ArtistPlayStat>,
    val topTracks: List<Track>
)

object ListeningStatsCalculator {
    fun compute(
        tracks: List<Track>,
        favoriteIds: Set<String>,
        topLimit: Int = 5
    ): LocalListeningStats {
        val topArtists = tracks
            .groupBy { it.artist.ifBlank { "Unknown Artist" } }
            .map { (artist, items) ->
                ArtistPlayStat(
                    artist = artist,
                    playCount = items.sumOf { it.playCount },
                    trackCount = items.size
                )
            }
            .filter { it.playCount > 0 }
            .sortedWith(compareByDescending<ArtistPlayStat> { it.playCount }.thenBy { it.artist.lowercase() })
            .take(topLimit)

        val topTracks = tracks
            .filter { it.playCount > 0 }
            .sortedWith(compareByDescending<Track> { it.playCount }.thenBy { it.title.lowercase() })
            .take(topLimit)

        return LocalListeningStats(
            totalTracks = tracks.size,
            totalDurationMs = tracks.sumOf { it.durationMs.coerceAtLeast(0L) },
            totalPlays = tracks.sumOf { it.playCount.coerceAtLeast(0) },
            totalSkips = tracks.sumOf { it.skipCount.coerceAtLeast(0) },
            favoriteCount = tracks.count { it.id in favoriteIds },
            topArtists = topArtists,
            topTracks = topTracks
        )
    }
}

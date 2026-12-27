package com.gungun.music.domain.library

import com.gungun.music.domain.model.Track

/** Group of local tracks that appear to be duplicates (never deleted automatically). */
data class DuplicateGroup(
    val signature: String,
    val tracks: List<Track>
)

/** Pure-JVM duplicate detector matching normalized title, artist, and 2-second duration bucket. */
object DuplicateDetector {
    fun findDuplicates(tracks: List<Track>): List<DuplicateGroup> {
        return tracks
            .groupBy { track ->
                val normTitle = normalize(track.title)
                val normArtist = normalize(track.artist)
                val durationBucket = (track.durationMs / 2_000L)
                "$normTitle|$normArtist|$durationBucket"
            }
            .filter { (sig, items) -> !sig.startsWith("||") && items.size > 1 }
            .map { (sig, items) ->
                DuplicateGroup(
                    signature = sig,
                    tracks = items.sortedByDescending { it.sizeBytes }
                )
            }
            .sortedByDescending { it.tracks.size }
    }

    private fun normalize(value: String): String =
        value.lowercase()
            .replace(Regex("""[^\p{L}\p{N}\s]"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
}

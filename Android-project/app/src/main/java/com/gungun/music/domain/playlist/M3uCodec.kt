package com.gungun.music.domain.playlist

import com.gungun.music.domain.model.Track

/** Entry parsed from an imported `#EXTM3U` / `.m3u` playlist. */
data class M3uEntry(
    val uriOrPath: String,
    val durationSeconds: Long = -1L,
    val displayTitle: String? = null
)

/** Pure-JVM M3U playlist serializer and parser with CRLF injection sanitization. */
object M3uCodec {
    private val EXTINF_REGEX = Regex("""^#EXTINF:\s*(-?\d+)\s*,(.*)$""")

    fun export(tracks: List<Track>): String {
        val sb = StringBuilder("#EXTM3U\n")
        for (track in tracks) {
            val secs = (track.durationMs / 1_000L).coerceAtLeast(0L)
            val artist = sanitizeSingleLine(track.artist)
            val title = sanitizeSingleLine(track.title)
            val uri = sanitizeSingleLine(track.mediaUri)
            if (uri.isBlank()) continue
            sb.append("#EXTINF:").append(secs).append(',').append(artist).append(" - ").append(title).append('\n')
            sb.append(uri).append('\n')
        }
        return sb.toString()
    }

    fun parse(content: String): List<M3uEntry> {
        val result = ArrayList<M3uEntry>()
        var pendingDuration = -1L
        var pendingTitle: String? = null

        for (rawLine in content.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#EXTINF:", ignoreCase = true)) {
                val match = EXTINF_REGEX.matchEntire(line)
                if (match != null) {
                    pendingDuration = match.groupValues[1].toLongOrNull() ?: -1L
                    pendingTitle = match.groupValues[2].trim().ifEmpty { null }
                }
                continue
            }
            if (line.startsWith("#")) continue
            result += M3uEntry(
                uriOrPath = line,
                durationSeconds = pendingDuration,
                displayTitle = pendingTitle
            )
            pendingDuration = -1L
            pendingTitle = null
        }
        return result
    }

    private fun sanitizeSingleLine(raw: String): String =
        raw.replace('\r', ' ').replace('\n', ' ').trim()
}

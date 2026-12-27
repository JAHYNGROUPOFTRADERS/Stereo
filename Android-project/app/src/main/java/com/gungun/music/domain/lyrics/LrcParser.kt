package com.gungun.music.domain.lyrics

/** Single timestamped lyric line from a local `.lrc` file or extension lyrics payload. */
data class LyricLine(
    val timestampMs: Long,
    val text: String
)

/** Parsed `.lrc` document with optional metadata and sorted lyric lines. */
data class LrcDocument(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val offsetMs: Long = 0L,
    val lines: List<LyricLine> = emptyList()
) {
    /** Returns the index of the currently active lyric line at [positionMs], or `-1` before the first line. */
    fun activeLineIndex(positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        val adjusted = positionMs + offsetMs
        var low = 0
        var high = lines.lastIndex
        var result = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (lines[mid].timestampMs <= adjusted) {
                result = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return result
    }
}

/** Pure-JVM parser for standard `.lrc` synchronized lyric files. */
object LrcParser {
    private val TIMESTAMP_REGEX = Regex("""\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val META_REGEX = Regex("""^\[([a-zA-Z]+):(.*)]$""")

    fun parse(rawContent: String): LrcDocument {
        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var offsetMs = 0L
        val parsed = ArrayList<LyricLine>()

        for (rawLine in rawContent.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            val timestamps = TIMESTAMP_REGEX.findAll(line).toList()
            if (timestamps.isNotEmpty()) {
                val text = line.replace(TIMESTAMP_REGEX, "").trim()
                for (match in timestamps) {
                    val mins = match.groupValues[1].toLongOrNull() ?: continue
                    val secs = match.groupValues[2].toLongOrNull() ?: continue
                    val fracStr = match.groupValues[3]
                    val millis = when (fracStr.length) {
                        0 -> 0L
                        1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
                        2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
                        else -> fracStr.take(3).toLongOrNull() ?: 0L
                    }
                    val ts = (mins * 60L + secs) * 1_000L + millis
                    parsed += LyricLine(ts, text)
                }
                continue
            }

            val meta = META_REGEX.matchEntire(line) ?: continue
            val key = meta.groupValues[1].lowercase()
            val value = meta.groupValues[2].trim()
            when (key) {
                "ti" -> if (value.isNotEmpty()) title = value
                "ar" -> if (value.isNotEmpty()) artist = value
                "al" -> if (value.isNotEmpty()) album = value
                "offset" -> offsetMs = value.toLongOrNull() ?: 0L
            }
        }

        return LrcDocument(
            title = title,
            artist = artist,
            album = album,
            offsetMs = offsetMs,
            lines = parsed.sortedBy { it.timestampMs }
        )
    }
}

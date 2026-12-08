package com.qux.olo.data.lyrics

import com.qux.olo.core.lyrics.LyricTransliterator

data class LyricLine(
    val timeMs: Long,
    val text: String,
)

data class LyricsTrack(
    val title: String,
    val artist: String,
    val durationMs: Long,
    val lines: List<LyricLine>,
    val synced: Boolean = true,
    val source: String = "offline",
) {
    fun lineIndexAt(positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        var low = 0
        var high = lines.lastIndex
        var result = -1
        while (low <= high) {
            val mid = (low + high) / 2
            if (lines[mid].timeMs <= positionMs) {
                result = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return result
    }

    fun currentLine(positionMs: Long): LyricLine? = lines.getOrNull(lineIndexAt(positionMs))

    fun nextLine(positionMs: Long): LyricLine? = lines.getOrNull(lineIndexAt(positionMs) + 1)

    fun endOfCurrentLine(positionMs: Long): Long {
        val index = lineIndexAt(positionMs)
        return lines.getOrNull(index + 1)?.timeMs ?: durationMs
    }
}

/** Parses standard .lrc timestamps including multiple tags and [offset:]. */
object LrcParser {
    private val TAG = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]")
    private val OFFSET = Regex("\\[offset:\\s*([+-]?\\d+)]", RegexOption.IGNORE_CASE)

    fun parse(lrc: String): List<LyricLine> {
        val offset = OFFSET.find(lrc)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
        val result = mutableListOf<LyricLine>()
        lrc.lineSequence().forEach { raw ->
            val tags = TAG.findAll(raw).toList()
            if (tags.isEmpty()) return@forEach
            val text = LyricTransliterator.toOledAscii(raw.substring(tags.last().range.last + 1).trim())
            if (text.isEmpty()) return@forEach
            for (tag in tags) {
                val minutes = tag.groupValues[1].toLongOrNull() ?: return@forEach
                val seconds = tag.groupValues[2].toLongOrNull() ?: return@forEach
                val fractionText = tag.groupValues[3]
                val fraction = when (fractionText.length) {
                    0 -> 0L
                    1 -> fractionText.toLong() * 100
                    2 -> fractionText.toLong() * 10
                    else -> fractionText.take(3).toLong()
                }
                val time = minutes * 60_000L + seconds * 1_000L + fraction + offset
                if (time >= 0) result += LyricLine(time, text)
            }
        }
        val sorted: List<LyricLine> = result.sortedWith(compareBy<LyricLine> { it.timeMs })
        val unique = LinkedHashMap<Pair<Long, String>, LyricLine>()
        for (line in sorted) unique.putIfAbsent(line.timeMs to line.text, line)
        return unique.values.toList()
    }
}

object DemoTrack {
    val track: LyricsTrack = LyricsTrack(
        title = "Neon Skyline",
        artist = "QuX Labs",
        durationMs = 43_000L,
        lines = listOf(
            LyricLine(0L, "City lights are calling me"),
            LyricLine(3_500L, "Static in the midnight air"),
            LyricLine(7_000L, "I can feel the signal rise"),
            LyricLine(10_500L, "Pixels dancing everywhere"),
            LyricLine(14_000L, "OLO on my wrist tonight"),
            LyricLine(17_500L, "One hundred twenty eight"),
            LyricLine(21_000L, "Every frame a little brighter"),
            LyricLine(24_500L, "Never let the spark go out"),
            LyricLine(28_000L, "Two colors in the dark"),
            LyricLine(31_500L, "Ice blue burning in my heart"),
            LyricLine(35_000L, "QuX Labs on the bottom right"),
            LyricLine(38_500L, "We'll be glowing through the night"),
        ),
        synced = true,
        source = "offline",
    )

    val lrc: String = """
        [ar:QuX Labs]
        [ti:Neon Skyline]
        [00:00.00]City lights are calling me
        [00:03.50]Static in the midnight air
        [00:07.00]I can feel the signal rise
        [00:10.50]Pixels dancing everywhere
        [00:14.00]OLO on my wrist tonight
        [00:17.50]One hundred twenty eight
        [00:21.00]Every frame a little brighter
        [00:24.50]Never let the spark go out
        [00:28.00]Two colors in the dark
        [00:31.50]Ice blue burning in my heart
        [00:35.00]QuX Labs on the bottom right
        [00:38.50]We'll be glowing through the night
    """.trimIndent()
}

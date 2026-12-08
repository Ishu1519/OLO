package com.qux.olo.data.lyrics

import com.qux.olo.core.lyrics.LyricTransliterator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LrcParserTest {
    @Test
    fun parsesTimestampsMultipleTagsAndOffset() {
        val lrc = """
            [ar:QuX Labs]
            [offset:100]
            [00:01.50]First line
            [00:03.25][00:05.75]Repeated line
            [00:07]Whole second
            [00:09.123]Millis line
        """.trimIndent()

        val lines = LrcParser.parse(lrc)
        assertEquals(5, lines.size)
        assertEquals(1_600L, lines[0].timeMs)
        assertEquals("First line", lines[0].text)
        assertEquals(3_350L, lines[1].timeMs)
        assertEquals("Repeated line", lines[1].text)
        assertEquals(5_850L, lines[2].timeMs)
        assertEquals(7_100L, lines[3].timeMs)
        assertEquals(9_223L, lines[4].timeMs)
    }

    @Test
    fun demoTrackParsesToTwelveSyncedLines() {
        val lines = LrcParser.parse(DemoTrack.lrc)
        assertEquals(12, lines.size)
        assertEquals(0L, lines.first().timeMs)
        assertEquals(38_500L, lines.last().timeMs)
        assertEquals("We'll be glowing through the night", lines.last().text)
        assertTrue(lines.zipWithNext().all { (a, b) -> a.timeMs <= b.timeMs })
    }

    @Test
    fun currentAndNextLineUseTimestamps() {
        val track = DemoTrack.track
        assertNull(track.currentLine(-1))
        assertEquals("City lights are calling me", track.currentLine(0)?.text)
        assertEquals("Static in the midnight air", track.currentLine(3_500)?.text)
        assertEquals("Static in the midnight air", track.currentLine(6_999)?.text)
        assertEquals("I can feel the signal rise", track.currentLine(7_000)?.text)
        assertEquals("Pixels dancing everywhere", track.nextLine(7_000)?.text)
        assertEquals(7_000L, track.endOfCurrentLine(3_500))
        assertEquals(track.durationMs, track.endOfCurrentLine(42_000))
    }

    @Test
    fun indianScriptsTransliterateToCleanAscii() {
        // The 128×64 OLED font set is ASCII-only, so native-script lyrics must
        // be romanized instead of rendering as a wall of '?' glyphs.
        val gurmukhi = LyricTransliterator.toOledAscii("ਇੱਕ ਤੇਰਾ")
        val devanagari = LyricTransliterator.toOledAscii("इक तेरा")

        for (text in listOf(gurmukhi, devanagari)) {
            assertTrue("'$text' must not contain '?'", !text.contains('?'))
            assertTrue("'$text' must be non-empty", text.isNotBlank())
            assertTrue(
                "'$text' must be printable ASCII",
                text.all { it.code in 0x20..0x7E },
            )
            assertTrue(
                "'$text' must keep Latin letters",
                text.any { it.isLetter() && it.code < 128 },
            )
        }
        assertTrue(gurmukhi.lowercase().contains("t"))
        assertTrue(devanagari.lowercase().contains("t"))
    }

    @Test
    fun lrcParserRomanizesNativeScriptLyrics() {
        val lines = LrcParser.parse("[00:01.00]ਇੱਕ ਤੇਰਾ\n[00:04.00]इक तेरा")
        assertEquals(2, lines.size)
        assertTrue(lines.none { it.text.contains('?') })
        assertTrue(lines.all { line -> line.text.all { it.code in 0x20..0x7E } })
    }
}

package com.qux.olo.ui.render

import com.qux.olo.core.oled.OledFramebuffer
import com.qux.olo.core.oled.OloFonts
import com.qux.olo.core.oled.StorySprites
import com.qux.olo.core.oled.PixelIcon
import com.qux.olo.core.oled.PixelIcons
import com.qux.olo.core.oled.TypefaceRasterizer
import com.qux.olo.data.lyrics.LyricsTrack
import com.qux.olo.ui.LyricFontStyle
import com.qux.olo.ui.OloUiState
import java.util.Locale
import kotlin.math.sin

object LiveCastFaceRenderer {
    // Strict, non-overlapping 64 px bands (see collab/SYNC_BOARD.md §1).
    private const val LYRIC_BAND_TOP = 15
    private const val LYRIC_BAND_BOTTOM = 44
    private const val EQ_MAX_HEIGHT = 7

    fun render(fb: OledFramebuffer, state: OloUiState, elapsedMs: Long, track: LyricsTrack?) {
        val live = state.live
        val duration = live.durationMs.coerceAtLeast(1)
        val position = live.positionMs.coerceIn(0, duration)
        val progress = position.toFloat() / duration
        fb.fillRect(0, 0, (fb.width * progress).toInt().coerceIn(0, fb.width), 2)

        OloFonts.MICRO.draw(fb, 4, 4, formatTimeMs(position))
        OloFonts.MICRO.drawRight(fb, 124, 4, formatTimeMs(duration))
        val title = live.trackTitle.uppercase(Locale.US)
        val titleWidth = OloFonts.MICRO.measure(title)
        if (titleWidth <= 72) {
            OloFonts.MICRO.draw(fb, 64 - titleWidth / 2, 4, title)
        } else {
            fb.drawMarquee(OloFonts.MICRO, 27, 4, 74, "$title - ", (elapsedMs / 80L).toInt())
        }

        if (track == null || track.lines.isEmpty()) {
            drawNoLyrics(fb, live.isPlaying)
            return
        }

        val index = track.lineIndexAt(position).coerceAtLeast(0)
        val line = track.lines[index]
        val next = track.lines.getOrNull(index + 1)
        val lineEnd = next?.timeMs ?: track.durationMs
        val lineDuration = (lineEnd - line.timeMs).coerceAtLeast(600L)
        val entry = (position - line.timeMs).coerceAtLeast(0L)
        val style = resolveStyle(live.lyricFont, index)
        if (style == LyricFontStyle.STORY) {
            drawStoryLyrics(fb, line.text, position, line.timeMs, lineDuration, entry, elapsedMs, state.live.lyricFlashEnabled)
        } else {
            drawLyrics(fb, line.text, position, line.timeMs, lineDuration, style, entry)
        }

        if (next != null) {
            OloFonts.MICRO.draw(fb, 4, 46, "NEXT")
            fb.drawMarquee(OloFonts.MICRO, 24, 46, 100, "${next.text.uppercase(Locale.US)} - ", (elapsedMs / 70L).toInt())
        } else {
            OloFonts.MICRO.draw(fb, 4, 46, "OLO LIVE - BY QUX LABS")
        }

        drawEqualizer(fb, elapsedMs)
        if (!live.isPlaying) {
            fb.fillRect(118, 12, 2, 7)
            fb.fillRect(123, 12, 2, 7)
        }
    }

    private fun resolveStyle(choice: LyricFontStyle, index: Int): LyricFontStyle = when (choice) {
        LyricFontStyle.RANDOM -> when (index % 3) {
            0 -> LyricFontStyle.CYBER
            1 -> LyricFontStyle.BOLD
            else -> LyricFontStyle.PIXEL
        }
        else -> choice
    }

    private fun drawLyrics(
        fb: OledFramebuffer,
        text: String,
        position: Long,
        lineStart: Long,
        lineDuration: Long,
        style: LyricFontStyle,
        entry: Long,
    ) {
        when (style) {
            LyricFontStyle.CYBER -> {
                val glitch = if (entry < 170L) {
                    if ((entry / 45L) % 2L == 0L) 2 else -2
                } else {
                    0
                }
                OloFonts.CYBER.drawWrapped(
                    fb,
                    x = 4 + glitch,
                    y = 15,
                    text = text.uppercase(Locale.US),
                    maxWidth = 120,
                    scale = 2,
                    letterSpacing = 1,
                    lineSpacing = 3,
                    maxLines = 2,
                    centered = true,
                )
                if (entry < 130L) {
                    fb.drawDashedHLine(30 + (entry / 30L).toInt() % 4, dash = 3, gap = 2)
                }
            }
            LyricFontStyle.PIXEL -> drawWordPop(fb, text, position, lineStart, lineDuration)
            LyricFontStyle.BOLD -> drawTypewriter(fb, text, entry, lineDuration)
            LyricFontStyle.RANDOM -> Unit
            else -> Unit
        }
    }

    private fun drawStoryLyrics(
        fb: OledFramebuffer,
        text: String,
        position: Long,
        lineStart: Long,
        lineDuration: Long,
        entry: Long,
        elapsedMs: Long,
        lyricFlashEnabled: Boolean,
    ) {
        val mood = StorySprites.moodFor(text)
        val beatPhase = sin(((elapsedMs / 300.0) * kotlin.math.PI * 2.0).toFloat())
        val highEnergy = mood == StorySprites.StoryMood.HEART
        if (lyricFlashEnabled && highEnergy && entry < 120L) {
            fb.invertAll()
            return
        }
        val bounce = (beatPhase * 2f).toInt()
        val lyricTop = 15 + bounce
        val lyricBottom = 44 + bounce
        StorySprites.render(fb, mood, beatPhase, elapsedMs)

        val reveal = (entry / 350.0).coerceIn(0.0, 1.0).toFloat()
        val revealLimit = (40f + (reveal * 84f).toInt()).coerceAtMost(124f).toInt()
        val pixels = TypefaceRasterizer.render(
            text = text.uppercase(Locale.US),
            textSizePx = 11f,
            threshold = 128,
            invert = false,
            maxLines = 1,
            centerY = 29.5f + bounce,
        )
        var y = lyricTop
        while (y <= lyricBottom) {
            val row = y * fb.width
            for (x in 40 until revealLimit) {
                if (pixels[row + x]) fb.setPixel(x, y)
            }
            y++
        }
        if (reveal < 1f) {
            val cursorX = (revealLimit - 1).coerceAtLeast(40)
            fb.drawLine(cursorX, lyricTop, cursorX, lyricBottom)
        }
    }

    private fun drawWordPop(
        fb: OledFramebuffer,
        text: String,
        position: Long,
        lineStart: Long,
        lineDuration: Long,
    ) {
        val font = OloFonts.CRISP
        val scale = 2
        val lines = font.wrap(text, 120, scale, 1).take(2)
        val totalWords = text.trim().split(Regex("\\s+")).count { it.isNotEmpty() }.coerceAtLeast(1)
        val wordDuration = (lineDuration * 0.82f / totalWords).coerceAtLeast(180f)
        val currentWord = (((position - lineStart) / wordDuration).toInt()).coerceIn(0, totalWords - 1)
        val lineHeight = font.glyphHeight * scale + 1
        var globalIndex = 0
        var y = 15
        for (line in lines) {
            val words = line.split(' ').filter { it.isNotEmpty() }
            if (words.isEmpty()) continue
            val space = font.measure(" ", scale, 1)
            val widths = words.map { font.measure(it, scale, 1) }
            val total = widths.sum() + space * (words.size - 1)
            var x = ((fb.width - total) / 2).coerceAtLeast(2)
            for (i in words.indices) {
                font.draw(fb, x, y, words[i], scale, 1)
                if (globalIndex + i == currentWord) {
                    fb.invertRect(x - 1, y - 1, widths[i] + 2, font.glyphHeight * scale + 2)
                }
                x += widths[i] + space
            }
            globalIndex += words.size
            y += lineHeight
        }
    }

    private fun drawTypewriter(
        fb: OledFramebuffer,
        text: String,
        entry: Long,
        lineDuration: Long,
    ) {
        val reveal = (entry.toFloat() / (lineDuration * 0.62f)).coerceIn(0f, 1f)
        val revealX = (reveal * 128f).toInt().coerceIn(0, 127)
        val pixels = TypefaceRasterizer.render(
            text = text.uppercase(Locale.US),
            textSizePx = 13f,
            threshold = 128,
            maxLines = 2,
            centerY = 29.5f,
        )
        // Hard clip to the lyric band (y 15..44) so BOLD never bleeds into NEXT.
        for (y in LYRIC_BAND_TOP..LYRIC_BAND_BOTTOM) {
            val row = y * fb.width
            for (x in 0..revealX) {
                if (pixels[row + x]) fb.setPixel(x, y)
            }
        }
        if (reveal < 1f) {
            fb.drawLine(revealX, LYRIC_BAND_TOP, revealX, LYRIC_BAND_BOTTOM)
            if ((entry / 180L) % 2L == 0L) fb.fillRect(revealX, LYRIC_BAND_TOP, 2, 2)
        }
    }

    private fun drawEqualizer(fb: OledFramebuffer, elapsedMs: Long) {
        val t = elapsedMs / 1000f
        for (i in 0 until 16) {
            val x = 4 + i * 8
            val wave = (sin(i * 0.71f + t * 6.2f) * 0.5f + 0.5f)
            val beat = (sin(t * 3.1f) * 0.5f + 0.5f) * 2f
            // Band y = 56..63 only: max height 7 keeps every bar below NEXT.
            val height = (1 + wave * 5f + beat).toInt().coerceIn(1, EQ_MAX_HEIGHT)
            fb.fillRect(x, fb.height - height, 6, height)
        }
    }

    private fun drawNoLyrics(fb: OledFramebuffer, playing: Boolean) {
        PixelIcons.draw(fb, PixelIcon.MUSIC, 58, 12)
        OloFonts.CRISP.drawCentered(fb, 30, "SEARCH A SONG", 2, 1)
        OloFonts.MICRO.drawCentered(fb, 49, if (playing) "LIVE ON LRCLIB" else "TAP PLAY TO START")
        drawEqualizer(fb, System.currentTimeMillis())
    }
}

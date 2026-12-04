package com.qux.olo.ui.render

import com.qux.olo.core.oled.OledFramebuffer
import com.qux.olo.core.oled.OloFonts
import com.qux.olo.core.oled.PixelIcon
import com.qux.olo.core.oled.PixelIcons
import com.qux.olo.core.oled.TypefaceRasterizer
import com.qux.olo.data.lyrics.LyricsTrack
import com.qux.olo.ui.LyricFontStyle
import com.qux.olo.ui.OloUiState
import java.util.Locale
import kotlin.math.sin

object LiveCastFaceRenderer {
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
        drawLyrics(fb, line.text, position, line.timeMs, lineDuration, style, entry)

        if (next != null) {
            OloFonts.MICRO.draw(fb, 4, 48, "NEXT")
            fb.drawMarquee(OloFonts.MICRO, 24, 48, 100, "${next.text.uppercase(Locale.US)} - ", (elapsedMs / 70L).toInt())
        } else {
            OloFonts.MICRO.draw(fb, 4, 48, "OLO LIVE - BY QUX LABS")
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
                    y = 14,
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
        val lineHeight = font.glyphHeight * scale + 2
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
            text = text,
            textSizePx = 20f,
            threshold = 128,
            maxLines = 2,
        )
        for (y in 10..49) {
            val row = y * fb.width
            for (x in 0..revealX) {
                if (pixels[row + x]) fb.setPixel(x, y)
            }
        }
        if (reveal < 1f) {
            fb.drawLine(revealX, 13, revealX, 47)
            if ((entry / 180L) % 2L == 0L) fb.fillRect(revealX, 13, 2, 2)
        }
    }

    private fun drawEqualizer(fb: OledFramebuffer, elapsedMs: Long) {
        val t = elapsedMs / 1000f
        for (i in 0 until 16) {
            val x = 4 + i * 8
            val wave = (sin(i * 0.71f + t * 6.2f) * 0.5f + 0.5f)
            val beat = (sin(t * 3.1f) * 0.5f + 0.5f) * 2f
            val height = (2 + wave * 7f + beat).toInt().coerceIn(2, 10)
            fb.fillRect(x, 63 - height, 6, height)
            fb.setPixel(x, 62 - height)
            fb.setPixel(x + 5, 62 - height)
        }
    }

    private fun drawNoLyrics(fb: OledFramebuffer, playing: Boolean) {
        PixelIcons.draw(fb, PixelIcon.MUSIC, 58, 12)
        OloFonts.CRISP.drawCentered(fb, 30, "SEARCH A SONG", 2, 1)
        OloFonts.MICRO.drawCentered(fb, 49, if (playing) "LIVE ON LRCLIB" else "TAP PLAY TO START")
        drawEqualizer(fb, System.currentTimeMillis())
    }
}

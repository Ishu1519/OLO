package com.qux.olo.core.oled

import kotlin.math.max

/** The four bundled crisp bitmap fonts. */
enum class PixelFontSize(val label: String, val detail: String) {
    MICRO("Micro", "3×5"),
    CRISP("Crisp", "5×7"),
    CYBER("Cyber", "8×12"),
    BIG("Big", "16×24"),
}

/**
 * A tiny fixed-cell bitmap font. Every glyph row uses bit 0 for the left-most
 * pixel, which makes the renderer a simple shift-and-test loop.
 */
class PixelFont(
    val size: PixelFontSize,
    val glyphWidth: Int,
    val glyphHeight: Int,
    val recommendedScale: Int,
    private val lookup: (Char) -> IntArray?,
) {
    val lineHeight: Int get() = glyphHeight * recommendedScale

    fun rowsFor(char: Char): IntArray {
        val direct = lookup(char)
        if (direct != null) return direct
        val upper = lookup(char.uppercaseChar())
        if (upper != null) return upper
        return lookup('?') ?: IntArray(glyphHeight)
    }

    fun measure(text: String, scale: Int = 1, letterSpacing: Int = 1): Int {
        if (text.isEmpty()) return 0
        return text.length * glyphWidth * scale + max(0, text.length - 1) * letterSpacing
    }

    fun draw(
        fb: OledFramebuffer,
        x: Int,
        y: Int,
        text: String,
        scale: Int = 1,
        letterSpacing: Int = 1,
        on: Boolean = true,
        clipX: Int = 0,
        clipY: Int = 0,
        clipWidth: Int = fb.width,
        clipHeight: Int = fb.height,
    ) {
        var cursorX = x
        val clipRight = clipX + clipWidth
        val clipBottom = clipY + clipHeight
        for (char in text) {
            val rows = rowsFor(char)
            for (row in 0 until glyphHeight) {
                val bits = rows.getOrElse(row) { 0 }
                for (col in 0 until glyphWidth) {
                    if ((bits ushr col) and 1 == 0) continue
                    val px = cursorX + col * scale
                    val py = y + row * scale
                    if (px + scale <= clipX || px >= clipRight) continue
                    if (py + scale <= clipY || py >= clipBottom) continue
                    for (sy in 0 until scale) {
                        for (sx in 0 until scale) {
                            val tx = px + sx
                            val ty = py + sy
                            if (tx in clipX until clipRight && ty in clipY until clipBottom) {
                                fb.setPixel(tx, ty, on)
                            }
                        }
                    }
                }
            }
            cursorX += glyphWidth * scale + letterSpacing
        }
    }

    fun drawCentered(
        fb: OledFramebuffer,
        y: Int,
        text: String,
        scale: Int = 1,
        letterSpacing: Int = 1,
        on: Boolean = true,
    ) {
        draw(fb, (fb.width - measure(text, scale, letterSpacing)) / 2, y, text, scale, letterSpacing, on)
    }

    fun drawRight(
        fb: OledFramebuffer,
        rightX: Int,
        y: Int,
        text: String,
        scale: Int = 1,
        letterSpacing: Int = 1,
        on: Boolean = true,
    ) {
        draw(fb, rightX - measure(text, scale, letterSpacing), y, text, scale, letterSpacing, on)
    }

    /** Greedy word wrapping for the OLED width. */
    fun wrap(
        text: String,
        maxWidth: Int,
        scale: Int = 1,
        letterSpacing: Int = 1,
    ): List<String> {
        if (text.isBlank()) return listOf("")
        val words = text.trim().split(Regex("\\s+"))
        val lines = mutableListOf<String>()
        var current = ""
        for (word in words) {
            val candidate = if (current.isEmpty()) word else "$current $word"
            if (measure(candidate, scale, letterSpacing) <= maxWidth) {
                current = candidate
            } else {
                if (current.isNotEmpty()) lines += current
                if (measure(word, scale, letterSpacing) <= maxWidth) {
                    current = word
                } else {
                    // Hard-break very long words.
                    var chunk = ""
                    for (ch in word) {
                        val next = chunk + ch
                        if (measure(next, scale, letterSpacing) > maxWidth && chunk.isNotEmpty()) {
                            lines += chunk
                            chunk = ch.toString()
                        } else {
                            chunk = next
                        }
                    }
                    current = chunk
                }
            }
        }
        if (current.isNotEmpty()) lines += current
        return if (lines.isEmpty()) listOf("") else lines
    }

    fun drawWrapped(
        fb: OledFramebuffer,
        x: Int,
        y: Int,
        text: String,
        maxWidth: Int,
        scale: Int = 1,
        letterSpacing: Int = 1,
        lineSpacing: Int = 2,
        maxLines: Int = 3,
        centered: Boolean = true,
    ): List<String> {
        val lines = wrap(text, maxWidth, scale, letterSpacing).take(maxLines)
        var cursorY = y
        for (line in lines) {
            if (centered) {
                draw(fb, x + (maxWidth - measure(line, scale, letterSpacing)) / 2, cursorY, line, scale, letterSpacing)
            } else {
                draw(fb, x, cursorY, line, scale, letterSpacing)
            }
            cursorY += glyphHeight * scale + lineSpacing
        }
        return lines
    }
}

object OloFonts {
    private fun glyph(vararg rows: String): IntArray = IntArray(rows.size) { row ->
        val bits = rows[row]
        var value = 0
        bits.forEachIndexed { index, ch -> if (ch == '1') value = value or (1 shl index) }
        value
    }

    private val MICRO_GLYPHS: Map<Char, IntArray> = mapOf(
        'A' to glyph("010", "101", "111", "101", "101"),
        'B' to glyph("110", "101", "110", "101", "110"),
        'C' to glyph("011", "100", "100", "100", "011"),
        'D' to glyph("110", "101", "101", "101", "110"),
        'E' to glyph("111", "100", "110", "100", "111"),
        'F' to glyph("111", "100", "110", "100", "100"),
        'G' to glyph("011", "100", "101", "101", "011"),
        'H' to glyph("101", "101", "111", "101", "101"),
        'I' to glyph("111", "010", "010", "010", "111"),
        'J' to glyph("001", "001", "001", "101", "010"),
        'K' to glyph("101", "101", "110", "101", "101"),
        'L' to glyph("100", "100", "100", "100", "111"),
        'M' to glyph("101", "111", "111", "101", "101"),
        'N' to glyph("101", "111", "111", "111", "101"),
        'O' to glyph("010", "101", "101", "101", "010"),
        'P' to glyph("110", "101", "110", "100", "100"),
        'Q' to glyph("010", "101", "101", "110", "011"),
        'R' to glyph("110", "101", "110", "101", "101"),
        'S' to glyph("011", "100", "010", "001", "110"),
        'T' to glyph("111", "010", "010", "010", "010"),
        'U' to glyph("101", "101", "101", "101", "111"),
        'V' to glyph("101", "101", "101", "101", "010"),
        'W' to glyph("101", "101", "111", "111", "101"),
        'X' to glyph("101", "101", "010", "101", "101"),
        'Y' to glyph("101", "101", "010", "010", "010"),
        'Z' to glyph("111", "001", "010", "100", "111"),
        '0' to glyph("111", "101", "101", "101", "111"),
        '1' to glyph("010", "110", "010", "010", "111"),
        '2' to glyph("110", "001", "010", "100", "111"),
        '3' to glyph("110", "001", "010", "001", "110"),
        '4' to glyph("101", "101", "111", "001", "001"),
        '5' to glyph("111", "100", "110", "001", "110"),
        '6' to glyph("011", "100", "111", "101", "111"),
        '7' to glyph("111", "001", "010", "010", "010"),
        '8' to glyph("111", "101", "111", "101", "111"),
        '9' to glyph("111", "101", "111", "001", "110"),
        'b' to glyph("100", "100", "110", "101", "110"),
        'y' to glyph("101", "101", "111", "001", "110"),
        'a' to glyph("010", "001", "011", "101", "011"),
        's' to glyph("011", "100", "010", "001", "110"),
        'u' to glyph("101", "101", "101", "101", "011"),
        '.' to glyph("000", "000", "000", "000", "010"),
        ',' to glyph("000", "000", "000", "010", "100"),
        ':' to glyph("000", "010", "000", "010", "000"),
        '-' to glyph("000", "000", "111", "000", "000"),
        '!' to glyph("010", "010", "010", "000", "010"),
        '?' to glyph("110", "001", "010", "000", "010"),
        '/' to glyph("001", "001", "010", "100", "100"),
        '+' to glyph("000", "010", "111", "010", "000"),
        '%' to glyph("101", "001", "010", "100", "101"),
        '\'' to glyph("010", "010", "000", "000", "000"),
        ' ' to IntArray(5),
    )

    private val CYBER_GLYPHS: Map<Char, IntArray> = mapOf(
        'A' to glyph("0110", "1001", "1001", "1111", "1001", "1001"),
        'B' to glyph("1110", "1001", "1110", "1001", "1001", "1110"),
        'C' to glyph("0111", "1000", "1000", "1000", "1000", "0111"),
        'D' to glyph("1110", "1001", "1001", "1001", "1001", "1110"),
        'E' to glyph("1111", "1000", "1110", "1000", "1000", "1111"),
        'F' to glyph("1111", "1000", "1110", "1000", "1000", "1000"),
        'G' to glyph("0111", "1000", "1011", "1001", "1001", "0111"),
        'H' to glyph("1001", "1001", "1111", "1001", "1001", "1001"),
        'I' to glyph("1110", "0100", "0100", "0100", "0100", "1110"),
        'J' to glyph("0011", "0001", "0001", "0001", "1001", "0110"),
        'K' to glyph("1001", "1010", "1100", "1100", "1010", "1001"),
        'L' to glyph("1000", "1000", "1000", "1000", "1000", "1111"),
        'M' to glyph("1001", "1111", "1111", "1001", "1001", "1001"),
        'N' to glyph("1001", "1101", "1111", "1011", "1001", "1001"),
        'O' to glyph("0110", "1001", "1001", "1001", "1001", "0110"),
        'P' to glyph("1110", "1001", "1110", "1000", "1000", "1000"),
        'Q' to glyph("0110", "1001", "1001", "1011", "1010", "0101"),
        'R' to glyph("1110", "1001", "1110", "1010", "1001", "1001"),
        'S' to glyph("0111", "1000", "0110", "0001", "0001", "1110"),
        'T' to glyph("1111", "0100", "0100", "0100", "0100", "0100"),
        'U' to glyph("1001", "1001", "1001", "1001", "1001", "0110"),
        'V' to glyph("1001", "1001", "1001", "1001", "0110", "0100"),
        'W' to glyph("1001", "1001", "1001", "1111", "1111", "1001"),
        'X' to glyph("1001", "1001", "0110", "0110", "1001", "1001"),
        'Y' to glyph("1001", "1001", "0110", "0100", "0100", "0100"),
        'Z' to glyph("1111", "0001", "0010", "0100", "1000", "1111"),
        '0' to glyph("0110", "1001", "1011", "1101", "1001", "0110"),
        '1' to glyph("0100", "1100", "0100", "0100", "0100", "1110"),
        '2' to glyph("1110", "0001", "0110", "1000", "1000", "1111"),
        '3' to glyph("1110", "0001", "0110", "0001", "0001", "1110"),
        '4' to glyph("0010", "0110", "1010", "1111", "0010", "0010"),
        '5' to glyph("1111", "1000", "1110", "0001", "0001", "1110"),
        '6' to glyph("0110", "1000", "1110", "1001", "1001", "0110"),
        '7' to glyph("1111", "0001", "0010", "0100", "0100", "0100"),
        '8' to glyph("0110", "1001", "0110", "1001", "1001", "0110"),
        '9' to glyph("0110", "1001", "1001", "0111", "0001", "0110"),
        '.' to glyph("0000", "0000", "0000", "0000", "0000", "0100"),
        ',' to glyph("0000", "0000", "0000", "0000", "0100", "1000"),
        ':' to glyph("0000", "0100", "0000", "0000", "0100", "0000"),
        '-' to glyph("0000", "0000", "1111", "0000", "0000", "0000"),
        '!' to glyph("0100", "0100", "0100", "0100", "0000", "0100"),
        '?' to glyph("1110", "0001", "0110", "0100", "0000", "0100"),
        '\'' to glyph("0100", "0100", "0000", "0000", "0000", "0000"),
        '/' to glyph("0001", "0010", "0010", "0100", "0100", "1000"),
        '+' to glyph("0000", "0100", "1110", "0100", "0000", "0000"),
        '%' to glyph("1001", "0010", "0100", "1001", "0000", "0000"),
        '(' to glyph("0010", "0100", "0100", "0100", "0100", "0010"),
        ')' to glyph("0100", "0010", "0010", "0010", "0010", "0100"),
        '&' to glyph("0110", "1001", "0110", "1010", "1001", "0110"),
        ' ' to IntArray(6),
    )

    val MICRO = PixelFont(PixelFontSize.MICRO, 3, 5, 1) { MICRO_GLYPHS[it] }
    val CRISP = PixelFont(PixelFontSize.CRISP, 5, 7, 1) { Font5x7Data.rowsFor(it) }
    val CYBER = PixelFont(PixelFontSize.CYBER, 4, 6, 2) { CYBER_GLYPHS[it] }
    val BIG = PixelFont(PixelFontSize.BIG, 5, 7, 3) { Font5x7Data.rowsFor(it) }

    fun of(size: PixelFontSize): PixelFont = when (size) {
        PixelFontSize.MICRO -> MICRO
        PixelFontSize.CRISP -> CRISP
        PixelFontSize.CYBER -> CYBER
        PixelFontSize.BIG -> BIG
    }
}

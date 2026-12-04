package com.qux.olo.core.oled

/** 12×12 1-bit glyphs used across the watch faces. */
enum class PixelIcon {
    SUN,
    CLOUD,
    RAIN,
    FOOTSTEPS,
    WIFI,
    BELL,
    WHATSAPP,
    INSTAGRAM,
    MUSIC,
    HEART,
    BOLT,
    CLOCK,
    CHIP,
    CAST,
    SLEEP,
    OTA,
}

object PixelIcons {
    private fun glyph(vararg rows: String): IntArray = IntArray(rows.size) { row ->
        var value = 0
        rows[row].forEachIndexed { index, ch -> if (ch == '1') value = value or (1 shl index) }
        value
    }

    private val ICONS: Map<PixelIcon, IntArray> = mapOf(
        PixelIcon.SUN to glyph(
            ".....##.....",
            ".#...##...#.",
            "..#..##..#..",
            "...######...",
            "..########..",
            ".#.######.#.",
            ".#.######.#.",
            "..########..",
            "...######...",
            "..#..##..#..",
            ".#...##...#.",
            ".....##.....",
        ),
        PixelIcon.CLOUD to glyph(
            "............",
            "....####....",
            "...######...",
            "..########..",
            ".##########.",
            "############",
            "############",
            ".##########.",
            "............",
            "............",
            "............",
            "............",
        ),
        PixelIcon.RAIN to glyph(
            "....####....",
            "...######...",
            "..########..",
            ".##########.",
            "..########..",
            "............",
            ".#..#..#....",
            "#..#..#..#..",
            ".#..#..#....",
            "............",
            "............",
            "............",
        ),
        PixelIcon.FOOTSTEPS to glyph(
            ".###........",
            ".####.......",
            ".####.......",
            "..###.......",
            "............",
            "........###.",
            ".......####.",
            ".......####.",
            "........###.",
            "............",
            "............",
            "............",
        ),
        PixelIcon.WIFI to glyph(
            "............",
            "...######...",
            ".##......##.",
            "............",
            "....####....",
            "...##..##...",
            "..##....##..",
            "............",
            ".....##.....",
            ".....##.....",
            "............",
            "............",
        ),
        PixelIcon.BELL to glyph(
            ".....##.....",
            "....####....",
            "...######...",
            "...######...",
            "..########..",
            "..########..",
            ".##########.",
            "############",
            "............",
            ".....##.....",
            "............",
            "............",
        ),
        PixelIcon.WHATSAPP to glyph(
            "...####.....",
            "..#....##...",
            ".#..##...#..",
            ".#.#..#..#..",
            ".#.#..#..#..",
            ".#..##...#..",
            "..#....##...",
            "...####.....",
            "....##......",
            "............",
            "............",
            "............",
        ),
        PixelIcon.INSTAGRAM to glyph(
            ".##########.",
            ".#........#.",
            ".#..####..#.",
            ".#.#....#.#.",
            ".#.#....#.#.",
            ".#.#....#.#.",
            ".#..####..#.",
            ".#........#.",
            ".##########.",
            "............",
            "............",
            "............",
        ),
        PixelIcon.MUSIC to glyph(
            "......###...",
            "......###...",
            "......#.#...",
            "......#.#...",
            "......#.#...",
            "......#.#...",
            "..#####.#...",
            ".######.#...",
            ".#####..#...",
            "............",
            "............",
            "............",
        ),
        PixelIcon.HEART to glyph(
            "............",
            "..##....##..",
            ".####..####.",
            ".##########.",
            ".##########.",
            "..########..",
            "...######...",
            "....####....",
            ".....##.....",
            "............",
            "............",
            "............",
        ),
        PixelIcon.BOLT to glyph(
            ".....##.....",
            "....##......",
            "...##.......",
            "..#######...",
            ".....##.....",
            "....##......",
            "...##.......",
            "............",
            "............",
            "............",
            "............",
            "............",
        ),
        PixelIcon.CLOCK to glyph(
            "...####.....",
            "..#....#....",
            ".#..#...#...",
            ".#..#...#...",
            ".#..###.#...",
            ".#......#...",
            "..#....#....",
            "...####.....",
            "............",
            "............",
            "............",
            "............",
        ),
        PixelIcon.CHIP to glyph(
            "............",
            "..##....##..",
            ".##########.",
            ".#.#....#.#.",
            ".#........#.",
            ".#........#.",
            ".#.#....#.#.",
            ".##########.",
            "..##....##..",
            "............",
            "............",
            "............",
        ),
        PixelIcon.CAST to glyph(
            "............",
            ".##########.",
            ".#........#.",
            ".#........#.",
            ".#....##..#.",
            ".#.....#..#.",
            ".#........#.",
            ".#........#.",
            "............",
            "....##......",
            "...####.....",
            "............",
        ),
        PixelIcon.SLEEP to glyph(
            "....####....",
            "...##.......",
            "..##........",
            ".##.........",
            ".##.........",
            ".##.........",
            "..##......#.",
            "...##....##.",
            "....######..",
            "............",
            "............",
            "............",
        ),
        PixelIcon.OTA to glyph(
            ".....##.....",
            ".....##.....",
            ".....##.....",
            "..########..",
            ".....##.....",
            ".....##.....",
            "............",
            ".##########.",
            ".#........#.",
            ".##########.",
            "............",
            "............",
        ),
    )

    fun draw(fb: OledFramebuffer, icon: PixelIcon, x: Int, y: Int, on: Boolean = true) {
        val rows = ICONS[icon] ?: return
        fb.drawBitmap(x, y, 12, 12, rows, on)
    }

    fun drawBattery(
        fb: OledFramebuffer,
        x: Int,
        y: Int,
        percent: Int,
        charging: Boolean = false,
        on: Boolean = true,
    ) {
        val pct = percent.coerceIn(0, 100)
        fb.drawRect(x + 1, y + 3, 9, 7, on)
        fb.fillRect(x + 10, y + 5, 2, 3, on)
        val fillWidth = (pct * 6 + 99) / 100
        if (fillWidth > 0) {
            fb.fillRect(x + 3, y + 5, fillWidth.coerceAtMost(6), 3, on)
        }
        if (charging) drawChargingBolt(fb, x + 4, y + 2, on = !on)
    }

    fun drawChargingBolt(fb: OledFramebuffer, x: Int, y: Int, on: Boolean = true) {
        fb.drawLine(x + 4, y, x + 2, y + 4, on)
        fb.drawLine(x + 2, y + 4, x + 4, y + 4, on)
        fb.drawLine(x + 4, y + 4, x + 2, y + 8, on)
        fb.drawLine(x + 4, y + 4, x + 6, y + 4, on)
    }

    fun drawTemperature(fb: OledFramebuffer, x: Int, y: Int, tempC: Int, on: Boolean = true) {
        val font = OloFonts.CRISP
        val text = tempC.toString()
        font.draw(fb, x, y, text, on = on)
        val width = font.measure(text)
        fb.fillRect(x + width + 1, y, 2, 2, on)
        font.draw(fb, x + width + 4, y, "C", on = on)
    }

    fun drawSignalBars(fb: OledFramebuffer, x: Int, y: Int, level: Int, on: Boolean = true) {
        val bars = level.coerceIn(0, 4)
        for (i in 0 until 4) {
            val h = 2 + i * 2
            if (i < bars) fb.fillRect(x + i * 3, y + 8 - h, 2, h, on)
            else fb.fillRect(x + i * 3, y + 7, 2, 1, on)
        }
    }
}

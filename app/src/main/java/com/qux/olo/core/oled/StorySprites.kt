package com.qux.olo.core.oled

/**
 * Procedural 32×32 pixel doodle sprites for the **`Story`** lyric theme.
 *
 * The theme is inspired by the viral 128×64 OLED `"Love Me Not"` / `"I miss you"`
 * doodle lyric animations: a round, expressive doodle character that reacts to
 * sad lyrics (falling pixel tear + floating diamond sparkles), or a pulsing pixel
 * heart that cracks on sad / breakup lines. Mood is auto-picked from the lyric
 * keywords, so an Indian / non-Latin song automatically gets a readable doodle
 * mood instead of a `?????` wall.
 *
 * All drawing is 1-bit on the shared framebuffer — no assets, no storage, no
 * permission. The sprite band is the left column of the 128×64 frame
 * (`x = 4..36`, `y = 18..50`).
 */
object StorySprites {

    const val SPRITE_X = 4
    const val SPRITE_Y = 18
    const val SPRITE_W = 32
    const val SPRITE_H = 32

    /** Auto mood picked from lyric keywords. */
    enum class StoryMood {
        TEARY,
        HEART,
        SPARKLE,
    }

    /** Picks the doodle mood from a lyric line (ASCII already, via the transliterator). */
    fun moodFor(line: String): StoryMood {
        val t = line.lowercase()
        return when {
            t.contains("miss") || t.contains("cry") || t.contains("alone") || t.contains("not") -> StoryMood.TEARY
            t.contains("love") || t.contains("heart") || t.contains("you") -> StoryMood.HEART
            else -> StoryMood.SPARKLE
        }
    }

    /** Renders the whole sprite area for the given mood. Beat phase drives pulses. */
    fun render(fb: OledFramebuffer, mood: StoryMood, beatPhase: Float, timeMs: Long) {
        fb.fillRect(SPRITE_X, SPRITE_Y, SPRITE_W, SPRITE_H, false)
        when (mood) {
            StoryMood.TEARY -> drawHeart(fb, beatPhase, cracked = true)
            StoryMood.HEART -> drawHeart(fb, beatPhase, cracked = false)
            StoryMood.SPARKLE -> drawDoodle(fb, beatPhase, timeMs, tear = false)
        }
    }

    // -----------------------------------------------------------------------
    // Sad / teary doodle character: round head, expressive lit eyes, falling
    // pixel tear + floating diamond sparkles ("I miss you" / "cry" style).
    // -----------------------------------------------------------------------

    private fun drawDoodle(fb: OledFramebuffer, beatPhase: Float, timeMs: Long, tear: Boolean) {
        val cx = SPRITE_X + 16 // 20
        val cy = SPRITE_Y + 16 // 34
        fb.drawCircle(cx, cy, 8, on = true, filled = true)
        // Expressive lit eyes.
        fb.fillRect(cx - 4, cy - 3, 3, 2, true)
        fb.fillRect(cx + 1, cy - 3, 3, 2, true)
        // Mouth.
        fb.drawLine(cx - 3, cy + 5, cx + 3, cy + 5, true)
        if (tear) {
            val tearY = (cy - 2) + ((timeMs / 20L).toInt() % 12).toInt()
            fb.setPixel(cx, tearY, true)
        }
        // Floating diamond sparkles.
        for (i in 0 until 3) {
            val phase = (timeMs / 350L + i * 2L).toInt()
            val px = SPRITE_X + (phase % 14)
            val py = SPRITE_Y + (phase % 9)
            fb.setPixel(px, py, true)
            fb.drawLine(px, py, px + 2, py, true)
            fb.drawLine(px, py, px, py + 2, true)
        }
    }

    // -----------------------------------------------------------------------
    // Pulsing & cracking pixel heart: scales between small/large on beat,
    // switches to cracked heart on sad / breakup lines.
    // -----------------------------------------------------------------------

    private fun drawHeart(fb: OledFramebuffer, beatPhase: Float, cracked: Boolean = false) {
        val rows: List<BooleanArray> = listOf(
            booleanArrayOf(false, true, true, true, false),
            booleanArrayOf(true, true, true, true, true),
            booleanArrayOf(true, true, true, true, true),
            booleanArrayOf(false, true, true, true, false),
            booleanArrayOf(false, false, true, false, false),
        )
        val baseW = 5
        val baseH = rows.size
        val scaled = beatPhase > 0.7f
        val s = if (scaled) 2 else 1
        val w = baseW * s
        val h = baseH * s
        val x = SPRITE_X + (SPRITE_W - w) / 2
        val y = SPRITE_Y + (SPRITE_H - h) / 2
        for (r in rows.indices) {
            for (c in rows[r].indices) {
                if (rows[r][c]) {
                    fb.fillRect(x + c * s, y + r * s, s, s, true)
                }
            }
        }
        if (cracked) {
            fb.drawLine(x + 1, y + 1, x + w - 2, y + h - 2, true)
            fb.drawLine(x + w - 2, y + 1, x + 1, y + h - 2, true)
        }
    }
}

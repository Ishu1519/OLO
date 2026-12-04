package com.qux.olo.core.oled

import kotlin.math.abs

/**
 * 1.1-second, 25 FPS-friendly boot sequence rendered straight into the
 * 128×64 framebuffer:
 *
 * 0.00–0.30  expanding scanline reveals the geometric OLO wordmark
 * 0.30–0.65  two micro-glitches + a left-to-right "by QuX Labs" wipe
 * 0.65–0.90  clean hold
 * 0.90–1.10  pixel slide-up into the dashboard face
 */
object BootAnimationEngine {
    const val DURATION_MS = 1100L
    const val SCAN_END_MS = 300L
    const val GLITCH_END_MS = 650L
    const val HOLD_END_MS = 900L

    private const val WORDMARK_X = 24
    private const val WORDMARK_Y = 12
    private const val WORDMARK_W = 80
    private const val WORDMARK_H = 28

    fun isFinished(elapsedMs: Long): Boolean = elapsedMs >= DURATION_MS

    fun render(
        target: OledFramebuffer,
        elapsedMs: Long,
        dashboard: OledFramebuffer? = null,
    ) {
        target.clear()
        val t = elapsedMs.coerceIn(0L, DURATION_MS)
        val logo = OledFramebuffer()
        drawWordmark(logo)
        val credit = OledFramebuffer()
        drawCredit(credit)

        when {
            t < SCAN_END_MS -> renderScanReveal(target, logo, t / SCAN_END_MS.toFloat())
            t < GLITCH_END_MS -> {
                val glitchFrame = ((t - SCAN_END_MS) / 80L).toInt()
                if (glitchFrame == 0 || glitchFrame == 2) {
                    blitGlitched(target, logo, glitchFrame)
                    target.drawLine(0, 19 + glitchFrame, 127, 19 + glitchFrame)
                } else {
                    target.blit(logo)
                }
                drawCreditWipe(target, credit, ((t - SCAN_END_MS) / 350f).coerceIn(0f, 1f))
            }
            t < HOLD_END_MS -> {
                target.blit(logo)
                target.blit(credit)
            }
            else -> {
                val p = ((t - HOLD_END_MS) / (DURATION_MS - HOLD_END_MS).toFloat()).coerceIn(0f, 1f)
                val boot = OledFramebuffer()
                boot.blit(logo)
                boot.blit(credit)
                target.blit(boot, 0, -(p * OledFramebuffer.HEIGHT).toInt())
                if (dashboard != null) {
                    target.blit(dashboard, 0, ((1f - p) * OledFramebuffer.HEIGHT).toInt())
                }
                val seam = ((1f - p) * OledFramebuffer.HEIGHT).toInt()
                if (seam in 0 until OledFramebuffer.HEIGHT) {
                    target.drawLine(0, seam, 127, seam)
                }
            }
        }
    }

    private fun renderScanReveal(target: OledFramebuffer, logo: OledFramebuffer, progress: Float) {
        val radius = (progress * 70f).toInt()
        for (y in WORDMARK_Y until WORDMARK_Y + WORDMARK_H) {
            for (x in WORDMARK_X until WORDMARK_X + WORDMARK_W) {
                if (logo.getPixel(x, y) && abs(x - 64) <= radius) target.setPixel(x, y)
            }
        }
        val y = 26
        val left = (64 - radius).coerceAtLeast(0)
        val right = (64 + radius).coerceAtMost(127)
        target.drawLine(left, y, right, y)
        target.setPixel(left, y - 1)
        target.setPixel(left, y + 1)
        target.setPixel(right, y - 1)
        target.setPixel(right, y + 1)
    }

    private fun blitGlitched(target: OledFramebuffer, logo: OledFramebuffer, frame: Int) {
        val direction = if (frame == 0) 1 else -1
        for (y in 0 until OledFramebuffer.HEIGHT) {
            val dx = when (y) {
                in 13..20 -> 3 * direction
                in 21..29 -> -2 * direction
                in 30..37 -> 2 * direction
                else -> 0
            }
            for (x in 0 until OledFramebuffer.WIDTH) {
                if (logo.getPixel(x, y)) target.setPixel(x + dx, y)
            }
        }
    }

    private fun drawCreditWipe(target: OledFramebuffer, credit: OledFramebuffer, progress: Float) {
        val width = OloFonts.MICRO.measure("by QuX Labs")
        val startX = 124 - width
        val visible = (width * progress).toInt().coerceIn(0, width)
        for (y in 54 until 64) {
            for (x in startX until 125) {
                if (credit.getPixel(x, y) && x < startX + visible) target.setPixel(x, y)
            }
        }
        if (visible > 0) {
            target.drawLine(startX, 62, startX + visible - 1, 62)
        }
    }

    private fun drawCredit(target: OledFramebuffer) {
        val text = "by QuX Labs"
        val width = OloFonts.MICRO.measure(text)
        val startX = 124 - width
        OloFonts.MICRO.draw(target, startX, 56, text)
        target.drawLine(startX, 62, 123, 62)
    }

    private fun drawWordmark(fb: OledFramebuffer) {
        drawO(fb, WORDMARK_X, WORDMARK_Y)
        drawL(fb, WORDMARK_X + 28, WORDMARK_Y)
        drawO(fb, WORDMARK_X + 56, WORDMARK_Y)
    }

    private fun drawO(fb: OledFramebuffer, x: Int, y: Int, w: Int = 24, h: Int = 28) {
        // A 4px-stroke pixel ring with cut 2px corners.
        fb.fillRect(x + 2, y, w - 4, 4)
        fb.fillRect(x + 2, y + h - 4, w - 4, 4)
        fb.fillRect(x, y + 2, 4, h - 4)
        fb.fillRect(x + w - 4, y + 2, 4, h - 4)
    }

    private fun drawL(fb: OledFramebuffer, x: Int, y: Int, w: Int = 24, h: Int = 28) {
        fb.fillRect(x, y, 5, h)
        fb.fillRect(x, y + h - 5, w, 5)
    }
}

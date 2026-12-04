package com.qux.olo.ui.render

import com.qux.olo.core.oled.OledFramebuffer
import com.qux.olo.core.oled.OloFonts
import com.qux.olo.core.oled.PixelFontSize
import com.qux.olo.core.oled.PixelIcons
import com.qux.olo.core.oled.ProceduralAnimations
import com.qux.olo.core.oled.DemoAnimation
import com.qux.olo.ui.CustomizerState
import com.qux.olo.ui.OloUiState

object CustomizerFaceRenderer {
    fun render(fb: OledFramebuffer, state: OloUiState, nowMs: Long, elapsedMs: Long) {
        val c = state.customizer
        val background = backgroundFrame(state, elapsedMs)
        if (background != null) background.copyInto(fb.pixels)

        if (c.visibleWidgetCount == 0) {
            if (background == null) {
                ProceduralAnimations.frameAt(DemoAnimation.CYBER_GRID, elapsedMs).copyInto(fb.pixels)
            }
            return
        }

        if (c.visibleWidgetCount == 1) {
            renderSingle(fb, state, nowMs, elapsedMs)
        } else {
            renderMulti(fb, state, nowMs)
        }

        if (c.burnInShift) applyBurnIn(fb, elapsedMs)
    }

    private fun backgroundFrame(state: OloUiState, elapsedMs: Long): BooleanArray? {
        val c = state.customizer
        if (!c.showBackground && c.visibleWidgetCount > 0) return null
        val animation = state.savedAnimations.firstOrNull { it.id == c.backgroundAnimationId }
            ?: state.savedAnimations.firstOrNull()
        return animation?.frameAt(elapsedMs)
            ?: ProceduralAnimations.frameAt(DemoAnimation.CYBER_GRID, elapsedMs)
    }

    private fun renderSingle(fb: OledFramebuffer, state: OloUiState, nowMs: Long, elapsedMs: Long) {
        val c = state.customizer
        when {
            c.showTime -> {
                val clock = formatClock(nowMs, c.use24Hour)
                OloFonts.BIG.drawCentered(fb, 18, clock.text, 3, 2)
                OloFonts.MICRO.drawCentered(fb, 42, formatDate(nowMs))
                if (clock.ampm.isNotEmpty()) OloFonts.MICRO.drawCentered(fb, 49, clock.ampm)
            }
            c.showWeather -> {
                PixelIcons.draw(fb, weatherIcon(state.weatherIcon), 40, 18)
                fb.drawTemperatureScaled(56, 22, state.weatherTemp, 2)
                OloFonts.MICRO.drawCentered(fb, 44, "WEATHER")
            }
            c.showSteps -> {
                PixelIcons.draw(fb, com.qux.olo.core.oled.PixelIcon.FOOTSTEPS, 38, 18)
                OloFonts.CRISP.draw(fb, 54, 22, formatSteps(state.steps), scale = 2)
                OloFonts.MICRO.drawCentered(fb, 44, "STEPS TODAY")
            }
            c.showBattery -> {
                PixelIcons.drawBattery(fb, 44, 16, state.battery, state.charging)
                OloFonts.CRISP.draw(fb, 60, 22, "${state.battery}%", scale = 2)
                OloFonts.MICRO.drawCentered(fb, 44, if (state.charging) "CHARGING" else "PHONE BATTERY")
            }
            c.showTimer -> {
                val text = timerText(c)
                OloFonts.CRISP.drawCentered(fb, 16, text, 3, 2)
                OloFonts.MICRO.drawCentered(fb, 40, "FOCUS TIMER")
                val total = (c.timerMinutes * 60).coerceAtLeast(1)
                fb.drawProgressBar(34, 49, 60, 5, c.timerRemainingSec.toFloat() / total, segmented = true)
            }
        }
        if (c.showTime && c.showTimer) {
            // Not reachable when exactly one widget is visible, kept for clarity.
        }
        if (elapsedMs < 0) Unit
    }

    private fun renderMulti(fb: OledFramebuffer, state: OloUiState, nowMs: Long) {
        val c = state.customizer
        val font = OloFonts.of(c.fontStyle)
        val timeScale = when (c.fontStyle) {
            PixelFontSize.BIG -> 3
            PixelFontSize.CYBER -> 3
            PixelFontSize.CRISP -> 2
            PixelFontSize.MICRO -> 3
        }
        if (c.showTime) {
            val clock = formatClock(nowMs, c.use24Hour)
            val width = font.measure(clock.text, timeScale, 2)
            fb.fillRect(2, 1, width + 2, font.glyphHeight * timeScale + 2, on = false)
            font.draw(fb, 4, 2, clock.text, timeScale, 2)
            if (clock.ampm.isNotEmpty()) {
                OloFonts.MICRO.draw(fb, 4 + width + 2, 2, clock.ampm)
            }
        }

        if (c.showWeather) {
            fb.fillRect(76, 21, 50, 16, on = false)
            PixelIcons.draw(fb, weatherIcon(state.weatherIcon), 104, 22)
            fb.drawTemperatureScaled(78, 25, state.weatherTemp, 2)
        }

        if (c.showTimer) {
            val text = timerText(c)
            val width = OloFonts.CRISP.measure(text, 2, 1)
            fb.fillRect((fb.width - width) / 2 - 2, 25, width + 4, 18, on = false)
            OloFonts.CRISP.drawCentered(fb, 27, text, 2, 1)
            OloFonts.MICRO.drawCentered(fb, 41, if (c.timerRunning) "FOCUS - RUNNING" else "FOCUS TIMER")
        }

        if (c.showSteps) {
            fb.fillRect(2, 42, 62, 19, on = false)
            PixelIcons.draw(fb, com.qux.olo.core.oled.PixelIcon.FOOTSTEPS, 4, 44)
            OloFonts.CRISP.draw(fb, 18, 46, formatSteps(state.steps))
            OloFonts.MICRO.draw(fb, 18, 54, "STEPS")
        }

        if (c.showBattery) {
            fb.fillRect(88, 42, 38, 19, on = false)
            PixelIcons.drawBattery(fb, 92, 43, state.battery, state.charging)
            OloFonts.CRISP.draw(fb, 106, 46, "${state.battery}%")
            OloFonts.MICRO.draw(fb, 106, 54, if (state.charging) "CHG" else "BATT")
        }
    }

    private fun timerText(c: CustomizerState): String {
        val seconds = c.timerRemainingSec.coerceAtLeast(0)
        return "%02d:%02d".format(seconds / 60, seconds % 60)
    }

    private fun applyBurnIn(fb: OledFramebuffer, elapsedMs: Long) {
        val step = ((elapsedMs / 30_000L) % 4).toInt()
        val dx = when (step) {
            1 -> 1
            3 -> -1
            else -> 0
        }
        val dy = if (step == 2) 1 else 0
        fb.shiftPixels(dx, dy)
    }
}

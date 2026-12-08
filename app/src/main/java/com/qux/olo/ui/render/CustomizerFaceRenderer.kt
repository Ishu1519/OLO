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

    /**
     * Renders the configured main face exactly as OLO draws it after the boot
     * splash: faceMode 0 Custom Watch, 1 Emo Robot, 2 Saved Animation,
     * 3 Clean Minimal Clock. Used by the Home customizer live preview.
     */
    fun renderMainFace(fb: OledFramebuffer, state: OloUiState, nowMs: Long, elapsedMs: Long) {
        val c = state.customizer
        when (c.faceMode) {
            1 -> drawEmoPreview(fb, elapsedMs)
            2 -> {
                val animation = state.savedAnimations.firstOrNull { it.id == c.backgroundAnimationId }
                    ?: state.savedAnimations.firstOrNull()
                val frame = animation?.frameAt(elapsedMs)
                if (frame != null) {
                    frame.copyInto(fb.pixels)
                    return
                }
                drawCustomWatch(fb, state, nowMs, elapsedMs)
            }
            3 -> drawMinimalClock(fb, state, nowMs)
            else -> drawCustomWatch(fb, state, nowMs, elapsedMs)
        }
        if (c.faceMode == 0 || c.faceMode == 3) {
            if (c.showBorder) fb.drawRect(0, 0, fb.width, fb.height)
            if (c.burnInShift) applyBurnIn(fb, elapsedMs)
            if (c.invertDisplay) fb.invertAll()
            if (state.connection.connected) fb.fillRect(124, 60, 4, 4)
        }
    }

    private fun drawCustomWatch(fb: OledFramebuffer, state: OloUiState, nowMs: Long, elapsedMs: Long) {
        val c = state.customizer
        val clock = formatClock(nowMs, c.use24Hour)
        val secondsText = ":%02d".format(clock.seconds)

        topSlotText(fb, c.topLeftSlot, state, nowMs, left = true)
        topSlotText(fb, c.topRightSlot, state, nowMs, left = false)

        when (c.clockStyle) {
            0 -> { // Big Digital
                OloFonts.BIG.drawCentered(fb, 16, clock.text, 3, 2)
                if (c.showSeconds) {
                    val w = OloFonts.BIG.measure(clock.text, 3, 2)
                    OloFonts.MICRO.draw(fb, (fb.width - w) / 2 + w + 2, 32, secondsText)
                }
                if (clock.ampm.isNotEmpty()) OloFonts.MICRO.drawCentered(fb, 40, clock.ampm)
            }
            1 -> { // Center Minimal
                val text = if (c.showSeconds) clock.text + secondsText else clock.text
                OloFonts.CRISP.drawCentered(fb, 24, text, 2, 2)
                if (clock.ampm.isNotEmpty()) OloFonts.MICRO.drawCentered(fb, 40, clock.ampm)
            }
            2 -> { // Split Time+Date
                OloFonts.CRISP.draw(fb, 2, 18, clock.text, 2, 2)
                if (c.showSeconds) OloFonts.MICRO.draw(fb, 4, 36, secondsText)
                if (clock.ampm.isNotEmpty()) OloFonts.MICRO.draw(fb, 4, 44, clock.ampm)
                val date = splitDateText(nowMs)
                val w = OloFonts.MICRO.measure(date)
                OloFonts.MICRO.draw(fb, 126 - w, 26, date)
            }
            3 -> { // Analog Dial
                drawAnalog(fb, state, nowMs)
                OloFonts.MICRO.draw(fb, 68, 20, clock.text)
                if (clock.ampm.isNotEmpty()) OloFonts.MICRO.draw(fb, 68, 29, clock.ampm)
                OloFonts.MICRO.draw(fb, 68, 38, formatDate(nowMs))
            }
            else -> Unit // Hidden: widgets only
        }

        when (c.bottomSlot) {
            1 -> OloFonts.MICRO.draw(fb, 2, 54, formatDate(nowMs))
            2 -> OloFonts.MICRO.draw(
                fb, 2, 54,
                "${formatSteps(state.steps)} ${state.weatherTemp}C ${weatherName(state.weatherIcon)}",
            )
            3 -> {
                fb.drawRect(2, 57, 116, 5)
                val w = 112 * state.battery.coerceIn(0, 100) / 100
                if (w > 0) fb.fillRect(3, 58, w, 3)
            }
            4 -> {
                for (i in 0 until 20) {
                    val phase = elapsedMs / 110L + i * 3L
                    val h = (2 + (phase % 7L).toInt()).coerceAtMost(9)
                    fb.fillRect(2 + i * 6, 63 - h, 4, h)
                }
            }
        }
    }

    private fun drawMinimalClock(fb: OledFramebuffer, state: OloUiState, nowMs: Long) {
        val c = state.customizer
        val clock = formatClock(nowMs, c.use24Hour)
        OloFonts.BIG.drawCentered(fb, 14, clock.text, 3, 2)
        if (c.showSeconds) {
            val w = OloFonts.BIG.measure(clock.text, 3, 2)
            OloFonts.MICRO.draw(fb, (fb.width - w) / 2 + w + 2, 30, ":%02d".format(clock.seconds))
        }
        if (clock.ampm.isNotEmpty()) OloFonts.MICRO.drawCentered(fb, 38, clock.ampm)
        OloFonts.MICRO.drawCentered(fb, 46, formatDate(nowMs))
    }

    private fun drawAnalog(fb: OledFramebuffer, state: OloUiState, nowMs: Long) {
        val cx = 34
        val cy = 32
        val r = 25
        fb.drawCircle(cx, cy, r)
        for (i in 0 until 12) {
            val a = Math.toRadians(i * 30.0 - 90.0)
            fb.drawLine(
                cx + (kotlin.math.cos(a) * (r - 3)).toInt(),
                cy + (kotlin.math.sin(a) * (r - 3)).toInt(),
                cx + (kotlin.math.cos(a) * (r - 1)).toInt(),
                cy + (kotlin.math.sin(a) * (r - 1)).toInt(),
            )
        }
        val zoned = java.time.Instant.ofEpochMilli(nowMs).atZone(java.time.ZoneId.systemDefault())
        val hourA = Math.toRadians(((zoned.hour % 12) + zoned.minute / 60.0) * 30.0 - 90.0)
        val minA = Math.toRadians((zoned.minute + zoned.second / 60.0) * 6.0 - 90.0)
        fb.drawLine(cx, cy, cx + (kotlin.math.cos(hourA) * 13).toInt(), cy + (kotlin.math.sin(hourA) * 13).toInt())
        fb.drawLine(cx, cy, cx + (kotlin.math.cos(minA) * 19).toInt(), cy + (kotlin.math.sin(minA) * 19).toInt())
        if (state.customizer.showSeconds) {
            val secA = Math.toRadians(zoned.second * 6.0 - 90.0)
            fb.drawLine(cx, cy, cx + (kotlin.math.cos(secA) * 21).toInt(), cy + (kotlin.math.sin(secA) * 21).toInt())
        }
    }

    private fun drawEmoPreview(fb: OledFramebuffer, elapsedMs: Long) {
        // Simple robot head; mirrors the device Emo face at preview fidelity.
        fb.drawRect(24, 10, 80, 46)
        fb.drawLine(64, 10, 64, 3)
        fb.fillRect(61, 0, 6, 4)
        fb.fillRect(19, 27, 5, 12)
        fb.fillRect(104, 27, 5, 12)
        val blink = (elapsedMs % 3400L) < 160L
        if (blink) {
            fb.drawLine(42, 31, 58, 31)
            fb.drawLine(70, 31, 86, 31)
        } else {
            fb.fillRect(42, 25, 16, 12)
            fb.fillRect(70, 25, 16, 12)
            fb.fillRect(48, 29, 5, 5, on = false)
            fb.fillRect(76, 29, 5, 5, on = false)
        }
        when ((elapsedMs / 4000L) % 4L) {
            0L -> {
                fb.drawLine(52, 44, 63, 49)
                fb.drawLine(63, 49, 76, 44)
            }
            1L -> fb.drawLine(54, 46, 74, 46)
            2L -> fb.drawCircle(64, 46, 4)
            else -> {
                fb.drawLine(52, 49, 63, 44)
                fb.drawLine(63, 44, 76, 49)
            }
        }
    }

    private fun topSlotText(fb: OledFramebuffer, slot: Int, state: OloUiState, nowMs: Long, left: Boolean) {
        val text = when (slot) {
            1 -> formatDate(nowMs)
            2 -> if (state.battery < 0) "--%" else "${state.battery}%" + if (state.charging) "+" else ""
            3 -> formatSteps(state.steps)
            4 -> "${state.weatherTemp}C ${weatherName(state.weatherIcon)}"
            5 -> dayName(nowMs)
            else -> return
        }
        if (left) {
            OloFonts.MICRO.draw(fb, 2, 1, text)
        } else {
            val w = OloFonts.MICRO.measure(text)
            OloFonts.MICRO.draw(fb, 126 - w, 1, text)
        }
    }

    private fun weatherName(icon: Int): String =
        arrayOf("SUN", "CLOUD", "RAIN", "STORM", "SNOW", "FOG", "WIND", "MOON")[icon and 0x07]

    private fun dayName(nowMs: Long): String {
        val zoned = java.time.Instant.ofEpochMilli(nowMs).atZone(java.time.ZoneId.systemDefault())
        return java.time.format.DateTimeFormatter.ofPattern("EEEE", java.util.Locale.US)
            .format(zoned).uppercase(java.util.Locale.US)
    }

    private fun splitDateText(nowMs: Long): String {
        val zoned = java.time.Instant.ofEpochMilli(nowMs).atZone(java.time.ZoneId.systemDefault())
        return java.time.format.DateTimeFormatter.ofPattern("dd MMM", java.util.Locale.US)
            .format(zoned).uppercase(java.util.Locale.US)
    }
}

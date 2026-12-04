package com.qux.olo.ui.render

import com.qux.olo.core.oled.OledFramebuffer
import com.qux.olo.core.oled.OloFonts
import com.qux.olo.core.oled.PixelIcons
import com.qux.olo.ui.OloUiState

object DashboardFaceRenderer {
    fun render(fb: OledFramebuffer, state: OloUiState, nowMs: Long, elapsedMs: Long) {
        val active = state.activeAnimation
        if (active != null) {
            renderActiveAnimation(fb, state, active.frames, nowMs, elapsedMs)
            return
        }

        val clock = formatClock(nowMs, state.customizer.use24Hour)
        val big = OloFonts.BIG
        val scale = 3
        val spacing = 2
        val clockWidth = big.measure(clock.text, scale, spacing)
        big.draw(fb, ((fb.width - clockWidth) / 2).coerceAtLeast(2), 0, clock.text, scale, spacing)

        // Seconds / AM-PM live ticker.
        OloFonts.MICRO.draw(fb, 110, 4, clock.seconds.toString().padStart(2, '0'))
        if (clock.ampm.isNotEmpty()) OloFonts.MICRO.draw(fb, 110, 11, clock.ampm)
        if (clock.seconds % 2 == 0) fb.fillRect(106, 5, 2, 2)

        OloFonts.MICRO.draw(fb, 4, 24, formatDate(nowMs))
        PixelIcons.draw(fb, weatherIcon(state.weatherIcon), 100, 21)
        PixelIcons.drawBattery(fb, 114, 21, state.battery, state.charging)
        fb.drawDashedHLine(35, dash = 2, gap = 3)

        PixelIcons.draw(fb, weatherIcon(state.weatherIcon), 4, 37)
        PixelIcons.drawTemperature(fb, 18, 39, state.weatherTemp)
        OloFonts.MICRO.draw(fb, 18, 47, when (state.weatherIcon % 3) {
            0 -> "SUN"
            1 -> "CLOUD"
            else -> "RAIN"
        })

        PixelIcons.draw(fb, com.qux.olo.core.oled.PixelIcon.FOOTSTEPS, 50, 37)
        // One tested layout source: steps on the left, battery hard against the right.
        val bounds = faceMetricBounds(state.steps, state.battery)
        val stepsText = formatFaceSteps(state.steps)
        val batteryText = "${state.battery.coerceIn(0, 100)}%"
        val stepsX = bounds.stepsLeft
        val batteryX = bounds.batteryLeft
        // Clip the steps column so a pathological count can never reach the battery.
        val stepsClip = (batteryX - stepsX).coerceAtLeast(1)
        OloFonts.CRISP.draw(fb, stepsX, 39, stepsText, clipX = stepsX, clipWidth = stepsClip)
        OloFonts.MICRO.draw(fb, stepsX, 47, "STEPS", clipX = stepsX, clipWidth = stepsClip)

        OloFonts.CRISP.draw(fb, batteryX, 39, batteryText)
        OloFonts.MICRO.draw(fb, batteryX, 47, if (state.charging) "CHG" else "BATT")

        val ticker = if (state.demoMode) {
            "OLO - BY QUX LABS - SIMULATED ESP-12 - "
        } else {
            "OLO - BY QUX LABS - ${state.connection.ip} - "
        }
        fb.drawMarquee(OloFonts.MICRO, 2, 57, 124, ticker, (elapsedMs / 55L).toInt())
    }

    private fun renderActiveAnimation(
        fb: OledFramebuffer,
        state: OloUiState,
        frames: List<BooleanArray>,
        nowMs: Long,
        elapsedMs: Long,
    ) {
        if (frames.isEmpty()) return
        val frameMs = 1000L / (state.activeAnimation?.fps ?: 12).coerceAtLeast(1)
        val frame = frames[((elapsedMs / frameMs) % frames.size).toInt()]
        frame.copyInto(fb.pixels)
        val clock = formatClock(nowMs, state.customizer.use24Hour)
        fb.fillRect(0, 0, 34, 9, on = false)
        OloFonts.MICRO.draw(fb, 2, 2, clock.text)
        fb.fillRect(112, 0, 16, 12, on = false)
        PixelIcons.drawBattery(fb, 114, 0, state.battery, state.charging)
    }
}

internal fun formatFaceSteps(steps: Int): String {
    val safeSteps = steps.coerceAtLeast(0)
    return when {
        safeSteps >= 1_000_000 -> String.format(java.util.Locale.US, "%.1fM", safeSteps / 1_000_000.0)
        safeSteps >= 10_000 -> String.format(java.util.Locale.US, "%.1fk", safeSteps / 1_000.0)
        else -> formatSteps(safeSteps)
    }
}

internal data class FaceMetricBounds(
    val stepsLeft: Int,
    val stepsRight: Int,
    val batteryLeft: Int,
    val batteryRight: Int,
)

internal fun faceMetricBounds(steps: Int, battery: Int): FaceMetricBounds {
    val stepsText = formatFaceSteps(steps)
    val stepsWidth = OloFonts.CRISP.measure(stepsText)
    val batteryText = "${battery.coerceIn(0, 100)}%"
    val batteryWidth = OloFonts.CRISP.measure(batteryText)
    val batteryLeft = 126 - batteryWidth
    val stepsLeft = if (64 + stepsWidth >= batteryLeft - 2) 48 else 64
    return FaceMetricBounds(
        stepsLeft = stepsLeft,
        stepsRight = stepsLeft + stepsWidth,
        batteryLeft = batteryLeft,
        batteryRight = batteryLeft + batteryWidth,
    )
}

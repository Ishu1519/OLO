package com.qux.olo.ui.render

import com.qux.olo.core.oled.OledFramebuffer
import com.qux.olo.core.oled.OloFonts
import com.qux.olo.core.oled.PixelIcon
import com.qux.olo.core.oled.PixelIcons
import com.qux.olo.ui.OloUiState

object SystemFaceRenderer {
    fun render(fb: OledFramebuffer, state: OloUiState, elapsedMs: Long) {
        val system = state.system
        if (system.otaMode || system.otaProgress != null || system.otaReady) {
            renderOta(fb, state, elapsedMs)
        } else {
            renderSystem(fb, state)
        }
        if (system.burnInShift) {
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

    private fun renderOta(fb: OledFramebuffer, state: OloUiState, elapsedMs: Long) {
        val system = state.system
        OloFonts.CRISP.drawCentered(fb, 4, "OTA READY", 2, 1)
        OloFonts.CRISP.drawCentered(fb, 22, system.ip, 1, 1)
        if (system.otaProgress != null) {
            val progress = system.otaProgress.coerceIn(0f, 1f)
            OloFonts.MICRO.drawCentered(fb, 33, "FLASHING FIRMWARE")
            fb.drawProgressBar(8, 40, 112, 8, progress, segmented = true)
            OloFonts.CRISP.drawCentered(fb, 51, "${(progress * 100).toInt()}%", 1, 1)
            OloFonts.MICRO.drawCentered(fb, 58, system.otaStatus.uppercase())
        } else {
            PixelIcons.draw(fb, PixelIcon.CHIP, 30, 36)
            OloFonts.MICRO.draw(fb, 46, 39, "DEV OTA MODE")
            OloFonts.MICRO.drawCentered(fb, 53, "HOLD 10S ON DEVICE")
            fb.drawDashedHLine(61, dash = 2, gap = 4)
        }
        if ((elapsedMs / 500L) % 2L == 0L) {
            fb.fillRect(120, 4, 3, 3)
        }
    }

    private fun renderSystem(fb: OledFramebuffer, state: OloUiState) {
        OloFonts.CRISP.drawCentered(fb, 1, "SYSTEM", 2, 1)
        fb.drawBadge(if (state.demoMode) "DEMO" else "LIVE", 99, 2)

        PixelIcons.draw(fb, PixelIcon.WIFI, 4, 18)
        OloFonts.CRISP.draw(fb, 18, 20, state.connection.ip)
        OloFonts.MICRO.draw(
            fb,
            18,
            28,
            when {
                state.connection.connecting -> "CONNECTING..."
                state.connection.connected -> "CONNECTED"
                else -> "OFFLINE"
            },
        )
        PixelIcons.drawSignalBars(fb, 112, 18, if (state.connection.connected) 4 else 1)

        OloFonts.MICRO.draw(fb, 4, 38, "FLASH")
        fb.drawProgressBar(
            34,
            37,
            90,
            5,
            state.storageUsedBytes.toFloat() / state.storageTotalBytes.coerceAtLeast(1),
            segmented = true,
        )
        OloFonts.MICRO.draw(fb, 4, 44, "${formatBytes(state.storageUsedBytes)} / 3.0 MB")
        OloFonts.MICRO.drawRight(fb, 124, 44, "${state.storageFreeFrames} FR")

        PixelIcons.drawBattery(fb, 4, 51, state.battery, state.charging)
        OloFonts.CRISP.draw(fb, 18, 54, "${state.battery}%")
        OloFonts.MICRO.drawRight(fb, 124, 54, "FW ${state.system.firmwareVersion}")
        if (state.charging) OloFonts.MICRO.draw(fb, 40, 54, "CHG")
    }
}

package com.qux.olo.ui.render

import com.qux.olo.core.oled.OledFramebuffer
import com.qux.olo.core.oled.OloFonts
import com.qux.olo.ui.OloUiState
import java.util.Locale

/** Renders the generated 1-bit Studio result, including its live frame badge. */
object StudioFaceRenderer {
    /** [compactFrames] are 1,024-byte SSD1306 buffers; only the active frame is decoded. */
    fun render(
        fb: OledFramebuffer,
        state: OloUiState,
        elapsedMs: Long,
        compactFrames: List<ByteArray>,
    ) {
        val studio = state.studio
        if (compactFrames.isEmpty()) {
            drawPlaceholder(fb, state)
            return
        }

        val fps = studio.fps.coerceAtLeast(1)
        val frameMs = (1000L / fps).coerceAtLeast(1L)
        val frameCount = compactFrames.size
        val index = if (frameCount > 1) {
            ((elapsedMs / frameMs) % frameCount).toInt()
        } else {
            0
        }
        OledFramebuffer.unpack(compactFrames[index]).copyInto(fb.pixels)

        // Status strip keeps the artwork readable while showing the pipeline.
        fb.fillRect(0, 0, fb.width, 11, on = false)
        val name = studio.sourceName.uppercase(Locale.US).take(16)
        OloFonts.MICRO.draw(fb, 3, 3, name)
        fb.drawBadge(if (studio.isCasting) "CAST" else "GEN", 96, 1)

        fb.fillRect(0, 55, fb.width, 9, on = false)
        OloFonts.MICRO.draw(
            fb,
            3,
            57,
            "${studio.mode.label.uppercase(Locale.US)} ${studio.threshold}",
        )
        OloFonts.MICRO.drawRight(fb, 125, 57, "${index + 1}/${frameCount} ${fps}FPS")
    }

    private fun drawPlaceholder(fb: OledFramebuffer, state: OloUiState) {
        OloFonts.CRISP.drawCentered(fb, 8, "STUDIO", 2, 1)
        OloFonts.MICRO.drawCentered(fb, 28, "PICK A SAMPLE OR IMPORT A GIF")
        val mode = state.studio.mode
        OloFonts.CRISP.drawCentered(fb, 38, mode.label.uppercase(Locale.US), 1, 1)
        OloFonts.MICRO.drawCentered(fb, 49, mode.detail.uppercase(Locale.US))
        if ((System.currentTimeMillis() / 500L) % 2L == 0L) {
            fb.fillRect(62, 58, 4, 2)
        }
    }
}

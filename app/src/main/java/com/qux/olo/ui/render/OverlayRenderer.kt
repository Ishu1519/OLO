package com.qux.olo.ui.render

import com.qux.olo.core.oled.OledFramebuffer
import com.qux.olo.core.oled.OloFonts
import com.qux.olo.core.oled.PixelIcons
import com.qux.olo.ui.ActiveOverlay

/** Priority 0x02 notification overlay drawn on top of every face. */
object OverlayRenderer {
    fun render(fb: OledFramebuffer, overlay: ActiveOverlay, elapsedMs: Long) {
        val notification = overlay.notification
        val progress = ((elapsedMs - overlay.startedAtElapsed).toFloat() / overlay.durationMs)
            .coerceIn(0f, 1f)

        fb.fillRect(2, 6, 124, 52, on = false)
        fb.drawRect(2, 6, 124, 52)
        fb.setPixel(2, 6, false)
        fb.setPixel(125, 6, false)
        fb.setPixel(2, 57, false)
        fb.setPixel(125, 57, false)

        PixelIcons.draw(fb, appIcon(notification.app), 6, 9)
        OloFonts.CRISP.draw(
            fb,
            22,
            9,
            notification.sender,
            clipX = 22,
            clipY = 8,
            clipWidth = 80,
            clipHeight = 8,
        )
        OloFonts.MICRO.draw(fb, 22, 18, notification.app.label.uppercase())
        OloFonts.MICRO.draw(fb, 106, 9, "0x02")

        val message = notification.message
        val font = OloFonts.CRISP
        val width = font.measure(message)
        if (width <= 116) {
            font.draw(fb, 6, 28, message, clipX = 6, clipY = 27, clipWidth = 116, clipHeight = 9)
        } else {
            val cycle = width + 36
            val offset = (((elapsedMs - overlay.startedAtElapsed) / 28L).toInt()) % cycle
            font.draw(
                fb,
                6 - offset,
                28,
                message,
                clipX = 6,
                clipY = 27,
                clipWidth = 116,
                clipHeight = 9,
            )
        }

        OloFonts.MICRO.draw(fb, 6, 41, if (notification.isTest) "TEST PRIORITY 0x02" else "MIRRORED NOTIFICATION")
        fb.drawProgressBar(6, 50, 116, 3, 1f - progress)
    }
}

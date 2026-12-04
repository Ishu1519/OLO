package com.qux.olo.ui.render

import com.qux.olo.core.oled.OledFramebuffer
import com.qux.olo.core.oled.OloFonts
import com.qux.olo.core.oled.PixelFont
import com.qux.olo.core.oled.PixelIcon
import com.qux.olo.data.AppKind
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class ClockInfo(val text: String, val ampm: String, val seconds: Int)

fun formatClock(nowMs: Long, use24Hour: Boolean): ClockInfo {
    val zoned = Instant.ofEpochMilli(nowMs).atZone(ZoneId.systemDefault())
    val pattern = if (use24Hour) "HH:mm" else "hh:mm"
    return ClockInfo(
        text = DateTimeFormatter.ofPattern(pattern, Locale.US).format(zoned),
        ampm = if (use24Hour) "" else if (zoned.hour < 12) "AM" else "PM",
        seconds = zoned.second,
    )
}

fun formatDate(nowMs: Long): String {
    val zoned = Instant.ofEpochMilli(nowMs).atZone(ZoneId.systemDefault())
    return DateTimeFormatter.ofPattern("EEE dd MMM", Locale.US).format(zoned).uppercase(Locale.US)
}

fun formatTimeMs(ms: Long): String {
    val total = (ms.coerceAtLeast(0) / 1000).toInt()
    return "%d:%02d".format(Locale.US, total / 60, total % 60)
}

fun formatSteps(steps: Int): String = String.format(Locale.US, "%,d", steps.coerceAtLeast(0))

fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000 -> String.format(Locale.US, "%.1f MB", bytes / 1_000_000.0)
    bytes >= 1_000 -> String.format(Locale.US, "%.0f KB", bytes / 1_000.0)
    else -> "$bytes B"
}

fun OledFramebuffer.drawDashedHLine(
    y: Int,
    x0: Int = 0,
    x1: Int = width - 1,
    dash: Int = 2,
    gap: Int = 2,
    on: Boolean = true,
) {
    var x = x0
    while (x <= x1) {
        for (i in 0 until dash) if (x + i <= x1) setPixel(x + i, y, on)
        x += dash + gap
    }
}

fun OledFramebuffer.drawKnockout(x: Int, y: Int, w: Int, h: Int) {
    fillRect(x, y, w, h, on = false)
}

fun OledFramebuffer.drawTextBacked(
    font: PixelFont,
    x: Int,
    y: Int,
    text: String,
    scale: Int = 1,
    letterSpacing: Int = 1,
    padding: Int = 1,
) {
    val w = font.measure(text, scale, letterSpacing)
    val h = font.glyphHeight * scale
    fillRect(x - padding, y - padding, w + padding * 2, h + padding * 2, on = false)
    font.draw(this, x, y, text, scale, letterSpacing)
}

fun OledFramebuffer.drawIconBacked(icon: PixelIcon, x: Int, y: Int, padding: Int = 1) {
    fillRect(x - padding, y - padding, 12 + padding * 2, 12 + padding * 2, on = false)
    com.qux.olo.core.oled.PixelIcons.draw(this, icon, x, y)
}

fun OledFramebuffer.drawTemperatureScaled(x: Int, y: Int, tempC: Int, scale: Int = 2) {
    val font = OloFonts.CRISP
    val text = tempC.toString()
    font.draw(this, x, y, text, scale)
    val textWidth = font.measure(text, scale)
    fillRect(x + textWidth + 2, y, 3, 3)
    font.draw(this, x + textWidth + 6, y, "C", scale)
}

fun OledFramebuffer.drawProgressBar(
    x: Int,
    y: Int,
    w: Int,
    h: Int,
    progress: Float,
    segmented: Boolean = false,
) {
    drawRect(x, y, w, h)
    val innerW = (w - 2).coerceAtLeast(0)
    val filled = (innerW * progress.coerceIn(0f, 1f)).toInt()
    if (filled > 0) fillRect(x + 1, y + 1, filled, h - 2)
    if (segmented && h > 4) {
        var sx = x + 4
        while (sx < x + w - 1) {
            for (yy in y + 1 until y + h - 1) setPixel(sx, yy, on = false)
            sx += 4
        }
    }
}

fun OledFramebuffer.drawMarquee(
    font: PixelFont,
    x: Int,
    y: Int,
    maxWidth: Int,
    text: String,
    offsetPx: Int,
    scale: Int = 1,
    letterSpacing: Int = 1,
) {
    if (text.isEmpty()) return
    val unit = font.measure(text, scale, letterSpacing) + 12
    val start = x - (offsetPx % unit)
    var cursor = start
    while (cursor < x + maxWidth) {
        font.draw(
            this,
            cursor,
            y,
            text,
            scale,
            letterSpacing,
            clipX = x,
            clipY = y,
            clipWidth = maxWidth,
            clipHeight = font.glyphHeight * scale,
        )
        cursor += unit
    }
}

fun OledFramebuffer.drawBadge(
    text: String,
    x: Int,
    y: Int,
    inverted: Boolean = false,
) {
    val font = OloFonts.MICRO
    val w = font.measure(text) + 5
    val h = 9
    if (inverted) {
        fillRect(x, y, w, h)
        font.draw(this, x + 2, y + 2, text, on = false)
    } else {
        fillRect(x, y, w, h, on = false)
        drawRect(x, y, w, h)
        font.draw(this, x + 2, y + 2, text)
    }
}

fun appIcon(app: AppKind): PixelIcon = when (app) {
    AppKind.WHATSAPP -> PixelIcon.WHATSAPP
    AppKind.INSTAGRAM -> PixelIcon.INSTAGRAM
    AppKind.CALLS -> PixelIcon.BELL
    AppKind.OTHER -> PixelIcon.BELL
}

fun weatherIcon(index: Int): PixelIcon = when (index % 3) {
    0 -> PixelIcon.SUN
    1 -> PixelIcon.CLOUD
    else -> PixelIcon.RAIN
}

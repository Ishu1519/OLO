package com.qux.olo.core.oled

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import kotlin.math.max

/**
 * Rasterizes any Android Typeface directly into the 128×64 1-bit framebuffer.
 * Anti-aliasing is disabled and the result is thresholded, so custom TTF styles
 * stay as crisp as the built-in bitmap fonts.
 */
object TypefaceRasterizer {
    val BOLD_DISPLAY: Typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
    val MONO: Typeface = Typeface.create("monospace", Typeface.BOLD)

    fun render(
        text: String,
        typeface: Typeface = BOLD_DISPLAY,
        textSizePx: Float = 20f,
        threshold: Int = 128,
        invert: Boolean = false,
        maxLines: Int = 2,
        centerY: Float = ImageConverter.HEIGHT / 2f,
    ): BooleanArray {
        val bitmap = Bitmap.createBitmap(ImageConverter.WIDTH, ImageConverter.HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLACK)
        val paint = Paint().apply {
            isAntiAlias = false
            isDither = false
            isSubpixelText = false
            color = Color.WHITE
            this.typeface = typeface
            this.textSize = textSizePx
            textAlign = Paint.Align.CENTER
        }
        val lines = wrap(paint, text, 118f, maxLines)
        val metrics = paint.fontMetrics
        val lineHeight = metrics.descent - metrics.ascent + 2f
        var baseline = centerY - (lineHeight * lines.size) / 2f - metrics.ascent
        for (line in lines) {
            canvas.drawText(line, ImageConverter.WIDTH / 2f, baseline, paint)
            baseline += lineHeight
        }
        val pixels = IntArray(ImageConverter.WIDTH * ImageConverter.HEIGHT)
        bitmap.getPixels(pixels, 0, ImageConverter.WIDTH, 0, 0, ImageConverter.WIDTH, ImageConverter.HEIGHT)
        bitmap.recycle()
        val out = BooleanArray(pixels.size)
        val cut = threshold.coerceIn(1, 254)
        for (i in pixels.indices) {
            val c = pixels[i]
            val luma = (((c shr 16) and 0xFF) * 299 + ((c shr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
            out[i] = if (invert) luma < cut else luma >= cut
        }
        return out
    }

    fun renderInto(
        fb: OledFramebuffer,
        text: String,
        typeface: Typeface = BOLD_DISPLAY,
        textSizePx: Float = 20f,
        threshold: Int = 128,
        invert: Boolean = false,
        maxLines: Int = 2,
        centerY: Float = ImageConverter.HEIGHT / 2f,
    ) {
        render(text, typeface, textSizePx, threshold, invert, maxLines, centerY).copyInto(fb.pixels)
    }

    private fun wrap(paint: Paint, text: String, maxWidth: Float, maxLines: Int): List<String> {
        val words = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return listOf("")
        val lines = mutableListOf<String>()
        var current = ""
        var index = 0
        while (index < words.size && lines.size < maxLines) {
            val word = words[index]
            val candidate = if (current.isEmpty()) word else "$current $word"
            if (paint.measureText(candidate) <= maxWidth) {
                current = candidate
                index++
            } else if (current.isNotEmpty()) {
                lines += current
                current = ""
            } else {
                lines += hardBreak(paint, word, maxWidth)
                index++
            }
        }
        if (current.isNotEmpty() && lines.size < maxLines) lines += current
        if (index < words.size && lines.isNotEmpty()) {
            lines[lines.lastIndex] = ellipsize(paint, lines.last() + " …", maxWidth)
        }
        return lines.take(maxLines)
    }

    private fun hardBreak(paint: Paint, text: String, maxWidth: Float): String {
        var end = text.length
        while (end > 0 && paint.measureText(text.substring(0, end)) > maxWidth) end--
        return text.substring(0, max(1, end))
    }

    private fun ellipsize(paint: Paint, text: String, maxWidth: Float): String {
        var value = text.trim()
        while (value.isNotEmpty() && paint.measureText("$value…") > maxWidth) {
            value = value.dropLast(1)
        }
        return "$value…"
    }
}

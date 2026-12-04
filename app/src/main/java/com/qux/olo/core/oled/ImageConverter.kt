package com.qux.olo.core.oled

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Movie
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import androidx.core.content.ContextCompat
import kotlin.math.min
import kotlin.math.sqrt

enum class ConversionMode(val label: String, val detail: String) {
    EDGE("Edge", "Sobel vector line-art"),
    DITHER("Dither", "Floyd–Steinberg 1-bit"),
}

/**
 * Pure-Kotlin 1-bit image conversion over android.graphics.Bitmap. At 128×64
 * the Sobel and error-diffusion passes finish in well under 5 ms on modern
 * phones, with no NDK or native libraries.
 */
object ImageConverter {
    const val WIDTH = OledFramebuffer.WIDTH
    const val HEIGHT = OledFramebuffer.HEIGHT

    fun fitBitmap(source: Bitmap, width: Int = WIDTH, height: Int = HEIGHT): Bitmap {
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.BLACK)
        val srcRatio = source.width.toFloat() / source.height.toFloat()
        val dstRatio = width.toFloat() / height.toFloat()
        val srcRect: Rect
        if (srcRatio > dstRatio) {
            val cropWidth = (source.height * dstRatio).toInt().coerceAtLeast(1)
            val left = (source.width - cropWidth) / 2
            srcRect = Rect(left, 0, left + cropWidth, source.height)
        } else {
            val cropHeight = (source.width / dstRatio).toInt().coerceAtLeast(1)
            val top = (source.height - cropHeight) / 2
            srcRect = Rect(0, top, source.width, top + cropHeight)
        }
        val dstRect = Rect(0, 0, width, height)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        canvas.drawBitmap(source, srcRect, dstRect, paint)
        return out
    }

    fun bitmapToPixels(bitmap: Bitmap): IntArray {
        val fitted = if (bitmap.width == WIDTH && bitmap.height == HEIGHT) bitmap else fitBitmap(bitmap)
        val pixels = IntArray(WIDTH * HEIGHT)
        fitted.getPixels(pixels, 0, WIDTH, 0, 0, WIDTH, HEIGHT)
        if (fitted !== bitmap) fitted.recycle()
        return pixels
    }

    fun convert(
        source: Bitmap,
        mode: ConversionMode,
        threshold: Int,
        contrast: Int,
        invert: Boolean,
    ): BooleanArray = convertPixels(bitmapToPixels(source), mode, threshold, contrast, invert)

    fun convertPixels(
        pixels: IntArray,
        mode: ConversionMode,
        threshold: Int,
        contrast: Int,
        invert: Boolean,
    ): BooleanArray {
        require(pixels.size >= WIDTH * HEIGHT) { "Expected ${WIDTH * HEIGHT} pixels" }
        val luminance = luminance(pixels, contrast)
        val out = when (mode) {
            ConversionMode.EDGE -> sobel(luminance, threshold)
            ConversionMode.DITHER -> dither(luminance, threshold)
        }
        if (invert) for (i in out.indices) out[i] = !out[i]
        return out
    }

    fun luminance(pixels: IntArray, contrast: Int = 0): FloatArray {
        val factor = if (contrast >= 0) 1f + contrast.coerceIn(0, 100) / 50f else 1f + contrast.coerceIn(-100, 0) / 100f
        val out = FloatArray(WIDTH * HEIGHT)
        for (i in out.indices) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val l = 0.299f * r + 0.587f * g + 0.114f * b
            out[i] = ((l - 128f) * factor + 128f).coerceIn(0f, 255f)
        }
        return out
    }

    fun sobel(luminance: FloatArray, threshold: Int): BooleanArray {
        val out = BooleanArray(WIDTH * HEIGHT)
        val t = threshold.coerceIn(0, 255).toFloat()
        for (y in 1 until HEIGHT - 1) {
            for (x in 1 until WIDTH - 1) {
                val i = y * WIDTH + x
                val tl = luminance[i - WIDTH - 1]
                val tc = luminance[i - WIDTH]
                val tr = luminance[i - WIDTH + 1]
                val ml = luminance[i - 1]
                val mr = luminance[i + 1]
                val bl = luminance[i + WIDTH - 1]
                val bc = luminance[i + WIDTH]
                val br = luminance[i + WIDTH + 1]
                val gx = (tr + 2f * mr + br) - (tl + 2f * ml + bl)
                val gy = (bl + 2f * bc + br) - (tl + 2f * tc + tr)
                val magnitude = sqrt(gx * gx + gy * gy) * 0.5f
                if (magnitude > t) out[i] = true
            }
        }
        return out
    }

    fun dither(luminance: FloatArray, threshold: Int): BooleanArray {
        val work = luminance.copyOf()
        val out = BooleanArray(WIDTH * HEIGHT)
        val cut = threshold.coerceIn(1, 254).toFloat()
        for (y in 0 until HEIGHT) {
            for (x in 0 until WIDTH) {
                val i = y * WIDTH + x
                val old = work[i].coerceIn(0f, 255f)
                val newValue = if (old >= cut) 255f else 0f
                out[i] = newValue > 0f
                val error = old - newValue
                if (x + 1 < WIDTH) work[i + 1] += error * 7f / 16f
                if (y + 1 < HEIGHT) {
                    if (x > 0) work[i + WIDTH - 1] += error * 3f / 16f
                    work[i + WIDTH] += error * 5f / 16f
                    if (x + 1 < WIDTH) work[i + WIDTH + 1] += error * 1f / 16f
                }
            }
        }
        return out
    }

    /** Smooth Ken-Burns pan/zoom used by the GIF generator on still samples. */
    fun kenBurns(pixels: IntArray, frameIndex: Int, frameCount: Int): IntArray {
        if (frameCount <= 1) return pixels
        val t = frameIndex.toFloat() / (frameCount - 1)
        val zoom = 1.06f + 0.10f * (0.5f - 0.5f * kotlin.math.cos(t * Math.PI.toFloat() * 2f))
        val panX = (kotlin.math.sin(t * Math.PI.toFloat() * 2f) * 5f)
        val panY = (kotlin.math.cos(t * Math.PI.toFloat() * 2f) * 3f)
        val out = IntArray(WIDTH * HEIGHT)
        for (y in 0 until HEIGHT) {
            for (x in 0 until WIDTH) {
                val sx = (((x - 64) / zoom) + 64 + panX).toInt().coerceIn(0, WIDTH - 1)
                val sy = (((y - 32) / zoom) + 32 + panY).toInt().coerceIn(0, HEIGHT - 1)
                out[y * WIDTH + x] = pixels[sy * WIDTH + sx]
            }
        }
        return out
    }

    fun litPixels(frame: BooleanArray): Int = frame.count { it }
}

/** Decodes animated GIFs with the platform Movie decoder into 128×64 ARGB frames. */
object GifImporter {
    @Suppress("DEPRECATION")
    fun decode(context: android.content.Context, uri: Uri, maxFrames: Int = 16): List<IntArray>? {
        val bytes = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val data = input.readBytes()
                if (data.size > 16 * 1024 * 1024) null else data
            }
        }.getOrNull() ?: return null
        if (bytes.size < 6) return null
        val isGif = bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte()
        if (!isGif) return null
        val movie = runCatching { Movie.decodeByteArray(bytes, 0, bytes.size) }.getOrNull() ?: return null
        val duration = movie.duration().coerceAtLeast(600)
        val count = maxFrames.coerceIn(4, 24)
        val bitmap = Bitmap.createBitmap(ImageConverter.WIDTH, ImageConverter.HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val frames = ArrayList<IntArray>(count)
        val scale = min(
            ImageConverter.WIDTH.toFloat() / movie.width().coerceAtLeast(1),
            ImageConverter.HEIGHT.toFloat() / movie.height().coerceAtLeast(1),
        )
        for (i in 0 until count) {
            val time = (i.toLong() * duration / count).toInt()
            movie.setTime(time)
            canvas.drawColor(Color.BLACK)
            canvas.save()
            canvas.translate(
                (ImageConverter.WIDTH - movie.width() * scale) / 2f,
                (ImageConverter.HEIGHT - movie.height() * scale) / 2f,
            )
            canvas.scale(scale, scale)
            movie.draw(canvas, 0f, 0f)
            canvas.restore()
            val pixels = IntArray(ImageConverter.WIDTH * ImageConverter.HEIGHT)
            bitmap.getPixels(pixels, 0, ImageConverter.WIDTH, 0, 0, ImageConverter.WIDTH, ImageConverter.HEIGHT)
            frames += pixels
        }
        bitmap.recycle()
        return frames
    }
}

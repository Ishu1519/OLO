package com.qux.olo.core.oled

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader

data class StudioSample(
    val id: String,
    val name: String,
    val subtitle: String,
    val bitmap: Bitmap,
)

/** Colorful built-in 128×64 test images so Studio works with no gallery access. */
object StudioSamples {
    val all: List<StudioSample> by lazy {
        listOf(
            StudioSample("portrait", "Neon Portrait", "Skin tones + rim light", portrait()),
            StudioSample("geometric", "Geometric", "Circles, triangles, grid", geometric()),
            StudioSample("mountain", "Midnight Peak", "Sky gradient + reflection", mountain()),
        )
    }

    fun byId(id: String): StudioSample = all.firstOrNull { it.id == id } ?: all.first()

    private fun canvas(): Pair<Bitmap, Canvas> {
        val bitmap = Bitmap.createBitmap(ImageConverter.WIDTH, ImageConverter.HEIGHT, Bitmap.Config.ARGB_8888)
        return bitmap to Canvas(bitmap)
    }

    private fun portrait(): Bitmap {
        val (bitmap, canvas) = canvas()
        val w = ImageConverter.WIDTH.toFloat()
        val h = ImageConverter.HEIGHT.toFloat()
        val bg = Paint().apply {
            shader = LinearGradient(0f, 0f, w, h, intArrayOf(0xFF08111F.toInt(), 0xFF211037.toInt()), null, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, w, h, bg)
        val glow = Paint().apply {
            shader = RadialGradient(86f, 28f, 46f, intArrayOf(0x667CE8FF, 0x00000000), null, Shader.TileMode.CLAMP)
        }
        canvas.drawCircle(86f, 28f, 46f, glow)

        // Shoulders.
        val shoulders = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF111B2A.toInt() }
        canvas.drawRoundRect(RectF(18f, 47f, 110f, 70f), 18f, 18f, shoulders)
        val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
            color = 0xFF7CE8FF.toInt()
        }
        canvas.drawArc(RectF(18f, 47f, 110f, 70f), 200f, 140f, false, rim)

        // Neck + head.
        val skin = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(42f, 12f, 86f, 52f, intArrayOf(0xFFF2C39C.toInt(), 0xFFB76B50.toInt()), null, Shader.TileMode.CLAMP)
        }
        canvas.drawRoundRect(RectF(56f, 39f, 72f, 54f), 6f, 6f, skin)
        canvas.drawOval(RectF(41f, 9f, 87f, 51f), skin)

        // Hair.
        val hair = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF15111C.toInt() }
        val hairPath = Path().apply {
            moveTo(39f, 29f)
            cubicTo(38f, 8f, 55f, 3f, 69f, 6f)
            cubicTo(85f, 8f, 91f, 20f, 87f, 31f)
            lineTo(83f, 22f)
            cubicTo(76f, 16f, 57f, 15f, 47f, 25f)
            lineTo(43f, 34f)
            close()
        }
        canvas.drawPath(hairPath, hair)
        canvas.drawOval(RectF(35f, 20f, 46f, 42f), hair)
        canvas.drawOval(RectF(82f, 20f, 93f, 42f), hair)

        // Face.
        val eyeWhite = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        canvas.drawOval(RectF(51f, 27f, 60f, 32f), eyeWhite)
        canvas.drawOval(RectF(68f, 27f, 77f, 32f), eyeWhite)
        val pupil = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF13232E.toInt() }
        canvas.drawCircle(56f, 29.5f, 2.1f, pupil)
        canvas.drawCircle(72f, 29.5f, 2.1f, pupil)
        val brow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF3A2224.toInt(); strokeWidth = 1.6f }
        canvas.drawLine(51f, 24f, 60f, 23f, brow)
        canvas.drawLine(68f, 23f, 77f, 24f, brow)
        val nose = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF8F4D3C.toInt(); strokeWidth = 1.2f }
        canvas.drawLine(64f, 31f, 62f, 37f, nose)
        canvas.drawLine(62f, 37f, 66f, 37f, nose)
        val lips = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFB94A5A.toInt() }
        canvas.drawOval(RectF(58f, 40f, 70f, 44f), lips)
        val highlight = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x44FFFFFF }
        canvas.drawOval(RectF(47f, 16f, 58f, 24f), highlight)
        val earring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFD84D.toInt() }
        canvas.drawCircle(88f, 36f, 1.8f, earring)
        return bitmap
    }

    private fun geometric(): Bitmap {
        val (bitmap, canvas) = canvas()
        canvas.drawColor(0xFF03060A.toInt())
        val center = 64f to 32f
        val colors = intArrayOf(0xFF7CE8FF.toInt(), 0xFFFF4FD8.toInt(), 0xFFFFD84D.toInt(), Color.WHITE)
        colors.forEachIndexed { index, color ->
            val radius = 8f + index * 9f
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = if (index % 2 == 0) 2.5f else 1.2f
                this.color = color
            }
            canvas.drawCircle(center.first, center.second, radius, paint)
        }
        val triangle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = 0xFF7CE8FF.toInt()
        }
        val path = Path().apply {
            moveTo(64f, 8f)
            lineTo(96f, 56f)
            lineTo(32f, 56f)
            close()
        }
        canvas.drawPath(path, triangle)
        val grid = Paint().apply { color = 0x33FFFFFF; strokeWidth = 0.7f }
        for (x in 0..128 step 8) canvas.drawLine(x.toFloat(), 0f, x.toFloat(), 64f, grid)
        for (y in 0..64 step 8) canvas.drawLine(0f, y.toFloat(), 128f, y.toFloat(), grid)
        val square = Paint().apply { color = 0xFFFFD84D.toInt() }
        canvas.drawRect(8f, 8f, 20f, 20f, square)
        canvas.drawRect(108f, 44f, 120f, 56f, square)
        val dots = Paint().apply { color = 0xFFFF4FD8.toInt() }
        for (i in 0 until 9) canvas.drawCircle(16f + i * 12f, 61f, 1.4f, dots)
        return bitmap
    }

    private fun mountain(): Bitmap {
        val (bitmap, canvas) = canvas()
        val w = 128f
        val h = 64f
        val sky = Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(0xFF3A1C71.toInt(), 0xFFD76D77.toInt(), 0xFFFFAF7B.toInt()), null, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, w, h, sky)
        val sun = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(92f, 20f, 13f, intArrayOf(0xFFFFF3B0.toInt(), 0xFFFFD84D.toInt(), 0x00FFD84D), null, Shader.TileMode.CLAMP)
        }
        canvas.drawCircle(92f, 20f, 13f, sun)
        val stars = Paint().apply { color = 0xCCFFFFFF.toInt() }
        val points = intArrayOf(12, 8, 26, 15, 44, 6, 58, 12, 76, 9, 112, 7, 120, 22, 8, 24)
        for (i in points.indices step 2) canvas.drawCircle(points[i].toFloat(), points[i + 1].toFloat(), 0.8f, stars)

        val farMountain = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2A1B4A.toInt() }
        val farPath = Path().apply {
            moveTo(0f, 44f)
            lineTo(24f, 26f)
            lineTo(42f, 40f)
            lineTo(58f, 22f)
            lineTo(78f, 44f)
            close()
        }
        canvas.drawPath(farPath, farMountain)
        val nearMountain = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF120E24.toInt() }
        val nearPath = Path().apply {
            moveTo(48f, 50f)
            lineTo(82f, 24f)
            lineTo(104f, 42f)
            lineTo(128f, 30f)
            lineTo(128f, 50f)
            close()
        }
        canvas.drawPath(nearPath, nearMountain)
        val snow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFE8F6FF.toInt() }
        val snowPath = Path().apply {
            moveTo(76f, 30f)
            lineTo(82f, 24f)
            lineTo(88f, 30f)
            lineTo(84f, 33f)
            lineTo(82f, 30f)
            lineTo(79f, 33f)
            close()
        }
        canvas.drawPath(snowPath, snow)

        val lake = Paint().apply {
            shader = LinearGradient(0f, 46f, 0f, 64f, intArrayOf(0xFF0B1B33.toInt(), 0xFF02060D.toInt()), null, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 46f, w, 64f, lake)
        val reflection = Paint().apply { color = 0x66FFD84D }
        for (i in 0 until 6) {
            val y = 48f + i * 2.6f
            val width = 20f - i * 2f
            canvas.drawLine(92f - width / 2f, y, 92f + width / 2f, y, reflection)
        }
        return bitmap
    }
}

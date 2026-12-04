package com.qux.olo.core.oled

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The three pre-loaded procedural animations shown in Demo Mode. */
enum class DemoAnimation(
    val fileName: String,
    val title: String,
    val subtitle: String,
    val fps: Int,
    val frameCount: Int,
) {
    CYBER_GRID("Cyber Grid.anim", "Cyber Grid", "Perspective grid • striped sun", 12, 24),
    PIXEL_PET("Pixel Pet.anim", "Pixel Pet", "Blinking companion • tail wag", 10, 32),
    AUDIO_PULSE("Audio Pulse.anim", "Audio Pulse", "16-band reactive equalizer", 15, 20),
}

object ProceduralAnimations {
    private val cache: Map<DemoAnimation, List<BooleanArray>> by lazy {
        DemoAnimation.entries.associateWith { animation ->
            when (animation) {
                DemoAnimation.CYBER_GRID -> List(animation.frameCount) { cyberGridFrame(it, animation.frameCount) }
                DemoAnimation.PIXEL_PET -> List(animation.frameCount) { pixelPetFrame(it, animation.frameCount) }
                DemoAnimation.AUDIO_PULSE -> List(animation.frameCount) { audioPulseFrame(it, animation.frameCount) }
            }
        }
    }

    fun frames(animation: DemoAnimation): List<BooleanArray> = cache.getValue(animation)

    fun frameAt(animation: DemoAnimation, elapsedMs: Long): BooleanArray {
        val list = frames(animation)
        val frameMs = 1000L / animation.fps
        return list[((elapsedMs / frameMs) % list.size).toInt()]
    }

    private inline fun frame(block: OledFramebuffer.() -> Unit): BooleanArray {
        val fb = OledFramebuffer()
        fb.block()
        return fb.toBooleanArray()
    }

    private fun cyberGridFrame(index: Int, count: Int): BooleanArray = frame {
        val phase = index.toFloat() / count
        // Twinkling stars.
        val stars = intArrayOf(8, 7, 27, 3, 45, 10, 87, 5, 108, 9, 119, 16, 71, 4)
        for (i in stars.indices step 2) {
            if ((index + i) % 3 != 0) setPixel(stars[i], stars[i + 1])
        }

        // Striped synthwave sun.
        drawCircle(64, 24, 12, filled = true)
        for (y in 18..36 step 3) {
            drawLine(50, y, 78, y, on = false)
        }
        drawCircle(64, 24, 12)
        drawCircle(64, 24, 16)

        // Pixel mountains.
        drawLine(0, 36, 18, 25)
        drawLine(18, 25, 36, 36)
        drawLine(90, 36, 110, 22)
        drawLine(110, 22, 128, 36)
        drawLine(0, 36, 127, 36)

        // Perspective floor.
        val vanishingX = 64
        val vanishingY = 36
        for (i in -8..8) {
            val bottomX = 64 + i * 18
            drawLine(vanishingX, vanishingY, bottomX, 63)
        }
        for (i in 0..8) {
            val t = ((i + phase) % 1f + 1f) % 1f
            val y = (vanishingY + t * t * 28f).toInt().coerceIn(vanishingY, 63)
            for (x in 0 until 128 step 4) {
                setPixel(x, y)
                setPixel(x + 1, y)
            }
        }
    }

    private fun pixelPetFrame(index: Int, count: Int): BooleanArray = frame {
        val phase = index.toFloat() / count * 2f * PI.toFloat()
        val bob = sin(phase * 2f).toInt()
        val walk = (sin(phase) * 7f).toInt()
        val tail = (sin(phase * 3f) * 4f).toInt()
        val baseX = 56 + walk
        val baseY = 32 + bob

        // Ground.
        for (x in 0 until 128 step 6) drawLine(x, 54, x + 3, 54)
        // Little plant.
        drawLine(14, 54, 14, 48)
        setPixel(12, 48)
        setPixel(13, 47)
        setPixel(15, 48)
        setPixel(16, 47)

        // Tail.
        drawLine(baseX + 16, baseY + 14, baseX + 21 + tail, baseY + 10 - tail / 2)
        drawLine(baseX + 21 + tail, baseY + 10 - tail / 2, baseX + 23 + tail, baseY + 15)

        // Body.
        fillRect(baseX + 2, baseY + 10, 14, 10)
        fillRect(baseX + 3, baseY + 9, 12, 1)
        fillRect(baseX + 4, baseY + 20, 3, 4)
        fillRect(baseX + 11, baseY + 20, 3, 4)

        // Head + ears.
        fillRect(baseX + 2, baseY, 14, 11)
        drawLine(baseX + 3, baseY, baseX + 5, baseY - 4)
        drawLine(baseX + 5, baseY - 4, baseX + 7, baseY)
        drawLine(baseX + 11, baseY, baseX + 13, baseY - 4)
        drawLine(baseX + 13, baseY - 4, baseX + 15, baseY)

        // Eyes / nose / whiskers.
        val blinking = index % 16 == 8 || index % 16 == 9
        if (blinking) {
            drawLine(baseX + 4, baseY + 4, baseX + 6, baseY + 4)
            drawLine(baseX + 12, baseY + 4, baseX + 14, baseY + 4)
        } else {
            fillRect(baseX + 4, baseY + 3, 2, 3)
            fillRect(baseX + 12, baseY + 3, 2, 3)
        }
        setPixel(baseX + 8, baseY + 6)
        setPixel(baseX + 9, baseY + 6)
        setPixel(baseX + 8, baseY + 7)
        setPixel(baseX + 9, baseY + 7)
        drawLine(baseX + 1, baseY + 6, baseX + 3, baseY + 6)
        drawLine(baseX + 15, baseY + 6, baseX + 17, baseY + 6)

        // Floating hearts.
        if (index in 10..21) {
            val p = (index - 10) / 11f
            val hx = 86 + (sin(phase) * 3f).toInt()
            val hy = 30 - (p * 18f).toInt()
            drawHeart(hx, hy)
            if (index in 14..20) drawHeart(hx + 9, hy + 5)
        }
    }

    private fun OledFramebuffer.drawHeart(x: Int, y: Int) {
        val rows = intArrayOf(
            0b00000,
            0b01010,
            0b11111,
            0b11111,
            0b01110,
            0b00100,
        )
        drawBitmap(x, y, 5, 6, rows)
    }

    private fun audioPulseFrame(index: Int, count: Int): BooleanArray = frame {
        val phase = index.toFloat() / count
        val angle = phase * 2f * PI.toFloat()
        // Top waveform.
        for (x in 0 until 128) {
            val y = 16 + (sin(x * 0.11f + angle) * 6f).toInt() + (sin(x * 0.27f - angle * 2f) * 2f).toInt()
            setPixel(x, y)
        }
        // Mirrored ghost waveform.
        for (x in 0 until 128 step 2) {
            val y = 16 - (sin(x * 0.11f + angle) * 6f).toInt()
            setPixel(x, y)
        }
        // 16-band equalizer.
        val beat = (sin(angle * 4f) * 0.5f + 0.5f) * 6f
        for (i in 0 until 16) {
            val band = sin(i * 0.62f + angle * 2f) * 0.5f + 0.5f
            val height = (3 + band * 22f + beat * (if (i % 4 == 0) 1f else 0.45f)).toInt().coerceIn(3, 30)
            val x = 4 + i * 8
            fillRect(x, 61 - height, 6, height)
            setPixel(x, 60 - height)
            setPixel(x + 5, 60 - height)
            if (i % 3 == 0) {
                setPixel(x + 2, 61 - height - 3)
                setPixel(x + 3, 61 - height - 3)
            }
        }
        // Spark particles.
        val particles = intArrayOf(10, 32, 38, 8, 72, 26, 94, 12, 112, 30, 52, 20)
        for (i in particles.indices step 2) {
            val px = (particles[i] + (sin(angle + i) * 5f).toInt() + 128) % 128
            val py = (particles[i + 1] - (phase * 24f).toInt() + 64) % 64
            setPixel(px, py)
        }
    }
}

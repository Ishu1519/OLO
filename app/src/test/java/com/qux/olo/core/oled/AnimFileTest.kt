package com.qux.olo.core.oled

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimFileTest {
    private fun frame(vararg lit: Pair<Int, Int>): BooleanArray {
        val pixels = BooleanArray(OledFramebuffer.PIXEL_COUNT)
        lit.forEach { (x, y) -> pixels[y * OledFramebuffer.WIDTH + x] = true }
        return pixels
    }

    @Test
    fun headerAndFramesUseExactWireLayout() {
        val first = frame(0 to 0, 127 to 63)
        val second = frame(64 to 32)
        val bytes = AnimFile.encode(listOf(first, second), fps = 12, flags = AnimFile.FLAG_LOOP)

        assertEquals(6 + 2 * 1024, bytes.size)
        assertEquals('Q'.code.toByte(), bytes[0])
        assertEquals('X'.code.toByte(), bytes[1])
        assertEquals(2, bytes[2].toInt() and 0xFF)
        assertEquals(0, bytes[3].toInt() and 0xFF)
        assertEquals(12, bytes[4].toInt() and 0xFF)
        assertEquals(AnimFile.FLAG_LOOP, bytes[5].toInt() and 0xFF)
        assertArrayEquals(OledFramebuffer.pack(first), bytes.copyOfRange(6, 6 + 1024))
        assertArrayEquals(OledFramebuffer.pack(second), bytes.copyOfRange(6 + 1024, 6 + 2048))
    }

    @Test
    fun decodeRoundTripsFramesAndMetadata() {
        val frames = listOf(frame(1 to 2), frame(3 to 4), frame(5 to 6))
        val decoded = AnimFile.decode(AnimFile.encode(frames, fps = 24, flags = AnimFile.FLAG_LOOP or AnimFile.FLAG_INVERT))

        assertEquals(3, decoded.frameCount)
        assertEquals(24, decoded.fps)
        assertTrue(decoded.loop)
        assertTrue(decoded.inverted)
        frames.forEachIndexed { index, expected ->
            assertArrayEquals(expected, decoded.frames[index])
        }
    }

    @Test
    fun frameCountUsesLittleEndianUint16() {
        val frames = List(300) { frame((it % 128) to (it % 64)) }
        val bytes = AnimFile.encode(frames, fps = 30)
        assertEquals(300 and 0xFF, bytes[2].toInt() and 0xFF)
        assertEquals((300 ushr 8) and 0xFF, bytes[3].toInt() and 0xFF)
        assertEquals(300, AnimFile.decodeHeader(bytes).frameCount)
    }

    @Test
    fun frameAtWrapsAtTheConfiguredFps() {
        val animation = OledAnimation(listOf(frame(0 to 0), frame(1 to 1)), fps = 10)
        assertArrayEquals(animation.frames[0], animation.frameAt(0))
        assertArrayEquals(animation.frames[0], animation.frameAt(99))
        assertArrayEquals(animation.frames[1], animation.frameAt(100))
        assertArrayEquals(animation.frames[0], animation.frameAt(200))
    }

    @Test
    fun badMagicAndBadLengthAreRejected() {
        val good = AnimFile.encode(listOf(frame(0 to 0)), fps = 10)
        val badMagic = good.copyOf().also { it[0] = 'Z'.code.toByte() }
        assertNotNull(runCatching { AnimFile.decode(badMagic) }.exceptionOrNull())
        assertNotNull(runCatching { AnimFile.decode(good.copyOf(good.size - 1)) }.exceptionOrNull())
    }

    @Test
    fun headerPeekNeverThrows() {
        assertEquals(null, AnimFile.peekHeader(ByteArray(0)))
        val header = AnimFile.peekHeader(AnimFile.encode(listOf(frame(0 to 0)), fps = 9))
        assertEquals(1, header?.frameCount)
        assertEquals(9, header?.fps)
        assertFalse(header?.frameCount == 0)
    }
}

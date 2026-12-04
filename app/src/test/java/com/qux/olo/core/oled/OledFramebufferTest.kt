package com.qux.olo.core.oled

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OledFramebufferTest {
    @Test
    fun emptyFramePacksToExactly1024ZeroBytes() {
        val bytes = OledFramebuffer.pack(BooleanArray(OledFramebuffer.PIXEL_COUNT))
        assertEquals(1024, bytes.size)
        assertTrue(bytes.all { it == 0.toByte() })
    }

    @Test
    fun packingUsesVerticalSsd1306Pages() {
        val frame = BooleanArray(OledFramebuffer.PIXEL_COUNT)
        frame[0] = true // x=0, y=0 -> page 0, bit 0
        frame[1] = true // x=1, y=0 -> page 0, bit 0
        frame[7 * 128] = true // x=0, y=7 -> page 0, bit 7
        frame[8 * 128] = true // x=0, y=8 -> page 1, bit 0
        frame[63 * 128 + 127] = true // x=127, y=63 -> page 7, bit 7

        val bytes = OledFramebuffer.pack(frame)
        assertEquals(0x81, bytes[0].toInt() and 0xFF) // x0,y0 + x1,y0 (bits 0,1) and x0,y7 (bit 7)
        assertEquals(1, bytes[1].toInt() and 0xFF)
        assertEquals(0x81, bytes[0].toInt() and 0xFF) // bits 0,1 and bit 7 all live in page 0
        assertEquals(1, bytes[128].toInt() and 0xFF)
        assertEquals(0x80, bytes[1023].toInt() and 0xFF)
    }

    @Test
    fun allPixelsOnProducesAllOnes() {
        val frame = BooleanArray(OledFramebuffer.PIXEL_COUNT) { true }
        val bytes = OledFramebuffer.pack(frame)
        assertTrue(bytes.all { it == 0xFF.toByte() })
    }

    @Test
    fun packUnpackRoundTripsEveryPixel() {
        val frame = BooleanArray(OledFramebuffer.PIXEL_COUNT) { index ->
            index % 3 == 0 || index % 11 == 0 || index == OledFramebuffer.PIXEL_COUNT - 1
        }
        val unpacked = OledFramebuffer.unpack(OledFramebuffer.pack(frame))
        assertArrayEquals(frame, unpacked)
    }

    @Test
    fun framebufferBytesMatchPackedPixels() {
        val fb = OledFramebuffer()
        fb.setPixel(0, 0)
        fb.setPixel(127, 63)
        fb.setPixel(64, 32)
        val bytes = fb.toSsd1306Bytes()
        assertEquals(1024, bytes.size)
        assertArrayEquals(OledFramebuffer.pack(fb.pixels), bytes)

        val restored = OledFramebuffer()
        restored.fromSsd1306Bytes(bytes)
        assertTrue(restored.getPixel(0, 0))
        assertTrue(restored.getPixel(127, 63))
        assertTrue(restored.getPixel(64, 32))
        assertFalse(restored.getPixel(1, 1))
    }

    @Test
    fun invertAndShiftAreDeterministic() {
        val fb = OledFramebuffer()
        fb.setPixel(10, 10)
        fb.invertAll()
        assertFalse(fb.getPixel(10, 10))
        assertTrue(fb.getPixel(0, 0))

        fb.clear()
        fb.setPixel(10, 10)
        fb.shiftPixels(2, -1)
        assertTrue(fb.getPixel(12, 9))
        assertFalse(fb.getPixel(10, 10))
    }
}

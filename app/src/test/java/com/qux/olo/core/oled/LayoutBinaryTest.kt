package com.qux.olo.core.oled

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutBinaryTest {
    @Test
    fun layoutIs32BytesAndRoundTrips() {
        val spec = LayoutSpec(
            showTime = true,
            showWeather = false,
            showSteps = true,
            showBattery = false,
            showTimer = true,
            showBackground = true,
            use24Hour = false,
            burnInShift = true,
            fontId = PixelFontSize.CYBER.ordinal,
            timerMinutes = 45,
            tintId = 2,
            contrast = 180,
            weatherIcon = 2,
            faceMode = 3,
            clockStyle = 2,
            showSeconds = true,
            topLeftSlot = 5,
            topRightSlot = 0,
            bottomSlot = 4,
            showBorder = true,
            invertDisplay = true,
        )
        val bytes = LayoutBinary.encode(spec)
        assertEquals(32, bytes.size)
        assertEquals('Q'.code.toByte(), bytes[0])
        assertEquals('X'.code.toByte(), bytes[1])
        assertEquals(LayoutBinary.VERSION.toByte(), bytes[2])

        val decoded = LayoutBinary.decode(bytes)
        assertEquals(spec, decoded)
        assertEquals(45, decoded.timerMinutes)
        assertEquals(180, decoded.contrast)
        assertTrue(decoded.showTimer)
        assertTrue(decoded.burnInShift)
        assertEquals(PixelFontSize.CYBER.ordinal, decoded.fontId)
        assertEquals(3, decoded.faceMode)
        assertEquals(2, decoded.clockStyle)
        assertTrue(decoded.showSeconds)
        assertEquals(5, decoded.topLeftSlot)
        assertEquals(0, decoded.topRightSlot)
        assertEquals(4, decoded.bottomSlot)
        assertTrue(decoded.showBorder)
        assertTrue(decoded.invertDisplay)
    }

    @Test
    fun v2FlagBytesMatchDocumentedLayout() {
        val bytes = LayoutSpec(showTime = true, showWeather = false, showSteps = true, showBattery = true, use24Hour = true).encode()
        val flags2 = bytes[3].toInt() and 0xFF
        assertTrue(flags2 and 0x01 != 0) // use24h
        assertTrue(flags2 and 0x02 == 0) // showSeconds off by default
        val mirror = bytes[16].toInt() and 0xFF
        assertTrue(mirror and 0x01 != 0) // time
        assertTrue(mirror and 0x02 == 0) // weather
        assertTrue(mirror and 0x04 != 0) // steps
        assertTrue(mirror and 0x08 != 0) // battery
        assertTrue(mirror and 0x40 != 0) // 24h
    }

    @Test
    fun decodesLegacy16ByteLayoutWithMigratedDefaults() {
        val v1 = ByteArray(16)
        v1[0] = 'Q'.code.toByte()
        v1[1] = 'X'.code.toByte()
        v1[2] = 1
        v1[3] = (0x01 or 0x04 or 0x40).toByte() // time + steps + 24h; battery/weather hidden
        v1[4] = 1
        v1[5] = 30
        v1[6] = 0
        v1[7] = 200.toByte()
        v1[8] = 1

        val decoded = LayoutBinary.decode(v1)
        assertEquals(0, decoded.faceMode)
        assertEquals(0, decoded.clockStyle)
        assertFalse(decoded.showSeconds)
        assertTrue(decoded.use24Hour)
        assertEquals(1, decoded.topLeftSlot)
        assertEquals(0, decoded.topRightSlot) // battery widget was hidden
        assertEquals(2, decoded.bottomSlot) // steps widget was shown
        assertFalse(decoded.showBorder)
        assertFalse(decoded.invertDisplay)
        assertEquals(200, decoded.contrast)
        assertEquals(30, decoded.timerMinutes)
    }
}

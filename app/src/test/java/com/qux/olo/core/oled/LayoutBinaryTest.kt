package com.qux.olo.core.oled

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutBinaryTest {
    @Test
    fun layoutIsExactly16BytesAndRoundTrips() {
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
        )
        val bytes = LayoutBinary.encode(spec)
        assertEquals(16, bytes.size)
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
    }

    @Test
    fun flagBitsMatchDocumentedLayout() {
        val bytes = LayoutSpec(showTime = true, showWeather = false, showSteps = true, showBattery = true, use24Hour = true).encode()
        val flags = bytes[3].toInt() and 0xFF
        assertTrue(flags and 0x01 != 0) // time
        assertTrue(flags and 0x02 == 0) // weather
        assertTrue(flags and 0x04 != 0) // steps
        assertTrue(flags and 0x08 != 0) // battery
        assertTrue(flags and 0x40 != 0) // 24h
    }
}

package com.qux.olo.core.oled

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HeaderAnimParserTest {

    private fun makeFrameBytes(byteValue: Int, count: Int = HeaderAnimParser.FRAME_BYTES): List<Int> {
        return List(count) { byteValue }
    }

    @Test
    fun parsesFrameCountAndFps() {
        val sb = StringBuilder()
        sb.append("// VideoFrame_R4_2.h\n")
        sb.append("#define FRAME_DELAY 82\n")
        sb.append("const uint8_t video_frames[][1024] = {\n")
        for (f in 0 until 3) {
            sb.append("    { ")
            sb.append(List(1024) { "0x${if (f % 2 == 0) "FF" else "00"}" }.joinToString(", "))
            sb.append(" }")
            if (f < 2) sb.append(",")
            sb.append("\n")
        }
        sb.append("};\n")

        val result = HeaderAnimParser.parse(sb.toString(), "VideoFrame_R4_2.h")

        assertEquals(3, result.frameCount)
        assertEquals(12, result.fps) // 1000/82 = 12
        assertTrue(result.autoInvertDetected) // frame 0 is all 0xFF = 100% ON > 65%
        assertTrue(result.finalInvert)
        assertTrue(result.name.isNotBlank())
    }

    @Test
    fun defaultFpsWhenNoDelaySpecified() {
        val src = "const uint8_t data[] = { 0x00, 0x01 };\n"
        val result = HeaderAnimParser.parse(src, "test.h")
        assertEquals(HeaderAnimParser.DEFAULT_FPS, result.fps)
    }

    @Test
    fun delayFunctionParsedAsFps() {
        val src = "const uint8_t data[] = { 0x00 }; delay(50);\n"
        val result = HeaderAnimParser.parse(src, "test.h")
        assertEquals(20, result.fps) // 1000/50 = 20
    }

    @Test
    fun transposesHorizontalMsbCorrectly() {
        // Byte 0 = 0x80 (MSB = pixel at (0,0) ON in horizontal MSB mode)
        val sb = StringBuilder()
        sb.append("#define FRAME_DELAY 100\n")
        sb.append("const uint8_t frame0[] = { 0x80, 0x00, ")
        sb.append(List(1022) { "0x00" }.joinToString(", "))
        sb.append(" };\n")

        val result = HeaderAnimParser.parse(sb.toString(), "test.h",
            layoutMode = HeaderAnimParser.ByteLayoutMode.HORIZONTAL_MSB)

        assertEquals(1, result.frameCount)
        // Pixel (0,0) should be ON (MSB/bit7 of byte 0)
        assertTrue(HeaderAnimParser.ssdToBoolean(result.frames[0])[0 * 128 + 0])
        // Pixel (7,0) should be OFF (bit0 of byte 0 is 0)
        assertFalse(HeaderAnimParser.ssdToBoolean(result.frames[0])[0 * 128 + 7])
        // All other pixels should be OFF
        assertEquals(1, HeaderAnimParser.ssdToBoolean(result.frames[0]).count { it })
    }

    @Test
    fun transposesHorizontalLsbCorrectly() {
        // Byte 0 = 0x01 (LSB = pixel at (0,0) ON)
        val sb = StringBuilder()
        sb.append("#define FRAME_DELAY 100\n")
        sb.append("const uint8_t frame0[] = { 0x01, ")
        sb.append(List(1023) { "0x00" }.joinToString(", "))
        sb.append(" };\n")

        val result = HeaderAnimParser.parse(sb.toString(), "test.h",
            layoutMode = HeaderAnimParser.ByteLayoutMode.HORIZONTAL_LSB)

        assertEquals(1, result.frameCount)
        assertTrue(HeaderAnimParser.ssdToBoolean(result.frames[0])[0 * 128 + 0])
    }

    @Test
    fun verticalSsd1306PassThrough() {
        // Byte 0 = 0x01 → pixel (0, 0) ON in vertical page format
        val sb = StringBuilder()
        sb.append("#define FRAME_DELAY 100\n")
        sb.append("const uint8_t frame0[] = { 0x01, ")
        sb.append(List(1023) { "0x00" }.joinToString(", "))
        sb.append(" };\n")

        val result = HeaderAnimParser.parse(sb.toString(), "test.h",
            layoutMode = HeaderAnimParser.ByteLayoutMode.VERTICAL_SSD1306)

        assertEquals(1, result.frameCount)
        assertTrue(HeaderAnimParser.ssdToBoolean(result.frames[0])[0 * 128 + 0])
    }

    @Test
    fun frameSkipReducesFrameCount() {
        val sb = StringBuilder()
        sb.append("#define FRAME_DELAY 100\n")
        sb.append("const uint8_t frames[][1024] = {\n")
        for (f in 0 until 10) {
            sb.append("    { ")
            sb.append(List(1024) { "0x00" }.joinToString(", "))
            sb.append(" }")
            if (f < 9) sb.append(",")
            sb.append("\n")
        }
        sb.append("};\n")

        val result = HeaderAnimParser.parse(sb.toString(), "test.h", frameSkip = 2)
        assertEquals(5, result.frameCount) // frames 0,2,4,6,8
    }

    @Test
    fun animOutputHasValidQxHeader() {
        val sb = StringBuilder()
        sb.append("#define FRAME_DELAY 100\n")
        sb.append("const uint8_t data[] = { ")
        sb.append(List(1024) { "0xFF" }.joinToString(", "))
        sb.append(" };\n")

        val result = HeaderAnimParser.parse(sb.toString(), "test.h")
        assertEquals(1, result.frameCount)

        val booleanFrames = result.frames.map { HeaderAnimParser.ssdToBoolean(it) }
        val animBytes = AnimFile.encode(booleanFrames, result.fps, AnimFile.FLAG_LOOP)
        assertEquals('Q'.code.toByte(), animBytes[0])
        assertEquals('X'.code.toByte(), animBytes[1])
        val frameCount = (animBytes[2].toInt() and 0xFF) or ((animBytes[3].toInt() and 0xFF) shl 8)
        assertEquals(1, frameCount)
        assertEquals(6 + 1024, animBytes.size)
    }

    @Test
    fun emptySourceReturnsNoFrames() {
        val result = HeaderAnimParser.parse("const uint8_t data[] = {};\n", "empty.h")
        assertEquals(0, result.frameCount)
        assertTrue(result.frames.isEmpty())
    }

    @Test
    fun stripsCommentsBeforeHexExtraction() {
        val src = """
            // 0xDEADBEEF should be ignored
            const uint8_t data[] = { 0x01, 0x02 };
            /* 0xCAFE also ignored */
        """.trimIndent()

        val result = HeaderAnimParser.parse(src, "test.h")
        assertEquals(0, result.frameCount) // only 2 bytes, not enough for a frame
    }
}

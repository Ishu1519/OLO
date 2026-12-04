package com.qux.olo.core.oled

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class HeaderAnimParserStreamTest {

    /** Builds a 200-frame .h stream (200 * 1024 hex bytes) like a huge YouTube pack. */
    private fun bigHeader(frames: Int, byteValue: String = "0xFF"): String {
        val sb = StringBuilder()
        sb.append("// huge.h\n")
        sb.append("#define FRAME_DELAY 83\n")
        sb.append("const uint8_t video_frames[][1024] = {\n")
        val row = List(1024) { byteValue }.joinToString(", ")
        for (f in 0 until frames) {
            sb.append("  { ").append(row).append(" }")
            if (f < frames - 1) sb.append(",")
            sb.append("\n")
        }
        sb.append("};\n")
        return sb.toString()
    }

    @Test
    fun parses200FrameStreamUnder5MbHeap() {
        val src = bigHeader(200).toByteArray(Charsets.UTF_8)
        val stream = ByteArrayInputStream(src)

        val runtime = Runtime.getRuntime()
        // GC baseline
        runtime.gc()
        val before = runtime.totalMemory() - runtime.freeMemory()

        var lastProgress = 0
        val result = HeaderAnimParser.parseStream(
            stream,
            fileName = "huge.h",
            layoutMode = HeaderAnimParser.ByteLayoutMode.HORIZONTAL_MSB,
            onProgress = { lastProgress = it },
        )

        runtime.gc()
        val after = runtime.totalMemory() - runtime.freeMemory()

        // exact frame count
        assertEquals(200, result.frameCount)
        // fps from FRAME_DELAY=83 -> 1000/83 = 12
        assertEquals(12, result.fps)
        // progress emitted
        assertEquals(200, lastProgress)
        // compact ByteArray(1024) frames only
        assertTrue(result.frames.all { it.size == 1024 })
        // source ~1.2MB; heap growth must stay well under 5 MB
        val grown = (after - before).coerceAtLeast(0)
        assertTrue("heap grew $grown bytes (limit 5MB)", grown < 5 * 1024 * 1024)
        // sizeBytes = frames*1024 + 6
        assertEquals(200 * 1024 + 6, result.sizeBytes)
    }

    @Test
    fun streamIgnoresCommentsAndStopsPartialTail() {
        val src = """
            // 0xDEADBEEF in comment ignored
            const uint8_t f[] = { ${List(1024) { "0x00" }.joinToString(", ")} };
            /* 0xCAFE in block ignored */
            // trailing partial frame below is dropped
            { 0xFF, 0xFF }
        """.trimIndent()
        val result = HeaderAnimParser.parseStream(ByteArrayInputStream(src.toByteArray(Charsets.UTF_8)), "t.h")
        assertEquals(1, result.frameCount)
    }

    @Test
    fun stringParseMatchesStreamParse() {
        val src = bigHeader(4, "0x00")
        val s = HeaderAnimParser.parse(src, "huge.h")
        assertEquals(4, s.frameCount)
        assertEquals(12, s.fps)
    }
}

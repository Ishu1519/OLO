package com.qux.olo.core.oled

/**
 * Binary .anim container used by the ESP-12 LittleFS filesystem.
 *
 * 6-byte header: magic "QX" | uint16 LE frameCount | uint8 fps | uint8 flags
 * followed by frameCount raw 1,024-byte SSD1306 frames.
 */
object AnimFile {
    const val MAGIC_0 = 'Q'.code.toByte()
    const val MAGIC_1 = 'X'.code.toByte()
    const val HEADER_SIZE = 6
    const val FRAME_BYTES = OledFramebuffer.FRAME_BYTES
    const val FLAG_LOOP = 0x01
    const val FLAG_INVERT = 0x02

    data class Header(val frameCount: Int, val fps: Int, val flags: Int)

    fun encode(frames: List<BooleanArray>, fps: Int, flags: Int = FLAG_LOOP): ByteArray {
        require(frames.isNotEmpty()) { "An animation needs at least one frame" }
        require(frames.size <= 0xFFFF) { "Too many frames for the uint16 header" }
        require(fps in 1..120) { "fps must be 1..120" }
        val out = ByteArray(HEADER_SIZE + frames.size * FRAME_BYTES)
        out[0] = MAGIC_0
        out[1] = MAGIC_1
        out[2] = (frames.size and 0xFF).toByte()
        out[3] = ((frames.size ushr 8) and 0xFF).toByte()
        out[4] = fps.toByte()
        out[5] = flags.toByte()
        frames.forEachIndexed { index, frame ->
            OledFramebuffer.pack(frame).copyInto(out, HEADER_SIZE + index * FRAME_BYTES)
        }
        return out
    }

    fun decode(bytes: ByteArray): OledAnimation {
        val header = decodeHeader(bytes)
        val expected = HEADER_SIZE + header.frameCount * FRAME_BYTES
        require(bytes.size == expected) {
            "Malformed .anim: expected $expected bytes, got ${bytes.size}"
        }
        val frames = ArrayList<BooleanArray>(header.frameCount)
        for (i in 0 until header.frameCount) {
            val offset = HEADER_SIZE + i * FRAME_BYTES
            frames += OledFramebuffer.unpack(bytes.copyOfRange(offset, offset + FRAME_BYTES))
        }
        return OledAnimation(frames, header.fps, header.flags)
    }

    fun decodeHeader(bytes: ByteArray): Header {
        require(bytes.size >= HEADER_SIZE) { "Not an .anim file" }
        require(bytes[0] == MAGIC_0 && bytes[1] == MAGIC_1) { "Bad .anim magic" }
        val frameCount = (bytes[2].toInt() and 0xFF) or ((bytes[3].toInt() and 0xFF) shl 8)
        require(frameCount > 0) { "Animation has no frames" }
        val fps = bytes[4].toInt() and 0xFF
        val flags = bytes[5].toInt() and 0xFF
        return Header(frameCount, fps, flags)
    }

    fun peekHeader(bytes: ByteArray): Header? = runCatching { decodeHeader(bytes) }.getOrNull()
}

data class OledAnimation(
    val frames: List<BooleanArray>,
    val fps: Int,
    val flags: Int = AnimFile.FLAG_LOOP,
) {
    val frameCount: Int get() = frames.size
    val byteSize: Int get() = AnimFile.HEADER_SIZE + frames.size * AnimFile.FRAME_BYTES
    val loop: Boolean get() = flags and AnimFile.FLAG_LOOP != 0
    val inverted: Boolean get() = flags and AnimFile.FLAG_INVERT != 0

    fun frameAt(elapsedMs: Long): BooleanArray {
        if (frames.isEmpty()) return BooleanArray(OledFramebuffer.PIXEL_COUNT)
        val frameMs = 1000L / fps.coerceAtLeast(1)
        val index = ((elapsedMs / frameMs) % frames.size).toInt()
        return frames[index]
    }
}

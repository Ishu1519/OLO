package com.qux.olo.core.oled

import kotlin.math.roundToInt
import kotlin.text.Regex
import java.io.BufferedInputStream
import java.io.InputStream
import java.io.PushbackInputStream

/**
 * Pure-Kotlin, memory-safe parser for Arduino/C header animations exported from
 * image2cpp, U8g2, Adafruit_GFX, Lopaka, and YouTube animation packs.
 *
 * **P0 OOM fix:** [parseStream] reads `InputStream` via `BufferedInputStream`
 * byte-by-byte with a small [PushbackInputStream] — it NEVER loads the whole
 * `.h` file into a single `String`, NEVER runs `Regex.findAll()` across the
 * whole file, uses one reusable `ByteArray(1024)` source buffer, transposes
 * immediately, and stores ONLY compact `ByteArray(1024)` SSD1306 frames.
 *
 * [parse] (String) is kept for unit tests / small snippets and simply
 * delegates to [parseStream]. Emits `onProgress(parsedFrames)` on the caller's
 * coroutine; call from `Dispatchers.IO`.
 */
object HeaderAnimParser {
    const val WIDTH = 128
    const val HEIGHT = 64
    const val FRAME_BYTES = 1024
    const val PIXEL_COUNT = WIDTH * HEIGHT

    enum class ByteLayoutMode {
        /** Adafruit GFX / image2cpp: MSB first within each horizontal byte. */
        HORIZONTAL_MSB,
        /** U8g2 / XBM: LSB first within each horizontal byte. */
        HORIZONTAL_LSB,
        /** Raw SSD1306 vertical page buffer. */
        VERTICAL_SSD1306,
    }

    /** Result of parsing a header/code animation source. */
    data class ParseResult(
        val frames: List<ByteArray>,
        val fps: Int,
        val autoInvertDetected: Boolean,
        val finalInvert: Boolean,
        val name: String,
        val frameCount: Int,
        val sizeBytes: Int,
    ) {
        val totalPixelsOn: Int
            get() = frames.sumOf { countOn(it) }
    }

    /** Compact parsed result: SSD1306 `ByteArray(1024)` frames. */
    data class StreamResult(
        val frames: List<ByteArray>,
        val fps: Int,
        val autoInvertDetected: Boolean,
        val finalInvert: Boolean,
        val name: String,
        val frameCount: Int,
        val sizeBytes: Int,
    )

    const val DEFAULT_FPS = 12

    // -----------------------------------------------------------------------
    // Streaming entry point (P0) — memory safe
    // -----------------------------------------------------------------------

    fun parseStream(
        input: InputStream,
        fileName: String,
        layoutMode: ByteLayoutMode = ByteLayoutMode.HORIZONTAL_MSB,
        invert: Boolean = false,
        frameSkip: Int = 1,
        onProgress: (parsedFrames: Int) -> Unit = {},
    ): StreamResult {
        val buffered = BufferedInputStream(input, 8 * 1024)
        val push = PushbackInputStream(buffered, 8)

        val compact = ArrayList<ByteArray>()
        val srcBuf = ByteArray(FRAME_BYTES)
        var srcCount = 0
        var parsedRawFrames = 0

        var state = State.NORMAL
        val headerScan = StringBuilder()
        var scannedHeader = false

        fun emitByte(byte: Byte) {
            srcBuf[srcCount] = byte
            srcCount++
            if (srcCount >= FRAME_BYTES) {
                val out = ByteArray(FRAME_BYTES)
                transposeInto(srcBuf, out, layoutMode)
                val keep = (parsedRawFrames % frameSkip == 0)
                parsedRawFrames++
                if (keep) {
                    compact.add(out)
                    onProgress(compact.size)
                }
                srcCount = 0
            }
        }

        while (true) {
            val b = push.read()
            if (b == -1) break
            val c = b.toChar()

            if (!scannedHeader && state != State.BLOCK_COMMENT && state != State.LINE_COMMENT) {
                headerScan.append(c)
                if (headerScan.length >= 8192) scannedHeader = true
            }

            when (state) {
                State.NORMAL -> {
                    when {
                        c == '/' -> {
                            val n = push.read()
                            if (n == '/'.code) state = State.LINE_COMMENT
                            else if (n == '*'.code) state = State.BLOCK_COMMENT
                            else if (n != -1) push.unread(n)
                        }
                        c == '0' -> {
                            val n = push.read()
                            if (n == 'x'.code || n == 'X'.code) {
                                val d1 = readHexDigit(push)
                                if (d1 >= 0) {
                                    val d2 = readHexDigit(push)
                                    if (d2 >= 0) emitByte((((d1 shl 4) or d2) and 0xFF).toByte())
                                    else emitByte((d1 and 0xFF).toByte())
                                }
                            } else if (n != -1) {
                                push.unread(n)
                            }
                        }
                        else -> Unit
                    }
                }
                State.LINE_COMMENT -> if (c == '\n') state = State.NORMAL
                State.BLOCK_COMMENT -> {
                    if (c == '*') {
                        val n = push.read()
                        if (n == '/'.code) state = State.NORMAL
                        else if (n != -1) push.unread(n)
                    }
                }
                State.BLOCK_COMMENT_STAR, State.BLOCK_COMMENT_END -> state = State.NORMAL
            }
        }

        val fps = parseFps(headerScan.toString())

        val firstOnes = compact.firstOrNull()?.let { countOn(it) } ?: 0
        val autoInvertDetected = firstOnes > (PIXEL_COUNT * 0.65).toInt()
        val finalInvert = invert || autoInvertDetected
        val frames: List<ByteArray> = if (finalInvert) compact.map { invertFrame(it) } else compact

        return StreamResult(
            frames = frames,
            fps = fps,
            autoInvertDetected = autoInvertDetected,
            finalInvert = finalInvert,
            name = deriveName(fileName, ""),
            frameCount = frames.size,
            sizeBytes = frames.size * FRAME_BYTES + AnimFile.HEADER_SIZE,
        )
    }

    private fun readHexDigit(push: PushbackInputStream): Int {
        val b = push.read()
        if (b == -1) return -1
        val v = hexValue(b.toChar())
        if (v >= 0) return v
        push.unread(b)
        return -1
    }
    // -----------------------------------------------------------------------
    // String convenience (kept for unit tests) -> ParseResult (BooleanArray)
    // -----------------------------------------------------------------------

    fun parse(
        source: String,
        fileName: String,
        layoutMode: ByteLayoutMode = ByteLayoutMode.HORIZONTAL_MSB,
        invert: Boolean = false,
        frameSkip: Int = 1,
    ): ParseResult {
        val stream = parseStream(
            java.io.ByteArrayInputStream(source.toByteArray(Charsets.UTF_8)),
            fileName,
            layoutMode,
            invert,
            frameSkip,
        )
        // deriveName needs source; redo cheaply for string input
        val name = deriveName(fileName, stripCommentsLight(source))
        return ParseResult(
            frames = stream.frames,
            fps = stream.fps,
            autoInvertDetected = stream.autoInvertDetected,
            finalInvert = stream.finalInvert,
            name = name,
            frameCount = stream.frameCount,
            sizeBytes = stream.sizeBytes,
        )
    }

    // -----------------------------------------------------------------------
    // Byte assembly
    // -----------------------------------------------------------------------

    private inline fun addByte(
        buf: ByteArray,
        count: Int,
        byte: Byte,
        emit: () -> Unit,
    ): Int {
        buf[count] = byte
        val newCount = count + 1
        if (newCount >= FRAME_BYTES) {
            emit()
            return 0
        }
        return newCount
    }

    private enum class State {
        NORMAL, LINE_COMMENT, BLOCK_COMMENT, BLOCK_COMMENT_STAR, BLOCK_COMMENT_END
    }

    private fun hexValue(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }

    // -----------------------------------------------------------------------
    // Transposition -> SSD1306 vertical page bytes
    // -----------------------------------------------------------------------

    private fun transposeInto(src: ByteArray, out: ByteArray, mode: ByteLayoutMode) {
        when (mode) {
            ByteLayoutMode.VERTICAL_SSD1306 -> src.copyInto(out, 0, 0, FRAME_BYTES)
            ByteLayoutMode.HORIZONTAL_MSB -> transposeHorizontalMsb(src, out)
            ByteLayoutMode.HORIZONTAL_LSB -> transposeHorizontalLsb(src, out)
        }
    }

    /** Horizontal MSB (Adafruit GFX / image2cpp): src=frame[y*16+x/8], on=src&(0x80 ushr x%8) -> dst[x+(y/8)*128] bit y%8 */
    private fun transposeHorizontalMsb(src: ByteArray, out: ByteArray) {
        for (y in 0 until HEIGHT) {
            val pageOffset = (y / 8) * WIDTH
            val bit = 1 shl (y % 8)
            val srcRowBase = y * 16
            for (x in 0 until WIDTH) {
                val srcByte = src[srcRowBase + (x / 8)].toInt() and 0xFF
                if ((srcByte and (0x80 ushr (x % 8))) != 0) {
                    out[x + pageOffset] = (out[x + pageOffset].toInt() or bit).toByte()
                }
            }
        }
    }

    /** Horizontal LSB (U8g2 / XBM): on=src&(1 shl x%8) -> dst[x+(y/8)*128] bit y%8 */
    private fun transposeHorizontalLsb(src: ByteArray, out: ByteArray) {
        for (y in 0 until HEIGHT) {
            val pageOffset = (y / 8) * WIDTH
            val bit = 1 shl (y % 8)
            val srcRowBase = y * 16
            for (x in 0 until WIDTH) {
                val srcByte = src[srcRowBase + (x / 8)].toInt() and 0xFF
                if ((srcByte and (1 shl (x % 8))) != 0) {
                    out[x + pageOffset] = (out[x + pageOffset].toInt() or bit).toByte()
                }
            }
        }
    }

    private fun invertFrame(src: ByteArray): ByteArray {
        val out = ByteArray(FRAME_BYTES)
        for (i in src.indices) out[i] = (src[i].toInt().inv() and 0xFF).toByte()
        return out
    }

    private fun countOn(ssd: ByteArray): Int {
        var n = 0
        for (y in 0 until HEIGHT) {
            val pageOffset = (y / 8) * WIDTH
            val bit = 1 shl (y % 8)
            for (x in 0 until WIDTH) {
                if ((ssd[x + pageOffset].toInt() and bit) != 0) n++
            }
        }
        return n
    }

    fun ssdToBoolean(ssd: ByteArray): BooleanArray = OledFramebuffer.unpack(ssd)

    /** Packs a row-major Boolean frame into SSD1306 vertical page bytes. */
    fun packToSsd1306Bytes(frame: BooleanArray): ByteArray = OledFramebuffer.pack(frame)

    // -----------------------------------------------------------------------
    // FPS + name
    // -----------------------------------------------------------------------

    private val FRAME_DELAY_REGEX = Regex("""(?i)FRAME_DELAY\s*=\s*(\d+)""")
    private val DELAY_CALL_REGEX = Regex("""(?i)delay\s*\(\s*(\d+)\s*\)""")

    private fun parseFps(source: String): Int {
        val m = FRAME_DELAY_REGEX.find(source) ?: DELAY_CALL_REGEX.find(source)
        if (m != null) {
            val delayMs = m.groupValues.getOrNull(1)?.toIntOrNull() ?: DEFAULT_FPS
            return if (delayMs > 0) (1000.0 / delayMs).roundToInt().coerceIn(1, 60) else DEFAULT_FPS
        }
        return DEFAULT_FPS
    }

    private fun deriveName(fileName: String, source: String): String {
        val arrayName = Regex("""(?i)(?:const\s+)?(?:uint8_t|unsigned\s+char|uint8)\s+(\w+)\s*\[\s*\]""")
            .find(source)?.groupValues?.getOrNull(1)
        if (arrayName?.isNotBlank() == true) return sanitize(arrayName!!)
        var base = fileName
        if (base.endsWith(".h", true)) base = base.dropLast(2)
        else if (base.endsWith(".c", true)) base = base.dropLast(2)
        else if (base.endsWith(".txt", true)) base = base.dropLast(4)
        else if (base.endsWith(".ino", true)) base = base.dropLast(4)
        else if (base.endsWith(".anim", true)) base = base.dropLast(5)
        return sanitize(base.ifBlank { "animation" })
    }

    private fun sanitize(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|]"), "_").replace(Regex("\\s+"), "_").lowercase().take(48).ifBlank { "animation" }

    // light comment strip for the small string convenience path
    private fun stripCommentsLight(source: String): String {
        var s = source
        s = Regex("""(?s)/\*.*?\*/""").replace(s, "")
        s = s.lineSequence().joinToString("\n") { it.substringBefore("//") }
        return s
    }
}

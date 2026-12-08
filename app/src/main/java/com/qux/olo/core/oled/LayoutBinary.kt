package com.qux.olo.core.oled

/**
 * Modular main-face layout stored on OLO as /layout.bin.
 *
 * v2 (32 bytes, current):
 * [0..1] magic "QX", [2] version = 2, [3] flags2 (bit0 use24h, bit1 showSeconds,
 * bit2 showBorder, bit3 invertDisplay, bit4 burnInShift), [4] font id,
 * [5] timer minutes, [6] tint id, [7] contrast, [8] weather icon,
 * [9] faceMode (0 Custom Watch, 1 Emo Robot, 2 Saved Animation, 3 Minimal Clock),
 * [10] clockStyle (0 Big Digital, 1 Center Minimal, 2 Split Time+Date,
 * 3 Analog Dial, 4 Hidden), [11] topLeftSlot, [12] topRightSlot
 * (0 Off, 1 Date, 2 Battery %, 3 Steps, 4 Weather, 5 Day),
 * [13] bottomSlot (0 Off, 1 Date, 2 Steps+Weather, 3 Battery Bar, 4 Visualizer),
 * [16] v1 widget flags mirror, [17..31] reserved.
 *
 * v1 (16 bytes, legacy): same header, [3] widget flags, no face fields.
 * Decoding a v1 image migrates widget flags to the v2 defaults.
 */
data class LayoutSpec(
    val showTime: Boolean = true,
    val showWeather: Boolean = true,
    val showSteps: Boolean = true,
    val showBattery: Boolean = true,
    val showTimer: Boolean = false,
    val showBackground: Boolean = false,
    val use24Hour: Boolean = true,
    val burnInShift: Boolean = false,
    val fontId: Int = PixelFontSize.CRISP.ordinal,
    val timerMinutes: Int = 25,
    val tintId: Int = 0,
    val contrast: Int = 255,
    val weatherIcon: Int = 0,
    /** 0 = Custom Watch, 1 = Emo Robot, 2 = Saved Animation, 3 = Clean Minimal Clock. */
    val faceMode: Int = 0,
    /** 0 = Big Digital, 1 = Center Minimal, 2 = Split Time+Date, 3 = Analog Dial, 4 = Hidden. */
    val clockStyle: Int = 0,
    val showSeconds: Boolean = false,
    /** 0 = Off, 1 = Date, 2 = Battery %, 3 = Steps, 4 = Weather, 5 = Day. */
    val topLeftSlot: Int = 1,
    val topRightSlot: Int = 2,
    /** 0 = Off, 1 = Date, 2 = Steps + Weather, 3 = Battery Bar, 4 = Audio Visualizer. */
    val bottomSlot: Int = 2,
    val showBorder: Boolean = false,
    val invertDisplay: Boolean = false,
) {
    fun encode(): ByteArray = LayoutBinary.encode(this)
}

object LayoutBinary {
    const val SIZE = 32
    const val SIZE_V1 = 16
    const val MAGIC_0 = 'Q'.code.toByte()
    const val MAGIC_1 = 'X'.code.toByte()
    const val VERSION = 2
    const val VERSION_V1 = 1

    // v1 widget flags (byte 3 in v1, mirrored at byte 16 in v2).
    private const val FLAG_TIME = 0x01
    private const val FLAG_WEATHER = 0x02
    private const val FLAG_STEPS = 0x04
    private const val FLAG_BATTERY = 0x08
    private const val FLAG_TIMER = 0x10
    private const val FLAG_BACKGROUND = 0x20
    private const val FLAG_24H = 0x40
    private const val FLAG_BURN_IN = 0x80

    // v2 flags2 (byte 3).
    private const val FLAG2_24H = 0x01
    private const val FLAG2_SECONDS = 0x02
    private const val FLAG2_BORDER = 0x04
    private const val FLAG2_INVERT = 0x08
    private const val FLAG2_BURN_IN = 0x10

    fun encode(spec: LayoutSpec): ByteArray {
        val out = ByteArray(SIZE)
        out[0] = MAGIC_0
        out[1] = MAGIC_1
        out[2] = VERSION.toByte()
        var flags2 = 0
        if (spec.use24Hour) flags2 = flags2 or FLAG2_24H
        if (spec.showSeconds) flags2 = flags2 or FLAG2_SECONDS
        if (spec.showBorder) flags2 = flags2 or FLAG2_BORDER
        if (spec.invertDisplay) flags2 = flags2 or FLAG2_INVERT
        if (spec.burnInShift) flags2 = flags2 or FLAG2_BURN_IN
        out[3] = flags2.toByte()
        out[4] = spec.fontId.coerceIn(0, 3).toByte()
        out[5] = spec.timerMinutes.coerceIn(1, 120).toByte()
        out[6] = spec.tintId.coerceIn(0, 2).toByte()
        out[7] = spec.contrast.coerceIn(0, 255).toByte()
        out[8] = spec.weatherIcon.coerceIn(0, 7).toByte()
        out[9] = spec.faceMode.coerceIn(0, 3).toByte()
        out[10] = spec.clockStyle.coerceIn(0, 4).toByte()
        out[11] = spec.topLeftSlot.coerceIn(0, 5).toByte()
        out[12] = spec.topRightSlot.coerceIn(0, 5).toByte()
        out[13] = spec.bottomSlot.coerceIn(0, 4).toByte()
        var flags = 0
        if (spec.showTime) flags = flags or FLAG_TIME
        if (spec.showWeather) flags = flags or FLAG_WEATHER
        if (spec.showSteps) flags = flags or FLAG_STEPS
        if (spec.showBattery) flags = flags or FLAG_BATTERY
        if (spec.showTimer) flags = flags or FLAG_TIMER
        if (spec.showBackground) flags = flags or FLAG_BACKGROUND
        if (spec.use24Hour) flags = flags or FLAG_24H
        if (spec.burnInShift) flags = flags or FLAG_BURN_IN
        out[16] = flags.toByte()
        return out
    }

    fun decode(bytes: ByteArray): LayoutSpec {
        require(bytes.size >= SIZE_V1) { "layout.bin must be at least $SIZE_V1 bytes" }
        require(bytes[0] == MAGIC_0 && bytes[1] == MAGIC_1) { "Bad layout magic" }
        return when (bytes[2].toInt()) {
            VERSION -> decodeV2(bytes)
            VERSION_V1 -> decodeV1(bytes)
            else -> throw IllegalArgumentException("Unsupported layout version ${bytes[2]}")
        }
    }

    private fun decodeV2(bytes: ByteArray): LayoutSpec {
        require(bytes.size >= SIZE) { "layout v2 must be $SIZE bytes" }
        val flags2 = bytes[3].toInt() and 0xFF
        val flags = bytes[16].toInt() and 0xFF
        return LayoutSpec(
            showTime = flags and FLAG_TIME != 0,
            showWeather = flags and FLAG_WEATHER != 0,
            showSteps = flags and FLAG_STEPS != 0,
            showBattery = flags and FLAG_BATTERY != 0,
            showTimer = flags and FLAG_TIMER != 0,
            showBackground = flags and FLAG_BACKGROUND != 0,
            use24Hour = flags2 and FLAG2_24H != 0,
            burnInShift = flags2 and FLAG2_BURN_IN != 0,
            fontId = bytes[4].toInt() and 0xFF,
            timerMinutes = bytes[5].toInt() and 0xFF,
            tintId = bytes[6].toInt() and 0xFF,
            contrast = bytes[7].toInt() and 0xFF,
            weatherIcon = bytes[8].toInt() and 0xFF,
            faceMode = (bytes[9].toInt() and 0xFF).coerceIn(0, 3),
            clockStyle = (bytes[10].toInt() and 0xFF).coerceIn(0, 4),
            showSeconds = flags2 and FLAG2_SECONDS != 0,
            topLeftSlot = (bytes[11].toInt() and 0xFF).coerceIn(0, 5),
            topRightSlot = (bytes[12].toInt() and 0xFF).coerceIn(0, 5),
            bottomSlot = (bytes[13].toInt() and 0xFF).coerceIn(0, 4),
            showBorder = flags2 and FLAG2_BORDER != 0,
            invertDisplay = flags2 and FLAG2_INVERT != 0,
        )
    }

    private fun decodeV1(bytes: ByteArray): LayoutSpec {
        val flags = bytes[3].toInt() and 0xFF
        val showTime = flags and FLAG_TIME != 0
        val showWeather = flags and FLAG_WEATHER != 0
        val showSteps = flags and FLAG_STEPS != 0
        val showBattery = flags and FLAG_BATTERY != 0
        return LayoutSpec(
            showTime = showTime,
            showWeather = showWeather,
            showSteps = showSteps,
            showBattery = showBattery,
            showTimer = flags and FLAG_TIMER != 0,
            showBackground = flags and FLAG_BACKGROUND != 0,
            use24Hour = flags and FLAG_24H != 0,
            burnInShift = flags and FLAG_BURN_IN != 0,
            fontId = bytes[4].toInt() and 0xFF,
            timerMinutes = bytes[5].toInt() and 0xFF,
            tintId = bytes[6].toInt() and 0xFF,
            contrast = bytes[7].toInt() and 0xFF,
            weatherIcon = bytes[8].toInt() and 0xFF,
            faceMode = 0,
            clockStyle = if (showTime) 0 else 4,
            showSeconds = false,
            topLeftSlot = 1,
            topRightSlot = if (showBattery) 2 else 0,
            bottomSlot = if (showSteps || showWeather) 2 else 0,
            showBorder = false,
            invertDisplay = false,
        )
    }

    fun sizeOf(): Int = SIZE
}

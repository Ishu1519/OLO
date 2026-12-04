package com.qux.olo.core.oled

/**
 * Compact 16-byte modular face layout. The ESP-12 stores this as /layout.bin.
 *
 * [0..1] magic "QX", [2] version, [3] flags, [4] font id, [5] timer minutes,
 * [6] tint id, [7] contrast, [8] weather icon, [9..15] reserved.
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
) {
    fun encode(): ByteArray = LayoutBinary.encode(this)
}

object LayoutBinary {
    const val SIZE = 16
    const val MAGIC_0 = 'Q'.code.toByte()
    const val MAGIC_1 = 'X'.code.toByte()
    const val VERSION = 1

    private const val FLAG_TIME = 0x01
    private const val FLAG_WEATHER = 0x02
    private const val FLAG_STEPS = 0x04
    private const val FLAG_BATTERY = 0x08
    private const val FLAG_TIMER = 0x10
    private const val FLAG_BACKGROUND = 0x20
    private const val FLAG_24H = 0x40
    private const val FLAG_BURN_IN = 0x80

    fun encode(spec: LayoutSpec): ByteArray {
        val out = ByteArray(SIZE)
        out[0] = MAGIC_0
        out[1] = MAGIC_1
        out[2] = VERSION.toByte()
        var flags = 0
        if (spec.showTime) flags = flags or FLAG_TIME
        if (spec.showWeather) flags = flags or FLAG_WEATHER
        if (spec.showSteps) flags = flags or FLAG_STEPS
        if (spec.showBattery) flags = flags or FLAG_BATTERY
        if (spec.showTimer) flags = flags or FLAG_TIMER
        if (spec.showBackground) flags = flags or FLAG_BACKGROUND
        if (spec.use24Hour) flags = flags or FLAG_24H
        if (spec.burnInShift) flags = flags or FLAG_BURN_IN
        out[3] = flags.toByte()
        out[4] = spec.fontId.coerceIn(0, 3).toByte()
        out[5] = spec.timerMinutes.coerceIn(1, 120).toByte()
        out[6] = spec.tintId.coerceIn(0, 2).toByte()
        out[7] = spec.contrast.coerceIn(0, 255).toByte()
        out[8] = spec.weatherIcon.coerceIn(0, 7).toByte()
        return out
    }

    fun decode(bytes: ByteArray): LayoutSpec {
        require(bytes.size >= SIZE) { "layout.bin must be $SIZE bytes" }
        require(bytes[0] == MAGIC_0 && bytes[1] == MAGIC_1) { "Bad layout magic" }
        require(bytes[2].toInt() == VERSION) { "Unsupported layout version ${bytes[2]}" }
        val flags = bytes[3].toInt() and 0xFF
        return LayoutSpec(
            showTime = flags and FLAG_TIME != 0,
            showWeather = flags and FLAG_WEATHER != 0,
            showSteps = flags and FLAG_STEPS != 0,
            showBattery = flags and FLAG_BATTERY != 0,
            showTimer = flags and FLAG_TIMER != 0,
            showBackground = flags and FLAG_BACKGROUND != 0,
            use24Hour = flags and FLAG_24H != 0,
            burnInShift = flags and FLAG_BURN_IN != 0,
            fontId = bytes[4].toInt() and 0xFF,
            timerMinutes = bytes[5].toInt() and 0xFF,
            tintId = bytes[6].toInt() and 0xFF,
            contrast = bytes[7].toInt() and 0xFF,
            weatherIcon = bytes[8].toInt() and 0xFF,
        )
    }

    fun sizeOf(): Int = SIZE
}

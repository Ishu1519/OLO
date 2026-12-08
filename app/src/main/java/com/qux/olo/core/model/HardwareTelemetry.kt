package com.qux.olo.core.model

/** A decoded 6-byte `0x03` telemetry datagram from OLO. */
data class HardwareTelemetry(
    val event: Int,
    val clickCount: Int,
    val holdMs: Int,
    val shakeLevel: Int,
) {
    /** 1x -> 0, 2x -> 1, 3x/4x -> 2, 5x+ -> 3 (matches OloConfig action slots). */
    val actionIndex: Int
        get() = when {
            clickCount <= 1 -> 0
            clickCount == 2 -> 1
            clickCount <= 4 -> 2
            else -> 3
        }

    val gesture: LiveButtonGesture
        get() = when {
            event == EVENT_HOLD -> LiveButtonGesture.HOLD
            event == EVENT_SHAKE -> LiveButtonGesture.SHAKE
            event == EVENT_OTA -> LiveButtonGesture.OTA
            event == EVENT_GAME -> LiveButtonGesture.GAME
            event == EVENT_EMO -> LiveButtonGesture.EMO
            clickCount <= 1 -> LiveButtonGesture.CLICK_1X
            clickCount == 2 -> LiveButtonGesture.CLICK_2X
            clickCount <= 4 -> LiveButtonGesture.CLICK_3X
            else -> LiveButtonGesture.CLICK_5X
        }

    /** Game id for [EVENT_GAME] packets (0..4). */
    val gameId: Int
        get() = clickCount

    /** One of the `GAME_*` codes for [EVENT_GAME] packets. */
    val gameEvent: Int
        get() = holdMs and 0xFF

    /** 1 happy, 2 startled, 3 dizzy for [EVENT_EMO] packets. */
    val emoMood: Int
        get() = clickCount

    companion object {
        const val EVENT_CLICK = 1
        const val EVENT_HOLD = 2
        const val EVENT_SHAKE = 3
        const val EVENT_OTA = 4
        const val EVENT_BOOT = 5
        const val EVENT_GAME = 6
        const val EVENT_EMO = 7

        const val GAME_START = 1
        const val GAME_ACTION = 2
        const val GAME_SCORE = 3
        const val GAME_OVER = 4
        const val GAME_EXIT = 5

        const val OPCODE = 0x03
        const val PACKET_SIZE = 6

        /**
         * Parses `[0x03, event, clicks, holdLo, holdHi, shakeLevel]`.
         * Returns null for live frames (0x01/0x02), short packets or bad opcodes.
         */
        fun parse(bytes: ByteArray, length: Int = bytes.size): HardwareTelemetry? {
            if (length < PACKET_SIZE || bytes.size < PACKET_SIZE) return null
            if ((bytes[0].toInt() and 0xFF) != OPCODE) return null
            val hold = (bytes[3].toInt() and 0xFF) or ((bytes[4].toInt() and 0xFF) shl 8)
            return HardwareTelemetry(
                event = bytes[1].toInt() and 0xFF,
                clickCount = bytes[2].toInt() and 0xFF,
                holdMs = hold,
                shakeLevel = bytes[5].toInt() and 0xFF,
            )
        }
    }
}

enum class LiveButtonGesture(val label: String) {
    CLICK_1X("1x"),
    CLICK_2X("2x"),
    CLICK_3X("3x"),
    CLICK_5X("5x"),
    HOLD("hold"),
    SHAKE("shake"),
    OTA("ota"),
    GAME("game"),
    EMO("emo"),
}

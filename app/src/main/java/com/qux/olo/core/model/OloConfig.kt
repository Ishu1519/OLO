package com.qux.olo.core.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Persistent device configuration mirrored from OLO `/config.bin`.
 *
 * The firmware stores this as a packed binary struct and exposes it as JSON on
 * `GET /config` / `POST /config`. Action ids are intentionally plain integers so
 * the exact same contract is valid on both sides of the wire.
 */
data class OloConfig(
    val clickWindowMs: Int = DEFAULT_CLICK_WINDOW_MS,
    val holdMs: Int = DEFAULT_HOLD_MS,
    /** Mappings for 1x, 2x, 3x, 5x clicks while Wi-Fi is OFF. */
    val offlineActions: List<Int> = DEFAULT_OFFLINE_ACTIONS,
    /** Mappings for 1x, 2x, 3x, 5x clicks while Wi-Fi is ON. */
    val onlineActions: List<Int> = DEFAULT_ONLINE_ACTIONS,
    /** Ringing call: 1x answers, 2x declines automatically. */
    val autoCallButton: Boolean = true,
    /** Default OFF so a floating/uninstalled GPIO12 never false-triggers. */
    val shakeEnabled: Boolean = false,
    /** 0 = Low (8 pulses), 1 = Medium (5), 2 = High (3). */
    val shakeSensitivity: Int = 1,
    /** 0 = EmoReactOnly, 1 = SwitchFace, 2 = NextAnim, 3 = Off. */
    val shakeAction: Int = 0,
    // Main-face customization (mirrored in /layout.bin v2; persisted on OLO).
    /** 0 = Custom Watch, 1 = Emo Robot, 2 = Saved Animation, 3 = Clean Minimal Clock. */
    val faceMode: Int = 0,
    /** 0 = Big Digital, 1 = Center Minimal, 2 = Split Time+Date, 3 = Analog Dial, 4 = Hidden. */
    val clockStyle: Int = 0,
    val use24h: Boolean = true,
    val showSeconds: Boolean = false,
    /** 0 = Off, 1 = Date, 2 = Battery %, 3 = Steps, 4 = Weather, 5 = Day. */
    val topLeftSlot: Int = 1,
    val topRightSlot: Int = 2,
    /** 0 = Off, 1 = Date, 2 = Steps + Weather, 3 = Battery Bar, 4 = Audio Visualizer. */
    val bottomSlot: Int = 2,
    val showBorder: Boolean = false,
    val invertDisplay: Boolean = false,
    val burnInShift: Boolean = false,
) {
    fun sanitized(): OloConfig = copy(
        clickWindowMs = clickWindowMs.coerceIn(MIN_CLICK_WINDOW_MS, MAX_CLICK_WINDOW_MS),
        holdMs = holdMs.coerceIn(MIN_HOLD_MS, MAX_HOLD_MS),
        offlineActions = normalizeActions(offlineActions, MAX_OFFLINE_ACTION, DEFAULT_OFFLINE_ACTIONS),
        onlineActions = normalizeActions(onlineActions, MAX_ONLINE_ACTION, DEFAULT_ONLINE_ACTIONS),
        shakeSensitivity = shakeSensitivity.coerceIn(0, 2),
        shakeAction = shakeAction.coerceIn(0, 3),
        faceMode = faceMode.coerceIn(0, 3),
        clockStyle = clockStyle.coerceIn(0, 4),
        topLeftSlot = topLeftSlot.coerceIn(0, 5),
        topRightSlot = topRightSlot.coerceIn(0, 5),
        bottomSlot = bottomSlot.coerceIn(0, 4),
    )

    /** Compact JSON accepted by the firmware's key scanner. */
    fun toJson(): String = buildString {
        append('{')
        append("\"clickWindowMs\":").append(clickWindowMs)
        append(",\"holdMs\":").append(holdMs)
        append(",\"offlineActions\":").append(offlineActions.joinToString(",", "[", "]"))
        append(",\"onlineActions\":").append(onlineActions.joinToString(",", "[", "]"))
        append(",\"autoCallButton\":").append(if (autoCallButton) 1 else 0)
        append(",\"shakeEnabled\":").append(if (shakeEnabled) 1 else 0)
        append(",\"shakeSensitivity\":").append(shakeSensitivity)
        append(",\"shakeAction\":").append(shakeAction)
        append(",\"faceMode\":").append(faceMode)
        append(",\"clockStyle\":").append(clockStyle)
        append(",\"use24h\":").append(if (use24h) 1 else 0)
        append(",\"showSeconds\":").append(if (showSeconds) 1 else 0)
        append(",\"topLeftSlot\":").append(topLeftSlot)
        append(",\"topRightSlot\":").append(topRightSlot)
        append(",\"bottomSlot\":").append(bottomSlot)
        append(",\"showBorder\":").append(if (showBorder) 1 else 0)
        append(",\"invertDisplay\":").append(if (invertDisplay) 1 else 0)
        append(",\"burnInShift\":").append(if (burnInShift) 1 else 0)
        append('}')
    }

    companion object {
        const val MIN_CLICK_WINDOW_MS = 180
        const val MAX_CLICK_WINDOW_MS = 600
        const val DEFAULT_CLICK_WINDOW_MS = 320
        const val MIN_HOLD_MS = 600
        const val MAX_HOLD_MS = 3000
        const val DEFAULT_HOLD_MS = 1200

        const val MAX_OFFLINE_ACTION = 6
        const val MAX_ONLINE_ACTION = 7

        val DEFAULT_OFFLINE_ACTIONS = listOf(1, 2, 3, 6) // NextFace, NextAnim, Invert, EmoHappy
        val DEFAULT_ONLINE_ACTIONS = listOf(1, 2, 3, 7)  // PlayPause, Next, Prev, DismissAlert

        fun fromJson(text: String): OloConfig? {
            val obj = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null

            fun int(key: String, fallback: Int): Int =
                obj[key]?.jsonPrimitive?.intOrNull ?: fallback

            fun bool(key: String, fallback: Boolean): Boolean {
                val primitive = obj[key]?.jsonPrimitive ?: return fallback
                primitive.intOrNull?.let { return it != 0 }
                primitive.booleanOrNull?.let { return it }
                return fallback
            }

            fun actions(key: String, fallback: List<Int>): List<Int> {
                val array = obj[key]?.let { runCatching { it.jsonArray }.getOrNull() } ?: return fallback
                val values = array.mapNotNull { it.jsonPrimitive.intOrNull }
                return if (values.isEmpty()) fallback else values
            }

            return OloConfig(
                clickWindowMs = int("clickWindowMs", DEFAULT_CLICK_WINDOW_MS),
                holdMs = int("holdMs", DEFAULT_HOLD_MS),
                offlineActions = actions("offlineActions", DEFAULT_OFFLINE_ACTIONS),
                onlineActions = actions("onlineActions", DEFAULT_ONLINE_ACTIONS),
                autoCallButton = bool("autoCallButton", true),
                shakeEnabled = bool("shakeEnabled", false),
                shakeSensitivity = int("shakeSensitivity", 1),
                shakeAction = int("shakeAction", 0),
                faceMode = int("faceMode", 0),
                clockStyle = int("clockStyle", 0),
                use24h = bool("use24h", true),
                showSeconds = bool("showSeconds", false),
                topLeftSlot = int("topLeftSlot", 1),
                topRightSlot = int("topRightSlot", 2),
                bottomSlot = int("bottomSlot", 2),
                showBorder = bool("showBorder", false),
                invertDisplay = bool("invertDisplay", false),
                burnInShift = bool("burnInShift", false),
            ).sanitized()
        }

        private fun normalizeActions(
            values: List<Int>,
            maxAction: Int,
            fallback: List<Int>,
        ): List<Int> {
            val clean = values.take(4).map { it.coerceIn(0, maxAction) }
            return if (clean.size == 4) clean else fallback
        }
    }
}

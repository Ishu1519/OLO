package com.qux.olo.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OloConfigTest {

    @Test
    fun `defaults are already sanitized`() {
        val config = OloConfig().sanitized()
        assertEquals(320, config.clickWindowMs)
        assertEquals(1200, config.holdMs)
        assertEquals(4, config.offlineActions.size)
        assertEquals(4, config.onlineActions.size)
        assertTrue(config.autoCallButton)
        assertFalse(config.shakeEnabled)
    }

    @Test
    fun `sanitize clamps timing and action ranges`() {
        val config = OloConfig(
            clickWindowMs = 5,
            holdMs = 99_999,
            offlineActions = listOf(9, -1, 3, 6),
            onlineActions = listOf(1, 2),
            shakeSensitivity = 9,
            shakeAction = -3,
        ).sanitized()

        assertEquals(OloConfig.MIN_CLICK_WINDOW_MS, config.clickWindowMs)
        assertEquals(OloConfig.MAX_HOLD_MS, config.holdMs)
        assertEquals(listOf(6, 0, 3, 6), config.offlineActions)
        assertEquals(OloConfig.DEFAULT_ONLINE_ACTIONS, config.onlineActions)
        assertEquals(2, config.shakeSensitivity)
        assertEquals(0, config.shakeAction)
    }

    @Test
    fun `json round trip preserves every field`() {
        val original = OloConfig(
            clickWindowMs = 480,
            holdMs = 2200,
            offlineActions = listOf(4, 5, 6, 0),
            onlineActions = listOf(4, 5, 6, 7),
            autoCallButton = false,
            shakeEnabled = true,
            shakeSensitivity = 2,
            shakeAction = 3,
            faceMode = 3,
            clockStyle = 3,
            use24h = false,
            showSeconds = true,
            topLeftSlot = 5,
            topRightSlot = 0,
            bottomSlot = 4,
            showBorder = true,
            invertDisplay = true,
            burnInShift = true,
        )
        val parsed = OloConfig.fromJson(original.toJson())
        assertEquals(original, parsed)
    }

    @Test
    fun `parses firmware style 0 and 1 booleans`() {
        val parsed = OloConfig.fromJson(
            """{"clickWindowMs":250,"holdMs":900,"offlineActions":[1,2,3,6],
               "onlineActions":[1,2,3,7],"autoCallButton":0,"shakeEnabled":1,
               "shakeSensitivity":2,"shakeAction":1}"""
        )
        assertNotNull(parsed)
        requireNotNull(parsed)
        assertEquals(250, parsed.clickWindowMs)
        assertEquals(900, parsed.holdMs)
        assertFalse(parsed.autoCallButton)
        assertTrue(parsed.shakeEnabled)
        assertEquals(1, parsed.shakeAction)
    }

    @Test
    fun `rejects malformed json`() {
        assertNull(OloConfig.fromJson("not json"))
    }

    @Test
    fun `telemetry parses click hold and shake packets`() {
        val click = HardwareTelemetry.parse(
            byteArrayOf(0x03, 1, 5, 0, 0, 0)
        )
        assertNotNull(click)
        requireNotNull(click)
        assertEquals(HardwareTelemetry.EVENT_CLICK, click.event)
        assertEquals(5, click.clickCount)
        assertEquals(3, click.actionIndex)
        assertEquals(LiveButtonGesture.CLICK_5X, click.gesture)

        val hold = HardwareTelemetry.parse(
            byteArrayOf(0x03, 2, 0, 0x2C, 0x01, 0) // 300 ms little-endian
        )
        requireNotNull(hold)
        assertEquals(300, hold.holdMs)
        assertEquals(LiveButtonGesture.HOLD, hold.gesture)

        val shake = HardwareTelemetry.parse(byteArrayOf(0x03, 3, 0, 0, 0, 3))
        requireNotNull(shake)
        assertEquals(3, shake.shakeLevel)
        assertEquals(LiveButtonGesture.SHAKE, shake.gesture)
    }

    @Test
    fun `telemetry rejects live frames and short packets`() {
        assertNull(HardwareTelemetry.parse(byteArrayOf(0x01, 0, 0, 0, 0, 0)))
        assertNull(HardwareTelemetry.parse(byteArrayOf(0x03, 1)))
    }

    @Test
    fun `scores parse and expose per game values`() {
        val scores = OloGameScores.fromJson(
            """{"dino":12,"flappy":7,"dice":6,"reflex":210,"shake":44}"""
        )
        assertNotNull(scores)
        requireNotNull(scores)
        assertEquals(12, scores.highScore(OloGameScores.GAME_DINO))
        assertEquals(210, scores.highScore(OloGameScores.GAME_REFLEX))
        assertEquals(6, scores.withHighScore(OloGameScores.GAME_DICE, 6).dice)
    }
}

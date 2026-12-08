package com.qux.olo.core.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * High scores mirrored from OLO `/scores.bin` via `GET /scores`.
 *
 * Games: 0 Cyber Dino, 1 Flappy OLO, 2 Shake Dice, 3 Reflex Sprint (ms),
 * 4 Shake Meter. Reflex stores milliseconds, so lower is better.
 */
data class OloGameScores(
    val dino: Int = 0,
    val flappy: Int = 0,
    val dice: Int = 0,
    val reflexMs: Int = 0,
    val shake: Int = 0,
) {
    fun highScore(gameId: Int): Int = when (gameId) {
        GAME_DINO -> dino
        GAME_FLAPPY -> flappy
        GAME_DICE -> dice
        GAME_REFLEX -> reflexMs
        GAME_SHAKE -> shake
        else -> 0
    }

    fun withHighScore(gameId: Int, value: Int): OloGameScores = when (gameId) {
        GAME_DINO -> copy(dino = value)
        GAME_FLAPPY -> copy(flappy = value)
        GAME_DICE -> copy(dice = value)
        GAME_REFLEX -> copy(reflexMs = value)
        GAME_SHAKE -> copy(shake = value)
        else -> this
    }

    fun toJson(): String =
        "{\"dino\":$dino,\"flappy\":$flappy,\"dice\":$dice,\"reflex\":$reflexMs,\"shake\":$shake}"

    companion object {
        const val GAME_DINO = 0
        const val GAME_FLAPPY = 1
        const val GAME_DICE = 2
        const val GAME_REFLEX = 3
        const val GAME_SHAKE = 4

        val GAME_NAMES = listOf("Cyber Dino", "Flappy OLO", "Shake Dice", "Reflex Sprint", "Shake Meter")

        fun fromJson(text: String): OloGameScores? {
            val obj = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
            fun int(key: String): Int = obj[key]?.jsonPrimitive?.intOrNull ?: 0
            return OloGameScores(
                dino = int("dino"),
                flappy = int("flappy"),
                dice = int("dice"),
                reflexMs = int("reflex"),
                shake = int("shake"),
            )
        }
    }
}

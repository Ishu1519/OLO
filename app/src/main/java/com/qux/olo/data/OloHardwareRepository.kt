package com.qux.olo.data

import kotlinx.coroutines.flow.StateFlow
import com.qux.olo.core.model.OloConfig
import com.qux.olo.core.model.OloGameScores

/**
 * The single hardware contract used by the UI. Every call goes to a real
 * OLO over Wi-Fi; there is no simulated transport.
 */
interface OloHardwareRepository {
    val connection: StateFlow<DeviceConnection>

    suspend fun connect(ip: String, ssid: String = "", password: String = ""): Result<Unit>
    suspend fun disconnect()
    suspend fun sync(payload: SyncPayload): Result<Unit>
    suspend fun uploadAnimation(name: String, data: ByteArray): Result<Unit>
    suspend fun pushLayout(data: ByteArray): Result<Unit>
    suspend fun fetchStatus(): Result<DeviceStatus>
    suspend fun flashFirmware(data: ByteArray, onProgress: (Float) -> Unit): Result<Unit>

    // v2.0.0 device config, high scores and offline games.
    suspend fun fetchConfig(): Result<OloConfig>
    suspend fun pushConfig(config: OloConfig): Result<Unit>
    suspend fun fetchScores(): Result<OloGameScores>
    suspend fun launchGame(gameId: Int): Result<Unit>

    /** Enqueues one 1,024-byte SSD1306 frame for the UDP live streamer. */
    fun streamFrame(frame: ByteArray, overlay: Boolean = false)
    fun stopStreaming()
}

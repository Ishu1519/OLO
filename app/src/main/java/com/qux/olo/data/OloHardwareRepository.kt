package com.qux.olo.data

import kotlinx.coroutines.flow.StateFlow

/**
 * The single hardware contract used by the UI. The same ViewModel drives the
 * in-process simulator and a real ESP-12 without changing any screen code.
 */
interface OloHardwareRepository {
    val connection: StateFlow<DeviceConnection>
    val isDemo: Boolean

    suspend fun connect(ip: String, ssid: String = "", password: String = ""): Result<Unit>
    suspend fun disconnect()
    suspend fun sync(payload: SyncPayload): Result<Unit>
    suspend fun uploadAnimation(name: String, data: ByteArray): Result<Unit>
    suspend fun pushLayout(data: ByteArray): Result<Unit>
    suspend fun fetchStatus(): Result<DeviceStatus>
    suspend fun flashFirmware(data: ByteArray, onProgress: (Float) -> Unit): Result<Unit>

    /** Enqueues one 1,024-byte SSD1306 frame for the UDP live streamer. */
    fun streamFrame(frame: ByteArray, overlay: Boolean = false)
    fun stopStreaming()
}

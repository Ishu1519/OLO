package com.qux.olo.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Fully functional in-process ESP-12. Every network call resolves with realistic
 * latency, storage numbers, progress callbacks and frame capture, so Demo Mode
 * exercises the exact same ViewModel paths as real hardware.
 */
class SimulatedOloRepository : OloHardwareRepository {
    private val _connection = MutableStateFlow(
        DeviceConnection(
            demo = true,
            connected = true,
            ip = "192.168.4.1",
            ssid = "OLO-ESP12",
            firmware = "OLO-FW 1.4.2",
            rssi = -42,
        )
    )
    override val connection: StateFlow<DeviceConnection> = _connection.asStateFlow()
    override val isDemo: Boolean = true

    private val files = mutableListOf<String>()
    private var activeFace = "dashboard"
    private var uploadedBytes = 0L

    @Volatile
    var lastFrame: ByteArray? = null
        private set

    @Volatile
    var lastOverlay: Boolean = false
        private set

    @Volatile
    var framesSent: Long = 0
        private set

    override suspend fun connect(ip: String, ssid: String, password: String): Result<Unit> {
        delay(320)
        _connection.update {
            it.copy(connected = true, connecting = false, ip = ip.ifBlank { "192.168.4.1" }, ssid = ssid.ifBlank { "OLO-ESP12" }, error = null)
        }
        return Result.success(Unit)
    }

    override suspend fun disconnect() {
        delay(120)
        _connection.update { it.copy(connected = false, error = null) }
    }

    override suspend fun sync(payload: SyncPayload): Result<Unit> {
        delay(220)
        _connection.update { it.copy(lastSyncEpochSec = payload.epochSec, error = null) }
        return Result.success(Unit)
    }

    override suspend fun uploadAnimation(name: String, data: ByteArray): Result<Unit> {
        delay(300)
        files.remove(name)
        files.add(name)
        uploadedBytes += data.size
        activeFace = name
        return Result.success(Unit)
    }

    override suspend fun pushLayout(data: ByteArray): Result<Unit> {
        delay(180)
        activeFace = "custom"
        return Result.success(Unit)
    }

    override suspend fun fetchStatus(): Result<DeviceStatus> {
        delay(160)
        val free = (3_000_000L - 1_150_000L - uploadedBytes).coerceAtLeast(0)
        return Result.success(
            DeviceStatus(
                freeBytes = free,
                totalBytes = 3_000_000L,
                activeFace = activeFace,
                files = files.toList(),
                firmware = _connection.value.firmware.removePrefix("OLO-FW "),
                ip = _connection.value.ip,
            )
        )
    }

    override suspend fun flashFirmware(data: ByteArray, onProgress: (Float) -> Unit): Result<Unit> {
        for (i in 0..100 step 2) {
            onProgress(i / 100f)
            delay(45)
        }
        onProgress(1f)
        _connection.update { it.copy(firmware = "OLO-FW 2.0.1") }
        return Result.success(Unit)
    }

    override fun streamFrame(frame: ByteArray, overlay: Boolean) {
        lastFrame = frame.copyOf()
        lastOverlay = overlay
        framesSent++
    }

    override fun stopStreaming() {
        lastFrame = null
    }
}

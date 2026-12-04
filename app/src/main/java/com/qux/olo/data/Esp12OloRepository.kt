package com.qux.olo.data

import android.content.Context
import com.qux.olo.data.network.NetworkRouter
import com.qux.olo.data.network.OloCastBus
import com.qux.olo.data.network.OloDeviceClient
import com.qux.olo.data.network.defaultDeviceClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Real ESP-12 transport: HTTP control plane over NetworkRouter's bound client
 * + UDP :4210 live stream. Includes a 2-second auto-discovery probe that
 * switches from Offline to Connected the instant 192.168.4.1 replies to
 * GET /status — no manual toggling required.
 */
class Esp12OloRepository(
    private val context: Context,
    private val networkRouter: NetworkRouter,
) : OloHardwareRepository {
    private val client: OloDeviceClient by lazy {
        networkRouter.espClient()?.let { OloDeviceClient(it) } ?: defaultDeviceClient()
    }

    private val _connection = MutableStateFlow(
        DeviceConnection(
            demo = false,
            connected = false,
            ip = "192.168.4.1",
            ssid = "OLO-ESP12",
            firmware = "unknown",
            rssi = -60,
        )
    )
    override val connection: StateFlow<DeviceConnection> = _connection.asStateFlow()
    override val isDemo: Boolean = false

    override suspend fun connect(ip: String, ssid: String, password: String): Result<Unit> {
        val clean = ip.ifBlank { "192.168.4.1" }
        _connection.update { it.copy(connecting = true, ip = clean, ssid = ssid, error = null) }
        val result = client.fetchStatus(clean)
        return result.fold(
            onSuccess = { status ->
                _connection.update {
                    it.copy(
                        connected = true,
                        connecting = false,
                        ip = status.ip.ifBlank { clean },
                        firmware = if (status.firmware.startsWith("OLO")) status.firmware else "OLO-FW ${status.firmware}",
                        error = null,
                    )
                }
                Result.success(Unit)
            },
            onFailure = { error ->
                _connection.update {
                    it.copy(connected = false, connecting = false, error = error.message ?: "Connection failed")
                }
                Result.failure(error)
            },
        )
    }

    override suspend fun disconnect() {
        OloCastBus.stop()
        _connection.update { it.copy(connected = false, connecting = false, error = null) }
    }

    override suspend fun sync(payload: SyncPayload): Result<Unit> {
        val ip = _connection.value.ip
        val result = client.sync(ip, payload)
        result.onSuccess {
            _connection.update { it.copy(lastSyncEpochSec = payload.epochSec, error = null) }
        }.onFailure { error ->
            _connection.update { it.copy(error = error.message) }
        }
        return result
    }

    override suspend fun uploadAnimation(name: String, data: ByteArray): Result<Unit> =
        client.uploadAnimation(_connection.value.ip, name, data)

    override suspend fun pushLayout(data: ByteArray): Result<Unit> =
        client.pushLayout(_connection.value.ip, data)

    override suspend fun fetchStatus(): Result<DeviceStatus> {
        val result = client.fetchStatus(_connection.value.ip)
        result.onSuccess { status ->
            _connection.update {
                it.copy(
                    connected = true,
                    firmware = if (status.firmware.startsWith("OLO")) status.firmware else "OLO-FW ${status.firmware}",
                    error = null,
                )
            }
        }
        return result
    }

    override suspend fun flashFirmware(data: ByteArray, onProgress: (Float) -> Unit): Result<Unit> =
        client.flashFirmware(_connection.value.ip, data, onProgress)

    override fun streamFrame(frame: ByteArray, overlay: Boolean) {
        if (!_connection.value.connected) return
        OloCastBus.networkRouter = networkRouter
        OloCastBus.start()
        OloCastBus.update(frame, overlay)
    }

    override fun stopStreaming() {
        OloCastBus.stop()
    }
}

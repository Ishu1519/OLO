package com.qux.olo.data.network

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * UDP :4210 live streamer that routes through [NetworkRouter.sendEspUdp].
 *
 * Each datagram is 1,025 bytes: byte 0 is 0x01 (live frame) or 0x02
 * (five-second notification overlay); bytes 1..1024 are the raw SSD1306 frame.
 *
 * The [NetworkRouter] binds the DatagramSocket to the ESP-12 Wi-Fi network,
 * so on Android 15+ packets reach 192.168.4.1 even when 5G cellular is ON.
 * The send loop lives on Dispatchers.IO and never touches the main thread.
 */
class UdpStreamer(
    private val networkRouter: NetworkRouter,
    private val port: Int = 4210,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val latestFrame = AtomicReference<ByteArray?>(null)
    private val overlayActive = AtomicBoolean(false)
    private val _streaming = MutableStateFlow(false)
    private val _lastError = MutableStateFlow<String?>(null)
    private var job: Job? = null

    val streaming: StateFlow<Boolean> = _streaming.asStateFlow()
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    fun start() {
        if (job?.isActive == true) return
        _lastError.value = null
        _streaming.value = true
        job = scope.launch { sendLoop() }
    }

    fun update(frame: ByteArray, overlay: Boolean) {
        if (frame.size < 1024) return
        latestFrame.set(frame.copyOf(1024))
        overlayActive.set(overlay)
    }

    fun stop() {
        job?.cancel()
        job = null
        latestFrame.set(null)
        _streaming.value = false
    }

    fun close() {
        stop()
        scope.cancel()
    }

    private suspend fun sendLoop() {
        while (scope.isActive) {
            val frame = latestFrame.get()
            if (frame != null) {
                val datagram = ByteArray(1025)
                datagram[0] = if (overlayActive.get()) 0x02 else 0x01
                frame.copyInto(datagram, destinationOffset = 1, startIndex = 0, endIndex = 1024)
                try {
                    networkRouter.sendEspUdp(datagram)
                } catch (e: Exception) {
                    _lastError.value = e.message ?: "UDP send failed"
                }
            }
            delay(40L) // capped at 25 FPS
        }
    }
}

/** Process-wide UDP bus shared by the ViewModel and the foreground service. */
object OloCastBus {
    private var streamer: UdpStreamer? = null

    /** Set once from the ViewModel so the foreground service can reuse it. */
    var networkRouter: NetworkRouter? = null

    val streaming: StateFlow<Boolean>
        get() = streamer?.streaming ?: MutableStateFlow(false).asStateFlow()
    val lastError: StateFlow<String?>
        get() = streamer?.lastError ?: MutableStateFlow(null).asStateFlow()

    fun start() {
        val router = networkRouter ?: return
        stop()
        streamer = UdpStreamer(router)
        streamer?.start()
    }

    fun update(frame: ByteArray, overlay: Boolean = false) = streamer?.update(frame, overlay)
    fun stop() = streamer?.stop()
    fun close() = streamer?.close()
}

package com.qux.olo.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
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
import java.io.IOException
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketAddress
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

/**
 * Dual-network router for Android 15+.
 *
 * When the phone is on the ESP-12's no-internet AP (OLO-ESP12 @ 192.168.4.1)
 * while 5G cellular is ON, Android routes all default sockets over 5G so
 * HTTP/UDP packets never reach 192.168.4.1. This class keeps two dedicated
 * Network handles alive simultaneously:
 *
 *   espWifiNetwork   -> TRANSPORT_WIFI (ESP-12 reachable)
 *   internetNetwork  -> NET_CAPABILITY_INTERNET | VALIDATED (5G / home Wi-Fi)
 *
 * Every control-plane call (/sync, /upload, /layout, /status, /ota) and every
 * 1,025-byte UDP datagram goes over espWifiNetwork. LRCLIB and Open-Meteo
 * keep working over internetNetwork at the same time.
 */
class NetworkRouter(
    private val context: Context,
) {
    private val connMgr =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    // ---- Tracked networks ----
    @Volatile
    private var espWifiNetwork: Network? = null
    @Volatile
    private var internetNetwork: Network? = null

    // ---- Dedicated clients ----
    @Volatile
    private var espHttpClient: OkHttpClient? = null
    @Volatile
    private var internetHttpClient: OkHttpClient? = null

    @Volatile
    private var espUdpSocket: DatagramSocket? = null

    // ---- State ----
    private val _espReachable = MutableStateFlow(false)
    val espReachable: StateFlow<Boolean> = _espReachable.asStateFlow()

    private val _espIp = MutableStateFlow<String?>(null)
    val espIp: StateFlow<String?> = _espIp.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var probeJob: Job? = null

    // Default ESP-12 address. Overridden by System screen or auto-discovery.
    var espHost: String = "192.168.4.1"
        private set

    fun init() {
        registerNetworkCallback()
        startEspProbe()
    }

    fun onDestroy() {
        probeJob?.cancel()
        networkCallback?.let { connMgr.unregisterNetworkCallback(it) }
        espUdpSocket?.close()
        scope.cancel()
    }

    // -----------------------------------------------------------------------
    // Network tracking
    // -----------------------------------------------------------------------

    private fun registerNetworkCallback() {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val cap = connMgr.getNetworkCapabilities(network) ?: return
                if (cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                    !cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                ) {
                    // Wi-Fi network without internet = the ESP-12 AP.
                    espWifiNetwork = network
                    espHost = networkToHost(network)
                    rebuildEspClients()
                    openEspUdpSocket(network)
                } else if (cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                ) {
                    internetNetwork = network
                    rebuildInternetClients()
                }
                refreshEspReachable()
            }

            override fun onLost(network: Network) {
                if (espWifiNetwork == network) {
                    espWifiNetwork = null
                    espHttpClient = null
                    closeEspUdpSocket()
                }
                if (internetNetwork == network) {
                    internetNetwork = null
                    internetHttpClient = null
                }
                refreshEspReachable()
            }
        }
        networkCallback = callback

        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        connMgr.registerNetworkCallback(request, callback)

        // Also scan already-available networks (cold start).
        connMgr.allNetworks.orEmpty().forEach { n ->
            val cap = connMgr.getNetworkCapabilities(n) ?: return@forEach
            if (cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                !cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            ) {
                espWifiNetwork = n
                espHost = networkToHost(n)
                rebuildEspClients()
                openEspUdpSocket(n)
            } else if (cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            ) {
                internetNetwork = n
                rebuildInternetClients()
            }
        }
        refreshEspReachable()
    }

    private fun networkToHost(network: Network): String {
        val linkProps = connMgr.getLinkProperties(network) ?: return "192.168.4.1"
        return linkProps.linkAddresses.orEmpty().firstOrNull { it.address.isSiteLocalAddress }
            ?.address
            ?.hostAddress
            ?.let { return it } ?: "192.168.4.1"
    }

    private fun rebuildEspClients() {
        val factory = espWifiNetwork?.socketFactory ?: return
        espHttpClient = OkHttpClient.Builder()
            .socketFactory(factory)
            .dns(Dns.SYSTEM)
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    private fun rebuildInternetClients() {
        val factory = internetNetwork?.socketFactory ?: return
        internetHttpClient = OkHttpClient.Builder()
            .socketFactory(factory)
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    private fun openEspUdpSocket(network: Network) {
        closeEspUdpSocket()
        try {
            val socket = DatagramSocket()
            network.bindSocket(socket)
            espUdpSocket = socket
        } catch (e: Exception) {
            espUdpSocket = null
        }
    }

    private fun closeEspUdpSocket() {
        espUdpSocket?.close()
        espUdpSocket = null
    }

    private fun refreshEspReachable() {
        _espReachable.value = espWifiNetwork != null && espHttpClient != null
    }

    // -----------------------------------------------------------------------
    // Auto-discovery probe: GET /status every 2s on Wi-Fi
    // -----------------------------------------------------------------------

    private fun startEspProbe() {
        probeJob = scope.launch {
            while (isActive) {
                try {
                    if (espWifiNetwork != null && espHttpClient != null) {
                        val host = espHost
                        val request = Request.Builder()
                            .url("http://$host/status")
                            .get()
                            .build()
                        espHttpClient?.newCall(request)?.execute()?.use { response ->
                            if (response.isSuccessful) {
                                _espIp.value = host
                            }
                        }
                    }
                } catch (e: Exception) {
                    // Expected while the ESP-12 is offline / not on Wi-Fi yet.
                }
                delay(2000L)
            }
        }
    }

    // -----------------------------------------------------------------------
    // Public API
    // -----------------------------------------------------------------------

    /** Returns the OkHttpClient bound to the ESP-12 Wi-Fi network, or null. */
    fun espClient(): OkHttpClient? = espHttpClient

    /** Returns the OkHttpClient bound to the internet network, or null. */
    fun internetClient(): OkHttpClient? = internetHttpClient

    /** Sends a 1,025-byte UDP datagram to espHost:4210 over the ESP Wi-Fi. */
    fun sendEspUdp(payload: ByteArray) {
        val socket = espUdpSocket ?: return
        val host = espHost
        try {
            val addr = InetSocketAddress(host, 4210)
            socket.send(java.net.DatagramPacket(payload, payload.size, addr))
        } catch (e: IOException) {
            // Swallow: the ESP may have gone offline.
        }
    }

    /** Closes the ESP UDP socket and releases the ESP network reference. */
    fun releaseEsp() {
        probeJob?.cancel()
        probeJob = null
        closeEspUdpSocket()
        espHttpClient = null
        espWifiNetwork = null
        _espReachable.value = false
    }
}

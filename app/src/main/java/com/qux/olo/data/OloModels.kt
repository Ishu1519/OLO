package com.qux.olo.data

import com.qux.olo.core.oled.AnimFile
import com.qux.olo.core.oled.OledFramebuffer

enum class AppKind(val label: String) {
    WHATSAPP("WhatsApp"),
    INSTAGRAM("Instagram"),
    CALLS("Calls / SMS"),
    OTHER("Notification"),
}

data class MirroredNotification(
    val app: AppKind,
    val sender: String,
    val message: String,
    val timestamp: Long = System.currentTimeMillis(),
    val isTest: Boolean = false,
)

data class BatteryInfo(
    val level: Int = 87,
    val charging: Boolean = false,
)

data class DeviceConnection(
    val demo: Boolean = true,
    val connected: Boolean = true,
    val connecting: Boolean = false,
    val ip: String = "192.168.4.1",
    val ssid: String? = "OLO-ESP12",
    val firmware: String = "OLO-FW 1.4.2",
    val rssi: Int = -42,
    val lastSyncEpochSec: Long? = null,
    val error: String? = null,
)

data class SyncPayload(
    val epochSec: Long,
    val tzOffsetSec: Int,
    val tempC: Int,
    val icon: Int,
    val steps: Int,
    val battery: Int,
    val charging: Boolean,
)

data class DeviceStatus(
    val freeBytes: Long = 0,
    val totalBytes: Long = 3_000_000,
    val activeFace: String = "dashboard",
    val files: List<String> = emptyList(),
    val firmware: String = "1.4.2",
    val ip: String = "192.168.4.1",
)

data class SavedAnimation(
    val id: String,
    val name: String,
    val frames: List<BooleanArray>,
    val fps: Int,
    val flags: Int = AnimFile.FLAG_LOOP,
    val sizeBytes: Long,
    val savedAt: Long = System.currentTimeMillis(),
) {
    val frameCount: Int get() = frames.size

    fun frameAt(elapsedMs: Long): BooleanArray {
        if (frames.isEmpty()) return BooleanArray(OledFramebuffer.PIXEL_COUNT)
        val frameMs = 1000L / fps.coerceAtLeast(1)
        return frames[((elapsedMs / frameMs) % frames.size).toInt()]
    }
}

package com.qux.olo.ui

import com.qux.olo.core.model.OloGameScores
import com.qux.olo.core.oled.HeaderAnimParser
import com.qux.olo.core.oled.PixelFontSize
import com.qux.olo.data.DeviceConnection
import com.qux.olo.data.MirroredNotification
import com.qux.olo.data.SavedAnimation
import com.qux.olo.data.lyrics.LrclibTrack

enum class OloScreen(val route: String, val label: String) {
    DASHBOARD("dashboard", "Dash"),
    CUSTOMIZER("customizer", "Tune"),
    STUDIO("studio", "Studio"),
    LIVE("live", "Live"),
    SYSTEM("system", "System"),
}

enum class OledTint(val label: String) {
    ICE("Ice-Blue"),
    WHITE("Pure White"),
    DUAL("Yellow / Blue"),
}

enum class StudioMode(val label: String, val detail: String) {
    EDGE("Edge", "Sobel line-art"),
    DITHER("Dither", "Floyd–Steinberg"),
    GIF("GIF", "Multi-frame"),
}

enum class LyricFontStyle(val label: String) {
    CYBER("Cyber"),
    BOLD("Bold"),
    PIXEL("Pixel"),
    RANDOM("Random"),
    STORY("Story"),
}

enum class FaceWidget(val label: String) {
    TIME("Time"),
    WEATHER("Weather"),
    STEPS("Steps"),
    BATTERY("Phone Battery"),
    TIMER("Timer"),
    BACKGROUND("Background Animation"),
}

data class OledFrame(
    val pixels: BooleanArray,
    val seq: Long,
)

data class ActiveOverlay(
    val notification: MirroredNotification,
    val startedAtElapsed: Long,
    val durationMs: Long = 5_000L,
)

data class CustomizerState(
    val showTime: Boolean = true,
    val showWeather: Boolean = true,
    val showSteps: Boolean = true,
    val showBattery: Boolean = true,
    val showTimer: Boolean = false,
    val showBackground: Boolean = false,
    val use24Hour: Boolean = true,
    val fontStyle: PixelFontSize = PixelFontSize.CRISP,
    val burnInShift: Boolean = false,
    // Main-face customization (Home customizer; synced via /layout + /config).
    /** 0 = Custom Watch, 1 = Emo Robot, 2 = Saved Animation, 3 = Clean Minimal Clock. */
    val faceMode: Int = 0,
    /** 0 = Big Digital, 1 = Center Minimal, 2 = Split Time+Date, 3 = Analog Dial, 4 = Hidden. */
    val clockStyle: Int = 0,
    val showSeconds: Boolean = false,
    /** 0 = Off, 1 = Date, 2 = Battery %, 3 = Steps, 4 = Weather, 5 = Day. */
    val topLeftSlot: Int = 1,
    val topRightSlot: Int = 2,
    /** 0 = Off, 1 = Date, 2 = Steps + Weather, 3 = Battery Bar, 4 = Audio Visualizer. */
    val bottomSlot: Int = 2,
    val showBorder: Boolean = false,
    val invertDisplay: Boolean = false,
    val timerMinutes: Int = 25,
    val timerRemainingSec: Int = 25 * 60,
    val timerRunning: Boolean = false,
    val backgroundAnimationId: String? = null,
    val stepPermissionGranted: Boolean = false,
    val stepSensorAvailable: Boolean = false,
) {
    val visibleWidgetCount: Int
        get() = listOf(showTime, showWeather, showSteps, showBattery, showTimer).count { it }
}

data class StudioState(
    val sourceId: String = "portrait",
    val sourceName: String = "Neon Portrait",
    val mode: StudioMode = StudioMode.DITHER,
    val threshold: Int = 128,
    val contrast: Int = 0,
    val invert: Boolean = false,
    val fps: Int = 12,
    val frameCount: Int = 12,
    val generatedFrames: Int = 1,
    val isGenerating: Boolean = false,
    val litPixels: Int = 0,
    val previewFrame: Int = 0,
    val gifImported: Boolean = false,
    val isCasting: Boolean = false,
    // ---- Header animation import ----
    val headerImported: Boolean = false,
    val headerSourceName: String = "",
    val headerLayoutMode: HeaderAnimParser.ByteLayoutMode = HeaderAnimParser.ByteLayoutMode.HORIZONTAL_MSB,
    val headerAutoInvert: Boolean = false,
    val headerInvert: Boolean = false,
    val headerFps: Int = 12,
    val headerFrameSkip: Int = 1,
    val headerOriginalFrameCount: Int = 0,
    val headerSizeBytes: Int = 0,
    val headerImportInProgress: Boolean = false,
    val headerImportStatus: String = "",
)

data class LiveState(
    val trackTitle: String = "Neon Skyline",
    val trackArtist: String = "QuX Labs",
    val durationMs: Long = 43_000L,
    val positionMs: Long = 0L,
    val isPlaying: Boolean = true,
    val lyricFont: LyricFontStyle = LyricFontStyle.CYBER,
    val searchQuery: String = "",
    val searchResults: List<LrclibTrack> = emptyList(),
    val isSearching: Boolean = false,
    val searchError: String? = null,
    val notificationAccess: Boolean = false,
    val mirrorWhatsApp: Boolean = true,
    val mirrorInstagram: Boolean = true,
    val mirrorCalls: Boolean = true,
    val keepCasting: Boolean = false,
    val lastNotification: String? = null,
    val usingDemoTrack: Boolean = true,
    val localAudioLoaded: Boolean = false,
    val localAudioName: String = "",
    val lyricFlashEnabled: Boolean = true,
)

data class SystemState(
    val ip: String = "192.168.4.1",
    val ssid: String = "OLO",
    val password: String = "olo12345",
    val autoSleep: Boolean = true,
    val sleepTimeoutSec: Int = 60,
    val burnInShift: Boolean = true,
    val otaMode: Boolean = false,
    val otaFileName: String? = null,
    val otaFileSize: Int = 0,
    val otaProgress: Float? = null,
    val otaStatus: String = "Idle",
    val otaReady: Boolean = false,
    val soundEffects: Boolean = true,
    val firmwareVersion: String = "1.4.2",
)

data class OloUiState(
    val screen: OloScreen = OloScreen.DASHBOARD,
    val connection: DeviceConnection = DeviceConnection(),
    val tint: OledTint = OledTint.ICE,
    val invert: Boolean = false,
    val contrast: Int = 255,
    val showGrid: Boolean = true,
    val bloom: Boolean = true,
    val booting: Boolean = true,
    val sleeping: Boolean = false,
    val sleepRemainingSec: Int = 0,
    val savedAnimations: List<SavedAnimation> = emptyList(),
    val activeAnimationId: String? = null,
    val storageUsedBytes: Long = 0,
    val storageTotalBytes: Long = 3_000_000,
    val storageFreeFrames: Int = 0,
    val weatherTemp: Int = 26,
    val weatherIcon: Int = 0,
    val steps: Int = 6_420,
    val stepsSimulated: Boolean = true,
    val battery: Int = 87,
    val charging: Boolean = false,
    val customizer: CustomizerState = CustomizerState(),
    val studio: StudioState = StudioState(),
    val live: LiveState = LiveState(),
    val system: SystemState = SystemState(),
    val gameScores: OloGameScores = OloGameScores(),
    val overlay: ActiveOverlay? = null,
    val isCasting: Boolean = false,
    val uptimeSec: Long = 0,
) {
    val activeAnimation: SavedAnimation?
        get() = savedAnimations.firstOrNull { it.id == activeAnimationId }
}

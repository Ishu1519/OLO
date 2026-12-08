package com.qux.olo.ui

import android.app.Application
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.qux.olo.core.oled.AnimFile
import com.qux.olo.core.oled.BootAnimationEngine
import com.qux.olo.core.oled.ConversionMode
import com.qux.olo.core.oled.GifImporter
import com.qux.olo.core.oled.HeaderAnimParser
import com.qux.olo.core.oled.ImageConverter
import com.qux.olo.core.oled.LayoutBinary
import com.qux.olo.core.oled.LayoutSpec
import com.qux.olo.core.oled.OledFramebuffer
import com.qux.olo.core.oled.OloFonts
import com.qux.olo.core.oled.PixelFontSize
import com.qux.olo.core.oled.PixelIcon
import com.qux.olo.core.oled.PixelIcons
import com.qux.olo.core.oled.StudioSamples
import com.qux.olo.core.model.HardwareTelemetry
import com.qux.olo.core.model.OloConfig
import com.qux.olo.core.model.OloGameScores
import com.qux.olo.core.lyrics.LyricTransliterator
import com.qux.olo.data.AnimStore
import com.qux.olo.data.BatteryAndStepProvider
import com.qux.olo.data.OloLinkRepository
import com.qux.olo.data.MirroredNotification
import com.qux.olo.data.OloHardwareRepository
import com.qux.olo.data.SavedAnimation
import com.qux.olo.data.SyncPayload
import com.qux.olo.data.audio.AudioPlayerManager
import com.qux.olo.data.audio.LocalAudioState
import com.qux.olo.data.audio.OloSound
import com.qux.olo.data.audio.OloSoundEngine
import com.qux.olo.data.network.NetworkRouter
import com.qux.olo.data.network.OloCastBus
import com.qux.olo.data.lyrics.DemoTrack
import com.qux.olo.data.lyrics.LrclibClient
import com.qux.olo.data.lyrics.LrclibTrack
import com.qux.olo.data.lyrics.LyricsTrack
import com.qux.olo.data.notifications.NotificationAccess
import com.qux.olo.data.notifications.NotificationBus
import com.qux.olo.data.notifications.OloNotificationListener
import com.qux.olo.data.service.OloCastService
import com.qux.olo.ui.OloScreen
import com.qux.olo.ui.OloUiState
import com.qux.olo.ui.OloViewModel
import com.qux.olo.ui.components.DangerText
import com.qux.olo.ui.components.InfoLine
import com.qux.olo.ui.components.LabeledSlider
import com.qux.olo.ui.components.SectionCard
import com.qux.olo.ui.components.StatusPill
import com.qux.olo.ui.components.TactileButton
import com.qux.olo.ui.render.CustomizerFaceRenderer
import com.qux.olo.ui.render.DashboardFaceRenderer
import com.qux.olo.ui.render.LiveCastFaceRenderer
import com.qux.olo.ui.render.OverlayRenderer
import com.qux.olo.ui.render.StudioFaceRenderer
import com.qux.olo.ui.render.SystemFaceRenderer
import com.qux.olo.ui.render.formatBytes
import com.qux.olo.ui.render.formatClock
import com.qux.olo.ui.theme.OloAccent
import com.qux.olo.ui.theme.OloBorder
import com.qux.olo.ui.theme.OloDanger
import com.qux.olo.ui.theme.OloSecondary
import com.qux.olo.ui.theme.OloSecondaryDim
import com.qux.olo.ui.theme.OloSuccess
import com.qux.olo.ui.theme.OloSurfaceHigh
import com.qux.olo.ui.theme.OloWhite
import com.qux.olo.ui.theme.OloYellow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.TimeZone

/**
 * Single source of truth for the OLO hardware link.
 *
 * The 30 FPS OLED stream is kept in its own [oledFrame] StateFlow so a new frame
 * never recomposes the whole screen tree. UI state changes only when a control,
 * sensor or network event actually changes something.
 */
class OloViewModel(application: Application) : AndroidViewModel(application) {
    private val networkRouter = NetworkRouter(application)
    private val real = OloLinkRepository(application, networkRouter)
    private val repository: OloHardwareRepository = real

    private val batteryProvider = BatteryAndStepProvider(application)
    private val animStore = AnimStore(application)
    private val audioPlayer = AudioPlayerManager(application)
    private val soundEngine = OloSoundEngine(application)
    private val lrclib = LrclibClient(
        internetClientProvider = { networkRouter.internetClient() },
        cacheDir = java.io.File(application.cacheDir, "lrc"),
    )

    private val startedAt = SystemClock.elapsedRealtime()
    private var bootStartedElapsed = -1L
    private var lastInteractionElapsed = 0L
    private var wasStreaming = false
    private var frameSeq = 0L
    private var importedGifPixels: List<IntArray>? = null
    private var firmwareBytes: ByteArray? = null
    private var studioJob: Job? = null
    private var studioGeneration = 0

    private val _uiState = MutableStateFlow(OloUiState())
    val uiState: StateFlow<OloUiState> = _uiState.asStateFlow()

    private val _oledFrame = MutableStateFlow(
        OledFrame(BooleanArray(OledFramebuffer.PIXEL_COUNT), 0L)
    )
    val oledFrame: StateFlow<OledFrame> = _oledFrame.asStateFlow()

    private val _currentTrack = MutableStateFlow(DemoTrack.track)
    val currentTrack: StateFlow<LyricsTrack> = _currentTrack.asStateFlow()

    /** Compact 1,024-byte SSD1306 frames only — never a BooleanArray per frame. */
    private val _studioFrames = MutableStateFlow<List<ByteArray>>(emptyList())
    val studioFrames: StateFlow<List<ByteArray>> = _studioFrames.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 24)
    val events: SharedFlow<String> = _events.asSharedFlow()

    // ---- v2.0.0 hardware contract (see collab/SYNC_BOARD.md §1) ----
    private val _config = MutableStateFlow(OloConfig())
    val config: StateFlow<OloConfig> = _config.asStateFlow()

    private val _liveButtonPressed = MutableStateFlow(false)
    val liveButtonPressed: StateFlow<Boolean> = _liveButtonPressed.asStateFlow()

    private val _lastButtonGesture = MutableStateFlow("")
    val lastButtonGesture: StateFlow<String> = _lastButtonGesture.asStateFlow()

    private val _liveShakeLevel = MutableStateFlow(0)
    val liveShakeLevel: StateFlow<Int> = _liveShakeLevel.asStateFlow()

    private val _gameScores = MutableStateFlow(OloGameScores())
    val gameScores: StateFlow<OloGameScores> = _gameScores.asStateFlow()

    /** Built-in local audio player (phone speaker / Bluetooth). */
    val localAudio: StateFlow<LocalAudioState> = audioPlayer.state

    private var localAudioActive = false
    private var activeGameOnDevice = -1
    private var audioRestored = false

    private var calibrationRequested = false
    private var calibrationFirstClickElapsed = -1L
    private var calibrationJob: Job? = null
    private var activeCallRingingUntil = 0L
    private var deviceWasConnected = false

    init {
        observeConnections()
        observeNotifications()
        networkRouter.init()
        viewModelScope.launch {
            val animations = animStore.seedIfNeeded()
            publishStorage(animations)
        }
        requestStudioGeneration()
        viewModelScope.launch { renderLoop() }
        viewModelScope.launch { sensorLoop() }
        viewModelScope.launch { playbackLoop() }
        viewModelScope.launch { observeMusicSession() }
        viewModelScope.launch { observeHardwareTelemetry() }
        viewModelScope.launch { observeLocalAudio() }
        viewModelScope.launch { restoreLocalAudio() }
        val prefs = application.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
        val soundOn = prefs.getBoolean(KEY_SOUND_EFFECTS, true)
        soundEngine.enabled = soundOn
        _uiState.update { it.copy(system = it.system.copy(soundEffects = soundOn)) }
        refreshNotificationAccess()
    }

    private var lastTrackKey: String = ""

    /** Reads the live MediaSession (YT Music / Spotify / Apple Music / local). */
    private suspend fun observeMusicSession() {
        while (currentCoroutineContext().isActive) {
            // The built-in player owns the Live tab while a local file is loaded.
            if (localAudioActive) {
                delay(250L)
                continue
            }
            val np = com.qux.olo.data.notifications.OloNotificationListener.activeTracker?.nowPlaying?.value
            if (np != null && !np.isEmpty) {
                val cleanTitle = com.qux.olo.data.notifications.MusicSessionTracker.cleanTitle(np.trackTitle)
                val cleanArtist = com.qux.olo.data.notifications.MusicSessionTracker.cleanArtist(np.artist)
                _uiState.update {
                    it.copy(
                        live = it.live.copy(
                            trackTitle = com.qux.olo.data.notifications.MusicSessionTracker.displayTitle(cleanTitle),
                            trackArtist = com.qux.olo.data.notifications.MusicSessionTracker.displayArtist(cleanArtist),
                            durationMs = if (np.durationMs > 0) np.durationMs else it.live.durationMs,
                            positionMs = np.positionMs.coerceAtLeast(0),
                            isPlaying = np.isPlaying,
                            usingDemoTrack = false,
                        )
                    )
                }
                val key = "${np.trackTitle}|${np.artist}".lowercase()
                if (key != lastTrackKey) {
                    lastTrackKey = key
                    fetchLiveLyrics(np.trackTitle, np.artist, np.durationMs)
                }
            }
            delay(50L) // 20 FPS live position
        }
    }

    private fun fetchLiveLyrics(title: String, artist: String, durationMs: Long) {
        val cleanTitle = com.qux.olo.data.notifications.MusicSessionTracker.cleanTitle(title)
        val cleanArtist = com.qux.olo.data.notifications.MusicSessionTracker.cleanArtist(artist)
        viewModelScope.launch {
            lrclib.loadTrack(
                LrclibTrack(
                    trackName = cleanTitle,
                    artistName = cleanArtist,
                    duration = if (durationMs > 0) durationMs / 1000.0 else null,
                )
            ).fold(
                onSuccess = { lyrics ->
                    _currentTrack.value = lyrics
                    _uiState.update { it.copy(live = it.live.copy(searchError = null)) }
                },
                onFailure = { /* keep playing; show sync status */ },
            )
        }
    }

    // ---------------------------------------------------------------------
    // Screen, simulator and global display controls
    // ---------------------------------------------------------------------

    fun selectScreen(screen: OloScreen) {
        touch()
        _uiState.update { it.copy(screen = screen) }
    }

    fun setTint(tint: OledTint) {
        touch()
        _uiState.update { it.copy(tint = tint) }
    }

    fun setInvert(invert: Boolean) {
        touch()
        _uiState.update { it.copy(invert = invert) }
    }

    fun setContrast(contrast: Int) {
        touch()
        _uiState.update { it.copy(contrast = contrast.coerceIn(0, 255)) }
    }

    fun setShowGrid(show: Boolean) {
        touch()
        _uiState.update { it.copy(showGrid = show) }
    }

    fun setBloom(bloom: Boolean) {
        touch()
        _uiState.update { it.copy(bloom = bloom) }
    }

    fun replayBoot() {
        bootStartedElapsed = elapsedNow()
        lastInteractionElapsed = bootStartedElapsed
        _uiState.update { it.copy(booting = true, sleeping = false, screen = OloScreen.DASHBOARD) }
    }

    fun sleepNow() {
        _uiState.update { it.copy(sleeping = true) }
        lastInteractionElapsed = elapsedNow()
    }

    fun wake() {
        touch()
    }

    fun onAppResume() {
        refreshNotificationAccess()
        refreshStepPermission()
        batteryProvider.refreshBattery()
    }

    // ---------------------------------------------------------------------
    // Connection, sync and storage
    // ---------------------------------------------------------------------

    fun connectToDevice(
        ip: String = _uiState.value.system.ip,
        ssid: String = _uiState.value.system.ssid,
        password: String = _uiState.value.system.password,
    ) {
        touch()
        val cleanIp = ip.trim().ifBlank { "192.168.4.1" }
        _uiState.update {
            it.copy(system = it.system.copy(ip = cleanIp, ssid = ssid, password = password))
        }
        viewModelScope.launch {
            val result = repository.connect(cleanIp, ssid, password)
            result.fold(
                onSuccess = {
                    refreshStatus()
                    emit("Connected to $cleanIp")
                },
                onFailure = { emit("Connection failed: ${it.message ?: "unknown error"}") },
            )
        }
    }

    fun disconnectDevice() {
        touch()
        viewModelScope.launch {
            repository.disconnect()
            _uiState.update {
                it.copy(isCasting = false, studio = it.studio.copy(isCasting = false))
            }
            wasStreaming = false
            emit("Device disconnected")
        }
    }

    fun syncNow() {
        touch()
        val state = _uiState.value
        val now = System.currentTimeMillis()
        val payload = SyncPayload(
            epochSec = now / 1000,
            tzOffsetSec = TimeZone.getDefault().getOffset(now) / 1000,
            tempC = state.weatherTemp,
            icon = state.weatherIcon,
            steps = state.steps,
            battery = state.battery,
            charging = state.charging,
        )
        viewModelScope.launch {
            repository.sync(payload).fold(
                onSuccess = { emit("Time, weather, steps and battery synced") },
                onFailure = { emit("Sync failed: ${it.message ?: "device unreachable"}") },
            )
        }
    }

    fun refreshStatus() {
        touch()
        viewModelScope.launch {
            repository.fetchStatus().fold(
                onSuccess = { status ->
                    val used = (status.totalBytes - status.freeBytes).coerceAtLeast(0)
                    _uiState.update {
                        it.copy(
                            storageUsedBytes = used,
                            storageTotalBytes = status.totalBytes.coerceAtLeast(1),
                            storageFreeFrames = (status.freeBytes / AnimStore.FRAME_BYTES).toInt(),
                            system = it.system.copy(
                                firmwareVersion = status.firmware.removePrefix("OLO-FW ").ifBlank { "unknown" },
                            ),
                        )
                    }
                    emit("Device status: ${status.activeFace} • ${status.files.size} files")
                },
                onFailure = { emit("Status failed: ${it.message ?: "device unreachable"}") },
            )
        }
    }

    // ---------------------------------------------------------------------
    // v2.0.0 device config, hardware telemetry and offline games
    // ---------------------------------------------------------------------

    fun refreshConfig() {
        viewModelScope.launch {
            repository.fetchConfig()
                .onSuccess { fetched ->
                    val clean = fetched.sanitized()
                    _config.value = clean
                    _uiState.update {
                        it.copy(
                            customizer = it.customizer.copy(
                                faceMode = clean.faceMode,
                                clockStyle = clean.clockStyle,
                                use24Hour = clean.use24h,
                                showSeconds = clean.showSeconds,
                                topLeftSlot = clean.topLeftSlot,
                                topRightSlot = clean.topRightSlot,
                                bottomSlot = clean.bottomSlot,
                                showBorder = clean.showBorder,
                                invertDisplay = clean.invertDisplay,
                                burnInShift = clean.burnInShift,
                            ),
                        )
                    }
                }
                .onFailure { emit("Config read failed: ${it.message ?: "device unreachable"}") }
        }
    }

    /** Persists timing/action/shake settings on OLO's `/config.bin`. */
    fun updateConfig(config: OloConfig) {
        touch()
        val clean = config.sanitized()
        _config.value = clean
        viewModelScope.launch {
            repository.pushConfig(clean).fold(
                onSuccess = { emit("Device config saved") },
                onFailure = { emit("Config save failed: ${it.message ?: "device unreachable"}") },
            )
        }
    }

    /** Two natural taps calibrate the multi-click window (180..600 ms). */
    fun startButtonCalibration() {
        touch()
        calibrationRequested = true
        calibrationFirstClickElapsed = -1L
        _lastButtonGesture.value = "calibrating"
        emit("Tap the OLO button twice at your natural pace")
        calibrationJob?.cancel()
        calibrationJob = viewModelScope.launch {
            delay(8_000)
            if (calibrationRequested) {
                calibrationRequested = false
                _lastButtonGesture.value = ""
                emit("Calibration timed out")
            }
        }
    }

    fun applyCalibratedTiming(clickWindowMs: Int) {
        touch()
        val clean = _config.value.copy(clickWindowMs = clickWindowMs).sanitized()
        _config.value = clean
        viewModelScope.launch {
            repository.pushConfig(clean).fold(
                onSuccess = { emit("Click window calibrated to ${clean.clickWindowMs} ms") },
                onFailure = { emit("Calibration save failed: ${it.message ?: "device unreachable"}") },
            )
        }
    }

    fun refreshScores() {
        viewModelScope.launch {
            repository.fetchScores().onSuccess { scores ->
                _gameScores.value = scores
                _uiState.update { it.copy(gameScores = scores) }
            }
        }
    }

    fun launchGameOnOlo(gameId: Int) {
        touch()
        val id = gameId.coerceIn(0, 4)
        viewModelScope.launch {
            repository.launchGame(id).fold(
                onSuccess = {
                    activeGameOnDevice = id
                    emit("${OloGameScores.GAME_NAMES[id]} launched on OLO")
                },
                onFailure = { emit("Launch failed: ${it.message ?: "device unreachable"}") },
            )
        }
    }

    fun selectAnimation(id: String?) {
        touch()
        if (id == null) {
            _uiState.update { it.copy(activeAnimationId = null) }
        } else if (_uiState.value.savedAnimations.any { it.id == id }) {
            _uiState.update { it.copy(activeAnimationId = id) }
        }
    }

    fun deleteAnimation(id: String) {
        touch()
        viewModelScope.launch {
            animStore.delete(id)
            val animations = animStore.loadAll()
            publishStorage(animations)
            _uiState.update {
                it.copy(activeAnimationId = it.activeAnimationId.takeUnless { value -> value == id })
            }
            emit("Animation deleted")
        }
    }

    fun restoreSampleAnimations() {
        touch()
        viewModelScope.launch {
            val animations = animStore.restoreSamples()
            publishStorage(animations)
            emit("Animation pack restored")
        }
    }

    // ---------------------------------------------------------------------
    // Customizer
    // ---------------------------------------------------------------------

    fun setCustomizerFont(font: PixelFontSize) {
        touch()
        _uiState.update { it.copy(customizer = it.customizer.copy(fontStyle = font)) }
    }

    fun setUse24Hour(enabled: Boolean) {
        touch()
        _uiState.update { it.copy(customizer = it.customizer.copy(use24Hour = enabled)) }
    }

    fun setCustomizerBurnIn(enabled: Boolean) {
        touch()
        _uiState.update {
            it.copy(
                customizer = it.customizer.copy(burnInShift = enabled),
                system = it.system.copy(burnInShift = enabled),
            )
        }
    }

    fun setFaceMode(mode: Int) {
        touch()
        _uiState.update { it.copy(customizer = it.customizer.copy(faceMode = mode.coerceIn(0, 3))) }
    }

    fun setClockStyle(style: Int) {
        touch()
        _uiState.update { it.copy(customizer = it.customizer.copy(clockStyle = style.coerceIn(0, 4))) }
    }

    fun setShowSeconds(enabled: Boolean) {
        touch()
        _uiState.update { it.copy(customizer = it.customizer.copy(showSeconds = enabled)) }
    }

    fun setTopLeftSlot(slot: Int) {
        touch()
        _uiState.update { it.copy(customizer = it.customizer.copy(topLeftSlot = slot.coerceIn(0, 5))) }
    }

    fun setTopRightSlot(slot: Int) {
        touch()
        _uiState.update { it.copy(customizer = it.customizer.copy(topRightSlot = slot.coerceIn(0, 5))) }
    }

    fun setBottomSlot(slot: Int) {
        touch()
        _uiState.update { it.copy(customizer = it.customizer.copy(bottomSlot = slot.coerceIn(0, 4))) }
    }

    fun setShowBorder(enabled: Boolean) {
        touch()
        _uiState.update { it.copy(customizer = it.customizer.copy(showBorder = enabled)) }
    }

    fun setInvertDisplay(enabled: Boolean) {
        touch()
        _uiState.update { it.copy(customizer = it.customizer.copy(invertDisplay = enabled)) }
    }

    fun toggleWidget(widget: FaceWidget, enabled: Boolean) {
        touch()
        _uiState.update { state ->
            val c = state.customizer
            val next = when (widget) {
                FaceWidget.TIME -> c.copy(showTime = enabled)
                FaceWidget.WEATHER -> c.copy(showWeather = enabled)
                FaceWidget.STEPS -> c.copy(showSteps = enabled)
                FaceWidget.BATTERY -> c.copy(showBattery = enabled)
                FaceWidget.TIMER -> c.copy(showTimer = enabled)
                FaceWidget.BACKGROUND -> c.copy(showBackground = enabled)
            }
            state.copy(
                customizer = next.copy(
                    backgroundAnimationId = next.backgroundAnimationId
                        ?: if (enabled) state.savedAnimations.firstOrNull()?.id else null,
                )
            )
        }
    }

    fun setBackgroundAnimation(id: String?) {
        touch()
        _uiState.update {
            it.copy(
                customizer = it.customizer.copy(
                    backgroundAnimationId = id,
                    showBackground = id != null,
                )
            )
        }
    }

    fun setTimerMinutes(minutes: Int) {
        touch()
        val clamped = minutes.coerceIn(1, 120)
        _uiState.update {
            it.copy(
                customizer = it.customizer.copy(
                    timerMinutes = clamped,
                    timerRemainingSec = clamped * 60,
                    timerRunning = false,
                )
            )
        }
    }

    fun toggleTimer() {
        touch()
        _uiState.update {
            val c = it.customizer
            val remaining = if (c.timerRemainingSec <= 0) c.timerMinutes * 60 else c.timerRemainingSec
            it.copy(customizer = c.copy(timerRunning = !c.timerRunning, timerRemainingSec = remaining))
        }
    }

    fun resetTimer() {
        touch()
        _uiState.update {
            it.copy(
                customizer = it.customizer.copy(
                    timerRemainingSec = it.customizer.timerMinutes * 60,
                    timerRunning = false,
                )
            )
        }
    }

    fun pushLayout() {
        touch()
        val state = _uiState.value
        val c = state.customizer
        val spec = LayoutSpec(
            showTime = c.showTime,
            showWeather = c.showWeather,
            showSteps = c.showSteps,
            showBattery = c.showBattery,
            showTimer = c.showTimer,
            showBackground = c.showBackground,
            use24Hour = c.use24Hour,
            burnInShift = c.burnInShift,
            fontId = c.fontStyle.ordinal,
            timerMinutes = c.timerMinutes,
            tintId = state.tint.ordinal,
            contrast = state.contrast,
            weatherIcon = state.weatherIcon,
            faceMode = c.faceMode,
            clockStyle = c.clockStyle,
            showSeconds = c.showSeconds,
            topLeftSlot = c.topLeftSlot,
            topRightSlot = c.topRightSlot,
            bottomSlot = c.bottomSlot,
            showBorder = c.showBorder,
            invertDisplay = c.invertDisplay,
        )
        viewModelScope.launch {
            repository.pushLayout(LayoutBinary.encode(spec)).fold(
                onSuccess = { emit("Main face layout applied to OLO") },
                onFailure = { emit("Layout push failed: ${it.message ?: "device unreachable"}") },
            )
        }
    }

    /** One-tap sync: pushes /layout (32-byte v2) + /config face fields to OLO. */
    fun syncMainFace() {
        touch()
        val c = _uiState.value.customizer
        val cfg = _config.value.copy(
            faceMode = c.faceMode,
            clockStyle = c.clockStyle,
            use24h = c.use24Hour,
            showSeconds = c.showSeconds,
            topLeftSlot = c.topLeftSlot,
            topRightSlot = c.topRightSlot,
            bottomSlot = c.bottomSlot,
            showBorder = c.showBorder,
            invertDisplay = c.invertDisplay,
            burnInShift = c.burnInShift,
        ).sanitized()
        _config.value = cfg
        pushLayout()
        viewModelScope.launch {
            repository.pushConfig(cfg).fold(
                onSuccess = { emit("Main face synced to OLO") },
                onFailure = { emit("Main face sync failed: ${it.message ?: "device unreachable"}") },
            )
        }
    }

    fun refreshStepPermission() {
        batteryProvider.refreshPermission()
        val permission = batteryProvider.stepPermission.value
        val sensor = batteryProvider.hasStepSensor.value
        _uiState.update {
            it.copy(customizer = it.customizer.copy(stepPermissionGranted = permission, stepSensorAvailable = sensor))
        }
    }

    // ---------------------------------------------------------------------
    // Studio
    // ---------------------------------------------------------------------

    // ---- Header animation import ----
    private var headerFileName: String = ""
    private var headerParseGeneration: Int = 0
    private var headerUri: Uri? = null
    private var headerUrl: String? = null
    private var headerCode: String? = null

    fun setStudioSource(id: String) {
        touch()
        val sample = StudioSamples.byId(id)
        importedGifPixels = null
        headerUri = null
        headerUrl = null
        headerCode = null
        _uiState.update {
            it.copy(
                studio = it.studio.copy(
                    sourceId = sample.id,
                    sourceName = sample.name,
                    gifImported = false,
                )
            )
        }
        requestStudioGeneration()
    }

    fun setStudioMode(mode: StudioMode) {
        touch()
        _uiState.update { it.copy(studio = it.studio.copy(mode = mode)) }
        requestStudioGeneration()
    }

    fun setStudioThreshold(value: Int) {
        touch()
        _uiState.update { it.copy(studio = it.studio.copy(threshold = value.coerceIn(1, 254))) }
        requestStudioGeneration()
    }

    fun setStudioContrast(value: Int) {
        touch()
        _uiState.update { it.copy(studio = it.studio.copy(contrast = value.coerceIn(-100, 100))) }
        requestStudioGeneration()
    }

    fun setStudioInvert(invert: Boolean) {
        touch()
        _uiState.update { it.copy(studio = it.studio.copy(invert = invert)) }
        requestStudioGeneration()
    }

    /** Re-runs the current pipeline without discarding an imported GIF or its source name. */
    fun regenerateStudio() {
        touch()
        requestStudioGeneration()
    }

    fun setStudioFps(fps: Int) {
        touch()
        _uiState.update { it.copy(studio = it.studio.copy(fps = fps.coerceIn(1, 60))) }
    }

    fun selectStudioPreviewFrame(index: Int) {
        val count = _uiState.value.studio.generatedFrames
        if (count <= 0) return
        _uiState.update {
            it.copy(studio = it.studio.copy(previewFrame = index.coerceIn(0, count - 1)))
        }
    }

    fun importGif(uri: Uri) {
        touch()
        // Invalidate any in-flight conversion so it cannot overwrite the imported frames.
        studioJob?.cancel()
        studioGeneration++
        _uiState.update { it.copy(studio = it.studio.copy(isGenerating = true)) }
        val context = getApplication<Application>()
        val state = _uiState.value.studio
        viewModelScope.launch(Dispatchers.IO) {
            val name = queryDisplayName(uri) ?: "Imported GIF"
            val decoded = GifImporter.decode(context, uri)
            val frames = decoded?.map { pixels ->
                ImageConverter.convertPixels(
                    pixels,
                    if (state.mode == StudioMode.EDGE) ConversionMode.EDGE else ConversionMode.DITHER,
                    state.threshold,
                    state.contrast,
                    state.invert,
                )
            }
            withContext(Dispatchers.Main) {
                if (frames.isNullOrEmpty()) {
                    _uiState.update { it.copy(studio = it.studio.copy(isGenerating = false)) }
                    emit("That file is not a readable GIF")
                } else {
                    importedGifPixels = decoded
                    _studioFrames.value = frames.map { OledFramebuffer.pack(it) }
                    _uiState.update {
                        it.copy(
                            studio = it.studio.copy(
                                sourceId = "gif",
                                sourceName = name.removeSuffix(".gif"),
                                mode = StudioMode.GIF,
                                gifImported = true,
                                isGenerating = false,
                                generatedFrames = frames.size,
                                frameCount = frames.size,
                                previewFrame = 0,
                                litPixels = frames.first().count { pixel -> pixel },
                            )
                        )
                    }
                    emit("Imported ${frames.size} GIF frames from $name")
                }
            }
        }
    }

    // ---------------------------------------------------------------------
    // Header animation import (.h / .c / .txt / .ino / URL / paste)
    // ---------------------------------------------------------------------

    fun importHeaderAnimation(uri: Uri) {
        touch()
        studioJob?.cancel()
        studioGeneration++
        val context = getApplication<Application>()
        headerUri = uri
        headerUrl = null
        headerCode = null
        headerFileName = queryDisplayName(uri) ?: "animation.h"
        _uiState.update {
            it.copy(studio = it.studio.copy(headerImportInProgress = true, headerImportStatus = "Reading animation"))
        }
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    HeaderAnimParser.parseStream(
                        input = input,
                        fileName = headerFileName,
                        layoutMode = _uiState.value.studio.headerLayoutMode,
                        invert = _uiState.value.studio.headerInvert,
                        frameSkip = _uiState.value.studio.headerFrameSkip,
                        onProgress = { parsed ->
                            viewModelScope.launch(Dispatchers.Main) {
                                _uiState.update {
                                    it.copy(studio = it.studio.copy(headerImportStatus = "Parsed $parsed frames"))
                                }
                            }
                        },
                    )
                }
            }.getOrNull()
            withContext(Dispatchers.Main) {
                if (result == null) {
                    _uiState.update {
                        it.copy(studio = it.studio.copy(headerImportInProgress = false, headerImportStatus = ""))
                    }
                    emit("Could not read that file")
                    return@withContext
                }
                applyHeaderStreamResult(result)
                emit("Imported $headerFileName")
            }
        }
    }

    fun importHeaderFromUrl(url: String) {
        touch()
        val clean = url.trim()
        if (clean.isBlank()) { emit("Enter a URL"); return }
        studioJob?.cancel()
        studioGeneration++
        headerUri = null
        headerUrl = clean
        headerCode = null
        headerFileName = clean.substringAfterLast('/').ifBlank { "animation.h" }
        _uiState.update {
            it.copy(studio = it.studio.copy(headerImportInProgress = true, headerImportStatus = "Downloading animation"))
        }
        viewModelScope.launch(Dispatchers.IO) {
            val httpClient = networkRouter.internetClient()
                ?: okhttp3.OkHttpClient.Builder()
                    .connectTimeout(6, java.util.concurrent.TimeUnit.SECONDS)
                    .readTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
                    .build()
            val result = runCatching {
                val request = okhttp3.Request.Builder().url(clean).get().build()
                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw java.io.IOException("HTTP ${response.code}")
                    response.body?.byteStream()?.use { input ->
                        HeaderAnimParser.parseStream(
                            input = input,
                            fileName = headerFileName,
                            layoutMode = _uiState.value.studio.headerLayoutMode,
                            invert = _uiState.value.studio.headerInvert,
                            frameSkip = _uiState.value.studio.headerFrameSkip,
                        )
                    }
                }
            }.getOrNull()
            withContext(Dispatchers.Main) {
                if (result == null) {
                    _uiState.update {
                        it.copy(studio = it.studio.copy(headerImportInProgress = false, headerImportStatus = ""))
                    }
                    emit("Could not download that URL")
                    return@withContext
                }
                applyHeaderStreamResult(result)
                emit("Imported from $headerFileName")
            }
        }
    }

    fun importHeaderFromCode(code: String, name: String = "pasted.h") {
        touch()
        if (code.isBlank()) { emit("Paste C array code"); return }
        headerUri = null
        headerUrl = null
        headerCode = code
        headerFileName = name
        reparseHeader()
        emit("Pasted code parsed")
    }

    fun setHeaderLayoutMode(mode: HeaderAnimParser.ByteLayoutMode) {
        touch()
        _uiState.update { it.copy(studio = it.studio.copy(headerLayoutMode = mode)) }
        reparseHeader()
    }

    fun setHeaderInvert(invert: Boolean) {
        touch()
        _uiState.update { it.copy(studio = it.studio.copy(headerInvert = invert)) }
        reparseHeader()
    }

    fun setHeaderFps(fps: Int) {
        touch()
        val clamped = fps.coerceIn(4, 25)
        _uiState.update { it.copy(studio = it.studio.copy(headerFps = clamped, fps = clamped)) }
    }

    fun setHeaderFrameSkip(skip: Int) {
        touch()
        _uiState.update { it.copy(studio = it.studio.copy(headerFrameSkip = skip.coerceIn(1, 4))) }
        reparseHeader()
    }

    private fun reparseHeader() {
        val s = _uiState.value.studio
        val generation = ++headerParseGeneration
        val fileName = headerFileName
        _uiState.update {
            it.copy(studio = it.studio.copy(
                headerImportInProgress = true,
                headerImportStatus = "Preparing preview",
                isGenerating = true,
            ))
        }
        viewModelScope.launch(Dispatchers.IO) {
            val context = getApplication<Application>()
            val result = runCatching {
                val stream = when {
                    headerUri != null -> context.contentResolver.openInputStream(headerUri!!)
                    headerUrl != null -> {
                        val client = networkRouter.internetClient()
                            ?: okhttp3.OkHttpClient.Builder().build()
                        val request = okhttp3.Request.Builder().url(headerUrl!!).get().build()
                        val response = client.newCall(request).execute()
                        if (!response.isSuccessful) {
                            response.close()
                            null
                        } else {
                            response.body?.byteStream()
                        }
                    }
                    headerCode != null -> java.io.ByteArrayInputStream(headerCode!!.toByteArray(Charsets.UTF_8))
                    else -> null
                } ?: return@runCatching null
                stream.use { input ->
                    HeaderAnimParser.parseStream(
                        input = input,
                        fileName = fileName,
                        layoutMode = s.headerLayoutMode,
                        invert = s.headerInvert,
                        frameSkip = s.headerFrameSkip,
                        onProgress = { parsed ->
                            viewModelScope.launch(Dispatchers.Main) {
                                _uiState.update {
                                    it.copy(studio = it.studio.copy(headerImportStatus = "Parsed $parsed frames"))
                                }
                            }
                        },
                    )
                }
            }.getOrNull()
            withContext(Dispatchers.Main) {
                if (generation != headerParseGeneration) return@withContext
                if (result == null || result.frameCount == 0) {
                    emit("No complete animation frames found")
                    _studioFrames.value = emptyList()
                    _uiState.update {
                        it.copy(studio = it.studio.copy(
                            headerImported = false,
                            headerImportInProgress = false,
                            headerImportStatus = "",
                            isGenerating = false,
                        ))
                    }
                    return@withContext
                }
                applyHeaderStreamResult(result)
            }
        }
    }

    private fun applyHeaderStreamResult(result: HeaderAnimParser.StreamResult) {
        _studioFrames.value = result.frames
        val firstLitPixels = result.frames.firstOrNull()
            ?.let { HeaderAnimParser.ssdToBoolean(it).count { pixel -> pixel } }
            ?: 0
        _uiState.update {
            it.copy(
                studio = it.studio.copy(
                    sourceId = "header",
                    sourceName = result.name,
                    headerImported = true,
                    headerSourceName = headerFileName,
                    headerAutoInvert = result.autoInvertDetected,
                    headerInvert = result.finalInvert,
                    headerFps = result.fps.coerceIn(4, 25),
                    headerOriginalFrameCount = result.frameCount,
                    headerSizeBytes = result.sizeBytes,
                    generatedFrames = result.frameCount,
                    frameCount = result.frameCount,
                    fps = result.fps.coerceIn(4, 25),
                    previewFrame = 0,
                    litPixels = firstLitPixels,
                    isGenerating = false,
                    headerImportInProgress = false,
                    headerImportStatus = "",
                )
            )
        }
    }

    fun saveStudioAnimation() {
        touch()
        val compactFrames = _studioFrames.value
        if (compactFrames.isEmpty()) {
            emit("Generate a preview before saving")
            return
        }
        val state = _uiState.value.studio
        val frameCount = compactFrames.size
        viewModelScope.launch {
            runCatching {
                // One transient decode per frame at save time; state stays compact.
                val booleanFrames = compactFrames.map { OledFramebuffer.unpack(it) }
                val saved = animStore.save("Studio ${state.sourceName}", booleanFrames, state.fps)
                val payload = AnimFile.encode(booleanFrames, state.fps, AnimFile.FLAG_LOOP)
                val upload = repository.uploadAnimation(saved.name, payload)
                val animations = animStore.loadAll()
                publishStorage(animations)
                if (upload.isSuccess) {
                    emit("Saved ${saved.name}.anim • $frameCount frames uploaded")
                } else {
                    emit("Saved locally • upload failed: ${upload.exceptionOrNull()?.message}")
                }
            }.onFailure { emit("Save failed: ${it.message ?: "storage error"}") }
        }
    }

    fun setStudioCasting(enabled: Boolean) {
        touch()
        if (enabled && !_uiState.value.connection.connected) {
            emit("Connect to OLO before casting")
            return
        }
        _uiState.update {
            it.copy(
                isCasting = if (enabled) false else it.isCasting,
                studio = it.studio.copy(isCasting = enabled),
            )
        }
        if (!enabled) {
            repository.stopStreaming()
            wasStreaming = false
        }
    }

    // ---------------------------------------------------------------------
    // Live cast, LRCLIB and notifications
    // ---------------------------------------------------------------------

    fun togglePlayback() {
        touch()
        if (localAudioActive) {
            audioPlayer.toggle()
            return
        }
        _uiState.update { it.copy(live = it.live.copy(isPlaying = !it.live.isPlaying)) }
    }

    fun seekTo(positionMs: Long) {
        touch()
        if (localAudioActive) {
            audioPlayer.seekTo(positionMs)
            return
        }
        _uiState.update {
            val duration = it.live.durationMs.coerceAtLeast(1)
            it.copy(live = it.live.copy(positionMs = positionMs.coerceIn(0, duration)))
        }
    }

    fun setLyricFont(font: LyricFontStyle) {
        touch()
        _uiState.update { it.copy(live = it.live.copy(lyricFont = font)) }
    }

    fun setLyricFlashEnabled(enabled: Boolean) {
        touch()
        _uiState.update { it.copy(live = it.live.copy(lyricFlashEnabled = enabled)) }
    }

    fun setSearchQuery(query: String) {
        _uiState.update {
            it.copy(live = it.live.copy(searchQuery = query, searchError = null))
        }
    }

    fun searchLyrics() {
        touch()
        val query = _uiState.value.live.searchQuery.trim()
        if (query.isBlank()) {
            emit("Type a song title or artist")
            return
        }
        _uiState.update { it.copy(live = it.live.copy(isSearching = true, searchError = null)) }
        viewModelScope.launch {
            lrclib.search(query).fold(
                onSuccess = { tracks ->
                    _uiState.update {
                        it.copy(live = it.live.copy(isSearching = false, searchResults = tracks))
                    }
                    if (tracks.isEmpty()) emit("LRCLIB found no synced tracks for \"$query\"")
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            live = it.live.copy(
                                isSearching = false,
                                searchError = error.message ?: "LRCLIB request failed",
                            )
                        )
                    }
                    emit("LRCLIB: ${error.message ?: "request failed"}")
                },
            )
        }
    }

    fun loadTrack(track: LrclibTrack) {
        touch()
        _uiState.update { it.copy(live = it.live.copy(isSearching = true, searchError = null)) }
        viewModelScope.launch {
            lrclib.loadTrack(track).fold(
                onSuccess = { lyrics ->
                    _currentTrack.value = lyrics
                    _uiState.update {
                        it.copy(
                            live = it.live.copy(
                                trackTitle = lyrics.title,
                                trackArtist = lyrics.artist,
                                durationMs = lyrics.durationMs,
                                positionMs = 0,
                                isPlaying = true,
                                usingDemoTrack = false,
                                isSearching = false,
                                searchResults = emptyList(),
                                searchError = null,
                            )
                        )
                    }
                    emit("Loaded ${lyrics.lines.size} synced lines from LRCLIB")
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            live = it.live.copy(
                                isSearching = false,
                                searchError = error.message ?: "Lyrics load failed",
                            )
                        )
                    }
                    emit("Lyrics failed: ${error.message ?: "unknown error"}")
                },
            )
        }
    }

    fun useDemoTrack() {
        touch()
        audioPlayer.close()
        localAudioActive = false
        _currentTrack.value = DemoTrack.track
        _uiState.update {
            it.copy(
                live = it.live.copy(
                    trackTitle = DemoTrack.track.title,
                    trackArtist = DemoTrack.track.artist,
                    durationMs = DemoTrack.track.durationMs,
                    positionMs = 0,
                    isPlaying = true,
                    usingDemoTrack = true,
                    localAudioLoaded = false,
                    localAudioName = "",
                    searchResults = emptyList(),
                    searchError = null,
                )
            )
        }
    }

    // ---------------------------------------------------------------------
    // Built-in local audio player (phone speaker / Bluetooth)
    // ---------------------------------------------------------------------

    /** Opens a SAF-picked local file, plays it and streams its lyrics to OLO. */
    fun openAudioFile(uri: Uri) {
        touch()
        viewModelScope.launch {
            audioPlayer.open(uri).fold(
                onSuccess = { audio ->
                    applyLocalAudio(audio)
                    fetchLiveLyrics(audio.title, audio.artist, audio.durationMs)
                    audioPlayer.play()
                    emit("Loaded ${audio.fileName}")
                },
                onFailure = { emit("Audio open failed: ${it.message ?: "unsupported file"}") },
            )
        }
    }

    /** Stops playback and returns the Live tab to its demo track. */
    fun closeLocalAudio() {
        touch()
        audioPlayer.close()
        localAudioActive = false
        useDemoTrack()
    }

    /** Device sound effects (button, shake, Emo, games) on/off. */
    fun setSoundEffects(enabled: Boolean) {
        touch()
        soundEngine.enabled = enabled
        _uiState.update { it.copy(system = it.system.copy(soundEffects = enabled)) }
        getApplication<Application>()
            .getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SOUND_EFFECTS, enabled)
            .apply()
        if (enabled) soundEngine.play(OloSound.CLICK)
    }

    private fun playSfx(sound: OloSound) {
        if (_uiState.value.system.soundEffects) soundEngine.play(sound)
    }

    private suspend fun observeLocalAudio() {
        audioPlayer.state.collect { audio ->
            if (!audio.loaded) return@collect
            localAudioActive = true
            _uiState.update {
                it.copy(
                    live = it.live.copy(
                        positionMs = audio.positionMs,
                        durationMs = audio.durationMs.coerceAtLeast(1L),
                        isPlaying = audio.isPlaying,
                        usingDemoTrack = false,
                        localAudioLoaded = true,
                        localAudioName = audio.fileName,
                    )
                )
            }
        }
    }

    private suspend fun restoreLocalAudio() {
        if (audioRestored) return
        audioRestored = true
        audioPlayer.restoreLast()?.onSuccess { audio -> applyLocalAudio(audio) }
    }

    private fun applyLocalAudio(audio: LocalAudioState) {
        localAudioActive = true
        lastTrackKey = "local|${audio.title}|${audio.artist}".lowercase()
        _uiState.update {
            it.copy(
                live = it.live.copy(
                    trackTitle = LyricTransliterator.toOledAscii(audio.title).ifBlank { "Local audio" },
                    trackArtist = LyricTransliterator.toOledAscii(audio.artist).ifBlank { "Phone audio" },
                    durationMs = audio.durationMs.coerceAtLeast(1L),
                    positionMs = audio.positionMs,
                    isPlaying = audio.isPlaying,
                    usingDemoTrack = false,
                    localAudioLoaded = true,
                    localAudioName = audio.fileName,
                    searchError = null,
                )
            )
        }
    }

    fun setMirrorWhatsApp(enabled: Boolean) {
        _uiState.update { it.copy(live = it.live.copy(mirrorWhatsApp = enabled)) }
    }

    fun setMirrorInstagram(enabled: Boolean) {
        _uiState.update { it.copy(live = it.live.copy(mirrorInstagram = enabled)) }
    }

    fun setMirrorCalls(enabled: Boolean) {
        _uiState.update { it.copy(live = it.live.copy(mirrorCalls = enabled)) }
    }

    fun refreshNotificationAccess() {
        val granted = NotificationAccess.isGranted(getApplication())
        _uiState.update { it.copy(live = it.live.copy(notificationAccess = granted)) }
    }

    fun openNotificationSettings() {
        NotificationAccess.openSettings(getApplication())
    }

    fun sendTestNotification() {
        touch()
        NotificationBus.push(
            MirroredNotification(
                app = com.qux.olo.data.AppKind.WHATSAPP,
                sender = "Maya",
                message = "OLO overlay test • 5 seconds of priority 0x02",
                isTest = true,
            )
        )
    }

    fun toggleCasting() {
        touch()
        val state = _uiState.value
        if (!state.isCasting && !state.connection.connected) {
            emit("Connect to OLO before going live")
            return
        }
        val enabling = !state.isCasting
        _uiState.update {
            it.copy(
                isCasting = enabling,
                studio = it.studio.copy(isCasting = false),
            )
        }
        if (!enabling) {
            repository.stopStreaming()
            wasStreaming = false
            emit("Live UDP cast stopped")
        } else {
            OloCastBus.networkRouter = networkRouter
            OloCastBus.start()
            emit("Live Direct Link cast started")
        }
    }

    fun setKeepCasting(enabled: Boolean) {
        touch()
        _uiState.update { it.copy(live = it.live.copy(keepCasting = enabled)) }
        val context = getApplication<Application>()
        if (enabled) {
            val intent = Intent(context, OloCastService::class.java).apply {
                action = OloCastService.ACTION_START
                putExtra(OloCastService.EXTRA_IP, _uiState.value.system.ip)
            }
            ContextCompat.startForegroundService(context, intent)
            emit("Foreground cast service enabled")
        } else {
            context.stopService(Intent(context, OloCastService::class.java))
            emit("Foreground cast service stopped")
        }
    }

    // ---------------------------------------------------------------------
    // System, power and OTA
    // ---------------------------------------------------------------------

    fun setIp(ip: String) {
        _uiState.update { it.copy(system = it.system.copy(ip = ip)) }
    }

    fun setSsid(ssid: String) {
        _uiState.update { it.copy(system = it.system.copy(ssid = ssid)) }
    }

    fun setPassword(password: String) {
        _uiState.update { it.copy(system = it.system.copy(password = password)) }
    }

    fun setAutoSleep(enabled: Boolean) {
        touch()
        _uiState.update { it.copy(system = it.system.copy(autoSleep = enabled)) }
    }

    fun setSleepTimeout(seconds: Int) {
        touch()
        _uiState.update {
            it.copy(system = it.system.copy(sleepTimeoutSec = seconds.coerceIn(10, 300)))
        }
    }

    fun setSystemBurnIn(enabled: Boolean) {
        touch()
        _uiState.update {
            it.copy(
                system = it.system.copy(burnInShift = enabled),
                customizer = it.customizer.copy(burnInShift = enabled),
            )
        }
    }

    fun setOtaMode(enabled: Boolean) {
        touch()
        _uiState.update {
            it.copy(
                system = it.system.copy(
                    otaMode = enabled,
                    otaReady = if (enabled) it.system.otaReady else false,
                    otaStatus = if (enabled) "Ready" else "Idle",
                )
            )
        }
    }

    fun selectFirmware(uri: Uri) {
        touch()
        val context = getApplication<Application>()
        val name = queryDisplayName(uri) ?: "firmware.bin"
        viewModelScope.launch(Dispatchers.IO) {
            val bytes = runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    val data = input.readBytes()
                    if (data.size > 4 * 1024 * 1024) null else data
                }
            }.getOrNull()
            withContext(Dispatchers.Main) {
                if (bytes == null || bytes.isEmpty()) {
                    emit("Could not read that firmware file")
                } else {
                    firmwareBytes = bytes
                    _uiState.update {
                        it.copy(
                            system = it.system.copy(
                                otaMode = true,
                                otaFileName = name,
                                otaFileSize = bytes.size,
                                otaProgress = null,
                                otaStatus = "Ready",
                                otaReady = true,
                            )
                        )
                    }
                    emit("$name ready for OTA (${bytes.size / 1024} KB)")
                }
            }
        }
    }

    fun clearFirmware() {
        touch()
        firmwareBytes = null
        _uiState.update {
            it.copy(
                system = it.system.copy(
                    otaFileName = null,
                    otaFileSize = 0,
                    otaProgress = null,
                    otaStatus = "Idle",
                    otaReady = false,
                    otaMode = false,
                )
            )
        }
    }

    fun flashFirmware() {
        touch()
        val bytes = firmwareBytes
        if (bytes == null || bytes.isEmpty()) {
            emit("Choose a firmware .bin first")
            return
        }
        firmwareBytes = null
        _uiState.update {
            it.copy(
                system = it.system.copy(
                    otaMode = true,
                    otaProgress = 0f,
                    otaStatus = "Starting",
                    otaReady = false,
                )
            )
        }
        viewModelScope.launch {
            val result = repository.flashFirmware(bytes) { progress ->
                _uiState.update {
                    it.copy(
                        system = it.system.copy(
                            otaProgress = progress.coerceIn(0f, 1f),
                            otaStatus = if (progress >= 1f) "Finishing" else "Flashing ${(progress * 100).toInt()}%",
                        )
                    )
                }
            }
            result.fold(
                onSuccess = {
                    val firmware = repository.connection.value.firmware.removePrefix("OLO-FW ")
                    _uiState.update {
                        it.copy(
                            system = it.system.copy(
                                otaProgress = null,
                                otaStatus = "Complete • reboot OLO",
                                otaFileName = null,
                                otaFileSize = 0,
                                otaReady = false,
                                firmwareVersion = firmware.ifBlank { "2.0.1" },
                            )
                        )
                    }
                    emit("OTA complete • firmware ${firmware.ifBlank { "2.0.1" }}")
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            system = it.system.copy(
                                otaProgress = null,
                                otaStatus = "Failed: ${error.message ?: "OTA error"}",
                            )
                        )
                    }
                    emit("OTA failed: ${error.message ?: "unknown error"}")
                },
            )
        }
    }

    // ---------------------------------------------------------------------
    // Internals
    // ---------------------------------------------------------------------

    private fun observeConnections() {
        viewModelScope.launch {
            real.connection.collect { connection ->
                _uiState.update { it.copy(connection = connection) }
                if (connection.connected && !deviceWasConnected) {
                    deviceWasConnected = true
                    refreshConfig()
                    refreshScores()
                } else if (!connection.connected) {
                    deviceWasConnected = false
                }
            }
        }
    }

    private fun observeNotifications() {
        viewModelScope.launch {
            NotificationBus.events.collect { notification ->
                if (notification.app == com.qux.olo.data.AppKind.CALLS) {
                    activeCallRingingUntil = SystemClock.elapsedRealtime() + 30_000
                }
                val live = _uiState.value.live
                val enabled = notification.isTest || when (notification.app) {
                    com.qux.olo.data.AppKind.WHATSAPP -> live.mirrorWhatsApp
                    com.qux.olo.data.AppKind.INSTAGRAM -> live.mirrorInstagram
                    com.qux.olo.data.AppKind.CALLS -> live.mirrorCalls
                    com.qux.olo.data.AppKind.OTHER -> false
                }
                if (!enabled) return@collect
                _uiState.update {
                    it.copy(
                        overlay = ActiveOverlay(
                            notification = notification,
                            startedAtElapsed = elapsedNow(),
                            durationMs = 5_000L,
                        ),
                        live = it.live.copy(
                            lastNotification = "${notification.sender}: ${notification.message}",
                        ),
                    )
                }
            }
        }
    }

    // ---------------------------------------------------------------------
    // v2.0.0 hardware telemetry -> Connected Mode actions
    // ---------------------------------------------------------------------

    private suspend fun observeHardwareTelemetry() {
        networkRouter.telemetry.collect { telemetry ->
            if (telemetry.event == HardwareTelemetry.EVENT_SHAKE) {
                _liveShakeLevel.value = telemetry.shakeLevel
                playSfx(if (telemetry.shakeLevel >= 3) OloSound.EMO_DIZZY else OloSound.SHAKE)
                val level = telemetry.shakeLevel
                viewModelScope.launch {
                    delay(700)
                    if (_liveShakeLevel.value == level) _liveShakeLevel.value = 0
                }
            } else {
                handleButtonTelemetry(telemetry)
            }
        }
    }

    private fun handleButtonTelemetry(telemetry: HardwareTelemetry) {
        when (telemetry.event) {
            HardwareTelemetry.EVENT_BOOT -> return
            HardwareTelemetry.EVENT_GAME -> {
                handleGameTelemetry(telemetry)
                return
            }
            HardwareTelemetry.EVENT_EMO -> {
                handleEmoTelemetry(telemetry)
                return
            }
        }

        _liveButtonPressed.value = true
        viewModelScope.launch {
            delay(180)
            _liveButtonPressed.value = false
        }
        _lastButtonGesture.value = telemetry.gesture.label

        when {
            telemetry.event == HardwareTelemetry.EVENT_HOLD -> playSfx(OloSound.HOLD)
            telemetry.event == HardwareTelemetry.EVENT_OTA -> playSfx(OloSound.OTA)
            // A running game already reports its own jump/score sounds.
            activeGameOnDevice >= 0 -> Unit
            telemetry.clickCount >= 2 -> playSfx(OloSound.DOUBLE_CLICK)
            else -> playSfx(OloSound.CLICK)
        }

        if (telemetry.event == HardwareTelemetry.EVENT_OTA) {
            emit("OLO entered Developer OTA Mode")
            return
        }

        if (calibrationRequested && telemetry.event == HardwareTelemetry.EVENT_CLICK) {
            val now = SystemClock.elapsedRealtime()
            if (calibrationFirstClickElapsed < 0L) {
                calibrationFirstClickElapsed = now
                emit("First tap captured - tap once more")
            } else {
                val measured = (now - calibrationFirstClickElapsed).toInt()
                calibrationRequested = false
                calibrationFirstClickElapsed = -1L
                calibrationJob?.cancel()
                applyCalibratedTiming(measured)
            }
            return
        }

        if (telemetry.event != HardwareTelemetry.EVENT_CLICK) return

        // autoCallButton: while a call is ringing, 1x answers and 2x declines.
        if (_config.value.autoCallButton && SystemClock.elapsedRealtime() < activeCallRingingUntil) {
            when (telemetry.clickCount) {
                1 -> if (OloNotificationListener.answerCall()) {
                    emit("Call answered from OLO")
                    return
                }
                2 -> if (OloNotificationListener.declineCall()) {
                    emit("Call declined from OLO")
                    return
                }
            }
        }

        val action = _config.value.onlineActions.getOrNull(telemetry.actionIndex) ?: 0
        dispatchOnlineAction(action)
    }

    private fun handleGameTelemetry(telemetry: HardwareTelemetry) {
        when (telemetry.gameEvent) {
            HardwareTelemetry.GAME_START -> {
                activeGameOnDevice = telemetry.gameId
                playSfx(OloSound.GAME_START)
            }
            HardwareTelemetry.GAME_ACTION -> playSfx(OloSound.GAME_JUMP)
            HardwareTelemetry.GAME_SCORE -> playSfx(OloSound.GAME_SCORE)
            HardwareTelemetry.GAME_OVER -> playSfx(OloSound.GAME_OVER)
            HardwareTelemetry.GAME_EXIT -> activeGameOnDevice = -1
        }
    }

    private fun handleEmoTelemetry(telemetry: HardwareTelemetry) {
        when (telemetry.emoMood) {
            1 -> playSfx(OloSound.EMO_HAPPY)
            2 -> playSfx(OloSound.SHAKE)
            3 -> playSfx(OloSound.EMO_DIZZY)
        }
    }

    private fun dispatchOnlineAction(action: Int) {
        when (action) {
            1 -> dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            2 -> dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
            3 -> dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            4 -> if (!OloNotificationListener.answerCall()) emit("No ringing call to answer")
            5 -> if (!OloNotificationListener.declineCall()) emit("No ringing call to decline")
            6 -> triggerCameraShutter()
            7 -> {
                _uiState.update {
                    it.copy(overlay = null, live = it.live.copy(lastNotification = "Alert dismissed"))
                }
                emit("Alert dismissed")
            }
        }
    }

    private fun dispatchMediaKey(keyCode: Int) {
        runCatching {
            val audio = getApplication<Application>().getSystemService(AudioManager::class.java)
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        }.onFailure { emit("Media control unavailable") }
    }

    private fun triggerCameraShutter() {
        val context = getApplication<Application>()
        runCatching {
            val audio = context.getSystemService(AudioManager::class.java)
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_CAMERA))
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_CAMERA))
        }.onFailure {
            // Fall back to opening the system camera (Play-safe, no CAMERA permission).
            runCatching {
                context.startActivity(
                    Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
        emit("Camera shutter")
    }

    private suspend fun renderLoop() {
        while (currentCoroutineContext().isActive) {
            val state = _uiState.value
            val nowMs = System.currentTimeMillis()
            val elapsed = elapsedNow()
            val face = OledFramebuffer()

            if (state.booting) {
                if (bootStartedElapsed < 0L) bootStartedElapsed = elapsed
                val bootElapsed = elapsed - bootStartedElapsed
                val dashboard = OledFramebuffer()
                DashboardFaceRenderer.render(dashboard, state.copy(booting = false), nowMs, elapsed)
                BootAnimationEngine.render(face, bootElapsed, dashboard)
                if (BootAnimationEngine.isFinished(bootElapsed)) {
                    _uiState.update { it.copy(booting = false) }
                    lastInteractionElapsed = elapsed
                }
            } else if (state.sleeping) {
                renderSleep(face, state, nowMs)
            } else {
                when (state.screen) {
                    OloScreen.DASHBOARD -> DashboardFaceRenderer.render(face, state, nowMs, elapsed)
                    OloScreen.CUSTOMIZER -> CustomizerFaceRenderer.render(face, state, nowMs, elapsed)
                    OloScreen.STUDIO -> StudioFaceRenderer.render(
                        face,
                        state,
                        elapsed,
                        _studioFrames.value,
                    )
                    OloScreen.LIVE -> LiveCastFaceRenderer.render(face, state, elapsed, _currentTrack.value)
                    OloScreen.SYSTEM -> SystemFaceRenderer.render(face, state, elapsed)
                }
            }

            var overlayVisible = false
            val overlay = state.overlay
            if (overlay != null) {
                val end = overlay.startedAtElapsed + overlay.durationMs
                if (elapsed in overlay.startedAtElapsed..end) {
                    OverlayRenderer.render(face, overlay, elapsed)
                    overlayVisible = true
                } else {
                    _uiState.update { it.copy(overlay = null) }
                }
            }

            if (state.invert) face.invertAll()
            val pixels = face.toBooleanArray()
            _oledFrame.value = OledFrame(pixels, ++frameSeq)

            val casting = state.isCasting || state.studio.isCasting
            if (casting) {
                repository.streamFrame(OledFramebuffer.pack(pixels), overlayVisible)
                wasStreaming = true
            } else if (wasStreaming) {
                repository.stopStreaming()
                wasStreaming = false
            }

            delay(33L)
        }
    }

    private fun renderSleep(fb: OledFramebuffer, state: OloUiState, nowMs: Long) {
        val clock = formatClock(nowMs, state.customizer.use24Hour)
        OloFonts.CYBER.drawCentered(fb, 6, "OLO", 3, 2)
        OloFonts.CRISP.drawCentered(fb, 29, clock.text, 2, 1)
        PixelIcons.draw(fb, PixelIcon.SLEEP, 58, 46)
        if ((SystemClock.elapsedRealtime() / 700L) % 2L == 0L) {
            OloFonts.MICRO.drawCentered(fb, 59, "TAP TO WAKE")
        }
    }

    private suspend fun sensorLoop() {
        while (currentCoroutineContext().isActive) {
            delay(1_000L)
            val elapsed = elapsedNow()
            val state = _uiState.value
            val battery = batteryProvider.battery.value
            val permission = batteryProvider.stepPermission.value
            val sensor = batteryProvider.hasStepSensor.value
            val realSteps = permission && sensor
            val steps = if (realSteps) {
                batteryProvider.steps.value
            } else {
                6_420 + (elapsed / 2_000L).toInt()
            }

            var remaining = state.customizer.timerRemainingSec
            var timerRunning = state.customizer.timerRunning
            var timerFinished = false
            if (timerRunning) {
                remaining = (remaining - 1).coerceAtLeast(0)
                if (remaining == 0) {
                    timerRunning = false
                    timerFinished = true
                }
            }

            val autoSleep = state.system.autoSleep &&
                !state.booting &&
                !state.sleeping &&
                elapsed - lastInteractionElapsed > state.system.sleepTimeoutSec * 1_000L

            _uiState.update {
                it.copy(
                    battery = battery.level,
                    charging = battery.charging,
                    steps = steps,
                    stepsSimulated = !realSteps,
                    uptimeSec = elapsed / 1_000L,
                    sleeping = it.sleeping || autoSleep,
                    customizer = it.customizer.copy(
                        timerRemainingSec = remaining,
                        timerRunning = timerRunning,
                        stepPermissionGranted = permission,
                        stepSensorAvailable = sensor,
                    ),
                )
            }
            if (timerFinished) emit("Focus timer complete")
        }
    }

    private suspend fun playbackLoop() {
        while (currentCoroutineContext().isActive) {
            delay(250L)
            val state = _uiState.value
            if (localAudioActive) continue
            if (!state.live.isPlaying) continue
            // When a real MediaSession feeds positions, don't double-advance.
            if (!state.live.usingDemoTrack) continue
            val duration = state.live.durationMs.coerceAtLeast(1L)
            val next = (state.live.positionMs + 250L) % duration
            _uiState.update {
                if (it.live.isPlaying) it.copy(live = it.live.copy(positionMs = next)) else it
            }
        }
    }

    private fun requestStudioGeneration() {
        val token = ++studioGeneration
        studioJob?.cancel()
        studioJob = viewModelScope.launch { generateStudio(token) }
    }

    private suspend fun generateStudio(token: Int) {
        val studio = _uiState.value.studio
        _uiState.update { it.copy(studio = it.studio.copy(isGenerating = true)) }
        val imported = if (studio.gifImported) importedGifPixels else null
        val result = withContext(Dispatchers.Default) {
            runCatching {
                val sourcePixels: List<IntArray> = if (imported != null) {
                    imported
                } else {
                    val sample = StudioSamples.byId(studio.sourceId)
                    listOf(ImageConverter.bitmapToPixels(sample.bitmap))
                }
                val conversion = if (studio.mode == StudioMode.EDGE) ConversionMode.EDGE else ConversionMode.DITHER
                when {
                    studio.mode == StudioMode.GIF && sourcePixels.size > 1 -> {
                        sourcePixels.map { pixels ->
                            ImageConverter.convertPixels(
                                pixels,
                                conversion,
                                studio.threshold,
                                studio.contrast,
                                studio.invert,
                            )
                        }
                    }
                    studio.mode == StudioMode.GIF -> {
                        val base = sourcePixels.first()
                        List(12) { index ->
                            ImageConverter.convertPixels(
                                ImageConverter.kenBurns(base, index, 12),
                                conversion,
                                studio.threshold,
                                studio.contrast,
                                studio.invert,
                            )
                        }
                    }
                    else -> listOf(
                        ImageConverter.convertPixels(
                            sourcePixels.first(),
                            conversion,
                            studio.threshold,
                            studio.contrast,
                            studio.invert,
                        )
                    )
                }
            }.getOrElse {
                if (it is kotlinx.coroutines.CancellationException) throw it
                emptyList()
            }
        }

        // A newer request (or an import) superseded this conversion.
        if (token != studioGeneration) return

        if (result.isEmpty()) {
            _uiState.update { it.copy(studio = it.studio.copy(isGenerating = false)) }
            emit("Could not generate the preview")
            return
        }
        _studioFrames.value = result.map { OledFramebuffer.pack(it) }
        _uiState.update {
            it.copy(
                studio = it.studio.copy(
                    isGenerating = false,
                    generatedFrames = result.size,
                    frameCount = result.size,
                    previewFrame = 0,
                    litPixels = result.first().count { pixel -> pixel },
                )
            )
        }
    }

    private suspend fun refreshStorage() {
        publishStorage(animStore.loadAll())
    }

    private fun publishStorage(animations: List<SavedAnimation>) {
        val used = animStore.usedBytes(animations)
        _uiState.update {
            it.copy(
                savedAnimations = animations,
                storageUsedBytes = used,
                storageTotalBytes = AnimStore.TOTAL_BYTES,
                storageFreeFrames = animStore.freeFrames(animations),
            )
        }
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        getApplication<Application>().contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()

    private fun emit(message: String) {
        _events.tryEmit(message)
    }

    private fun elapsedNow(): Long = SystemClock.elapsedRealtime() - startedAt

    private fun touch() {
        lastInteractionElapsed = elapsedNow()
        if (_uiState.value.sleeping) _uiState.update { it.copy(sleeping = false) }
    }

    override fun onCleared() {
        batteryProvider.close()
        audioPlayer.close()
        soundEngine.close()
        networkRouter.onDestroy()
        super.onCleared()
    }

    private companion object {
        const val PREFS = "olo_settings"
        const val KEY_SOUND_EFFECTS = "device_sound_effects"
    }
}

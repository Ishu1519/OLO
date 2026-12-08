package com.qux.olo.data.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.provider.OpenableColumns
import android.view.KeyEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Snapshot of the built-in local audio player. */
data class LocalAudioState(
    val loaded: Boolean = false,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val title: String = "",
    val artist: String = "",
    val fileName: String = "",
)

/**
 * Plays a user-picked local file through the phone speaker / Bluetooth headset
 * and exposes a live position that the synced-lyrics pipeline can consume.
 *
 * Storage Access Framework only: the URI comes from `OpenDocument`, so OLO
 * needs no storage permission. Audio focus is requested for the whole playback
 * and any other active media session is paused first, so OLO owns the speaker.
 */
class AudioPlayerManager(private val context: Context) : AutoCloseable {

    private val _state = MutableStateFlow(LocalAudioState())
    val state: StateFlow<LocalAudioState> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private var player: MediaPlayer? = null
    private var ticker: Job? = null
    private var resumeOnFocusGain = false
    private var focusHeld = false

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                resumeOnFocusGain = false
                focusHeld = false
                pause()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                resumeOnFocusGain = _state.value.isPlaying
                pause()
            }
            AudioManager.AUDIOFOCUS_GAIN -> if (resumeOnFocusGain) {
                resumeOnFocusGain = false
                play()
            }
        }
    }

    private val focusRequest: AudioFocusRequest by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attributes())
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener(focusListener)
            .build()
    }

    init {
        scope.launch { tick() }
    }

    /** Opens [uri], reads its metadata and prepares it paused at 0 ms. */
    suspend fun open(uri: Uri): Result<LocalAudioState> = withContext(Dispatchers.IO) {
        runCatching {
            val meta = readMetadata(uri)
            releasePlayer()

            val mp = MediaPlayer()
            mp.setAudioAttributes(attributes())
            mp.setDataSource(context, uri)
            mp.prepare()

            withContext(Dispatchers.Main.immediate) {
                player = mp
                mp.setOnCompletionListener {
                    _state.update { snapshot ->
                        snapshot.copy(isPlaying = false, positionMs = snapshot.durationMs)
                    }
                }
                _state.value = LocalAudioState(
                    loaded = true,
                    isPlaying = false,
                    positionMs = 0L,
                    durationMs = if (meta.durationMs > 0) meta.durationMs else mp.duration.toLong(),
                    title = meta.title,
                    artist = meta.artist,
                    fileName = meta.fileName,
                )
            }

            // Best effort: keep the pick across app restarts without any
            // storage permission (SAF grants a persistable read token).
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
                prefs.edit().putString(KEY_LAST_URI, uri.toString()).apply()
            }
            _state.value
        }
    }

    /** Re-opens the last picked file, paused. Null when nothing was stored. */
    suspend fun restoreLast(): Result<LocalAudioState>? {
        val stored = prefs.getString(KEY_LAST_URI, null) ?: return null
        val uri = runCatching { Uri.parse(stored) }.getOrNull() ?: return null
        return open(uri)
    }

    fun play() {
        val mp = player ?: return
        if (_state.value.isPlaying) return
        if (!requestFocus()) return
        // OLO takes the speaker: pause whatever was playing (Spotify, YT Music…).
        runCatching {
            if (audioManager.isMusicActive) {
                audioManager.dispatchMediaKeyEvent(
                    KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE)
                )
                audioManager.dispatchMediaKeyEvent(
                    KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE)
                )
            }
            mp.start()
        }.onFailure { return }
        _state.update { it.copy(isPlaying = true) }
    }

    fun pause() {
        val mp = player ?: return
        runCatching { if (mp.isPlaying) mp.pause() }
        _state.update { it.copy(isPlaying = false, positionMs = currentPosition()) }
    }

    fun toggle() {
        if (_state.value.isPlaying) pause() else play()
    }

    fun seekTo(positionMs: Long) {
        val mp = player ?: return
        val target = positionMs.coerceIn(0L, _state.value.durationMs.coerceAtLeast(1L))
        runCatching { mp.seekTo(target.toInt()) }
        _state.update { it.copy(positionMs = target) }
    }

    /** Releases the player but keeps the persisted URI for the next launch. */
    override fun close() {
        releasePlayer()
        abandonFocus()
        _state.value = LocalAudioState()
    }

    private suspend fun tick() {
        while (scope.isActive) {
            delay(200L)
            val mp = player ?: continue
            if (!_state.value.isPlaying) continue
            val position = currentPosition()
            _state.update { snapshot ->
                if (snapshot.isPlaying) snapshot.copy(positionMs = position) else snapshot
            }
        }
    }

    private fun currentPosition(): Long =
        runCatching { player?.currentPosition?.toLong() ?: 0L }.getOrDefault(0L)

    private fun releasePlayer() {
        runCatching {
            player?.setOnCompletionListener(null)
            player?.reset()
            player?.release()
        }
        player = null
    }

    private fun requestFocus(): Boolean {
        val granted = runCatching {
            audioManager.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }.getOrDefault(false)
        focusHeld = granted
        return granted
    }

    private fun abandonFocus() {
        if (!focusHeld) return
        focusHeld = false
        runCatching { audioManager.abandonAudioFocusRequest(focusRequest) }
    }

    private fun attributes(): AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    private data class Metadata(
        val title: String,
        val artist: String,
        val fileName: String,
        val durationMs: Long,
    )

    private fun readMetadata(uri: Uri): Metadata {
        val fileName = displayName(uri)
        val retriever = MediaMetadataRetriever()
        var title = ""
        var artist = ""
        var duration = 0L
        try {
            retriever.setDataSource(context, uri)
            title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE).orEmpty()
            artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
                ?: ""
            duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            // Tagless files still play; fall back to the file name.
        } finally {
            runCatching { retriever.release() }
        }
        if (title.isBlank()) {
            title = fileName.substringBeforeLast('.').ifBlank { "Local audio" }
        }
        return Metadata(
            title = title,
            artist = artist.ifBlank { "Phone audio" },
            fileName = fileName,
            durationMs = duration,
        )
    }

    private fun displayName(uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        }.getOrNull()?.let { return it }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "audio"
    }

    private companion object {
        const val PREFS = "olo_audio"
        const val KEY_LAST_URI = "last_uri"
    }
}

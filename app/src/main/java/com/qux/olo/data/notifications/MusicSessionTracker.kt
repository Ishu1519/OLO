package com.qux.olo.data.notifications

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.qux.olo.core.lyrics.LyricTransliterator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicReference

/**
 * Real Android MediaSession integration for live lyrics.
 *
 * Finds active media sessions (YouTube Music, Spotify, Apple Music, local
 * players), attaches a [MediaController.Callback], and computes smooth live
 * track position at 20 FPS:
 *
 *   currentPosMs = state.position +
 *       ((SystemClock.elapsedRealtime() - state.lastPositionUpdateTime) * state.playbackSpeed)
 */
class MusicSessionTracker(
    private val context: Context,
    private val listenerComponent: ComponentName,
) {
    data class NowPlaying(
        val packageName: String,
        val trackTitle: String,
        val artist: String,
        val album: String,
        val durationMs: Long,
        val positionMs: Long,
        val isPlaying: Boolean,
        val playbackSpeed: Float,
        val sourceApp: String,
    ) {
        val isEmpty: Boolean get() = trackTitle.isBlank() && artist.isBlank()
    }

    companion object {
        val SUPPORTED_PACKAGES = listOf(
            "com.google.android.apps.youtube.music", // YouTube Music
            "com.spotify.music",                     // Spotify
            "com.apple.android.music",               // Apple Music
            "com.apple.music",                       // Apple Music (alt)
        )

        // Source strings to strip from titles before querying LRCLIB.
        private val NOISE_SUFFIXES = listOf(
            Regex("""(?i)\s*-\s*topic"""),
            Regex("""(?i)\s*\(official\s+video\)"""),
            Regex("""(?i)\s*\(official\s+audio\)"""),
            Regex("""(?i)\s*\[lyrics\]"""),
            Regex("""(?i)\s*\(lyrics\)"""),
            Regex("""(?i)\s*\(official\s+music\s+video\)"""),
            Regex("""(?i)\s*\(official\s+lyric\s+video\)"""),
            Regex("""(?i)\s*\(visualizer\)"""),
            Regex("""(?i)\s*\(hd\)"""),
            Regex("""(?i)\s*\(remastered\s*\d*\)"""),
            Regex("""(?i)\s*\(feat\..*?\)"""),
            Regex("""(?i)\s*\(featuring.*?\)"""),
            Regex("""(?i)\s*\(ft\..*?\)"""),
            Regex("""(?i)\s*ft\..*"""),
        )

        /** Cleans track title before querying LRCLIB. */
        fun cleanTitle(title: String): String {
            var t = title
            for (re in NOISE_SUFFIXES) t = t.replace(re, "")
            return t.trim().replace(Regex("""\s+"""), " ")
        }

        /** Cleans artist string before querying LRCLIB. */
        fun cleanArtist(artist: String): String {
            var a = artist
            a = a.replace(Regex("""(?i)\s*-\s*topic"""), "")
            a = a.replace(Regex("""(?i)\s*&\s*"""), " ")
            a = a.replace(Regex("""\s+"""), " ")
            return a.trim()
        }

        /** Title that is guaranteed drawable on the 128×64 ASCII OLED. */
        fun displayTitle(title: String): String =
            LyricTransliterator.toOledAscii(cleanTitle(title)).ifBlank { cleanTitle(title) }

        /** Artist that is guaranteed drawable on the 128×64 ASCII OLED. */
        fun displayArtist(artist: String): String =
            LyricTransliterator.toOledAscii(cleanArtist(artist)).ifBlank { cleanArtist(artist) }
    }

    private val sessionManager =
        context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager

    private val _nowPlaying = MutableStateFlow<NowPlaying?>(null)
    val nowPlaying: StateFlow<NowPlaying?> = _nowPlaying.asStateFlow()

    private val currentController = AtomicReference<MediaController?>(null)
    private var callback: MediaController.Callback? = null
    private var sessionsListener: MediaSessionManager.OnActiveSessionsChangedListener? = null

    private val handler = Handler(Looper.getMainLooper())

    // 20 FPS position ticker.
    private val ticker = object : Runnable {
        override fun run() {
            refreshFromController()
            handler.postDelayed(this, 50L) // 20 FPS
        }
    }

    fun start() {
        val listener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            selectBestController(controllers)
        }
        sessionsListener = listener
        try {
            sessionManager.addOnActiveSessionsChangedListener(listener, listenerComponent)
        } catch (e: SecurityException) {
            // Notification access not granted yet.
        }
        // Initial scan.
        try {
            selectBestController(sessionManager.getActiveSessions(listenerComponent))
        } catch (e: SecurityException) {
            // Not granted.
        }
        handler.post(ticker)
    }

    fun stop() {
        handler.removeCallbacks(ticker)
        sessionsListener?.let { sessionManager.removeOnActiveSessionsChangedListener(it) }
        sessionsListener = null
        detachCurrent()
        _nowPlaying.value = null
    }

    private fun selectBestController(controllers: List<MediaController>?) {
        if (controllers.isNullOrEmpty()) {
            detachCurrent()
            _nowPlaying.value = null
            return
        }
        // Prioritize STATE_PLAYING, then supported packages.
        val sorted = controllers.sortedWith(
            compareByDescending<MediaController> {
                it.playbackState?.state == PlaybackState.STATE_PLAYING
            }.thenByDescending {
                it.packageName in SUPPORTED_PACKAGES
            }
        )
        val best = sorted.firstOrNull() ?: run {
            detachCurrent()
            _nowPlaying.value = null
            return
        }
        // Re-attach only if controller changed.
        if (currentController.get()?.sessionToken != best.sessionToken) {
            detachCurrent()
            attach(best)
        }
        refreshFromController()
    }

    private fun attach(controller: MediaController) {
        val cb = object : MediaController.Callback() {
            override fun onPlaybackStateChanged(state: PlaybackState?) { refreshFromController() }
            override fun onMetadataChanged(metadata: MediaMetadata?) { refreshFromController() }
            override fun onSessionDestroyed() {
                detachCurrent()
                _nowPlaying.value = null
            }
        }
        callback = cb
        controller.registerCallback(cb)
        currentController.set(controller)
    }

    private fun detachCurrent() {
        val c = currentController.getAndSet(null)
        callback?.let { c?.unregisterCallback(it) }
        callback = null
    }

    private fun refreshFromController() {
        val controller = currentController.get() ?: run { _nowPlaying.value = null; return }
        val metadata = controller.metadata ?: run { _nowPlaying.value = null; return }
        val state = controller.playbackState

        val title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: ""
        val artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: metadata.getString(MediaMetadata.METADATA_KEY_AUTHOR)
            ?: ""
        val album = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: ""
        val duration = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION)

        val isPlaying = state?.state == PlaybackState.STATE_PLAYING
        val position = computeLivePosition(state)

        _nowPlaying.value = NowPlaying(
            packageName = controller.packageName,
            trackTitle = title.trim(),
            artist = artist.trim(),
            album = album.trim(),
            durationMs = duration,
            positionMs = position,
            isPlaying = isPlaying,
            playbackSpeed = state?.playbackSpeed ?: 1.0f,
            sourceApp = prettyAppName(controller.packageName),
        )
    }

    /** currentPosMs = position + (elapsedRealtime - lastPositionUpdateTime) * playbackSpeed */
    fun computeLivePosition(state: PlaybackState?): Long {
        if (state == null) return 0L
        val base = state.position
        if (state.state != PlaybackState.STATE_PLAYING) return base.coerceAtLeast(0)
        val elapsed = SystemClock.elapsedRealtime() - state.lastPositionUpdateTime
        val speed = if (state.playbackSpeed > 0f) state.playbackSpeed else 1.0f
        return (base + (elapsed * speed).toLong()).coerceAtLeast(0)
    }

    private fun prettyAppName(pkg: String): String = when (pkg) {
        "com.google.android.apps.youtube.music" -> "YouTube Music"
        "com.spotify.music" -> "Spotify"
        "com.apple.android.music", "com.apple.music" -> "Apple Music"
        else -> pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
    }
}

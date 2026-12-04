package com.qux.olo.data.lyrics

import com.qux.olo.data.notifications.MusicSessionTracker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

@Serializable
data class LrclibTrack(
    val id: Long = 0,
    val trackName: String = "",
    val artistName: String = "",
    val albumName: String? = null,
    val duration: Double? = null,
    val instrumental: Boolean = false,
    val plainLyrics: String? = null,
    val syncedLyrics: String? = null,
)

/**
 * Real LRCLIB search/get client used by Live Cast.
 *
 * Uses [internetClient] (NetworkRouter's internet-bound OkHttpClient) so
 * lyrics work over 5G even while Wi-Fi is connected to the ESP-12 AP.
 *
 * `loadTrack` fallback chain:
 *   1. `/api/get?artist_name&track_name&duration` -> syncedLyrics
 *   2. On 404 / no syncedLyrics -> `/api/search?q=artist track` -> pick best with syncedLyrics
 *   3. On still nothing -> use plainLyrics as scrolling unsynced text
 *
 * Fetched `.lrc` files are cached locally in [cacheDir] for offline repeat plays.
 */
class LrclibClient(
    private val internetClientProvider: () -> OkHttpClient? = { null },
    private val cacheDir: File? = null,
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val http: OkHttpClient
        get() = internetClientProvider() ?: OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()

    private val cache by lazy {
        cacheDir?.apply { mkdirs() }
    }

    suspend fun search(query: String): Result<List<LrclibTrack>> = withContext(Dispatchers.IO) {
        runCatching {
            if (query.isBlank()) throw IOException("Enter a song or artist")
            val url = "https://lrclib.net/api/search?q=${encode(query)}"
            val body = get(url)
            json.decodeFromString<List<LrclibTrack>>(body)
                .filter { !it.instrumental }
                .take(12)
        }
    }

    suspend fun get(track: LrclibTrack): Result<LrclibTrack> = withContext(Dispatchers.IO) {
        runCatching {
            val url = if (track.id > 0) {
                "https://lrclib.net/api/get?id=${track.id}"
            } else {
                val duration = track.duration?.toInt()?.toString().orEmpty()
                "https://lrclib.net/api/get?track_name=${encode(track.trackName)}&artist_name=${encode(track.artistName)}&duration=$duration"
            }
            json.decodeFromString<LrclibTrack>(get(url))
        }
    }

    suspend fun loadTrack(track: LrclibTrack): Result<LyricsTrack> = withContext(Dispatchers.IO) {
        runCatching {
            // Check local cache first.
            val cacheKey = cacheKey(track)
            cachedLrc(cacheKey)?.let { return@runCatching parseCached(it, track) }

            // Clean title/artist before querying LRCLIB.
            val cleanTitle = MusicSessionTracker.cleanTitle(track.trackName)
            val cleanArtist = MusicSessionTracker.cleanArtist(track.artistName)
            val cleaned = track.copy(trackName = cleanTitle, artistName = cleanArtist)

            // 1. Try direct get.
            val direct = if (!cleaned.syncedLyrics.isNullOrBlank()) cleaned else get(cleaned).getOrNull()

            // 2. Fallback: search + pick best with syncedLyrics.
            val full = when {
                direct?.syncedLyrics?.isNotBlank() == true -> direct
                direct?.plainLyrics?.isNotBlank() == true -> direct
                else -> {
                    val results = search("$cleanArtist $cleanTitle").getOrDefault(emptyList())
                    results.firstOrNull { it.syncedLyrics?.isNotBlank() == true }
                        ?: results.firstOrNull { it.plainLyrics?.isNotBlank() == true }
                        ?: direct
                        ?: cleaned
                }
            }

            // 3. syncedLyrics -> parsed LRC; else plainLyrics scrolling.
            val syncedLrc = full.syncedLyrics
            if (!syncedLrc.isNullOrBlank()) {
                val lines = LrcParser.parse(syncedLrc)
                if (lines.isNotEmpty()) {
                    cacheLrc(cacheKey, syncedLrc)
                    return@runCatching LyricsTrack(
                        title = full.trackName.ifBlank { cleanTitle },
                        artist = full.artistName.ifBlank { cleanArtist },
                        durationMs = (full.duration?.times(1000)?.toLong() ?: (lines.last().timeMs + 5_000L))
                            .coerceAtLeast(lines.last().timeMs + 1_000L),
                        lines = lines,
                        synced = true,
                        source = "lrclib",
                    )
                }
            }

            // Fall back to plain lyrics as scrolling unsynced text.
            val plain = full.plainLyrics
            if (!plain.isNullOrBlank()) {
                val plainLines = plain.lineSequence().filter { it.isNotBlank() }.toList()
                val scrollDur = (full.duration?.times(1000)?.toLong() ?: (plainLines.size * 3_000L)).coerceAtLeast(1_000L)
                val synth = plainLines.mapIndexed { i, text ->
                    LyricLine(timeMs = (i.toLong() * scrollDur) / plainLines.size.coerceAtLeast(1), text = text.trim())
                }
                return@runCatching LyricsTrack(
                    title = full.trackName.ifBlank { cleanTitle },
                    artist = full.artistName.ifBlank { cleanArtist },
                    durationMs = scrollDur,
                    lines = synth,
                    synced = false,
                    source = "lrclib-plain",
                )
            }

            throw IOException("LRCLIB has no synced or plain lyrics for this track")
        }
    }

    private fun parseCached(lrc: String, track: LrclibTrack): LyricsTrack {
        val lines = LrcParser.parse(lrc)
        return LyricsTrack(
            title = track.trackName,
            artist = track.artistName,
            durationMs = (track.duration?.times(1000)?.toLong() ?: (lines.lastOrNull()?.timeMs ?: 0L) + 5_000L)
                .coerceAtLeast((lines.lastOrNull()?.timeMs ?: 0L) + 1_000L),
            lines = lines,
            synced = true,
            source = "lrclib-cache",
        )
    }

    private fun cacheKey(track: LrclibTrack): String {
        val t = MusicSessionTracker.cleanTitle(track.trackName).lowercase().take(48)
        val a = MusicSessionTracker.cleanArtist(track.artistName).lowercase().take(32)
        return sanitizeFile("${a}_$t")
    }

    private fun sanitizeFile(s: String): String =
        s.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(64).ifBlank { "track" }

    private fun cachedLrc(key: String): String? {
        val dir = cache ?: return null
        val f = File(dir, "$key.lrc")
        return if (f.exists()) runCatching { f.readText() }.getOrNull() else null
    }

    private fun cacheLrc(key: String, lrc: String) {
        val dir = cache ?: return
        runCatching { File(dir, "$key.lrc").writeText(lrc) }
    }

    private fun get(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "OLO/1.0 (QuX Labs; Android companion)")
            .header("Accept", "application/json")
            .get()
            .build()
        http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("LRCLIB HTTP ${response.code}: ${body.take(120).ifBlank { response.message }}")
            }
            return body
        }
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")
}

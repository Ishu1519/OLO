package com.qux.olo.data.network

import com.qux.olo.data.DeviceStatus
import com.qux.olo.data.SyncPayload
import com.qux.olo.core.model.OloConfig
import com.qux.olo.core.model.OloGameScores
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.FormBody
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.math.min

/**
 * Complete OLO HTTP protocol client.
 *
 * POST /sync   form payload epoch/tz/temp/icon/steps/batt/chg
 * POST /upload raw .anim stream
 * POST /layout raw 16-byte /layout.bin
 * GET  /status JSON or CSV device status
 * POST /ota    raw firmware stream with progress
 *
 * All calls go through the [client] provided by the caller. When used with
 * [NetworkRouter.espClient()], traffic is forced over the OLO Wi-Fi link
 * even when 5G cellular is active (Android 15 dual-network fix).
 */
class OloDeviceClient(
    private val client: OkHttpClient,
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }

    suspend fun sync(ip: String, payload: SyncPayload): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val form = FormBody.Builder()
                .add("epoch", payload.epochSec.toString())
                .add("tz", payload.tzOffsetSec.toString())
                .add("temp", payload.tempC.toString())
                .add("icon", payload.icon.toString())
                .add("steps", payload.steps.toString())
                .add("batt", payload.battery.toString())
                .add("chg", if (payload.charging) "1" else "0")
                .build()
            execute(Request.Builder().url(url(ip, "/sync")).post(form).build())
            Unit
        }
    }

    suspend fun uploadAnimation(ip: String, name: String, data: ByteArray): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val encoded = URLEncoder.encode(name, "UTF-8")
            val body = data.toRequestBody("application/octet-stream".toMediaType())
            execute(Request.Builder().url(url(ip, "/upload?name=$encoded")).post(body).build())
            Unit
        }
    }

    suspend fun pushLayout(ip: String, data: ByteArray): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val body = data.toRequestBody("application/octet-stream".toMediaType())
            execute(Request.Builder().url(url(ip, "/layout")).post(body).build())
            Unit
        }
    }

    suspend fun fetchStatus(ip: String): Result<DeviceStatus> = withContext(Dispatchers.IO) {
        runCatching {
            val body = execute(Request.Builder().url(url(ip, "/status")).get().build())
            parseStatus(body, ip)
        }
    }

    // -----------------------------------------------------------------------
    // v2.0.0 config / scores / games
    // -----------------------------------------------------------------------

    suspend fun fetchConfig(ip: String): Result<OloConfig> = withContext(Dispatchers.IO) {
        runCatching {
            val body = execute(Request.Builder().url(url(ip, "/config")).get().build())
            OloConfig.fromJson(body) ?: throw IOException("Invalid /config payload")
        }
    }

    suspend fun pushConfig(ip: String, config: OloConfig): Result<OloConfig> =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = config.toJson().toRequestBody(JSON_MEDIA_TYPE)
                val response = execute(Request.Builder().url(url(ip, "/config")).post(body).build())
                OloConfig.fromJson(response) ?: config.sanitized()
            }
        }

    suspend fun fetchScores(ip: String): Result<OloGameScores> = withContext(Dispatchers.IO) {
        runCatching {
            val body = execute(Request.Builder().url(url(ip, "/scores")).get().build())
            OloGameScores.fromJson(body) ?: throw IOException("Invalid /scores payload")
        }
    }

    suspend fun launchGame(ip: String, gameId: Int): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val body = ByteArray(0).toRequestBody(JSON_MEDIA_TYPE)
            execute(Request.Builder().url(url(ip, "/launch_game?id=${gameId.coerceIn(0, 4)}")).post(body).build())
            Unit
        }
    }

    suspend fun flashFirmware(
        ip: String,
        data: ByteArray,
        onProgress: (Float) -> Unit,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val body = ProgressRequestBody(data, "application/octet-stream".toMediaType(), onProgress)
            execute(Request.Builder().url(url(ip, "/ota")).post(body).build())
            onProgress(1f)
            Unit
        }
    }

    private suspend fun execute(request: Request): String = withContext(Dispatchers.IO) {
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code}: ${body.take(140).ifBlank { response.message }}")
            }
            body
        }
    }

    private fun url(ip: String, path: String): String {
        var host = ip.trim().removePrefix("http://").removePrefix("https://").trimEnd('/')
        if (host.isEmpty()) host = "192.168.4.1"
        return "http://$host$path"
    }

    private fun parseStatus(body: String, ip: String): DeviceStatus {
        val trimmed = body.trim()
        if (trimmed.startsWith("{")) {
            val obj = runCatching { json.parseToJsonElement(trimmed).jsonObject }.getOrNull()
            if (obj != null) return statusFromJson(obj, ip)
        }
        val csv = parseCsv(trimmed)
        if (csv.isNotEmpty()) {
            fun long(vararg keys: String): Long? = keys.firstNotNullOfOrNull { csv[it]?.toLongOrNull() }
            fun string(vararg keys: String): String? = keys.firstNotNullOfOrNull { csv[it] }
            val files = csv["files"]?.split('|')?.filter { it.isNotBlank() } ?: emptyList()
            return DeviceStatus(
                freeBytes = long("freeBytes", "free_bytes", "free") ?: 0,
                totalBytes = long("totalBytes", "total_bytes", "total") ?: 3_000_000,
                activeFace = string("activeFace", "active_face", "face") ?: "dashboard",
                files = files,
                firmware = string("firmware", "version", "fw") ?: "unknown",
                ip = string("ip") ?: ip,
            )
        }
        throw IOException("Unrecognized /status payload")
    }

    private fun statusFromJson(obj: JsonObject, ip: String): DeviceStatus {
        fun long(vararg keys: String): Long? = keys.firstNotNullOfOrNull { key ->
            obj[key]?.jsonPrimitive?.longOrNull
        }
        fun string(vararg keys: String): String? = keys.firstNotNullOfOrNull { key ->
            obj[key]?.jsonPrimitive?.contentOrNull
        }
        val files = obj["files"]?.let { element ->
            runCatching {
                element.jsonArray.mapNotNull { item ->
                    item.jsonPrimitive.contentOrNull ?: item.jsonObject["name"]?.jsonPrimitive?.contentOrNull
                }
            }.getOrNull()
        } ?: emptyList()
        return DeviceStatus(
            freeBytes = long("freeBytes", "free_bytes", "free") ?: 0,
            totalBytes = long("totalBytes", "total_bytes", "total") ?: 3_000_000,
            activeFace = string("activeFace", "active_face", "face") ?: "dashboard",
            files = files,
            firmware = string("firmware", "version", "fw") ?: "unknown",
            ip = string("ip") ?: ip,
        )
    }

    private fun parseCsv(body: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        body.split(',', '\n').forEach { part ->
            val pieces = part.trim().split('=', limit = 2)
            if (pieces.size == 2 && pieces[0].isNotBlank()) {
                result[pieces[0].trim()] = pieces[1].trim()
            }
        }
        return result
    }

    private class ProgressRequestBody(
        private val data: ByteArray,
        private val mediaType: MediaType?,
        private val onProgress: (Float) -> Unit,
    ) : RequestBody() {
        override fun contentType(): MediaType? = mediaType
        override fun contentLength(): Long = data.size.toLong()

        override fun writeTo(sink: BufferedSink) {
            var offset = 0
            val chunk = 16 * 1024
            while (offset < data.size) {
                val count = min(chunk, data.size - offset)
                sink.write(data, offset, count)
                offset += count
                onProgress(offset.toFloat() / data.size)
            }
        }
    }
}

/** Default standalone client (used when NetworkRouter is not available). */
fun defaultDeviceClient(): OloDeviceClient =
    OloDeviceClient(
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build(),
    )

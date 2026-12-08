package com.qux.olo.data

import android.content.Context
import com.qux.olo.core.oled.AnimFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Animation store backed by app-private files. OLO reports a 3 MB budget
 * (~3,000 1,024-byte frames). The bundled animation pack ships inside the APK
 * (`assets/animations`) and is copied once on first launch; every save/delete
 * updates the storage card immediately.
 */
class AnimStore(private val context: Context) {
    companion object {
        const val TOTAL_BYTES = 3_000_000L
        const val SYSTEM_BASE_BYTES = 1_150_000L
        const val FRAME_BYTES = 1024L
        private const val PREFS = "olo_store"
        private const val SEEDED = "seeded_v2"
        private const val ASSET_DIR = "animations"
    }

    private val directory = File(context.filesDir, "animations").apply { mkdirs() }
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    suspend fun loadAll(): List<SavedAnimation> = withContext(Dispatchers.IO) { loadBlocking() }

    /**
     * First launch (and every upgrade from an older seed): clear anything left
     * over from test builds, then copy the bundled pack. Only the shipped
     * animations remain — no demo leftovers.
     */
    suspend fun seedIfNeeded(): List<SavedAnimation> = withContext(Dispatchers.IO) {
        if (prefs.getBoolean(SEEDED, false)) return@withContext loadBlocking()
        directory.listFiles()?.forEach { it.delete() }
        copyBundled()
        prefs.edit().putBoolean(SEEDED, true).apply()
        loadBlocking()
    }

    suspend fun save(
        name: String,
        frames: List<BooleanArray>,
        fps: Int,
        flags: Int = AnimFile.FLAG_LOOP,
    ): SavedAnimation = withContext(Dispatchers.IO) {
        val base = sanitize(name.removeSuffix(".anim"))
        var file = File(directory, "$base.anim")
        var counter = 2
        while (file.exists()) {
            file = File(directory, "$base ($counter).anim")
            counter++
        }
        file.writeBytes(AnimFile.encode(frames, fps, flags))
        SavedAnimation(
            id = file.nameWithoutExtension,
            name = file.nameWithoutExtension,
            frames = frames,
            fps = fps,
            flags = flags,
            sizeBytes = file.length(),
            savedAt = file.lastModified(),
        )
    }

    suspend fun delete(id: String): Boolean = withContext(Dispatchers.IO) {
        val file = directory.listFiles()?.firstOrNull { it.nameWithoutExtension == id }
        file?.delete() == true
    }

    suspend fun restoreSamples(): List<SavedAnimation> = withContext(Dispatchers.IO) {
        copyBundled()
        loadBlocking()
    }

    /** Copies every `.anim` that ships inside the APK into the store. */
    private fun copyBundled() {
        val names = runCatching { context.assets.list(ASSET_DIR) }.getOrNull().orEmpty()
        names.filter { it.endsWith(".anim", ignoreCase = true) }.forEach { name ->
            runCatching {
                val target = File(directory, name)
                context.assets.open("$ASSET_DIR/$name").use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
            }
        }
    }

    fun usedBytes(animations: List<SavedAnimation>): Long =
        SYSTEM_BASE_BYTES + animations.sumOf { it.sizeBytes }

    fun freeBytes(animations: List<SavedAnimation>): Long =
        (TOTAL_BYTES - usedBytes(animations)).coerceAtLeast(0)

    fun freeFrames(animations: List<SavedAnimation>): Int =
        (freeBytes(animations) / FRAME_BYTES).toInt()

    private fun loadBlocking(): List<SavedAnimation> {
        val files = directory.listFiles { file ->
            file.isFile && file.name.endsWith(".anim", ignoreCase = true)
        } ?: return emptyList()
        return files.sortedBy { it.lastModified() }.mapNotNull { file ->
            runCatching {
                val animation = AnimFile.decode(file.readBytes())
                SavedAnimation(
                    id = file.nameWithoutExtension,
                    name = file.nameWithoutExtension,
                    frames = animation.frames,
                    fps = animation.fps,
                    flags = animation.flags,
                    sizeBytes = file.length(),
                    savedAt = file.lastModified(),
                )
            }.getOrNull()
        }
    }

    private fun sanitize(name: String): String {
        val cleaned = name.trim()
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .replace(Regex("\\s+"), " ")
            .take(48)
        return cleaned.ifBlank { "Animation" }
    }
}

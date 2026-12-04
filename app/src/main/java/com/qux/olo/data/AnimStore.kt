package com.qux.olo.data

import android.content.Context
import com.qux.olo.core.oled.AnimFile
import com.qux.olo.core.oled.DemoAnimation
import com.qux.olo.core.oled.ProceduralAnimations
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * LittleFS-style animation store backed by app-private files. The simulated
 * device reports a 3 MB budget (~3,000 1,024-byte frames); the three demo
 * animations are seeded once on first launch and every save/delete updates the
 * storage card immediately.
 */
class AnimStore(private val context: Context) {
    companion object {
        const val TOTAL_BYTES = 3_000_000L
        const val SYSTEM_BASE_BYTES = 1_150_000L
        const val FRAME_BYTES = 1024L
        private const val PREFS = "olo_store"
        private const val SEEDED = "seeded_v1"
    }

    private val directory = File(context.filesDir, "animations").apply { mkdirs() }
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    suspend fun loadAll(): List<SavedAnimation> = withContext(Dispatchers.IO) { loadBlocking() }

    suspend fun seedIfNeeded(): List<SavedAnimation> = withContext(Dispatchers.IO) {
        val existing = loadBlocking()
        if (prefs.getBoolean(SEEDED, false)) return@withContext existing
        if (existing.isNotEmpty()) {
            prefs.edit().putBoolean(SEEDED, true).apply()
            return@withContext existing
        }
        DemoAnimation.entries.forEach { animation ->
            val frames = ProceduralAnimations.frames(animation)
            val file = File(directory, animation.fileName)
            file.writeBytes(AnimFile.encode(frames, animation.fps, AnimFile.FLAG_LOOP))
        }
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

    suspend fun restoreDemos(): List<SavedAnimation> = withContext(Dispatchers.IO) {
        DemoAnimation.entries.forEach { animation ->
            val frames = ProceduralAnimations.frames(animation)
            save(animation.title, frames, animation.fps)
        }
        loadBlocking()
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

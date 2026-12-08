package com.qux.olo.data.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import java.io.File
import java.util.EnumMap
import java.util.Random
import kotlin.math.PI
import kotlin.math.sin

/** Every procedural chime OLO can play. */
enum class OloSound {
    CLICK,
    DOUBLE_CLICK,
    HOLD,
    SHAKE,
    EMO_HAPPY,
    EMO_DIZZY,
    GAME_START,
    GAME_JUMP,
    GAME_SCORE,
    GAME_OVER,
    OTA,
}

/**
 * Zero-asset 8-bit sound engine.
 *
 * Each effect is synthesised as a tiny 22.05 kHz mono WAV in the app cache and
 * handed to [SoundPool], so there are no audio files to ship, no storage
 * permission, and playback latency stays under a few milliseconds. Sounds are
 * routed through the media stream, so the phone's volume keys and Bluetooth
 * headsets behave exactly as users expect.
 */
class OloSoundEngine(context: Context) : AutoCloseable {

    private val pool: SoundPool = SoundPool.Builder()
        .setMaxStreams(4)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()

    private val ids = EnumMap<OloSound, Int>(OloSound::class.java)
    private val directory = File(context.cacheDir, "olo_sfx").apply { mkdirs() }

    @Volatile
    var enabled: Boolean = true

    init {
        SYNTH.forEach { (sound, tones) ->
            runCatching {
                ids[sound] = pool.load(wavFile(sound, tones), 1)
            }
        }
    }

    fun play(sound: OloSound) {
        if (!enabled) return
        val id = ids[sound] ?: return
        if (id == 0) return
        runCatching { pool.play(id, 0.85f, 0.85f, 1, 0, 1f) }
    }

    override fun close() {
        runCatching { pool.release() }
    }

    // -----------------------------------------------------------------------
    // Synthesis
    // -----------------------------------------------------------------------

    private data class Tone(
        val startHz: Double,
        val endHz: Double = startHz,
        val ms: Int,
        val amp: Double = 0.5,
        val square: Boolean = true,
        val noise: Double = 0.0,
    )

    private fun wavFile(sound: OloSound, tones: List<Tone>): String {
        val file = File(directory, "${sound.name.lowercase()}.wav")
        if (file.length() > 44L) return file.absolutePath
        val samples = render(tones)
        writeWav(file, samples)
        return file.absolutePath
    }

    private fun render(tones: List<Tone>): ShortArray {
        val sampleRate = SAMPLE_RATE
        val total = tones.sumOf { (sampleRate * it.ms / 1000).coerceAtLeast(1) }
        val out = ShortArray(total)
        val random = Random(0x0L)
        var cursor = 0

        tones.forEach { tone ->
            val n = (sampleRate * tone.ms / 1000).coerceAtLeast(1)
            val attack = (sampleRate * 0.004).toInt().coerceAtLeast(1)
            val release = (n * 0.45).toInt().coerceAtLeast(1)
            var phase = 0.0

            for (i in 0 until n) {
                val progress = i.toDouble() / n
                val hz = tone.startHz + (tone.endHz - tone.startHz) * progress
                phase += 2.0 * PI * hz / sampleRate
                val osc = if (tone.square) {
                    if (sin(phase) >= 0.0) 1.0 else -1.0
                } else {
                    sin(phase)
                }
                val noise = if (tone.noise > 0.0) {
                    (random.nextDouble() * 2.0 - 1.0) * tone.noise
                } else {
                    0.0
                }
                val attackEnv = if (i < attack) i.toDouble() / attack else 1.0
                val releaseEnv = if (i > n - release) (n - i).toDouble() / release else 1.0
                val sample = (osc * (1.0 - tone.noise) + noise) * tone.amp * attackEnv * releaseEnv
                out[cursor + i] = (sample.coerceIn(-1.0, 1.0) * 32767.0).toInt().toShort()
            }
            cursor += n
        }
        return out
    }

    private fun writeWav(file: File, samples: ShortArray) {
        val dataBytes = samples.size * 2
        val header = ByteArray(44)
        fun putAscii(offset: Int, text: String) {
            text.forEachIndexed { index, char -> header[offset + index] = char.code.toByte() }
        }
        fun putInt(offset: Int, value: Int) {
            header[offset] = (value and 0xFF).toByte()
            header[offset + 1] = ((value shr 8) and 0xFF).toByte()
            header[offset + 2] = ((value shr 16) and 0xFF).toByte()
            header[offset + 3] = ((value shr 24) and 0xFF).toByte()
        }
        fun putShort(offset: Int, value: Int) {
            header[offset] = (value and 0xFF).toByte()
            header[offset + 1] = ((value shr 8) and 0xFF).toByte()
        }

        putAscii(0, "RIFF")
        putInt(4, 36 + dataBytes)
        putAscii(8, "WAVE")
        putAscii(12, "fmt ")
        putInt(16, 16)
        putShort(20, 1)                     // PCM
        putShort(22, 1)                     // mono
        putInt(24, SAMPLE_RATE)
        putInt(28, SAMPLE_RATE * 2)         // byte rate
        putShort(32, 2)                     // block align
        putShort(34, 16)                    // bits per sample
        putAscii(36, "data")
        putInt(40, dataBytes)

        file.outputStream().use { stream ->
            stream.write(header)
            val body = ByteArray(dataBytes)
            samples.forEachIndexed { index, sample ->
                val value = sample.toInt()
                body[index * 2] = (value and 0xFF).toByte()
                body[index * 2 + 1] = ((value shr 8) and 0xFF).toByte()
            }
            stream.write(body)
        }
    }

    private companion object {
        const val SAMPLE_RATE = 22_050

        val SYNTH: Map<OloSound, List<Tone>> = mapOf(
            OloSound.CLICK to listOf(Tone(1_400.0, 1_050.0, 26, 0.45)),
            OloSound.DOUBLE_CLICK to listOf(
                Tone(1_250.0, 1_250.0, 24, 0.45),
                Tone(0.0, 0.0, 30, 0.0),
                Tone(1_680.0, 1_680.0, 28, 0.45),
            ),
            OloSound.HOLD to listOf(Tone(600.0, 990.0, 120, 0.42)),
            OloSound.SHAKE to listOf(
                Tone(190.0, 110.0, 85, 0.45, square = false, noise = 0.7),
                Tone(460.0, 220.0, 70, 0.32, square = false, noise = 0.35),
            ),
            OloSound.EMO_HAPPY to listOf(
                Tone(523.0, 523.0, 52, 0.4),
                Tone(659.0, 659.0, 52, 0.4),
                Tone(784.0, 784.0, 70, 0.42),
            ),
            OloSound.EMO_DIZZY to listOf(
                Tone(760.0, 300.0, 260, 0.35, square = false, noise = 0.12),
            ),
            OloSound.GAME_START to listOf(
                Tone(440.0, 440.0, 55, 0.4),
                Tone(660.0, 660.0, 55, 0.4),
                Tone(880.0, 880.0, 75, 0.42),
            ),
            OloSound.GAME_JUMP to listOf(Tone(380.0, 960.0, 110, 0.45, square = false)),
            OloSound.GAME_SCORE to listOf(
                Tone(988.0, 988.0, 50, 0.42),
                Tone(1_319.0, 1_319.0, 70, 0.42),
            ),
            OloSound.GAME_OVER to listOf(Tone(520.0, 170.0, 320, 0.4, square = false)),
            OloSound.OTA to listOf(
                Tone(700.0, 700.0, 45, 0.4),
                Tone(900.0, 900.0, 45, 0.4),
                Tone(1_200.0, 1_200.0, 60, 0.42),
            ),
        )
    }
}

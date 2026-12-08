package com.qux.olo.core.lyrics

import android.os.Build
import android.icu.text.Transliterator
import java.text.Normalizer

/**
 * Converts any lyric text into the printable ASCII that the 5×7 / 4×6 OLO
 * fonts can actually draw.
 *
 * The OLED font set only covers ASCII, so Punjabi, Hindi, Tamil, Telugu,
 * Bengali, Arabic, Cyrillic and CJK lyrics used to render as `?????`. On API 29+
 * ICU's `Any-Latin; Latin-ASCII` chain romanizes every supported script; on
 * older devices (and in JVM unit tests) a built-in Devanagari/Gurmukhi
 * romanizer keeps Indian songs readable. Anything still unsupported becomes a
 * space instead of a question-mark wall.
 */
object LyricTransliterator {

    private val icu by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { Transliterator.getInstance("Any-Latin; Latin-ASCII") }.getOrNull()
        } else {
            null
        }
    }

    fun toOledAscii(text: String): String {
        if (text.isBlank()) return ""
        val normalized = normalizePunctuation(text)
        if (normalized.all { it.code in 0x20..0x7E }) return collapse(normalized)

        val romanized = icu?.let { transliterator ->
            runCatching { transliterator.transliterate(normalized) }.getOrNull()
        } ?: romanizeIndic(normalized)

        return collapse(stripToAscii(romanized))
    }

    /** Smart quotes, dashes and ellipsis -> plain ASCII equivalents. */
    fun normalizePunctuation(text: String): String {
        val out = StringBuilder(text.length)
        for (ch in text) {
            when (ch) {
                '\u2018', '\u2019', '\u201B', '\u2032' -> out.append('\'')
                '\u201C', '\u201D', '\u201F', '\u2033' -> out.append('"')
                '\u2013', '\u2014', '\u2212', '\u2010', '\u2011' -> out.append('-')
                '\u2026' -> out.append("...")
                '\u00A0', '\u2007', '\u202F' -> out.append(' ')
                '\u2022', '\u00B7' -> out.append('-')
                else -> out.append(ch)
            }
        }
        return out.toString()
    }

    private fun stripToAscii(text: String): String {
        val decomposed = Normalizer.normalize(text, Normalizer.Form.NFD)
        val out = StringBuilder(decomposed.length)
        for (ch in decomposed) {
            when {
                ch.code in 0x20..0x7E -> out.append(ch)
                Character.getType(ch) == Character.NON_SPACING_MARK.toInt() -> Unit
                ch.isWhitespace() -> out.append(' ')
                else -> out.append(' ')
            }
        }
        return out.toString()
    }

    private fun collapse(text: String): String =
        text.replace(Regex("\\s+"), " ")
            .replace(Regex("\\s+([,.;:!?)])"), "$1")
            .trim()

    // -----------------------------------------------------------------------
    // Built-in Indic romanizer (API < 29 and JVM tests)
    // -----------------------------------------------------------------------

    private fun romanizeIndic(text: String): String {
        val out = StringBuilder(text.length * 2)
        var consonantPending = false

        for (ch in text) {
            val consonant = INDIC_CONSONANTS[ch]
            val matra = INDIC_MATRAS[ch]
            val vowel = INDIC_VOWELS[ch]
            when {
                ch == '\u094D' || ch == '\u0A4D' -> { // virama
                    if (consonantPending && out.isNotEmpty() && out.last() == 'a') {
                        out.deleteCharAt(out.length - 1)
                    }
                    consonantPending = false
                }
                consonant != null -> {
                    out.append(consonant).append('a')
                    consonantPending = true
                }
                matra != null -> {
                    if (consonantPending && out.isNotEmpty() && out.last() == 'a') {
                        out.deleteCharAt(out.length - 1)
                    }
                    out.append(matra)
                    consonantPending = false
                }
                vowel != null -> {
                    out.append(vowel)
                    consonantPending = false
                }
                ch == '\u0902' || ch == '\u0901' || ch == '\u0A02' || ch == '\u0A70' -> {
                    out.append('n') // anusvara / tippi / bindi
                    consonantPending = false
                }
                ch == '\u0903' || ch == '\u0A03' -> {
                    out.append('h') // visarga
                    consonantPending = false
                }
                ch == '\u0904' || ch == '\u0964' -> {
                    out.append('.')
                    consonantPending = false
                }
                ch == '\u0965' -> {
                    out.append("..")
                    consonantPending = false
                }
                ch.code < 0x80 -> {
                    out.append(ch)
                    consonantPending = false
                }
                Character.getType(ch) == Character.NON_SPACING_MARK.toInt() -> Unit
                else -> out.append(' ')
            }
        }
        return out.toString()
    }

    private val INDIC_VOWELS: Map<Char, String> = buildMap {
        // Devanagari
        put('अ', "a"); put('आ', "aa"); put('इ', "i"); put('ई', "ee")
        put('उ', "u"); put('ऊ', "oo"); put('ऋ', "ri"); put('ए', "e")
        put('ऐ', "ai"); put('ओ', "o"); put('औ', "au"); put('ऍ', "e"); put('ऑ', "o")
        // Gurmukhi
        put('ਅ', "a"); put('ਆ', "aa"); put('ਇ', "i"); put('ਈ', "ee")
        put('ਉ', "u"); put('ਊ', "oo"); put('ਏ', "e"); put('ਐ', "ai")
        put('ਓ', "o"); put('ਔ', "au")
    }

    private val INDIC_MATRAS: Map<Char, String> = buildMap {
        // Devanagari
        put('ा', "a"); put('ि', "i"); put('ी', "ee"); put('ु', "u")
        put('ू', "oo"); put('ृ', "ri"); put('े', "e"); put('ै', "ai")
        put('ो', "o"); put('ौ', "au"); put('ॅ', "e"); put('ॉ', "o")
        // Gurmukhi
        put('ਾ', "a"); put('ਿ', "i"); put('ੀ', "ee"); put('ੁ', "u")
        put('ੂ', "oo"); put('ੇ', "e"); put('ੈ', "ai"); put('ੋ', "o"); put('ੌ', "au")
    }

    private val INDIC_CONSONANTS: Map<Char, String> = buildMap {
        // Devanagari
        put('क', "k"); put('ख', "kh"); put('ग', "g"); put('घ', "gh"); put('ङ', "ng")
        put('च', "ch"); put('छ', "chh"); put('ज', "j"); put('झ', "jh"); put('ञ', "ny")
        put('ट', "t"); put('ठ', "th"); put('ड', "d"); put('ढ', "dh"); put('ण', "n")
        put('त', "t"); put('थ', "th"); put('द', "d"); put('ध', "dh"); put('न', "n")
        put('प', "p"); put('फ', "ph"); put('ब', "b"); put('भ', "bh"); put('म', "m")
        put('य', "y"); put('र', "r"); put('ल', "l"); put('व', "v"); put('श', "sh")
        put('ष', "sh"); put('स', "s"); put('ह', "h"); put('ळ', "l")
        // Devanagari nukta forms
        put('क़', "q"); put('ख़', "kh"); put('ग़', "gh"); put('ज़', "z")
        put('ड़', "r"); put('ढ़', "rh"); put('फ़', "f"); put('य़', "y")
        // Gurmukhi
        put('ਕ', "k"); put('ਖ', "kh"); put('ਗ', "g"); put('ਘ', "gh"); put('ਙ', "ng")
        put('ਚ', "ch"); put('ਛ', "chh"); put('ਜ', "j"); put('ਝ', "jh"); put('ਞ', "ny")
        put('ਟ', "t"); put('ਠ', "th"); put('ਡ', "d"); put('ਢ', "dh"); put('ਣ', "n")
        put('ਤ', "t"); put('ਥ', "th"); put('ਦ', "d"); put('ਧ', "dh"); put('ਨ', "n")
        put('ਪ', "p"); put('ਫ', "ph"); put('ਬ', "b"); put('ਭ', "bh"); put('ਮ', "m")
        put('ਯ', "y"); put('ਰ', "r"); put('ਲ', "l"); put('ਵ', "v"); put('ਸ', "s")
        put('ਹ', "h"); put('ੜ', "rh"); put('ਸ਼', "sh"); put('ਲ਼', "l")
        // Gurmukhi nukta forms
        put('ਖ਼', "kh"); put('ਗ਼', "gh"); put('ਜ਼', "z"); put('ਫ਼', "f"); put('ਲ਼', "l")
    }
}

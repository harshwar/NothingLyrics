package com.andsi.airlyrics.lyrics.translation

import android.util.LruCache

enum class SupportedIndianLanguage(val code: String, val displayName: String) {
    HINDI("hi", "Hindi"),
    GUJARATI("gu", "Gujarati"),
    MARATHI("mr", "Marathi"),
    BENGALI("bn", "Bengali"),
    TAMIL("ta", "Tamil"),
    TELUGU("te", "Telugu"),
    KANNADA("kn", "Kannada"),
    URDU("ur", "Urdu")
}

data class TranslationOutput(
    val translatedLines: List<String>,
    val isMachineTranslated: Boolean = true,
    val warning: String? = null
)

interface OnDeviceTranslatorBackend {
    suspend fun isModelDownloaded(lang: SupportedIndianLanguage): Boolean
    suspend fun downloadModel(lang: SupportedIndianLanguage, wifiOnly: Boolean): Boolean
    suspend fun translateBatch(lines: List<String>, source: SupportedIndianLanguage): List<String>?
}

object IndianTranslationEngine {
    private val cache = LruCache<String, TranslationOutput>(128)
    var backend: OnDeviceTranslatorBackend? = null

    fun detectIndianScript(text: String): SupportedIndianLanguage? {
        for (ch in text) {
            when (ch.code) {
                in 0x0900..0x097F -> return SupportedIndianLanguage.HINDI
                in 0x0A80..0x0AFF -> return SupportedIndianLanguage.GUJARATI
                in 0x0980..0x09FF -> return SupportedIndianLanguage.BENGALI
                in 0x0B80..0x0BFF -> return SupportedIndianLanguage.TAMIL
                in 0x0C00..0x0C7F -> return SupportedIndianLanguage.TELUGU
                in 0x0C80..0x0CFF -> return SupportedIndianLanguage.KANNADA
                in 0x0600..0x06FF -> return SupportedIndianLanguage.URDU
            }
        }
        return null
    }

    fun looksLikeRomanizedHinglish(text: String): Boolean {
        if (detectIndianScript(text) != null) return false
        val lower = text.lowercase()
        val markers = listOf("mera", "tera", "pyar", "pyaar", "dil", "ishq", "zindagi", "hum", "tum", "main", "hai", "nahi", "kya")
        return markers.count { Regex("\\b$it\\b").containsMatchIn(lower) } >= 2
    }

    suspend fun translateLyrics(
        lyricsHash: String,
        lines: List<String>,
        embeddedTranslations: List<String?>?,
        languageOverride: SupportedIndianLanguage? = null
    ): TranslationOutput? {
        if (embeddedTranslations != null && embeddedTranslations.any { !it.isNullOrBlank() }) {
            return TranslationOutput(
                translatedLines = embeddedTranslations.map { it.orEmpty() },
                isMachineTranslated = false
            )
        }
        val joined = lines.joinToString("\n")
        if (looksLikeRomanizedHinglish(joined)) {
            return TranslationOutput(
                translatedLines = emptyList(),
                isMachineTranslated = true,
                warning = "Romanized Hindi (Hinglish) detected — machine translation requires original script"
            )
        }
        val lang = languageOverride ?: detectIndianScript(joined) ?: return null
        val cacheKey = "$lyricsHash|${lang.code}"
        cache.get(cacheKey)?.let { return it }

        val activeBackend = backend ?: return TranslationOutput(
            translatedLines = emptyList(),
            isMachineTranslated = true,
            warning = "Download ${lang.displayName} translation model to enable offline translation"
        )
        val translated = activeBackend.translateBatch(lines, lang) ?: return null
        return TranslationOutput(
            translatedLines = translated,
            isMachineTranslated = true
        ).also { cache.put(cacheKey, it) }
    }
}

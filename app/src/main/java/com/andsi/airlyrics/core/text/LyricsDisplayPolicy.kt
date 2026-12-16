package com.andsi.airlyrics.core.text

import com.andsi.airlyrics.core.model.LyricsContentDisplayMode
import com.andsi.airlyrics.core.model.LyricsScriptPreference

object LyricsDisplayPolicy {

    data class Rendered(
        val primary: String,
        val secondary: String? = null,
        private val secondaryFirst: Boolean = false,
    ) {
        fun isBlank(): Boolean = primary.isBlank() && secondary.isNullOrBlank()

        internal inline fun forEachDisplayPart(action: (partIndex: Int, text: String) -> Unit) {
            // Keep timing and emphasis attached to each part when the display order changes.
            val secondaryText = secondary?.takeIf { it.isNotBlank() }
            if (secondaryFirst && (secondaryText != null)) action(1, secondaryText)
            if (primary.isNotBlank()) action(0, primary)
            if (!secondaryFirst && (secondaryText != null)) action(1, secondaryText)
        }
    }

    fun render(
        contentMode: LyricsContentDisplayMode,
        original: String,
        translation: String?,
        scriptPreference: LyricsScriptPreference = LyricsScriptPreference.default
    ): Rendered {
        val text = original.trim()
        val translated = translation.orEmpty().trim()
        return when (contentMode) {
            LyricsContentDisplayMode.ORIGINAL_WITH_TRANSLATION,
            LyricsContentDisplayMode.TRANSLATION_WITH_ORIGINAL ->
                renderBilingual(
                    text,
                    translated,
                    scriptPreference,
                    secondaryFirst = contentMode == LyricsContentDisplayMode.TRANSLATION_WITH_ORIGINAL,
                )

            LyricsContentDisplayMode.ORIGINAL_ONLY -> Rendered(text)

            LyricsContentDisplayMode.TRANSLATION_ONLY -> Rendered(translated)
        }
    }

    private fun renderBilingual(
        original: String,
        translation: String,
        @Suppress("UNUSED_PARAMETER") preference: LyricsScriptPreference,
        secondaryFirst: Boolean
    ): Rendered {
        if (translation.isBlank()) return Rendered(original)
        if (original.isBlank()) return Rendered(translation)
        return Rendered(original, translation, secondaryFirst)
    }
}

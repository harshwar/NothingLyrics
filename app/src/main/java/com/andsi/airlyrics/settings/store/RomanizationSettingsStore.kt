package com.andsi.airlyrics.settings.store

import android.content.Context
import com.andsi.airlyrics.core.prefs.prefs
import com.andsi.airlyrics.lyrics.romanization.IndicStyle

enum class RomanizationDisplayMode(val key: String) {
    ORIGINAL("original"),
    ROMANIZED("romanized"),
    BOTH("both"),
    AUTOMATIC("automatic");

    companion object {
        val default: RomanizationDisplayMode = AUTOMATIC

        fun fromKey(key: String?): RomanizationDisplayMode =
            entries.firstOrNull { it.key == key } ?: default
    }
}

enum class RomanizationEngineMode(val key: String) {
    RULE_BASED("rule_based"),
    INDICXLIT("indicxlit");

    companion object {
        val default: RomanizationEngineMode = INDICXLIT

        fun fromKey(key: String?): RomanizationEngineMode =
            entries.firstOrNull { it.key == key } ?: default
    }
}

data class RomanizationSettings(
    val displayMode: RomanizationDisplayMode = RomanizationDisplayMode.default,
    val indicStyle: IndicStyle = IndicStyle.CASUAL,
    val engineMode: RomanizationEngineMode = RomanizationEngineMode.default
)

object RomanizationSettingsStore {
    private const val PREFS_NAME = "romanization_settings"
    private const val KEY_DISPLAY_MODE = "romanization_display_mode"
    private const val KEY_INDIC_STYLE = "romanization_indic_style"
    private const val KEY_ENGINE_MODE = "romanization_engine_mode"

    private fun store(context: Context) = prefs(context, PREFS_NAME)

    fun getDisplayMode(context: Context): RomanizationDisplayMode {
        val key = store(context).getString(KEY_DISPLAY_MODE)
        return RomanizationDisplayMode.fromKey(key)
    }

    fun setDisplayMode(context: Context, mode: RomanizationDisplayMode) {
        store(context).edit {
            putString(KEY_DISPLAY_MODE, mode.key)
        }
    }

    fun getIndicStyle(context: Context): IndicStyle {
        val raw = store(context).getString(KEY_INDIC_STYLE)
        return IndicStyle.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
            ?: IndicStyle.CASUAL
    }

    fun setIndicStyle(context: Context, style: IndicStyle) {
        store(context).edit {
            putString(KEY_INDIC_STYLE, style.name.lowercase())
        }
    }

    fun getEngineMode(context: Context): RomanizationEngineMode {
        val key = store(context).getString(KEY_ENGINE_MODE)
        return RomanizationEngineMode.fromKey(key)
    }

    fun setEngineMode(context: Context, mode: RomanizationEngineMode) {
        store(context).edit {
            putString(KEY_ENGINE_MODE, mode.key)
        }
    }

    fun getSettings(context: Context): RomanizationSettings = RomanizationSettings(
        displayMode = getDisplayMode(context),
        indicStyle = getIndicStyle(context),
        engineMode = getEngineMode(context)
    )
}

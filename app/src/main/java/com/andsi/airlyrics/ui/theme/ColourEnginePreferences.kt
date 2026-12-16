package com.andsi.airlyrics.ui.theme

import android.content.Context
import com.andsi.airlyrics.design.colour.ColourEngineConfig
import com.andsi.airlyrics.design.colour.ColourVariant
import com.andsi.airlyrics.design.colour.ContrastLevel
import com.andsi.airlyrics.design.theme.AccentSource
import com.andsi.airlyrics.design.theme.AppColourDepth
import com.andsi.airlyrics.design.theme.OverlayColourDepth

internal object ColourEnginePreferences {
    private const val PREFS = "nothing_colour_engine"
    private const val KEY_APP_COLOURS = "app_colours_enabled"
    private const val KEY_OVERLAY_COLOURS = "overlay_colours_enabled"
    private const val KEY_AMOLED_BLACK = "amoled_black"
    private const val KEY_APP_DEPTH = "app_depth"
    private const val KEY_OVERLAY_DEPTH = "overlay_depth"
    private const val KEY_VARIANT = "variant"
    private const val KEY_ACCURACY = "accuracy"
    private const val KEY_INTENSITY = "intensity"
    private const val KEY_CONTRAST = "contrast_level"
    private const val KEY_ACCENT_SOURCE = "accent_source"
    private const val KEY_TRANSITION_MS = "transition_ms"
    private const val KEY_LOCKED = "locked"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context, isDark: Boolean): ColourEngineConfig {
        val p = prefs(context)
        return ColourEngineConfig(
            isDark = isDark,
            appColoursEnabled = p.getBoolean(KEY_APP_COLOURS, false),
            overlayColoursEnabled = p.getBoolean(KEY_OVERLAY_COLOURS, true),
            amoledBlack = p.getBoolean(KEY_AMOLED_BLACK, false),
            appDepth = enumOrDefault(p.getString(KEY_APP_DEPTH, null), AppColourDepth.FULL),
            overlayDepth = enumOrDefault(p.getString(KEY_OVERLAY_DEPTH, null), OverlayColourDepth.FULL),
            variant = enumOrDefault(p.getString(KEY_VARIANT, null), ColourVariant.AUTO),
            accuracy = p.getInt(KEY_ACCURACY, 50).coerceIn(0, 100),
            intensity = p.getInt(KEY_INTENSITY, 100).coerceIn(50, 150),
            contrastLevel = enumOrDefault(p.getString(KEY_CONTRAST, null), ContrastLevel.STANDARD),
            accentSource = enumOrDefault(p.getString(KEY_ACCENT_SOURCE, null), AccentSource.RED),
            locked = p.getBoolean(KEY_LOCKED, false),
        )
    }

    fun getTransitionDurationMs(context: Context): Long =
        prefs(context).getLong(KEY_TRANSITION_MS, 400L).coerceIn(0L, 1500L)

    fun update(context: Context, transform: (ColourEngineConfig) -> ColourEngineConfig): ColourEngineConfig {
        val current = load(context, isDark = true)
        val next = transform(current)
        prefs(context).edit()
            .putBoolean(KEY_APP_COLOURS, next.appColoursEnabled)
            .putBoolean(KEY_OVERLAY_COLOURS, next.overlayColoursEnabled)
            .putBoolean(KEY_AMOLED_BLACK, next.amoledBlack)
            .putString(KEY_APP_DEPTH, next.appDepth.name)
            .putString(KEY_OVERLAY_DEPTH, next.overlayDepth.name)
            .putString(KEY_VARIANT, next.variant.name)
            .putInt(KEY_ACCURACY, next.accuracy)
            .putInt(KEY_INTENSITY, next.intensity)
            .putString(KEY_CONTRAST, next.contrastLevel.name)
            .putString(KEY_ACCENT_SOURCE, next.accentSource.name)
            .putBoolean(KEY_LOCKED, next.locked)
            .apply()
        return next
    }

    fun setTransitionDurationMs(context: Context, ms: Long) {
        prefs(context).edit().putLong(KEY_TRANSITION_MS, ms.coerceIn(0L, 1500L)).apply()
    }

    private inline fun <reified T : Enum<T>> enumOrDefault(name: String?, default: T): T =
        name?.let { runCatching { enumValueOf<T>(it) }.getOrNull() } ?: default
}

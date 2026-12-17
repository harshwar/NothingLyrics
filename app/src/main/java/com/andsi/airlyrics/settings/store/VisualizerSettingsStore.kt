package com.andsi.airlyrics.settings.store

import android.content.Context
import com.andsi.airlyrics.core.prefs.prefs
import com.andsi.airlyrics.design.visualizer.VisualizerBackgroundMode
import com.andsi.airlyrics.design.visualizer.VisualizerColorMode
import com.andsi.airlyrics.design.visualizer.VisualizerPattern

data class VisualizerSettings(
    val backgroundMode: VisualizerBackgroundMode = VisualizerBackgroundMode.PROCEDURAL,
    val pattern: VisualizerPattern = VisualizerPattern.AUTO,
    val colorMode: VisualizerColorMode = VisualizerColorMode.NOTHING,
    val energy: Float = 0.6f,
    val brightnessCap: Float = 0.5f,
    val fpsCap: Int = 20,
    val lyricDimming: Boolean = false,
    val audioReactive: Boolean = false,
    val audioDelayMs: Int = 0,
    val adaptiveMotionEnabled: Boolean = true,
    val adaptiveMotionStrength: Float = 1.0f,
    val textShakeEnabled: Boolean = true,
    val textShakeStrength: Float = 0.25f
)

object VisualizerSettingsStore {
    private const val PREFS_NAME = "visualizer_settings"
    private const val KEY_BG_MODE = "bg_mode"
    private const val KEY_PATTERN = "pattern"
    private const val KEY_COLOR_MODE = "color_mode"
    private const val KEY_ENERGY = "energy"
    private const val KEY_BRIGHTNESS_CAP = "brightness_cap"
    private const val KEY_FPS_CAP = "fps_cap"
    private const val KEY_LYRIC_DIMMING = "lyric_dimming"
    private const val KEY_AUDIO_REACTIVE = "audio_reactive"
    private const val KEY_AUDIO_DELAY_MS = "audio_delay_ms"
    private const val KEY_ADAPTIVE_MOTION_ENABLED = "adaptive_motion_enabled"
    private const val KEY_ADAPTIVE_MOTION_STRENGTH = "adaptive_motion_strength"
    private const val KEY_TEXT_SHAKE_ENABLED = "text_shake_enabled"
    private const val KEY_TEXT_SHAKE_STRENGTH = "text_shake_strength"

    private fun store(context: Context) = prefs(context, PREFS_NAME)

    fun load(context: Context): VisualizerSettings {
        val p = store(context)
        return VisualizerSettings(
            backgroundMode = VisualizerBackgroundMode.fromKey(p.getString(KEY_BG_MODE)),
            pattern = VisualizerPattern.fromKey(p.getString(KEY_PATTERN)),
            colorMode = p.getString(KEY_COLOR_MODE)?.let { VisualizerColorMode.fromKey(it) } ?: VisualizerColorMode.ALBUM,
            energy = p.getFloat(KEY_ENERGY, 0.6f).coerceIn(0.2f, 1.0f),
            brightnessCap = p.getFloat(KEY_BRIGHTNESS_CAP, 0.5f).coerceIn(0.2f, 0.7f),
            fpsCap = p.getInt(KEY_FPS_CAP, 20).coerceIn(10, 30),
            lyricDimming = p.getBoolean(KEY_LYRIC_DIMMING, false),
            audioReactive = p.getBoolean(KEY_AUDIO_REACTIVE, true),
            audioDelayMs = p.getInt(KEY_AUDIO_DELAY_MS, 0).coerceIn(-200, 200),
            adaptiveMotionEnabled = p.getBoolean(KEY_ADAPTIVE_MOTION_ENABLED, true),
            adaptiveMotionStrength = p.getFloat(KEY_ADAPTIVE_MOTION_STRENGTH, 1.0f).coerceIn(0f, 1f),
            textShakeEnabled = p.getBoolean(KEY_TEXT_SHAKE_ENABLED, true),
            textShakeStrength = p.getFloat(KEY_TEXT_SHAKE_STRENGTH, 0.25f).coerceIn(0f, 1f)
        )
    }

    fun save(context: Context, next: VisualizerSettings) {
        store(context).edit {
            putString(KEY_BG_MODE, next.backgroundMode.key)
            putString(KEY_PATTERN, next.pattern.key)
            putString(KEY_COLOR_MODE, next.colorMode.key)
            putFloat(KEY_ENERGY, next.energy.coerceIn(0.2f, 1.0f))
            putFloat(KEY_BRIGHTNESS_CAP, next.brightnessCap.coerceIn(0.2f, 0.7f))
            putInt(KEY_FPS_CAP, next.fpsCap.coerceIn(10, 30))
            putBoolean(KEY_LYRIC_DIMMING, next.lyricDimming)
            putBoolean(KEY_AUDIO_REACTIVE, next.audioReactive)
            putInt(KEY_AUDIO_DELAY_MS, next.audioDelayMs.coerceIn(-200, 200))
            putBoolean(KEY_ADAPTIVE_MOTION_ENABLED, next.adaptiveMotionEnabled)
            putFloat(KEY_ADAPTIVE_MOTION_STRENGTH, next.adaptiveMotionStrength.coerceIn(0f, 1f))
            putBoolean(KEY_TEXT_SHAKE_ENABLED, next.textShakeEnabled)
            putFloat(KEY_TEXT_SHAKE_STRENGTH, next.textShakeStrength.coerceIn(0f, 1f))
        }
    }

    fun ensurePreconfiguredDefaults(context: Context) {
        val p = store(context)
        if (p.getInt("preconfig_version", 0) >= 1) return
        val current = load(context)
        p.edit {
            if (!p.contains(KEY_COLOR_MODE)) putString(KEY_COLOR_MODE, VisualizerColorMode.ALBUM.key)
            if (!p.contains(KEY_AUDIO_REACTIVE)) putBoolean(KEY_AUDIO_REACTIVE, true)
            if (!p.contains(KEY_ADAPTIVE_MOTION_ENABLED)) putBoolean(KEY_ADAPTIVE_MOTION_ENABLED, true)
            if (!p.contains(KEY_ADAPTIVE_MOTION_STRENGTH)) putFloat(KEY_ADAPTIVE_MOTION_STRENGTH, 1.0f)
            if (!p.contains(KEY_FPS_CAP)) putInt(KEY_FPS_CAP, current.fpsCap)
            putInt("preconfig_version", 1)
        }
    }

    fun update(context: Context, transform: (VisualizerSettings) -> VisualizerSettings): VisualizerSettings {
        val next = transform(load(context))
        save(context, next)
        return next
    }
}

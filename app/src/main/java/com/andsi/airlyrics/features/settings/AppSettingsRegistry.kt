package com.andsi.airlyrics.features.settings

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class StartupAnimationConfig(
    val enabled: Boolean = true,
    val durationMs: Long = 1200L
)

enum class AlbumAnimationStyle(val key: String, val displayName: String) {
    FULL_SEQUENCE("full_sequence", "Full Sequence (1.3s)"),
    PARTICLE_RECONSTRUCTION("particle_reconstruction", "Particle Reconstruction"),
    MONOCHROME_TO_COLOR("monochrome_to_color", "Monochrome to Colour"),
    PARTICLE_DISINTEGRATION("particle_disintegration", "Particle Disintegration"),
    COLOR_DIFFUSION("color_diffusion", "Colour Diffusion"),
    RGB_SEPARATION("rgb_separation", "RGB Separation"),
    LIGHT_SWEEP("light_sweep", "Light Sweep"),
    MINIMAL_FADE("minimal_fade", "Minimal Transition"),
    NONE("none", "No Animation");

    companion object {
        fun fromKey(key: String?): AlbumAnimationStyle =
            entries.firstOrNull { it.key == key } ?: FULL_SEQUENCE
    }
}

enum class RevealDirection(val key: String, val displayName: String) {
    CENTER_OUT("center_out", "Center Out"),
    LEFT_TO_RIGHT("left_to_right", "Left to Right"),
    RIGHT_TO_LEFT("right_to_left", "Right to Left"),
    TOP_TO_BOTTOM("top_to_bottom", "Top to Bottom"),
    DIAGONAL("diagonal", "Diagonal");

    companion object {
        fun fromKey(key: String?): RevealDirection =
            entries.firstOrNull { it.key == key } ?: LEFT_TO_RIGHT
    }
}

data class AlbumAnimationConfig(
    val style: AlbumAnimationStyle = AlbumAnimationStyle.FULL_SEQUENCE,
    val totalDurationMs: Long = 1300L,
    val adaptiveSpeedEnabled: Boolean = true,
    val autoSkipForLyrics: Boolean = true,
    val respectReducedMotion: Boolean = true,
    // Particle reconstruction & disintegration (#9, #12)
    val particleCount: Int = 256,
    val particleSizeDp: Float = 3.5f,
    val particleSpread: Float = 1.0f,
    val particleSpeed: Float = 1.0f,
    val particleGlow: Float = 0.6f,
    // Monochrome formation (#10)
    val monochromeTint: Int = 0xFFFFFFFF.toInt(),
    val monochromeContrast: Float = 1.1f,
    val monochromeBrightness: Float = 1.0f,
    // Colour materialisation & diffusion (#11, #14)
    val revealDirection: RevealDirection = RevealDirection.CENTER_OUT,
    val diffusionIntensity: Float = 0.8f,
    val diffusionBlur: Float = 0.5f,
    // RGB chromatic separation (#13)
    val rgbSeparationEnabled: Boolean = true,
    val rgbSeparationDp: Float = 6f,
    val rgbIntensity: Float = 0.7f,
    // Light sweep (#15)
    val lightSweepEnabled: Boolean = true,
    val lightSweepWidth: Float = 0.25f,
    val lightSweepIntensity: Float = 0.7f,
    // Persistent subtle colour waves (#21)
    val colorWavesEnabled: Boolean = true,
    val colorWaveSpeed: Float = 0.6f,
    val colorWaveIntensity: Float = 0.5f,
    val colorWaveOpacity: Float = 0.28f
)

data class WordSyncConfig(
    val autoLoopLine: Boolean = true,
    val autoAdvanceLine: Boolean = true,
    val autoSaveOnTap: Boolean = true,
    val defaultLocalSpeed: Float = 0.75f,
    val nudgePrecisionMs: Long = 25L,
    val reactionOffsetMs: Long = 50L,
    val highlightEnabled: Boolean = true
)

internal object StartupSettingsStore {
    private const val PREFS = "app_startup_settings"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_DURATION_MS = "duration_ms"

    private val _state = MutableStateFlow(StartupAnimationConfig())
    val state: StateFlow<StartupAnimationConfig> = _state.asStateFlow()

    fun load(context: Context): StartupAnimationConfig {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val cfg = StartupAnimationConfig(
            enabled = p.getBoolean(KEY_ENABLED, true),
            durationMs = p.getLong(KEY_DURATION_MS, 1200L).coerceIn(1000L, 2500L)
        )
        _state.value = cfg
        return cfg
    }

    fun update(context: Context, transform: (StartupAnimationConfig) -> StartupAnimationConfig): StartupAnimationConfig {
        val next = transform(load(context))
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, next.enabled)
            .putLong(KEY_DURATION_MS, next.durationMs.coerceIn(1000L, 2500L))
            .apply()
        _state.value = next
        return next
    }
}

internal object AlbumAnimationSettingsStore {
    private const val PREFS = "album_animation_settings"
    private const val KEY_STYLE = "style"
    private const val KEY_DURATION_MS = "total_duration_ms"
    private const val KEY_ADAPTIVE = "adaptive_speed"
    private const val KEY_AUTO_SKIP = "auto_skip"
    private const val KEY_REDUCED_MOTION = "respect_reduced_motion"
    private const val KEY_PARTICLE_COUNT = "particle_count"
    private const val KEY_PARTICLE_SIZE = "particle_size"
    private const val KEY_PARTICLE_SPREAD = "particle_spread"
    private const val KEY_PARTICLE_SPEED = "particle_speed"
    private const val KEY_PARTICLE_GLOW = "particle_glow"
    private const val KEY_MONO_TINT = "mono_tint"
    private const val KEY_MONO_CONTRAST = "mono_contrast"
    private const val KEY_MONO_BRIGHTNESS = "mono_brightness"
    private const val KEY_REVEAL_DIR = "reveal_dir"
    private const val KEY_DIFFUSION_INTENSITY = "diffusion_intensity"
    private const val KEY_DIFFUSION_BLUR = "diffusion_blur"
    private const val KEY_RGB_ENABLED = "rgb_enabled"
    private const val KEY_RGB_DP = "rgb_dp"
    private const val KEY_RGB_INTENSITY = "rgb_intensity"
    private const val KEY_SWEEP_ENABLED = "sweep_enabled"
    private const val KEY_SWEEP_WIDTH = "sweep_width"
    private const val KEY_SWEEP_INTENSITY = "sweep_intensity"
    private const val KEY_WAVES_ENABLED = "waves_enabled"
    private const val KEY_WAVES_SPEED = "waves_speed"
    private const val KEY_WAVES_INTENSITY = "waves_intensity"
    private const val KEY_WAVES_OPACITY = "waves_opacity"

    private val _state = MutableStateFlow(AlbumAnimationConfig())
    val state: StateFlow<AlbumAnimationConfig> = _state.asStateFlow()

    fun load(context: Context): AlbumAnimationConfig {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val cfg = AlbumAnimationConfig(
            style = AlbumAnimationStyle.fromKey(p.getString(KEY_STYLE, null)),
            totalDurationMs = p.getLong(KEY_DURATION_MS, 1300L).coerceIn(400L, 3000L),
            adaptiveSpeedEnabled = p.getBoolean(KEY_ADAPTIVE, true),
            autoSkipForLyrics = p.getBoolean(KEY_AUTO_SKIP, true),
            respectReducedMotion = p.getBoolean(KEY_REDUCED_MOTION, true),
            particleCount = p.getInt(KEY_PARTICLE_COUNT, 256).coerceIn(64, 576),
            particleSizeDp = p.getFloat(KEY_PARTICLE_SIZE, 3.5f).coerceIn(1.5f, 8f),
            particleSpread = p.getFloat(KEY_PARTICLE_SPREAD, 1.0f).coerceIn(0.3f, 2.0f),
            particleSpeed = p.getFloat(KEY_PARTICLE_SPEED, 1.0f).coerceIn(0.4f, 2.5f),
            particleGlow = p.getFloat(KEY_PARTICLE_GLOW, 0.6f).coerceIn(0f, 1f),
            monochromeTint = p.getInt(KEY_MONO_TINT, 0xFFFFFFFF.toInt()),
            monochromeContrast = p.getFloat(KEY_MONO_CONTRAST, 1.1f).coerceIn(0.6f, 1.8f),
            monochromeBrightness = p.getFloat(KEY_MONO_BRIGHTNESS, 1.0f).coerceIn(0.5f, 1.5f),
            revealDirection = RevealDirection.fromKey(p.getString(KEY_REVEAL_DIR, null)),
            diffusionIntensity = p.getFloat(KEY_DIFFUSION_INTENSITY, 0.8f).coerceIn(0f, 1f),
            diffusionBlur = p.getFloat(KEY_DIFFUSION_BLUR, 0.5f).coerceIn(0f, 1f),
            rgbSeparationEnabled = p.getBoolean(KEY_RGB_ENABLED, true),
            rgbSeparationDp = p.getFloat(KEY_RGB_DP, 6f).coerceIn(0f, 18f),
            rgbIntensity = p.getFloat(KEY_RGB_INTENSITY, 0.7f).coerceIn(0f, 1f),
            lightSweepEnabled = p.getBoolean(KEY_SWEEP_ENABLED, true),
            lightSweepWidth = p.getFloat(KEY_SWEEP_WIDTH, 0.25f).coerceIn(0.1f, 0.6f),
            lightSweepIntensity = p.getFloat(KEY_SWEEP_INTENSITY, 0.7f).coerceIn(0f, 1f),
            colorWavesEnabled = p.getBoolean(KEY_WAVES_ENABLED, true),
            colorWaveSpeed = p.getFloat(KEY_WAVES_SPEED, 0.6f).coerceIn(0.1f, 2.0f),
            colorWaveIntensity = p.getFloat(KEY_WAVES_INTENSITY, 0.5f).coerceIn(0f, 1f),
            colorWaveOpacity = p.getFloat(KEY_WAVES_OPACITY, 0.28f).coerceIn(0f, 0.6f)
        )
        _state.value = cfg
        return cfg
    }

    fun update(context: Context, transform: (AlbumAnimationConfig) -> AlbumAnimationConfig): AlbumAnimationConfig {
        val next = transform(load(context))
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_STYLE, next.style.key)
            .putLong(KEY_DURATION_MS, next.totalDurationMs.coerceIn(400L, 3000L))
            .putBoolean(KEY_ADAPTIVE, next.adaptiveSpeedEnabled)
            .putBoolean(KEY_AUTO_SKIP, next.autoSkipForLyrics)
            .putBoolean(KEY_REDUCED_MOTION, next.respectReducedMotion)
            .putInt(KEY_PARTICLE_COUNT, next.particleCount.coerceIn(64, 576))
            .putFloat(KEY_PARTICLE_SIZE, next.particleSizeDp.coerceIn(1.5f, 8f))
            .putFloat(KEY_PARTICLE_SPREAD, next.particleSpread.coerceIn(0.3f, 2.0f))
            .putFloat(KEY_PARTICLE_SPEED, next.particleSpeed.coerceIn(0.4f, 2.5f))
            .putFloat(KEY_PARTICLE_GLOW, next.particleGlow.coerceIn(0f, 1f))
            .putInt(KEY_MONO_TINT, next.monochromeTint)
            .putFloat(KEY_MONO_CONTRAST, next.monochromeContrast.coerceIn(0.6f, 1.8f))
            .putFloat(KEY_MONO_BRIGHTNESS, next.monochromeBrightness.coerceIn(0.5f, 1.5f))
            .putString(KEY_REVEAL_DIR, next.revealDirection.key)
            .putFloat(KEY_DIFFUSION_INTENSITY, next.diffusionIntensity.coerceIn(0f, 1f))
            .putFloat(KEY_DIFFUSION_BLUR, next.diffusionBlur.coerceIn(0f, 1f))
            .putBoolean(KEY_RGB_ENABLED, next.rgbSeparationEnabled)
            .putFloat(KEY_RGB_DP, next.rgbSeparationDp.coerceIn(0f, 18f))
            .putFloat(KEY_RGB_INTENSITY, next.rgbIntensity.coerceIn(0f, 1f))
            .putBoolean(KEY_SWEEP_ENABLED, next.lightSweepEnabled)
            .putFloat(KEY_SWEEP_WIDTH, next.lightSweepWidth.coerceIn(0.1f, 0.6f))
            .putFloat(KEY_SWEEP_INTENSITY, next.lightSweepIntensity.coerceIn(0f, 1f))
            .putBoolean(KEY_WAVES_ENABLED, next.colorWavesEnabled)
            .putFloat(KEY_WAVES_SPEED, next.colorWaveSpeed.coerceIn(0.1f, 2.0f))
            .putFloat(KEY_WAVES_INTENSITY, next.colorWaveIntensity.coerceIn(0f, 1f))
            .putFloat(KEY_WAVES_OPACITY, next.colorWaveOpacity.coerceIn(0f, 0.6f))
            .apply()
        _state.value = next
        return next
    }
}

internal object WordSyncSettingsStore {
    private const val PREFS = "word_sync_settings"
    private const val KEY_AUTO_LOOP = "auto_loop"
    private const val KEY_AUTO_ADVANCE = "auto_advance"
    private const val KEY_AUTO_SAVE = "auto_save"
    private const val KEY_DEFAULT_SPEED = "default_speed"
    private const val KEY_PRECISION_MS = "precision_ms"
    private const val KEY_REACTION_OFFSET_MS = "reaction_offset_ms"
    private const val KEY_HIGHLIGHT_ENABLED = "highlight_enabled"

    private val _state = MutableStateFlow(WordSyncConfig())
    val state: StateFlow<WordSyncConfig> = _state.asStateFlow()

    fun load(context: Context): WordSyncConfig {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val cfg = WordSyncConfig(
            autoLoopLine = p.getBoolean(KEY_AUTO_LOOP, true),
            autoAdvanceLine = p.getBoolean(KEY_AUTO_ADVANCE, true),
            autoSaveOnTap = p.getBoolean(KEY_AUTO_SAVE, true),
            defaultLocalSpeed = p.getFloat(KEY_DEFAULT_SPEED, 0.75f).coerceIn(0.5f, 1.0f),
            nudgePrecisionMs = p.getLong(KEY_PRECISION_MS, 25L).coerceIn(10L, 100L),
            reactionOffsetMs = p.getLong(KEY_REACTION_OFFSET_MS, 50L).coerceIn(0L, 150L),
            highlightEnabled = p.getBoolean(KEY_HIGHLIGHT_ENABLED, true)
        )
        _state.value = cfg
        return cfg
    }

    fun update(context: Context, transform: (WordSyncConfig) -> WordSyncConfig): WordSyncConfig {
        val next = transform(load(context))
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_AUTO_LOOP, next.autoLoopLine)
            .putBoolean(KEY_AUTO_ADVANCE, next.autoAdvanceLine)
            .putBoolean(KEY_AUTO_SAVE, next.autoSaveOnTap)
            .putFloat(KEY_DEFAULT_SPEED, next.defaultLocalSpeed.coerceIn(0.5f, 1.0f))
            .putLong(KEY_PRECISION_MS, next.nudgePrecisionMs.coerceIn(10L, 100L))
            .putLong(KEY_REACTION_OFFSET_MS, next.reactionOffsetMs.coerceIn(0L, 150L))
            .putBoolean(KEY_HIGHLIGHT_ENABLED, next.highlightEnabled)
            .apply()
        _state.value = next
        return next
    }
}

internal object AppSettingsRegistry {
    fun init(context: Context) {
        StartupSettingsStore.load(context)
        AlbumAnimationSettingsStore.load(context)
        WordSyncSettingsStore.load(context)
    }
}

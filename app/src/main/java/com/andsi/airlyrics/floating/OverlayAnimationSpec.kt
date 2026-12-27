package com.andsi.airlyrics.floating

import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.Interpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator

enum class AnimationCost(val label: String) { LOWEST("Lowest"), LOW("Low"), MEDIUM("Medium"), HIGH("High") }

enum class LineChangeStyle {
    NONE, FADE, SLIDE, SLIDE_AND_FADE, SCROLL_STACK, SCALE_FOCUS,
    STEPPED_LED, SPRING_POP, PER_WORD_RISE, PER_CHARACTER_RISE, TYPEWRITER
}

enum class WordHighlightStyle {
    COLOUR_SWITCH, WIPE, FADE_PER_WORD, UNDERLINE_SWEEP, HOP, GLOW
}

enum class OverlayEasing { LINEAR, EASE_OUT, EASE_IN_OUT, OVERSHOOT, SPRING_SOFT, SPRING_BOUNCY }
enum class ShowHideStyle { FADE, SLIDE_EDGE, SCALE, STEPPED }
enum class InterludeStyle(val displayName: String) {
    DOT_ROW_FILLING("Dots"),
    EQUALIZER("Equalizer"),
    WAVEFORM("Waveform"),
    PROGRESS_BAR("Progress"),
    BREATHING("Breathing"),
    PULSING_DOTS("Pulse"),
    STATIC_NOTE("Note")
}
enum class TrackChangeStyle { CROSSFADE, SLIDE, INSTANT }

enum class OverlayPreset(val displayName: String) {
    INSTANT("Instant"),
    MINIMAL("Minimal"),
    FAST("Fast"),
    SPEED("Speed"),
    SOFT("Soft"),
    FLOW("Flow"),
    COOL("Cool"),
    BOUNCE("Bounce"),
    WAVE("Wave"),
    TYPEWRITER("Typewriter"),
    CINEMATIC("Cinematic"),
    KARAOKE("Karaoke"),
    CUSTOM("Custom")
}

data class OverlayAnimationSpec(
    val preset: OverlayPreset = OverlayPreset.SOFT,
    val lineStyle: LineChangeStyle = LineChangeStyle.SLIDE_AND_FADE,
    val lineDurationMs: Int = 380,
    val easing: OverlayEasing = OverlayEasing.EASE_IN_OUT,
    val travelDp: Float = 8f,
    val staggerMs: Int = 0,
    val lookAheadMs: Int = 0,
    val tempoAdaptive: Boolean = false,
    val neighbourScale: Float = 0.9f,
    val neighbourOpacity: Float = 0.55f,
    val wordStyle: WordHighlightStyle = WordHighlightStyle.WIPE,
    val edgeFeatherDp: Float = 14f,
    val leadingEdgeDot: Boolean = false,
    val wordGlowDp: Float = 0f,
    val estimatedWipe: Boolean = false,
    val showStyle: ShowHideStyle = ShowHideStyle.FADE,
    val hideStyle: ShowHideStyle = ShowHideStyle.FADE,
    val showHideDurationMs: Int = 250,
    val interludeStyle: InterludeStyle = InterludeStyle.DOT_ROW_FILLING,
    val trackChangeStyle: TrackChangeStyle = TrackChangeStyle.CROSSFADE,
    val trackChangeDurationMs: Int = 250,
    val paletteCrossfadeMs: Int = 400,
    val motionIntensity: Float = 1f,
    val respectReducedMotion: Boolean = true,
    val autoDegrade: Boolean = true
) {
    val cost: AnimationCost
        get() = when {
            lineStyle == LineChangeStyle.NONE && wordStyle == WordHighlightStyle.COLOUR_SWITCH -> AnimationCost.LOWEST
            lineStyle == LineChangeStyle.PER_CHARACTER_RISE -> AnimationCost.HIGH
            lineStyle in setOf(LineChangeStyle.SCROLL_STACK, LineChangeStyle.SPRING_POP, LineChangeStyle.TYPEWRITER) ||
                wordStyle in setOf(WordHighlightStyle.HOP, WordHighlightStyle.GLOW) || wordGlowDp > 0f -> AnimationCost.MEDIUM
            else -> AnimationCost.LOW
        }

    fun interpolator(): Interpolator = when (easing) {
        OverlayEasing.LINEAR -> LinearInterpolator()
        OverlayEasing.EASE_OUT -> DecelerateInterpolator()
        OverlayEasing.EASE_IN_OUT -> AccelerateDecelerateInterpolator()
        OverlayEasing.OVERSHOOT, OverlayEasing.SPRING_BOUNCY -> OvershootInterpolator(1.2f)
        OverlayEasing.SPRING_SOFT -> OvershootInterpolator(0.6f)
    }

    fun effectiveLineDurationMs(gapToNextMs: Long): Int {
        if (!tempoAdaptive || gapToNextMs <= 0L) return lineDurationMs
        return (gapToNextMs * 0.25).toInt().coerceIn(60, 300)
    }

    fun degraded(): OverlayAnimationSpec = when {
        lineStyle == LineChangeStyle.PER_CHARACTER_RISE -> copy(lineStyle = LineChangeStyle.PER_WORD_RISE)
        lineStyle == LineChangeStyle.PER_WORD_RISE || wordStyle != WordHighlightStyle.COLOUR_SWITCH ->
            copy(lineStyle = LineChangeStyle.FADE, wordStyle = WordHighlightStyle.COLOUR_SWITCH, wordGlowDp = 0f)
        lineStyle != LineChangeStyle.NONE -> copy(lineStyle = LineChangeStyle.NONE, lineDurationMs = 0)
        else -> this
    }

    companion object {
        fun fromPreset(preset: OverlayPreset): OverlayAnimationSpec = when (preset) {
            OverlayPreset.INSTANT -> OverlayAnimationSpec(preset, LineChangeStyle.NONE, 0, OverlayEasing.LINEAR, 0f, wordStyle = WordHighlightStyle.COLOUR_SWITCH, edgeFeatherDp = 0f)
            OverlayPreset.MINIMAL -> OverlayAnimationSpec(preset, LineChangeStyle.FADE, 180, OverlayEasing.EASE_OUT, 0f, wordStyle = WordHighlightStyle.COLOUR_SWITCH, edgeFeatherDp = 0f)
            OverlayPreset.FAST -> OverlayAnimationSpec(preset, LineChangeStyle.SLIDE_AND_FADE, 95, OverlayEasing.EASE_OUT, 4f, edgeFeatherDp = 0f)
            OverlayPreset.SPEED -> OverlayAnimationSpec(preset, LineChangeStyle.SLIDE_AND_FADE, 150, OverlayEasing.EASE_OUT, 8f, lookAheadMs = 100, tempoAdaptive = true, edgeFeatherDp = 0f)
            OverlayPreset.SOFT -> OverlayAnimationSpec(preset, LineChangeStyle.SLIDE_AND_FADE, 280, OverlayEasing.EASE_IN_OUT, 10f)
            OverlayPreset.FLOW -> OverlayAnimationSpec(preset, LineChangeStyle.SCROLL_STACK, 420, OverlayEasing.EASE_IN_OUT, 16f, neighbourScale = 0.88f, edgeFeatherDp = 10f)
            OverlayPreset.COOL -> OverlayAnimationSpec(preset, LineChangeStyle.STEPPED_LED, 160, OverlayEasing.LINEAR, 0f, edgeFeatherDp = 0f, leadingEdgeDot = true)
            OverlayPreset.BOUNCE -> OverlayAnimationSpec(preset, LineChangeStyle.SPRING_POP, 360, OverlayEasing.SPRING_BOUNCY, 10f, neighbourScale = 0.82f, wordStyle = WordHighlightStyle.HOP)
            OverlayPreset.WAVE -> OverlayAnimationSpec(preset, LineChangeStyle.PER_CHARACTER_RISE, 320, OverlayEasing.EASE_OUT, 14f, neighbourScale = 0.94f, staggerMs = 18, edgeFeatherDp = 16f)
            OverlayPreset.TYPEWRITER -> OverlayAnimationSpec(preset, LineChangeStyle.TYPEWRITER, 450, OverlayEasing.LINEAR, 0f, wordStyle = WordHighlightStyle.COLOUR_SWITCH)
            OverlayPreset.CINEMATIC -> OverlayAnimationSpec(preset, LineChangeStyle.SCALE_FOCUS, 620, OverlayEasing.EASE_IN_OUT, 6f, neighbourScale = 0.78f, lookAheadMs = 200, edgeFeatherDp = 20f)
            OverlayPreset.KARAOKE -> OverlayAnimationSpec(preset, LineChangeStyle.FADE, 140, OverlayEasing.EASE_OUT, 0f, neighbourScale = 0.96f, edgeFeatherDp = 8f, wordGlowDp = 5f)
            OverlayPreset.CUSTOM -> OverlayAnimationSpec(preset)
        }
    }
}

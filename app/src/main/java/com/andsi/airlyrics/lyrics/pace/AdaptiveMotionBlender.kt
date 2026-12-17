package com.andsi.airlyrics.lyrics.pace

import kotlin.math.roundToLong

/**
 * Pure Kotlin Stage 3 fusion helper combining Stage 1 [lyricPace] with Stage 2 audio [bpm]
 * (only when [confidence] >= 0.6f) to drive lyric transitions, ••• interlude pulse,
 * and visualizer motion scaling.
 */
object AdaptiveMotionBlender {
    const val MIN_AUDIO_CONFIDENCE = 0.6f
    const val HIGH_PHASE_CONFIDENCE = 0.75f

    fun blendPace(lyricPace: Float, bpm: Float, confidence: Float): Float {
        val lp = lyricPace.coerceIn(0f, 1f)
        if (confidence < MIN_AUDIO_CONFIDENCE || bpm !in 60f..180f) {
            return lp
        }
        val audioPace = ((bpm - 60f) / 120f).coerceIn(0f, 1f)
        return (0.70f * lp + 0.30f * audioPace).coerceIn(0f, 1f)
    }

    /**
     * Locks ••• pulse period to 60000 / BPM (halved/doubled into [500, 1400] ms)
     * when confident BPM is available; otherwise derives from [blendedPace].
     */
    fun computeInterludePulsePeriodMs(
        blendedPace: Float,
        bpm: Float,
        confidence: Float,
        adaptiveEnabled: Boolean,
        strength: Float
    ): Long {
        val baseline = 1100L
        if (!adaptiveEnabled || strength <= 0f) return baseline

        val target = if (confidence >= MIN_AUDIO_CONFIDENCE && bpm in 60f..180f) {
            var period = 60_000f / bpm
            while (period < 500f) period *= 2f
            while (period > 1400f) period /= 2f
            period.roundToLong().coerceIn(500L, 1400L)
        } else {
            val p = blendedPace.coerceIn(0f, 1f)
            (1350f - p * 800f).roundToLong().coerceIn(500L, 1400L)
        }
        val s = strength.coerceIn(0f, 1f)
        return (baseline + (target - baseline) * s).roundToLong().coerceIn(500L, 1400L)
    }

    /**
     * Scales visualizer motion speed within [0.7x, 1.4x] based on [blendedPace].
     */
    fun computeVisualizerSpeedScale(
        blendedPace: Float,
        adaptiveEnabled: Boolean,
        strength: Float,
        reducedMotionActive: Boolean
    ): Float {
        if (reducedMotionActive) return 0.7f
        if (!adaptiveEnabled || strength <= 0f) return 1.0f
        val raw = 0.7f + blendedPace.coerceIn(0f, 1f) * 0.7f
        return (1f + (raw - 1f) * strength.coerceIn(0f, 1f)).coerceIn(0.7f, 1.4f)
    }
}

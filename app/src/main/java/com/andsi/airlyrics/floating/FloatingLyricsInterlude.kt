package com.andsi.airlyrics.floating

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.SystemClock
import android.text.style.ReplacementSpan
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.TextView
import com.andsi.airlyrics.R
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sin

private const val DOT_COUNT = 3
internal const val INTERLUDE_COUNTDOWN_MS = 3_000L
internal const val INTERLUDE_DOTS = "•••"

internal data class InterludeLine(val index: Int, val timeMs: Long)

internal data class LyricsInterlude(
    val previousLine: InterludeLine?,
    val nextLine: InterludeLine,
    val wordOnly: Boolean,
) {
    val intervalStartMs: Long get() = previousLine?.timeMs ?: 0L
    val intervalMs: Long get() = nextLine.timeMs - intervalStartMs
    val countdownStartMs: Long get() = if (previousLine == null) 0L else nextLine.timeMs - INTERLUDE_COUNTDOWN_MS

    fun dotBoundaryMs(index: Int): Long {
        val durationMs = nextLine.timeMs - countdownStartMs
        val baseOffsetMs = (durationMs / DOT_COUNT) * index
        val remainderOffsetMs = ((durationMs % DOT_COUNT) * index) / DOT_COUNT
        return countdownStartMs + baseOffsetMs + remainderOffsetMs
    }

    fun nextBoundaryMs(positionMs: Long): Long {
        for (index in 0 until DOT_COUNT) {
            val boundaryMs = dotBoundaryMs(index)
            if (boundaryMs > positionMs) return boundaryMs
        }
        return nextLine.timeMs
    }
}

internal class InterludeDotsSpan(
    private val view: TextView,
    private val interlude: LyricsInterlude,
    private val positionMs: () -> Long,
    private val style: InterludeStyle = InterludeStyle.DOT_ROW_FILLING,
    private val isPlaying: () -> Boolean,
) : ReplacementSpan() {
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val barRect = RectF()
    private val fontMetrics = Paint.FontMetrics()

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            contentDescription = view.context.getText(R.string.ui_lyrics_interlude)
        }
    }

    override fun getSize(
        paint: Paint,
        text: CharSequence,
        start: Int,
        end: Int,
        fm: Paint.FontMetricsInt?,
    ): Int {
        fm?.let { paint.getFontMetricsInt(it) }
        val widthEm = when (style) {
            InterludeStyle.EQUALIZER -> 2.1f
            InterludeStyle.WAVEFORM -> 2.6f
            InterludeStyle.PROGRESS_BAR -> 3.4f
            InterludeStyle.BREATHING -> 1.4f
            InterludeStyle.STATIC_NOTE -> 1.1f
            InterludeStyle.DOT_ROW_FILLING, InterludeStyle.PULSING_DOTS -> WIDTH_EM
        }
        return ceil(paint.textSize * widthEm).toInt()
    }

    override fun draw(
        canvas: Canvas,
        text: CharSequence,
        start: Int,
        end: Int,
        x: Float,
        top: Int,
        y: Int,
        bottom: Int,
        paint: Paint,
    ) {
        val position = positionMs()
        val animate = ValueAnimator.areAnimatorsEnabled()
        val textSize = paint.textSize
        paint.getFontMetrics(fontMetrics)
        val centerY = y + ((fontMetrics.ascent + fontMetrics.descent) / 2f)
        dotPaint.color = paint.color

        val keepAnimating = when (style) {
            InterludeStyle.EQUALIZER -> drawEqualizer(canvas, x, centerY, textSize, paint.alpha, animate)
            InterludeStyle.WAVEFORM -> drawWaveform(canvas, x, centerY, textSize, paint.alpha, animate)
            InterludeStyle.PROGRESS_BAR -> drawProgressBar(canvas, x, centerY, textSize, paint.alpha, position, animate)
            InterludeStyle.BREATHING -> drawBreathing(canvas, x, centerY, textSize, paint.alpha, animate)
            InterludeStyle.PULSING_DOTS -> drawPulsingDots(canvas, x, centerY, textSize, paint.alpha, animate)
            InterludeStyle.STATIC_NOTE -> drawFloatingNote(canvas, x, centerY, textSize, paint, animate)
            InterludeStyle.DOT_ROW_FILLING -> drawDotRowFilling(canvas, x, top, centerY, textSize, paint.alpha, position, animate)
        }

        if (keepAnimating && isPlaying() && view.isAttachedToWindow && view.isShown &&
            (view.windowVisibility == View.VISIBLE)
        ) {
            view.postInvalidateOnAnimation()
        }
    }

    private fun drawDotRowFilling(
        canvas: Canvas,
        x: Float,
        top: Int,
        centerY: Float,
        textSize: Float,
        baseAlpha: Int,
        position: Long,
        animate: Boolean
    ): Boolean {
        val radius = textSize * RADIUS_EM
        val spacing = textSize * SPACING_EM
        val peakRise = (centerY - radius - top).coerceIn(0f, textSize * RISE_EM)
        var animatingDot = false
        for (index in 0 until DOT_COUNT) {
            val startMs = interlude.dotBoundaryMs(index)
            val endMs = interlude.dotBoundaryMs(index + 1)
            val fill: Float
            val rise: Float
            if (animate && (position in (startMs until endMs))) {
                animatingDot = true
                val progress = (position - startMs).toFloat() / (endMs - startMs)
                fill = easeInOut.getInterpolation(progress)
                val liftProgress = if (progress < RISE_PEAK_PROGRESS) {
                    progress / RISE_PEAK_PROGRESS
                } else {
                    (1f - progress) / (1f - RISE_PEAK_PROGRESS)
                }
                rise = peakRise * easeInOut.getInterpolation(liftProgress)
            } else {
                fill = if (position >= startMs) 1f else 0f
                rise = 0f
            }
            val opacity = DIM_ALPHA + ((1f - DIM_ALPHA) * fill)
            dotPaint.alpha = (baseAlpha * opacity).roundToInt()
            val centerX = x + radius + (index * spacing)
            canvas.drawCircle(centerX, centerY - rise, radius, dotPaint)
        }
        return animatingDot
    }

    private fun drawPulsingDots(
        canvas: Canvas,
        x: Float,
        centerY: Float,
        textSize: Float,
        baseAlpha: Int,
        animate: Boolean
    ): Boolean {
        val t = if (animate) (SystemClock.uptimeMillis() % 1400L) / 1400f * (2f * PI.toFloat()) else 0f
        val baseR = textSize * RADIUS_EM
        val spacing = textSize * SPACING_EM
        for (index in 0 until DOT_COUNT) {
            val wave = ((sin(t - index * 0.9f) + 1f) * 0.5f)
            dotPaint.alpha = (baseAlpha * (0.3f + 0.7f * wave)).roundToInt()
            val r = baseR * (0.8f + 0.3f * wave)
            canvas.drawCircle(x + baseR + index * spacing, centerY, r, dotPaint)
        }
        return animate
    }

    private fun drawEqualizer(
        canvas: Canvas,
        x: Float,
        centerY: Float,
        textSize: Float,
        baseAlpha: Int,
        animate: Boolean
    ): Boolean {
        val barCount = 5
        val barW = textSize * 0.14f
        val gap = textSize * 0.18f
        val maxH = textSize * 0.78f
        val minH = textSize * 0.22f
        val t = if (animate) SystemClock.uptimeMillis() / 180f else 0f
        for (i in 0 until barCount) {
            val wave = ((sin(t * (1f + i * 0.17f) + i * 1.1f) + 1f) * 0.5f)
            val h = minH + (maxH - minH) * wave
            dotPaint.alpha = (baseAlpha * (0.55f + 0.45f * wave)).roundToInt()
            val left = x + i * (barW + gap)
            barRect.set(left, centerY - h / 2f, left + barW, centerY + h / 2f)
            canvas.drawRoundRect(barRect, barW / 2f, barW / 2f, dotPaint)
        }
        return animate
    }

    private fun drawWaveform(
        canvas: Canvas,
        x: Float,
        centerY: Float,
        textSize: Float,
        baseAlpha: Int,
        animate: Boolean
    ): Boolean {
        val count = 7
        val r = textSize * 0.11f
        val spacing = textSize * 0.34f
        val amp = textSize * 0.24f
        val t = if (animate) (SystemClock.uptimeMillis() % 1600L) / 1600f * (2f * PI.toFloat()) else 0f
        for (i in 0 until count) {
            val phase = sin(t - i * 0.75f)
            val alphaFactor = 0.4f + 0.6f * ((phase + 1f) * 0.5f)
            dotPaint.alpha = (baseAlpha * alphaFactor).roundToInt()
            canvas.drawCircle(x + r + i * spacing, centerY + phase * amp, r, dotPaint)
        }
        return animate
    }

    private fun drawProgressBar(
        canvas: Canvas,
        x: Float,
        centerY: Float,
        textSize: Float,
        baseAlpha: Int,
        position: Long,
        animate: Boolean
    ): Boolean {
        val totalW = textSize * 3.1f
        val barH = textSize * 0.18f
        val startMs = interlude.countdownStartMs
        val spanMs = (interlude.nextLine.timeMs - startMs).coerceAtLeast(1L)
        val progress = ((position - startMs).toFloat() / spanMs).coerceIn(0f, 1f)

        trackPaint.color = dotPaint.color
        trackPaint.alpha = (baseAlpha * 0.28f).roundToInt()
        barRect.set(x, centerY - barH / 2f, x + totalW, centerY + barH / 2f)
        canvas.drawRoundRect(barRect, barH / 2f, barH / 2f, trackPaint)

        dotPaint.alpha = baseAlpha
        val fillW = (totalW * progress).coerceAtLeast(barH)
        barRect.set(x, centerY - barH / 2f, x + fillW, centerY + barH / 2f)
        canvas.drawRoundRect(barRect, barH / 2f, barH / 2f, dotPaint)
        return animate
    }

    private fun drawBreathing(
        canvas: Canvas,
        x: Float,
        centerY: Float,
        textSize: Float,
        baseAlpha: Int,
        animate: Boolean
    ): Boolean {
        val t = if (animate) ((sin(SystemClock.uptimeMillis() / 420f) + 1f) * 0.5f) else 0.5f
        val cx = x + textSize * 0.55f
        val outerR = textSize * (0.28f + 0.16f * t)
        val innerR = textSize * (0.14f + 0.05f * t)

        trackPaint.color = dotPaint.color
        trackPaint.style = Paint.Style.STROKE
        trackPaint.strokeWidth = (textSize * 0.07f).coerceAtLeast(2f)
        trackPaint.alpha = (baseAlpha * (0.25f + 0.45f * (1f - t))).roundToInt()
        canvas.drawCircle(cx, centerY, outerR, trackPaint)
        trackPaint.style = Paint.Style.FILL

        dotPaint.alpha = (baseAlpha * (0.65f + 0.35f * t)).roundToInt()
        canvas.drawCircle(cx, centerY, innerR, dotPaint)
        return animate
    }

    private fun drawFloatingNote(
        canvas: Canvas,
        x: Float,
        centerY: Float,
        textSize: Float,
        paint: Paint,
        animate: Boolean
    ): Boolean {
        val bob = if (animate) sin(SystemClock.uptimeMillis() / 360f) * (textSize * 0.1f) else 0f
        dotPaint.set(paint)
        dotPaint.alpha = paint.alpha
        val fm = dotPaint.fontMetrics
        val baseline = centerY - ((fm.ascent + fm.descent) / 2f) + bob
        canvas.drawText("♪", x + textSize * 0.15f, baseline, dotPaint)
        return animate
    }

    private companion object {
        const val RADIUS_EM = 0.18f
        const val SPACING_EM = 0.48f
        const val WIDTH_EM = (2 * RADIUS_EM) + ((DOT_COUNT - 1) * SPACING_EM)
        const val DIM_ALPHA = 0.35f
        const val RISE_EM = 0.14f
        const val RISE_PEAK_PROGRESS = 0.8f
        val easeInOut = AccelerateDecelerateInterpolator()
    }
}

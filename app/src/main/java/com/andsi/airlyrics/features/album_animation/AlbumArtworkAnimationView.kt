package com.andsi.airlyrics.features.album_animation

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import android.animation.ValueAnimator
import com.andsi.airlyrics.features.settings.AlbumAnimationConfig
import com.andsi.airlyrics.features.settings.AlbumAnimationSettingsStore
import com.andsi.airlyrics.features.settings.AlbumAnimationStyle
import com.andsi.airlyrics.features.settings.RevealDirection
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Self-contained Album Artwork Animation renderer supporting:
 * - Particle-based reconstruction (#9) & disintegration (#12)
 * - Monochrome formation (#10) & original colour materialisation (#11)
 * - RGB chromatic separation (#13), organic colour diffusion (#14), light-sweep reveal (#15)
 * - Adaptive 1.3s timeline (#16, #17) & automatic skipping when lyrics approach (#18)
 * - Persistent subtle colour waves (#21) & selectable styles (#22)
 *
 * Pre-allocates particle arrays and Paint objects on artwork change to avoid per-frame GC.
 */
internal class AlbumArtworkAnimationView(context: Context) : View(context) {

    private data class Particle(
        var normX: Float,
        var normY: Float,
        var scatterDx: Float,
        var scatterDy: Float,
        var color: Int,
        var monoColor: Int
    )

    private var config: AlbumAnimationConfig = AlbumAnimationSettingsStore.load(context)
    private var currentBitmap: Bitmap? = null
    private var previousBitmap: Bitmap? = null
    private var particles: Array<Particle> = emptyArray()
    private var outgoingParticles: Array<Particle> = emptyArray()

    private var animStartMs = 0L
    private var effectiveDurationMs = 1300L
    private var isAnimating = false
    private var isSettled = false
    private var wavePhase = 0f

    private val artPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val monoPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val rgbPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sweepPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val drawRect = RectF()
    private val rgbRect = RectF()
    private val clipPath = Path()
    private val colorMatrix = ColorMatrix()
    private var cornerRadiusPx = 0f

    private var waveColors = intArrayOf(0xFF448AFF.toInt(), 0xFFFF4081.toInt(), 0xFF7C4DFF.toInt())

    private val frameTick = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow) return
            val now = SystemClock.uptimeMillis()
            val shouldContinue = isAnimating || (isSettled && config.colorWavesEnabled && config.colorWaveOpacity > 0.01f)
            if (shouldContinue) {
                wavePhase = ((now % 12_000L) / 12_000f) * (2f * PI.toFloat())
                invalidate()
                if (isAnimating) {
                    postOnAnimation(this)
                } else {
                    postOnAnimationDelayed(this, 33L)
                }
            }
        }
    }

    init {
        cornerRadiusPx = 18f * resources.displayMetrics.density
    }

    fun setCornerRadiusDp(dp: Float) {
        cornerRadiusPx = dp * resources.displayMetrics.density
        invalidate()
    }

    fun setWavePalette(colors: IntArray) {
        if (colors.isNotEmpty()) {
            waveColors = colors
        }
    }

    fun setArtwork(bitmap: Bitmap?, availableLeadMs: Long = Long.MAX_VALUE) {
        config = AlbumAnimationSettingsStore.load(context)
        if (bitmap == null || bitmap.isRecycled) {
            previousBitmap = currentBitmap
            currentBitmap = null
            particles = emptyArray()
            isAnimating = false
            isSettled = false
            invalidate()
            return
        }
        if (bitmap == currentBitmap) return

        if (currentBitmap != null && !currentBitmap!!.isRecycled &&
            (config.style == AlbumAnimationStyle.PARTICLE_DISINTEGRATION || config.style == AlbumAnimationStyle.FULL_SEQUENCE)
        ) {
            previousBitmap = currentBitmap
            outgoingParticles = sampleParticles(currentBitmap!!, config.particleCount.coerceAtMost(196))
        } else {
            previousBitmap = null
            outgoingParticles = emptyArray()
        }

        currentBitmap = bitmap
        particles = sampleParticles(bitmap, config.particleCount)
        updateMonoFilter()

        val reducedMotion = config.respectReducedMotion && !ValueAnimator.areAnimatorsEnabled()
        if (reducedMotion || config.style == AlbumAnimationStyle.NONE) {
            isAnimating = false
            isSettled = true
            invalidate()
            return
        }

        var targetDuration = config.totalDurationMs.coerceAtLeast(300L)
        if (config.adaptiveSpeedEnabled && availableLeadMs < Long.MAX_VALUE) {
            when {
                config.autoSkipForLyrics && availableLeadMs < 550L -> {
                    isAnimating = false
                    isSettled = true
                    invalidate()
                    return
                }
                availableLeadMs < targetDuration + 250L -> {
                    targetDuration = (availableLeadMs - 200L).coerceIn(350L, targetDuration)
                }
            }
        }

        effectiveDurationMs = targetDuration
        animStartMs = SystemClock.uptimeMillis()
        isAnimating = true
        isSettled = false
        removeCallbacks(frameTick)
        postOnAnimation(frameTick)
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        removeCallbacks(frameTick)
        if (isAnimating || (isSettled && config.colorWavesEnabled)) {
            postOnAnimation(frameTick)
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(frameTick)
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        drawRect.set(0f, 0f, w.toFloat(), h.toFloat())
        clipPath.reset()
        clipPath.addRoundRect(drawRect, cornerRadiusPx, cornerRadiusPx, Path.Direction.CW)
    }

    override fun onDraw(canvas: Canvas) {
        val bmp = currentBitmap?.takeUnless { it.isRecycled } ?: return
        if (width <= 0 || height <= 0) return

        val save = canvas.save()
        canvas.clipPath(clipPath)

        val now = SystemClock.uptimeMillis()
        val rawProgress = if (isAnimating) {
            ((now - animStartMs).toFloat() / effectiveDurationMs.toFloat()).coerceIn(0f, 1f)
        } else 1f

        if (isAnimating && rawProgress >= 1f) {
            isAnimating = false
            isSettled = true
            outgoingParticles = emptyArray()
            previousBitmap = null
        }

        when (config.style) {
            AlbumAnimationStyle.NONE -> drawSettled(canvas, bmp)
            AlbumAnimationStyle.MINIMAL_FADE -> {
                artPaint.alpha = (rawProgress * 255).toInt().coerceIn(0, 255)
                canvas.drawBitmap(bmp, null, drawRect, artPaint)
                artPaint.alpha = 255
            }
            AlbumAnimationStyle.PARTICLE_RECONSTRUCTION -> drawParticlePhase(canvas, bmp, rawProgress, fullColor = true)
            AlbumAnimationStyle.PARTICLE_DISINTEGRATION -> {
                if (rawProgress < 0.45f && outgoingParticles.isNotEmpty()) {
                    drawOutgoingParticles(canvas, rawProgress / 0.45f)
                } else {
                    val p = ((rawProgress - 0.45f) / 0.55f).coerceIn(0f, 1f)
                    drawParticlePhase(canvas, bmp, p, fullColor = true)
                }
            }
            AlbumAnimationStyle.MONOCHROME_TO_COLOR -> drawMonochromeToColor(canvas, bmp, rawProgress)
            AlbumAnimationStyle.COLOR_DIFFUSION -> drawColorDiffusion(canvas, bmp, rawProgress)
            AlbumAnimationStyle.RGB_SEPARATION -> drawRgbSeparation(canvas, bmp, rawProgress)
            AlbumAnimationStyle.LIGHT_SWEEP -> drawLightSweep(canvas, bmp, rawProgress)
            AlbumAnimationStyle.FULL_SEQUENCE -> drawFullSequence(canvas, bmp, rawProgress)
        }

        if ((isSettled || rawProgress >= 0.85f) && config.colorWavesEnabled && config.colorWaveOpacity > 0.01f) {
            drawPersistentColorWaves(canvas, if (isSettled) 1f else (rawProgress - 0.85f) / 0.15f)
        }

        canvas.restoreToCount(save)
    }

    private fun drawSettled(canvas: Canvas, bmp: Bitmap) {
        artPaint.alpha = 255
        canvas.drawBitmap(bmp, null, drawRect, artPaint)
    }

    private fun drawFullSequence(canvas: Canvas, bmp: Bitmap, p: Float) {
        // 0.00 - 0.19 (0-250ms): Particle convergence
        // 0.19 - 0.42 (250-550ms): Monochrome formation
        // 0.42 - 0.85 (550-1100ms): Colour materialisation + diffusion + optional RGB/sweep
        // 0.85 - 1.00 (1100-1300ms): Settling
        when {
            p < 0.19f -> {
                if (outgoingParticles.isNotEmpty() && p < 0.10f) {
                    drawOutgoingParticles(canvas, p / 0.10f)
                }
                val conv = (p / 0.19f).coerceIn(0f, 1f)
                drawParticlePhase(canvas, bmp, conv, fullColor = false)
            }
            p < 0.42f -> {
                val monoP = ((p - 0.19f) / 0.23f).coerceIn(0f, 1f)
                if (monoP < 0.4f) {
                    drawParticlePhase(canvas, bmp, 1f, fullColor = false)
                }
                monoPaint.alpha = (monoP * 255).toInt().coerceIn(0, 255)
                canvas.drawBitmap(bmp, null, drawRect, monoPaint)
                monoPaint.alpha = 255
            }
            p < 0.85f -> {
                val colP = ((p - 0.42f) / 0.43f).coerceIn(0f, 1f)
                drawColorDiffusion(canvas, bmp, colP)
                if (config.rgbSeparationEnabled && colP < 0.45f) {
                    drawRgbOverlay(canvas, bmp, 1f - (colP / 0.45f))
                }
                if (config.lightSweepEnabled) {
                    drawSweepBeam(canvas, colP)
                }
            }
            else -> {
                val settleP = ((p - 0.85f) / 0.15f).coerceIn(0f, 1f)
                monoPaint.alpha = ((1f - settleP) * 60).toInt().coerceIn(0, 60)
                canvas.drawBitmap(bmp, null, drawRect, monoPaint)
                artPaint.alpha = (200 + settleP * 55).toInt().coerceIn(0, 255)
                canvas.drawBitmap(bmp, null, drawRect, artPaint)
                artPaint.alpha = 255
            }
        }
    }

    private fun drawParticlePhase(canvas: Canvas, bmp: Bitmap, progress: Float, fullColor: Boolean) {
        val eased = 1f - (1f - progress) * (1f - progress) * (1f - progress)
        val spread = config.particleSpread * min(width, height) * 0.45f * (1f - eased)
        val radius = config.particleSizeDp * resources.displayMetrics.density * (1.25f - 0.35f * eased)

        for (pt in particles) {
            val cx = pt.normX * width + pt.scatterDx * spread
            val cy = pt.normY * height + pt.scatterDy * spread
            particlePaint.color = if (fullColor) pt.color else pt.monoColor
            particlePaint.alpha = (80 + eased * 175).toInt().coerceIn(0, 255)
            if (config.particleGlow > 0.05f && eased < 0.9f) {
                glowPaint.color = particlePaint.color
                glowPaint.alpha = (particlePaint.alpha * 0.25f * config.particleGlow).toInt().coerceIn(0, 90)
                canvas.drawCircle(cx, cy, radius * 1.9f, glowPaint)
            }
            canvas.drawCircle(cx, cy, radius, particlePaint)
        }
        if (eased > 0.65f) {
            val imgAlpha = ((eased - 0.65f) / 0.35f * 255).toInt().coerceIn(0, 255)
            val paint = if (fullColor) artPaint else monoPaint
            paint.alpha = imgAlpha
            canvas.drawBitmap(bmp, null, drawRect, paint)
            paint.alpha = 255
        }
    }

    private fun drawOutgoingParticles(canvas: Canvas, progress: Float) {
        val eased = progress * progress
        val spread = config.particleSpread * min(width, height) * 0.5f * eased
        val radius = config.particleSizeDp * resources.displayMetrics.density * (1f - 0.4f * eased)
        val alpha = ((1f - eased) * 220).toInt().coerceIn(0, 255)
        for (pt in outgoingParticles) {
            val cx = pt.normX * width + pt.scatterDx * spread
            val cy = pt.normY * height + pt.scatterDy * spread
            particlePaint.color = pt.color
            particlePaint.alpha = alpha
            canvas.drawCircle(cx, cy, radius.coerceAtLeast(1f), particlePaint)
        }
    }

    private fun drawMonochromeToColor(canvas: Canvas, bmp: Bitmap, progress: Float) {
        monoPaint.alpha = 255
        canvas.drawBitmap(bmp, null, drawRect, monoPaint)
        artPaint.alpha = (progress * 255).toInt().coerceIn(0, 255)
        canvas.drawBitmap(bmp, null, drawRect, artPaint)
        artPaint.alpha = 255
    }

    private fun drawColorDiffusion(canvas: Canvas, bmp: Bitmap, progress: Float) {
        monoPaint.alpha = 255
        canvas.drawBitmap(bmp, null, drawRect, monoPaint)

        val save = canvas.saveLayer(drawRect, null)
        artPaint.alpha = 255
        canvas.drawBitmap(bmp, null, drawRect, artPaint)

        val cx = width * 0.5f
        val cy = height * 0.5f
        val maxR = sqrt((width * width + height * height).toFloat()) * 0.75f
        val r = (maxR * progress * (0.85f + 0.35f * config.diffusionIntensity)).coerceAtLeast(1f)
        val softEdge = (r * (0.25f + 0.45f * config.diffusionBlur)).coerceAtLeast(1f)

        val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            shader = RadialGradient(
                cx, cy, r,
                intArrayOf(Color.BLACK, Color.BLACK, Color.TRANSPARENT),
                floatArrayOf(0f, ((r - softEdge) / r).coerceIn(0f, 0.95f), 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(drawRect, maskPaint)
        canvas.restoreToCount(save)
    }

    private fun drawRgbSeparation(canvas: Canvas, bmp: Bitmap, progress: Float) {
        drawSettled(canvas, bmp)
        drawRgbOverlay(canvas, bmp, 1f - progress)
    }

    private fun drawRgbOverlay(canvas: Canvas, bmp: Bitmap, strength: Float) {
        if (strength <= 0.02f) return
        val shift = config.rgbSeparationDp * resources.displayMetrics.density * strength * config.rgbIntensity
        rgbPaint.alpha = (strength * 140 * config.rgbIntensity).toInt().coerceIn(0, 180)
        rgbRect.set(drawRect)
        rgbRect.offset(-shift, 0f)
        canvas.drawBitmap(bmp, null, rgbRect, rgbPaint)
        rgbRect.set(drawRect)
        rgbRect.offset(shift, 0f)
        canvas.drawBitmap(bmp, null, rgbRect, rgbPaint)
    }

    private fun drawLightSweep(canvas: Canvas, bmp: Bitmap, progress: Float) {
        drawMonochromeToColor(canvas, bmp, progress)
        drawSweepBeam(canvas, progress)
    }

    private fun drawSweepBeam(canvas: Canvas, progress: Float) {
        val beamW = width * config.lightSweepWidth
        val x = -beamW + (width + beamW * 2f) * progress
        val alpha = (sin(progress * PI).toFloat() * 140 * config.lightSweepIntensity).toInt().coerceIn(0, 160)
        if (alpha <= 2) return
        sweepPaint.shader = LinearGradient(
            x - beamW * 0.5f, 0f, x + beamW * 0.5f, height * 0.4f,
            intArrayOf(Color.TRANSPARENT, Color.argb(alpha, 255, 255, 255), Color.TRANSPARENT),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(drawRect, sweepPaint)
    }

    private fun drawPersistentColorWaves(canvas: Canvas, fadeIn: Float) {
        val alpha = (255 * config.colorWaveOpacity * config.colorWaveIntensity * fadeIn).toInt().coerceIn(0, 140)
        if (alpha <= 2) return
        val angle = wavePhase * config.colorWaveSpeed
        val dx = cos(angle) * width * 0.35f
        val dy = sin(angle) * height * 0.35f
        val c0 = Color.argb(alpha, Color.red(waveColors[0]), Color.green(waveColors[0]), Color.blue(waveColors[0]))
        val c1 = Color.argb(alpha / 2, Color.red(waveColors.getOrElse(1) { waveColors[0] }), Color.green(waveColors.getOrElse(1) { waveColors[0] }), Color.blue(waveColors.getOrElse(1) { waveColors[0] }))
        wavePaint.shader = LinearGradient(
            width * 0.5f - dx, height * 0.5f - dy,
            width * 0.5f + dx, height * 0.5f + dy,
            intArrayOf(c0, Color.TRANSPARENT, c1),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(drawRect, wavePaint)
    }

    private fun updateMonoFilter() {
        colorMatrix.setSaturation(0f)
        val c = config.monochromeContrast
        val b = (config.monochromeBrightness - 1f) * 80f
        val t = (1f - c) * 128f + b
        val contrastMatrix = ColorMatrix(
            floatArrayOf(
                c, 0f, 0f, 0f, t,
                0f, c, 0f, 0f, t,
                0f, 0f, c, 0f, t,
                0f, 0f, 0f, 1f, 0f
            )
        )
        colorMatrix.postConcat(contrastMatrix)
        monoPaint.colorFilter = ColorMatrixColorFilter(colorMatrix)
    }

    private fun sampleParticles(bmp: Bitmap, count: Int): Array<Particle> {
        val cols = sqrt(count.toFloat()).toInt().coerceIn(8, 24)
        val rows = cols
        val scaled = Bitmap.createScaledBitmap(bmp, cols, rows, true)
        val rng = Random(bmp.width * 31 + bmp.height)
        val list = ArrayList<Particle>(cols * rows)
        val tintR = Color.red(config.monochromeTint)
        val tintG = Color.green(config.monochromeTint)
        val tintB = Color.blue(config.monochromeTint)

        for (y in 0 until rows) {
            for (x in 0 until cols) {
                val pixel = scaled.getPixel(x, y)
                val luma = (0.299f * Color.red(pixel) + 0.587f * Color.green(pixel) + 0.114f * Color.blue(pixel)) / 255f
                val mono = Color.rgb(
                    (luma * tintR).toInt().coerceIn(0, 255),
                    (luma * tintG).toInt().coerceIn(0, 255),
                    (luma * tintB).toInt().coerceIn(0, 255)
                )
                val angle = rng.nextFloat() * 2f * PI.toFloat()
                val dist = 0.4f + rng.nextFloat() * 0.8f
                list += Particle(
                    normX = (x + 0.5f) / cols.toFloat(),
                    normY = (y + 0.5f) / rows.toFloat(),
                    scatterDx = cos(angle) * dist,
                    scatterDy = sin(angle) * dist,
                    color = pixel,
                    monoColor = mono
                )
            }
        }
        if (scaled !== bmp && !scaled.isRecycled) scaled.recycle()
        return list.toTypedArray()
    }
}

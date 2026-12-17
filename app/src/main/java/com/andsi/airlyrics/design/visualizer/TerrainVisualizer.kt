package com.andsi.airlyrics.design.visualizer

import android.graphics.Canvas
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * C3 + C12 + C14: Terrain visualizer with perspective ridge spacing,
 * front-to-back horizon occlusion, and 32-band spectrum support.
 */
internal class TerrainVisualizer(
    private val bucketRenderer: DotBucketRenderer = DotBucketRenderer()
) : BackgroundVisualizer {
    private val noise = VisualizerNoise(1L)
    private var width = 0
    private var height = 0
    private var palette = VisualizerPalette.NOTHING
    private var timeSec = 0f
    private var bass = 0f
    private var mid = 0f
    private var treble = 0f
    private val spectrum = FloatArray(32)
    private val minYPerCol = FloatArray(68)
    var energy = 0.6f

    override fun configure(seed: Long, width: Int, height: Int, palette: VisualizerPalette) {
        this.width = width
        this.height = height
        this.palette = palette
        noise.reseed(seed)
    }

    override fun setPalette(palette: VisualizerPalette) {
        this.palette = palette
    }

    override fun update(dtMs: Long, audio: AudioFeatures) {
        timeSec += dtMs.coerceIn(0L, 250L) / 1000f
        val phasePulse = if (audio.beatPhaseConfidence >= 0.75f) {
            kotlin.math.max(0f, kotlin.math.cos(audio.beatPhase * 2f * kotlin.math.PI.toFloat())) * 0.14f
        } else 0f
        bass = (audio.bass + phasePulse).coerceIn(0f, 1f)
        mid = audio.mid
        treble = audio.treble
        val len = min(spectrum.size, audio.spectrum.size)
        for (i in 0 until len) spectrum[i] = audio.spectrum[i]
    }

    override fun draw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        bucketRenderer.beginFrame(width, height, palette)

        val scaleX = width / DotBucketRenderer.LOGICAL_W
        val scaleY = height / DotBucketRenderer.LOGICAL_H
        val scale = min(scaleX, scaleY)

        val lines = 16
        val cols = 68
        minYPerCol.fill(Float.MAX_VALUE)

        // Subtle treble-reactive starfield above the horizon
        for (syIdx in 0 until 4) {
            val py = (8f + syIdx * 12f) * scaleY
            for (sxIdx in 0 until 14) {
                val lx = 14f + sxIdx * 24f
                val bgN = noise.n2(sxIdx * 0.25f - timeSec * 0.08f + noise.ox, syIdx * 0.25f + noise.oy)
                if (bgN > 0.48f) {
                    val bgColorV = 0.5f + 0.5f * sin(sxIdx * 0.16f - syIdx * 0.14f + timeSec * 0.5f)
                    val twinkle = (0.14f + treble * 0.26f) * bgN
                    bucketRenderer.addDot(lx * scaleX, py, 0.9f * scale, bgColorV, twinkle, hot = treble > 0.65f && bgN > 0.78f)
                }
            }
        }

        // Draw front-to-back so closer ridges occlude dots behind them
        for (l in lines - 1 downTo 0) {
            val depthFrac = l / (lines - 1f)
            val y0 = 28f + depthFrac.pow(1.18f) * 122f
            val v = l / lines.toFloat()
            val alpha = 0.20f + v * 0.50f
            val radius = (0.75f + depthFrac * 1.45f) * scale
            val scrollSpeed = 0.5f * (0.4f + energy + mid * 0.35f)

            for (k in 0 until cols) {
                val lx = 8f + k * 4.82f
                val edge = sin((k / (cols - 1f)) * 3.1415927f)
                val symBand = kotlin.math.abs(k - ((cols - 1f) / 2f)) / ((cols - 1f) / 2f)
                val bandIdx = (symBand * 31f).toInt().coerceIn(0, 31)
                val specBoost = spectrum[bandIdx] * 0.42f
                val jitter = if (l >= 11 && treble > 0.22f) (noise.n2(k * 0.7f, timeSec * 4f) - 0.5f) * treble * 3.2f else 0f

                val waveCrest = 0.16f * (0.5f + 0.5f * sin(k * 0.16f - timeSec * 1.3f + l * 0.5f)) * (0.3f + bass)
                val h = max(
                    0f,
                    (noise.n2(k * 0.13f + noise.ox, l * 0.45f - timeSec * scrollSpeed + noise.oy) - 0.42f) * 2.35f + specBoost + waveCrest
                )
                val ly = y0 - h * edge * (16f + bass * 24f) + jitter
                if (ly < minYPerCol[k]) {
                    minYPerCol[k] = ly
                    val colorWave = 0.5f + 0.5f * sin(k * 0.12f - timeSec * 0.85f + l * 0.35f)
                    val isHot = l >= lines - 4 && ((palette.isAlbum && (specBoost > 0.18f || bass > 0.58f)) || (treble > 0.55f && k % 6 == 0))
                    bucketRenderer.addDot(lx * scaleX, ly * scaleY, radius, colorWave, alpha, hot = isHot)
                }
            }
        }
        bucketRenderer.flush(canvas, scale)
    }
}

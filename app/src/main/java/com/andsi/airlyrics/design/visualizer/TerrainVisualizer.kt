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
    private val minYPerCol = FloatArray(60)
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

        val lines = 12
        val cols = 60
        minYPerCol.fill(Float.MAX_VALUE)

        // Draw front-to-back so closer ridges occlude dots behind them
        for (l in lines - 1 downTo 0) {
            val depthFrac = l / (lines - 1f)
            val y0 = 40f + depthFrac.pow(1.22f) * 98f
            val v = l / lines.toFloat()
            val alpha = 0.22f + v * 0.46f
            val radius = (1.1f + l * 0.06f) * scale
            val scrollSpeed = 0.5f * (0.4f + energy + mid * 0.35f)

            for (k in 0 until cols) {
                val lx = 10f + k * 5.5f
                val edge = sin((k / 59f) * 3.1415927f)
                val symBand = kotlin.math.abs(k - 29.5f) / 29.5f
                val bandIdx = (symBand * 31f).toInt().coerceIn(0, 31)
                val specBoost = spectrum[bandIdx] * 0.35f
                val jitter = if (l >= 9 && treble > 0.25f) (noise.n2(k * 0.7f, timeSec * 4f) - 0.5f) * treble * 3f else 0f

                val h = max(
                    0f,
                    (noise.n2(k * 0.13f + noise.ox, l * 0.45f - timeSec * scrollSpeed + noise.oy) - 0.45f) * 2.2f + specBoost
                )
                val ly = y0 - h * edge * (14f + bass * 22f) + jitter
                if (ly < minYPerCol[k]) {
                    minYPerCol[k] = ly
                    val colorWave = 0.5f + 0.5f * sin(k * 0.12f - timeSec * 0.85f + l * 0.35f)
                    val isHot = palette.isAlbum && l >= lines - 3 && specBoost > 0.22f
                    bucketRenderer.addDot(lx * scaleX, ly * scaleY, radius, colorWave, alpha, hot = isHot)
                }
            }
        }
        bucketRenderer.flush(canvas, scale)
    }
}

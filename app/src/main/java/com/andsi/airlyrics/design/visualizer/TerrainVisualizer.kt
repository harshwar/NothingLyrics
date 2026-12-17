package com.andsi.airlyrics.design.visualizer

import android.graphics.Canvas
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * C3: Terrain visualizer (Section 5.5).
 * 12 scan lines of 60 dots each, scrolling ridge lines boosted by bass.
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
    var energy = 0.6f

    override fun configure(seed: Long, width: Int, height: Int, palette: VisualizerPalette) {
        this.width = width
        this.height = height
        this.palette = palette
        noise.reseed(seed)
    }

    override fun update(dtMs: Long, audio: AudioFeatures) {
        timeSec += dtMs.coerceIn(0L, 250L) / 1000f
        bass = audio.bass
    }

    override fun draw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        bucketRenderer.beginFrame(width, height, palette)

        val scaleX = width / DotBucketRenderer.LOGICAL_W
        val scaleY = height / DotBucketRenderer.LOGICAL_H
        val scale = min(scaleX, scaleY)

        val lines = 12
        val cols = 60
        for (l in 0 until lines) {
            val y0 = 44f + l * 8.6f
            val v = l / lines.toFloat()
            val alpha = 0.12f + v * 0.45f
            val radius = (1.1f + l * 0.06f) * scale
            for (k in 0 until cols) {
                val lx = 10f + k * 5.5f
                val edge = sin((k / 59f) * 3.1415927f)
                val h = max(
                    0f,
                    (noise.n2(k * 0.13f + noise.ox, l * 0.45f - timeSec * 0.5f * (0.4f + energy) + noise.oy) - 0.45f) * 2.2f
                )
                val ly = y0 - h * edge * (14f + bass * 22f)
                bucketRenderer.addDot(lx * scaleX, ly * scaleY, radius, v, alpha)
            }
        }
        bucketRenderer.flush(canvas, scale)
    }
}

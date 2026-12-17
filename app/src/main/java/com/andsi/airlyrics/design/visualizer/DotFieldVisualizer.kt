package com.andsi.airlyrics.design.visualizer

import android.graphics.Canvas
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min

/**
 * C1: Dot Field visualizer (Section 5.3).
 * 34x15 grid of dots driven by scrolling FBM noise and an expanding bass-reactive ring.
 */
internal class DotFieldVisualizer(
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

        val logicalW = DotBucketRenderer.LOGICAL_W
        val logicalH = DotBucketRenderer.LOGICAL_H
        val scaleX = width / logicalW
        val scaleY = height / logicalH
        val scale = min(scaleX, scaleY)

        val cols = 34
        val rows = 15
        val sx = (logicalW - 10f) / (cols - 1)
        val sy = (logicalH - 10f) / (rows - 1)
        val ph = (timeSec * 38f * (0.5f + energy)) % 170f

        for (j in 0 until rows) {
            val ly = 5f + j * sy
            val py = ly * scaleY
            for (i in 0 until cols) {
                val lx = 5f + i * sx
                val px = lx * scaleX
                val nv = noise.fbm(
                    i * 0.2f + timeSec * 0.3f * energy + noise.ox,
                    j * 0.2f - timeSec * 0.18f + noise.oy
                )
                val d = hypot(lx - logicalW / 2f, (ly - logicalH / 2f) * 1.4f)
                val diff = (d - ph) / 16f
                val rg = exp(-(diff * diff)) * bass * 2f
                val v = min(1f, nv * 0.8f + rg * 0.6f)
                val r = (0.7f + v * 1.8f) * scale
                val isHot = !palette.isAlbum && v > 0.95f
                bucketRenderer.addDot(px, py, r, v, 0.06f + v * 0.6f, hot = isHot)
            }
        }
        bucketRenderer.flush(canvas, scale)
    }
}

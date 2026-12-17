package com.andsi.airlyrics.design.visualizer

import android.graphics.Canvas
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * C2: Flow particle visualizer (Section 5.4).
 * 60 particles following a noise angle field with 6-dot trails wrapping screen edges.
 */
internal class FlowVisualizer(
    private val bucketRenderer: DotBucketRenderer = DotBucketRenderer()
) : BackgroundVisualizer {
    private val noise = VisualizerNoise(1L)
    private var width = 0
    private var height = 0
    private var palette = VisualizerPalette.NOTHING
    private var timeSec = 0f
    private var bass = 0f
    var energy = 0.6f

    private val particleCount = 60
    private val trailLen = 6
    private val px = FloatArray(particleCount)
    private val py = FloatArray(particleCount)
    private val hx = FloatArray(particleCount * trailLen)
    private val hy = FloatArray(particleCount * trailLen)
    private val hCount = IntArray(particleCount)
    private val hHead = IntArray(particleCount)

    override fun configure(seed: Long, width: Int, height: Int, palette: VisualizerPalette) {
        this.width = width
        this.height = height
        this.palette = palette
        noise.reseed(seed)
        initParticles()
    }

    private fun initParticles() {
        for (i in 0 until particleCount) {
            px[i] = noise.nextRandom() * DotBucketRenderer.LOGICAL_W
            py[i] = noise.nextRandom() * DotBucketRenderer.LOGICAL_H
            hCount[i] = 0
            hHead[i] = 0
        }
    }

    override fun update(dtMs: Long, audio: AudioFeatures) {
        val dtScale = (dtMs.coerceIn(0L, 100L) / 50f) // ~20fps normalized step
        timeSec += dtMs.coerceIn(0L, 250L) / 1000f
        bass = audio.bass

        val sp = (0.5f + energy * 1.1f + bass * 1.2f) * dtScale
        val w = DotBucketRenderer.LOGICAL_W
        val h = DotBucketRenderer.LOGICAL_H

        for (i in 0 until particleCount) {
            val nv = noise.n2(px[i] * 0.012f + noise.ox, py[i] * 0.012f + noise.oy + timeSec * 0.08f)
            val angle = nv * 12.566f
            var nx = px[i] + cos(angle) * sp
            var ny = py[i] + sin(angle) * sp
            if (nx < 0f) nx += w else if (nx > w) nx -= w
            if (ny < 0f) ny += h else if (ny > h) ny -= h
            px[i] = nx
            py[i] = ny

            val slot = hHead[i]
            val base = i * trailLen
            hx[base + slot] = nx
            hy[base + slot] = ny
            hHead[i] = (slot + 1) % trailLen
            if (hCount[i] < trailLen) hCount[i]++
        }
    }

    override fun draw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        bucketRenderer.beginFrame(width, height, palette)

        val scaleX = width / DotBucketRenderer.LOGICAL_W
        val scaleY = height / DotBucketRenderer.LOGICAL_H
        val scale = min(scaleX, scaleY)

        for (i in 0 until particleCount) {
            val count = hCount[i]
            if (count == 0) continue
            val base = i * trailLen
            val oldest = (hHead[i] - count + trailLen) % trailLen
            val nv = noise.n2(px[i] * 0.012f + noise.ox, py[i] * 0.012f + noise.oy + timeSec * 0.08f)
            for (k in 0 until count) {
                val idx = (oldest + k) % trailLen
                val f = (k + 1f) / count.toFloat()
                bucketRenderer.addDot(
                    hx[base + idx] * scaleX,
                    hy[base + idx] * scaleY,
                    (0.6f + f * 1.1f) * scale,
                    nv,
                    0.5f * f
                )
            }
        }
        bucketRenderer.flush(canvas, scale)
    }
}

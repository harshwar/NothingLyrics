package com.andsi.airlyrics.design.visualizer

import android.graphics.Canvas
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min

/**
 * C1 + C12 + C14: Dot Field visualizer with responsive grid, secondary depth layer,
 * multi-ring beat wave interference, and treble sparkles.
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
    private var mid = 0f
    private var treble = 0f
    var energy = 0.6f

    private val ringRadii = floatArrayOf(0f, -1f, -1f)
    private var nextRingSlot = 1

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
        val dt = dtMs.coerceIn(0L, 250L) / 1000f
        timeSec += dt
        val phasePulse = if (audio.beatPhaseConfidence >= 0.75f) {
            kotlin.math.max(0f, kotlin.math.cos(audio.beatPhase * 2f * kotlin.math.PI.toFloat())) * 0.14f
        } else 0f
        bass = (audio.bass + phasePulse).coerceIn(0f, 1f)
        mid = audio.mid
        treble = audio.treble

        val speed = 38f * (0.5f + energy)
        ringRadii[0] = (ringRadii[0] + speed * dt) % 170f
        for (k in 1 until ringRadii.size) {
            if (ringRadii[k] >= 0f) {
                ringRadii[k] += speed * 1.15f * dt
                if (ringRadii[k] > 190f) ringRadii[k] = -1f
            }
        }
        if (audio.beat) {
            ringRadii[nextRingSlot] = 2f
            nextRingSlot = if (nextRingSlot == 1) 2 else 1
        }
    }

    override fun draw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        bucketRenderer.beginFrame(width, height, palette)

        val logicalW = DotBucketRenderer.LOGICAL_W
        val logicalH = DotBucketRenderer.LOGICAL_H
        val scaleX = width / logicalW
        val scaleY = height / logicalH
        val scale = min(scaleX, scaleY)

        val aspect = width.toFloat() / height.toFloat().coerceAtLeast(1f)
        val cols = if (aspect >= 1f) 34 else 20
        val rows = if (aspect >= 1f) 15 else 26
        val sx = (logicalW - 10f) / (cols - 1)
        val sy = (logicalH - 10f) / (rows - 1)
        val scrollBoost = 1f + mid * 0.6f

        for (j in 0 until rows) {
            val ly = 5f + j * sy
            val py = ly * scaleY
            for (i in 0 until cols) {
                val lx = 5f + i * sx
                val px = lx * scaleX
                val nv = noise.fbm(
                    i * 0.2f + timeSec * 0.3f * energy * scrollBoost + noise.ox,
                    j * 0.2f - timeSec * 0.18f * scrollBoost + noise.oy
                )
                val d = hypot(lx - logicalW / 2f, (ly - logicalH / 2f) * 1.4f)
                var rg = 0f
                for (k in ringRadii.indices) {
                    val rk = ringRadii[k]
                    if (rk >= 0f) {
                        val diff = (d - rk) / 16f
                        rg += exp(-(diff * diff)) * bass * (if (k == 0) 1.7f else 1.1f)
                    }
                }
                val v = min(1f, nv * 0.8f + rg * 0.55f)
                val colorWave = 0.5f + 0.5f * kotlin.math.sin(i * 0.19f + j * 0.15f - timeSec * 0.85f + rg * 1.4f)
                val r = (0.75f + v * 1.75f) * scale
                val sparkle = treble > 0.35f && nv > 0.84f && ((i * 31 + j * 17 + (timeSec * 8f).toInt()) % 19 == 0)
                val isHot = if (palette.isAlbum) (v > 0.88f || sparkle) else (v > 0.95f || sparkle)
                bucketRenderer.addDot(px, py, r, colorWave, 0.16f + v * 0.58f, hot = isHot)
            }
        }

        // Secondary softer depth layer (offset half-cell)
        for (j in 0 until rows - 1 step 2) {
            val ly = 5f + (j + 0.5f) * sy
            val py = ly * scaleY
            for (i in 0 until cols - 1 step 2) {
                val lx = 5f + (i + 0.5f) * sx
                val px = lx * scaleX
                val bgN = noise.n2(i * 0.15f - timeSec * 0.1f + noise.ox, j * 0.15f + noise.oy)
                if (bgN > 0.45f) {
                    val bgColorV = 0.5f + 0.5f * kotlin.math.sin(i * 0.14f - j * 0.12f + timeSec * 0.5f)
                    bucketRenderer.addDot(px, py, 0.95f * scale, bgColorV, 0.22f * bgN, hot = false)
                }
            }
        }
        bucketRenderer.flush(canvas, scale)
    }
}

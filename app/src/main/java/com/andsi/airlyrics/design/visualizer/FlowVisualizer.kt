package com.andsi.airlyrics.design.visualizer

import android.graphics.Canvas
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * C2 + C12 + C14: Flow particle visualizer with curl-noise velocity field
 * (prevents clumping), particle lifetime fade-in/out + respawn, and speed-scaled trails.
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
    private var mid = 0f
    private var treble = 0f
    var energy = 0.6f

    private val particleCount = 60
    private val maxTrailLen = 8
    private val px = FloatArray(particleCount)
    private val py = FloatArray(particleCount)
    private val life = FloatArray(particleCount)
    private val maxLife = FloatArray(particleCount)
    private val hx = FloatArray(particleCount * maxTrailLen)
    private val hy = FloatArray(particleCount * maxTrailLen)
    private val hCount = IntArray(particleCount)
    private val hHead = IntArray(particleCount)

    override fun configure(seed: Long, width: Int, height: Int, palette: VisualizerPalette) {
        this.width = width
        this.height = height
        this.palette = palette
        noise.reseed(seed)
        initParticles()
    }

    override fun setPalette(palette: VisualizerPalette) {
        this.palette = palette
    }

    private fun initParticles() {
        for (i in 0 until particleCount) {
            respawnParticle(i, randomLife = true)
        }
    }

    private fun respawnParticle(i: Int, randomLife: Boolean) {
        px[i] = noise.nextRandom() * DotBucketRenderer.LOGICAL_W
        py[i] = noise.nextRandom() * DotBucketRenderer.LOGICAL_H
        maxLife[i] = 4f + noise.nextRandom() * 6f
        life[i] = if (randomLife) noise.nextRandom() * maxLife[i] else 0f
        hCount[i] = 0
        hHead[i] = 0
    }

    override fun update(dtMs: Long, audio: AudioFeatures) {
        val dtSec = dtMs.coerceIn(0L, 100L) / 1000f
        val dtScale = dtSec * 20f
        timeSec += dtSec
        val phasePulse = if (audio.beatPhaseConfidence >= 0.75f) {
            kotlin.math.max(0f, kotlin.math.cos(audio.beatPhase * 2f * kotlin.math.PI.toFloat())) * 0.14f
        } else 0f
        bass = (audio.bass + phasePulse).coerceIn(0f, 1f)
        mid = audio.mid
        treble = audio.treble

        val sp = (0.5f + energy * 1.1f + bass * 1.2f + if (audio.beat) 0.8f else 0f) * dtScale
        val w = DotBucketRenderer.LOGICAL_W
        val h = DotBucketRenderer.LOGICAL_H
        val freq = 0.012f * (1f + mid * 0.45f)
        val eps = 0.05f

        for (i in 0 until particleCount) {
            life[i] += dtSec
            if (life[i] >= maxLife[i]) {
                respawnParticle(i, randomLife = false)
                continue
            }

            // Curl noise: (dN/dy, -dN/dx) divergence-free field prevents clumping
            val sx = px[i] * freq + noise.ox
            val sy = py[i] * freq + noise.oy + timeSec * 0.08f
            val dndy = (noise.n2(sx, sy + eps) - noise.n2(sx, sy - eps)) / (2f * eps)
            val dndx = (noise.n2(sx + eps, sy) - noise.n2(sx - eps, sy)) / (2f * eps)
            val mag = hypot(dndy, dndx).coerceAtLeast(0.001f)
            val vx = (dndy / mag) * sp
            val vy = (-dndx / mag) * sp

            var nx = px[i] + vx
            var ny = py[i] + vy
            if (nx < 0f) nx += w else if (nx > w) nx -= w
            if (ny < 0f) ny += h else if (ny > h) ny -= h
            px[i] = nx
            py[i] = ny

            val slot = hHead[i]
            val base = i * maxTrailLen
            hx[base + slot] = nx
            hy[base + slot] = ny
            hHead[i] = (slot + 1) % maxTrailLen
            if (hCount[i] < maxTrailLen) hCount[i]++
        }
    }

    override fun draw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        bucketRenderer.beginFrame(width, height, palette)

        val scaleX = width / DotBucketRenderer.LOGICAL_W
        val scaleY = height / DotBucketRenderer.LOGICAL_H
        val scale = min(scaleX, scaleY)
        val activeTrail = (4 + ((bass + treble) * 2.5f).roundToInt()).coerceIn(4, maxTrailLen)

        for (i in 0 until particleCount) {
            val count = min(hCount[i], activeTrail)
            if (count == 0) continue
            val lifeFrac = (life[i] / maxLife[i]).coerceIn(0f, 1f)
            val lifeAlpha = when {
                lifeFrac < 0.15f -> lifeFrac / 0.15f
                lifeFrac > 0.85f -> (1f - lifeFrac) / 0.15f
                else -> 1f
            }
            val base = i * maxTrailLen
            val oldest = (hHead[i] - count + maxTrailLen) % maxTrailLen
            val nv = noise.n2(px[i] * 0.012f + noise.ox, py[i] * 0.012f + noise.oy + timeSec * 0.08f)
            for (k in 0 until count) {
                val idx = (oldest + k) % maxTrailLen
                val f = (k + 1f) / count.toFloat()
                val isHead = k == count - 1
                val colorV = 0.5f + 0.5f * kotlin.math.sin(timeSec * 0.75f + i * 0.38f + f * 2.1f + nv * 1.5f)
                val isHot = isHead && palette.isAlbum && (bass > 0.48f || i % 7 == 0)
                bucketRenderer.addDot(
                    hx[base + idx] * scaleX,
                    hy[base + idx] * scaleY,
                    (0.65f + f * 1.15f) * scale,
                    colorV,
                    (0.18f + 0.48f * f) * lifeAlpha,
                    hot = isHot
                )
            }
        }
        bucketRenderer.flush(canvas, scale)
    }
}

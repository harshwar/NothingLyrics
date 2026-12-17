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

    private val particleCount = 110
    private val maxTrailLen = 12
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
        val margin = 12f
        px[i] = margin + noise.nextRandom() * (DotBucketRenderer.LOGICAL_W - margin * 2f)
        py[i] = margin + noise.nextRandom() * (DotBucketRenderer.LOGICAL_H - margin * 2f)
        maxLife[i] = 4.5f + noise.nextRandom() * 6f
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
            if (nx < 2f || nx > w - 2f || ny < 2f || ny > h - 2f) {
                respawnParticle(i, randomLife = false)
                continue
            }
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
        val activeTrail = (6 + ((bass + treble) * 4f).roundToInt()).coerceIn(6, maxTrailLen)

        // Subtle ambient starfield so dark regions feel alive
        for (syIdx in 0 until 8) {
            val py = (12f + syIdx * 20f) * scaleY
            for (sxIdx in 0 until 15) {
                val pxPos = (14f + sxIdx * 22f) * scaleX
                val bgN = noise.n2(sxIdx * 0.23f - timeSec * 0.09f + noise.ox, syIdx * 0.23f + noise.oy)
                if (bgN > 0.50f) {
                    val twinkle = 0.16f + treble * 0.16f
                    val bgColorV = 0.5f + 0.5f * kotlin.math.sin(sxIdx * 0.18f - syIdx * 0.14f + timeSec * 0.55f)
                    bucketRenderer.addDot(pxPos, py, 0.9f * scale, bgColorV, twinkle * bgN, hot = false)
                }
            }
        }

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
                val sparkle = treble > 0.4f && isHead && (i % 5 == 0)
                val isHot = isHead && ((palette.isAlbum && (bass > 0.42f || i % 6 == 0)) || sparkle)
                bucketRenderer.addDot(
                    hx[base + idx] * scaleX,
                    hy[base + idx] * scaleY,
                    (0.70f + f * 1.30f + if (isHead) bass * 0.35f else 0f) * scale,
                    colorV,
                    (0.20f + 0.52f * f) * lifeAlpha,
                    hot = isHot
                )
            }
        }
        bucketRenderer.flush(canvas, scale)
    }
}

package com.andsi.airlyrics.design.visualizer

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import com.andsi.airlyrics.design.theme.NothingPalette
import com.andsi.airlyrics.design.theme.ThemeState
import com.andsi.airlyrics.design.theme.ThemeStateHolder
import kotlin.math.PI
import kotlin.math.cbrt
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

enum class VisualizerBackgroundMode(val key: String, val displayName: String) {
    OFF("off", "Off"),
    PROCEDURAL("procedural", "Procedural"),
    VINYL("vinyl", "Vinyl");

    companion object {
        fun fromKey(key: String?): VisualizerBackgroundMode =
            entries.firstOrNull { it.key == key } ?: PROCEDURAL
    }
}

enum class VisualizerPattern(val key: String, val displayName: String) {
    AUTO("auto", "Auto"),
    DOT_FIELD("dot_field", "Dot Field"),
    FLOW("flow", "Flow"),
    TERRAIN("terrain", "Terrain");

    companion object {
        fun fromKey(key: String?): VisualizerPattern =
            entries.firstOrNull { it.key == key } ?: AUTO
    }
}

enum class VisualizerColorMode(val key: String, val displayName: String) {
    NOTHING("nothing", "Nothing"),
    ALBUM("album", "Album");

    companion object {
        fun fromKey(key: String?): VisualizerColorMode =
            entries.firstOrNull { it.key == key } ?: NOTHING
    }
}

data class VisualizerPalette(
    val a: Int,
    val b: Int,
    val c: Int,
    val hot: Int,
    val ink: Int,
    val isAlbum: Boolean = false
) {
    companion object {
        val NOTHING = VisualizerPalette(
            a = Color.WHITE,
            b = Color.WHITE,
            c = Color.WHITE,
            hot = NothingPalette.RED,
            ink = Color.WHITE,
            isAlbum = false
        )

        fun resolve(mode: VisualizerColorMode, theme: ThemeState): VisualizerPalette {
            if (mode == VisualizerColorMode.NOTHING || theme.artworkHash == "nothing-default") {
                return NOTHING
            }
            return VisualizerPalette(
                a = theme.accent,
                b = theme.secondaryAccent,
                c = theme.tertiaryAccent,
                hot = theme.accentText,
                ink = theme.overlayActiveLyric,
                isAlbum = true
            )
        }

        fun lerp(from: VisualizerPalette, to: VisualizerPalette, t: Float): VisualizerPalette {
            if (t <= 0f) return from
            if (t >= 1f) return to
            return VisualizerPalette(
                a = ThemeStateHolder.lerpOkLab(from.a, to.a, t),
                b = ThemeStateHolder.lerpOkLab(from.b, to.b, t),
                c = ThemeStateHolder.lerpOkLab(from.c, to.c, t),
                hot = ThemeStateHolder.lerpOkLab(from.hot, to.hot, t),
                ink = ThemeStateHolder.lerpOkLab(from.ink, to.ink, t),
                isAlbum = from.isAlbum || to.isAlbum
            )
        }
    }
}

data class AudioFeatures(
    val level: Float = 0f,
    val bass: Float = 0f,
    val mid: Float = 0f,
    val treble: Float = 0f,
    val beat: Boolean = false,
    val beatStrength: Float = 0f,
    val spectrum: FloatArray = EMPTY_SPECTRUM,
    val beatPhase: Float = 0f,
    val beatPhaseConfidence: Float = 0f
) {
    companion object {
        val EMPTY_SPECTRUM = FloatArray(32)
        val EMPTY = AudioFeatures()
    }
}

/**
 * Reference simulated audio source (Section 5.2 step(t)):
 * steady ~1.5s pulse with fast attack (0.5) and slower decay (0.12).
 */
class SimulatedAudioSource {
    private var timeSec = 0f
    private var bass = 0f
    private var lastBeatSec = -9f
    private val spectrum = FloatArray(32)

    fun reset() {
        timeSec = 0f
        bass = 0f
        lastBeatSec = -9f
        spectrum.fill(0f)
    }

    fun step(dtMs: Long, energy: Float): AudioFeatures {
        val dt = (dtMs.coerceIn(0L, 250L)) / 1000f
        timeSec += dt
        val raw = max(0f, sin(timeSec * 4.2f)).pow(6f)
        val target = 0.12f + raw * energy.coerceIn(0.2f, 1.0f)
        val coeff = if (target > bass) 0.5f else 0.12f
        bass += (target - bass) * coeff
        val beat = raw > 0.85f && (timeSec - lastBeatSec) > 0.45f
        if (beat) lastBeatSec = timeSec
        val mid = 0.15f + 0.35f * energy * ((sin(timeSec * 2.1f) + 1f) * 0.5f)
        val treble = 0.1f + 0.25f * energy * ((sin(timeSec * 5.7f) + 1f) * 0.5f)
        for (i in spectrum.indices) {
            val bandFrac = i / 31f
            spectrum[i] = when {
                bandFrac < 0.3f -> bass
                bandFrac < 0.7f -> mid
                else -> treble
            }
        }
        return AudioFeatures(
            level = (bass * 0.6f + mid * 0.3f + treble * 0.1f).coerceIn(0f, 1f),
            bass = bass.coerceIn(0f, 1f),
            mid = mid.coerceIn(0f, 1f),
            treble = treble.coerceIn(0f, 1f),
            beat = beat,
            beatStrength = if (beat) raw else 0f,
            spectrum = spectrum
        )
    }
}

interface BackgroundVisualizer {
    fun configure(seed: Long, width: Int, height: Int, palette: VisualizerPalette)
    fun setPalette(palette: VisualizerPalette)
    fun update(dtMs: Long, audio: AudioFeatures)
    fun draw(canvas: Canvas)
}

internal class VisualizerNoise(seed: Long) {
    private var state: Int = (seed xor (seed ushr 32)).toInt().let { if (it == 0) 0x6D2B79F5 else it }
    private val perm = FloatArray(256)
    var ox: Float = 0f
        private set
    var oy: Float = 0f
        private set

    init {
        reseed(seed)
    }

    fun nextRandom(): Float {
        state = state + 0x6D2B79F5
        var t = (state xor (state ushr 15)) * (1 or state)
        t = (t + ((t xor (t ushr 7)) * (61 or t))) xor t
        val u = (t xor (t ushr 14)).toLong() and 0xFFFFFFFFL
        return u.toFloat() / 4294967296f
    }

    fun reseed(seed: Long) {
        state = (seed xor (seed ushr 32)).toInt().let { if (it == 0) 0x6D2B79F5 else it }
        for (i in 0 until 256) {
            perm[i] = nextRandom()
        }
        ox = nextRandom() * 50f
        oy = nextRandom() * 50f
    }

    private fun hash(a: Int, b: Int): Float =
        perm[((a * 73856093) xor (b * 19349663)) and 255]

    fun n2(x: Float, y: Float): Float {
        val xi = floor(x).toInt()
        val yi = floor(y).toInt()
        val xf = x - xi
        val yf = y - yi
        val u = xf * xf * (3f - 2f * xf)
        val v = yf * yf * (3f - 2f * yf)
        val a = hash(xi, yi)
        val b = hash(xi + 1, yi)
        val c = hash(xi, yi + 1)
        val d = hash(xi + 1, yi + 1)
        return a + (b - a) * u + (c - a) * v + (a - b - c + d) * u * v
    }

    fun fbm(x: Float, y: Float): Float =
        n2(x, y) * 0.65f + n2(x * 2.1f + 5f, y * 2.1f + 3f) * 0.35f

    companion object {
        fun trackSeed(title: String, artist: String, album: String, durationMs: Long): Long {
            var h = -0x340d631b7bdddcdbL
            val key = "${title.trim().lowercase()}|${artist.trim().lowercase()}|${album.trim().lowercase()}|$durationMs"
            for (ch in key) {
                h = h xor ch.code.toLong()
                h *= 0x100000001b3L
            }
            return if (h == 0L) 0x5A17L else h
        }
    }
}

/**
 * Zero-allocation batched dot renderer using 5 color bands × 8 alpha buckets × 3 size buckets + hot accent buckets.
 */
internal class DotBucketRenderer(maxDotsPerBucket: Int = 1024) {
    companion object {
        const val COLOR_BANDS = 5
        const val ALPHA_BUCKETS = 8
        const val SIZE_BUCKETS = 3
        const val LOGICAL_W = 340f
        const val LOGICAL_H = 153f
    }

    private val points = Array(COLOR_BANDS * ALPHA_BUCKETS * SIZE_BUCKETS) { FloatArray(maxDotsPerBucket * 2) }
    private val counts = IntArray(COLOR_BANDS * ALPHA_BUCKETS * SIZE_BUCKETS)
    private val hotPoints = Array(SIZE_BUCKETS) { FloatArray(maxDotsPerBucket * 2) }
    private val hotCounts = IntArray(SIZE_BUCKETS)
    private val bandColors = IntArray(COLOR_BANDS)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    var brightnessCap: Float = 0.5f
    var lyricDimmingEnabled: Boolean = true
    var globalDimFactor: Float = 1f
    val lyricRect = RectF()
    private var palette = VisualizerPalette.NOTHING
    private var currentScale = 1f

    fun beginFrame(width: Int, height: Int, nextPalette: VisualizerPalette) {
        palette = nextPalette
        for (i in 0 until COLOR_BANDS) {
            val t = i / (COLOR_BANDS - 1f)
            bandColors[i] = if (t < 0.5f) {
                okLabMix(palette.a, palette.b, t * 2f)
            } else {
                okLabMix(palette.b, palette.c, (t - 0.5f) * 2f)
            }
        }
        currentScale = if (width > 0 && height > 0) {
            kotlin.math.min(width / LOGICAL_W, height / LOGICAL_H).coerceAtLeast(1f)
        } else 1f
        counts.fill(0)
        hotCounts.fill(0)

        // Responsive lyric rect: wider center band in landscape, taller center band in portrait
        if (width > 0 && height > 0) {
            if (width >= height) {
                lyricRect.set(
                    width * (30f / LOGICAL_W),
                    height * (56f / LOGICAL_H),
                    width * (310f / LOGICAL_W),
                    height * (112f / LOGICAL_H)
                )
            } else {
                lyricRect.set(
                    width * 0.08f,
                    height * 0.34f,
                    width * 0.92f,
                    height * 0.66f
                )
            }
        }
    }

    fun addDot(
        px: Float,
        py: Float,
        radiusPx: Float,
        v: Float,
        wantedAlpha: Float,
        hot: Boolean = false
    ) {
        val inLyric = lyricDimmingEnabled && lyricRect.contains(px, py)
        var alpha = if (hot) {
            if (inLyric) 0.25f else 0.78f
        } else {
            // Gentle AMOLED low-end lift while respecting brightnessCap
            val curved = wantedAlpha.coerceIn(0f, 1f).pow(0.88f)
            curved.coerceAtMost(brightnessCap)
        }
        if (!hot && inLyric) alpha *= 0.20f
        alpha = (alpha * globalDimFactor).coerceIn(0f, 1f)
        if (alpha <= 0.015f) return

        if (!px.isFinite() || !py.isFinite() || !radiusPx.isFinite()) return
        val safeV = if (v.isFinite()) v else 0f
        val safeWantedAlpha = if (wantedAlpha.isFinite()) wantedAlpha else 0f
        val logicalR = radiusPx / currentScale
        val sizeIdx = when {
            logicalR < 1.3f -> 0
            logicalR < 2.0f -> 1
            else -> 2
        }

        if (hot) {
            val arr = hotPoints[sizeIdx]
            val idx = hotCounts[sizeIdx]
            if (idx * 2 + 1 < arr.size) {
                arr[idx * 2] = px
                arr[idx * 2 + 1] = py
                hotCounts[sizeIdx] = idx + 1
            }
            return
        }

        val colorIdx = (safeV.coerceIn(0f, 1f) * (COLOR_BANDS - 1))
            .roundToInt()
            .coerceIn(0, COLOR_BANDS - 1)
        val alphaIdx = ((safeWantedAlpha / brightnessCap.coerceAtLeast(0.1f)) * (ALPHA_BUCKETS - 1))
            .roundToInt()
            .coerceIn(0, ALPHA_BUCKETS - 1)
        val bucket = (colorIdx * ALPHA_BUCKETS + alphaIdx) * SIZE_BUCKETS + sizeIdx
        val arr = points[bucket]
        val idx = counts[bucket]
        if (idx * 2 + 1 < arr.size) {
            arr[idx * 2] = px
            arr[idx * 2 + 1] = py
            counts[bucket] = idx + 1
        }
    }

    fun flush(canvas: Canvas, baseScale: Float) {
        val sizeWidths = floatArrayOf(
            max(2f, 1.8f * baseScale),
            max(2.6f, 3.0f * baseScale),
            max(3.6f, 4.4f * baseScale)
        )

        for (cIdx in 0 until COLOR_BANDS) {
            val baseColor = bandColors[cIdx]
            val r = Color.red(baseColor)
            val g = Color.green(baseColor)
            val b = Color.blue(baseColor)

            for (aIdx in 0 until ALPHA_BUCKETS) {
                val alphaFrac = (aIdx + 1f) / ALPHA_BUCKETS.toFloat()
                val alphaByte = (alphaFrac * brightnessCap * globalDimFactor * 255f).roundToInt().coerceIn(0, 255)
                if (alphaByte <= 2) continue

                paint.color = Color.argb(alphaByte, r, g, b)
                for (sIdx in 0 until SIZE_BUCKETS) {
                    val bucket = (cIdx * ALPHA_BUCKETS + aIdx) * SIZE_BUCKETS + sIdx
                    val count = counts[bucket]
                    if (count == 0) continue

                    paint.strokeWidth = sizeWidths[sIdx]
                    canvas.drawPoints(points[bucket], 0, count * 2, paint)
                }
            }
        }

        val hotAlpha = (0.78f * globalDimFactor * 255f).roundToInt().coerceIn(0, 255)
        if (hotAlpha > 2) {
            paint.color = Color.argb(
                hotAlpha,
                Color.red(palette.hot),
                Color.green(palette.hot),
                Color.blue(palette.hot)
            )
            for (sIdx in 0 until SIZE_BUCKETS) {
                val count = hotCounts[sIdx]
                if (count == 0) continue
                paint.strokeWidth = sizeWidths[sIdx]
                canvas.drawPoints(hotPoints[sIdx], 0, count * 2, paint)
            }
        }
    }

    private fun srgbToLinear(c: Int): Float {
        val v = c / 255f
        return if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)
    }

    private fun linearToSrgb(v: Float): Int {
        val c = v.coerceIn(0f, 1f)
        val s = if (c <= 0.0031308f) c * 12.92f else 1.055f * c.pow(1f / 2.4f) - 0.055f
        return (s * 255f).roundToInt().coerceIn(0, 255)
    }

    private fun okLabMix(colorA: Int, colorB: Int, t: Float): Int {
        if (colorA == colorB) return colorA
        val rA = srgbToLinear(Color.red(colorA))
        val gA = srgbToLinear(Color.green(colorA))
        val bA = srgbToLinear(Color.blue(colorA))
        val rB = srgbToLinear(Color.red(colorB))
        val gB = srgbToLinear(Color.green(colorB))
        val bB = srgbToLinear(Color.blue(colorB))

        val lA = cbrt(0.4122214708f * rA + 0.5363325363f * gA + 0.0514459929f * bA)
        val mA = cbrt(0.2119034982f * rA + 0.6806995451f * gA + 0.1073969566f * bA)
        val sA = cbrt(0.0883024619f * rA + 0.2817188376f * gA + 0.6299787005f * bA)

        val lB = cbrt(0.4122214708f * rB + 0.5363325363f * gB + 0.0514459929f * bB)
        val mB = cbrt(0.2119034982f * rB + 0.6806995451f * gB + 0.1073969566f * bB)
        val sB = cbrt(0.0883024619f * rB + 0.2817188376f * gB + 0.6299787005f * bB)

        val l = lA + (lB - lA) * t
        val m = mA + (mB - mA) * t
        val s = sA + (sB - sA) * t

        val l3 = l * l * l
        val m3 = m * m * m
        val s3 = s * s * s

        val r = +4.0767416621f * l3 - 3.3077115913f * m3 + 0.2309699292f * s3
        val g = -1.2684380046f * l3 + 2.6097574011f * m3 - 0.3413193965f * s3
        val b = -0.0041960863f * l3 - 0.7034186147f * m3 + 1.7076147010f * s3
        return Color.rgb(linearToSrgb(r), linearToSrgb(g), linearToSrgb(b))
    }
}

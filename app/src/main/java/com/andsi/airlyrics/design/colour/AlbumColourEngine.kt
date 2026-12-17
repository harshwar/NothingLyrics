package com.andsi.airlyrics.design.colour

import android.graphics.Bitmap
import android.graphics.Color
import android.util.LruCache
import androidx.core.graphics.ColorUtils
import com.andsi.airlyrics.design.theme.AccentSource
import com.andsi.airlyrics.design.theme.AppColourDepth
import com.andsi.airlyrics.design.theme.NothingPalette
import com.andsi.airlyrics.design.theme.OverlayColourDepth
import com.andsi.airlyrics.design.theme.ThemeState
import com.andsi.airlyrics.design.theme.ThemeStateHolder
import com.andsi.airlyrics.design.visualizer.VisualizerPalette
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

enum class ColourVariant { AUTO, BALANCED, VIBRANT, FAITHFUL, MUTED, MONO }
enum class ContrastLevel(val toneStepBonus: Int) { STANDARD(0), MEDIUM(10), HIGH(20) }

data class ColourEngineConfig(
    val isDark: Boolean = true,
    val appColoursEnabled: Boolean = false,
    val overlayColoursEnabled: Boolean = true,
    val amoledBlack: Boolean = false,
    val appDepth: AppColourDepth = AppColourDepth.FULL,
    val overlayDepth: OverlayColourDepth = OverlayColourDepth.FULL,
    val variant: ColourVariant = ColourVariant.AUTO,
    val accuracy: Int = 50,       // 0..100
    val intensity: Int = 100,     // 50..150%
    val contrastLevel: ContrastLevel = ContrastLevel.STANDARD,
    val accentSource: AccentSource = AccentSource.RED,
    val overlayOpacity: Float = 0.80f,
    val locked: Boolean = false,
    val seedOverrideHue: Float? = null
)

data class ExtractedCluster(
    val argb: Int,
    val population: Float,
    val hueDeg: Float,
    val chroma: Float,
    val lightness: Float,
    val centrality: Float,
    val prominence: Float
)

data class ColourExtractionResult(
    val artworkHash: String,
    val clusters: List<ExtractedCluster>,
    val isMono: Boolean
)

object AlbumColourEngine {
    private val cache = LruCache<String, ColourExtractionResult>(32)

    fun computeTheme(bitmap: Bitmap?, config: ColourEngineConfig): ThemeState {
        val base = NothingPalette.fixed(config.isDark, config.accentSource)
        if (bitmap == null || bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            return base
        }
        if (!config.appColoursEnabled && !config.overlayColoursEnabled) {
            return base
        }

        val extraction = extract(bitmap) ?: return base
        val effectiveVariant = when {
            config.variant != ColourVariant.AUTO -> config.variant
            extraction.isMono -> ColourVariant.MONO
            else -> ColourVariant.BALANCED
        }

        val seeds = selectSeeds(extraction.clusters, config.seedOverrideHue)
        val primaryHue = seeds.firstOrNull()?.hueDeg ?: 0f
        val primaryChroma = (seeds.firstOrNull()?.chroma ?: 0.08f) * (config.intensity / 100f)
        val secondaryHue = seeds.getOrNull(1)?.hueDeg ?: ((primaryHue + 35f) % 360f)
        val tertiaryHue = seeds.getOrNull(2)?.hueDeg ?: ((primaryHue + 180f) % 360f)

        val accentChroma = when (effectiveVariant) {
            ColourVariant.MONO -> 0.015f
            ColourVariant.MUTED -> primaryChroma.coerceIn(0.04f, 0.08f)
            ColourVariant.FAITHFUL -> primaryChroma.coerceIn(0.05f, 0.18f)
            ColourVariant.VIBRANT -> (primaryChroma * 1.25f).coerceIn(0.08f, 0.18f)
            else -> primaryChroma.coerceIn(0.05f, 0.14f)
        }
        val neutralChroma = when (effectiveVariant) {
            ColourVariant.MONO -> 0.008f
            ColourVariant.MUTED -> 0.012f
            else -> (accentChroma * 0.18f).coerceAtMost(0.04f)
        }

        val bonus = config.contrastLevel.toneStepBonus
        val pToneDark = (80 + bonus / 2).coerceAtMost(95)
        val pToneLight = (40 - bonus / 2).coerceAtLeast(25)

        val appState = if (!config.appColoursEnabled || config.appDepth == AppColourDepth.OFF) {
            val dark = config.isDark
            val accent = oklch(if (dark) pToneDark else pToneLight, accentChroma, primaryHue)
            val secAccent = oklch(if (dark) 80 else 40, accentChroma * 0.85f, secondaryHue)
            val terAccent = oklch(if (dark) 80 else 40, accentChroma * 0.9f, tertiaryHue)
            base.copy(
                accent = accent,
                accentText = ensureContrast(accent, base.bg, 4.5, base.text1),
                secondaryAccent = secAccent,
                tertiaryAccent = terAccent
            )
        } else {
            buildAppTheme(base, config, primaryHue, secondaryHue, tertiaryHue, accentChroma, neutralChroma, pToneDark, pToneLight)
        }

        val finalState = if (!config.overlayColoursEnabled || config.overlayDepth == OverlayColourDepth.OFF) {
            appState
        } else {
            applyOverlayTheme(appState, config, primaryHue, tertiaryHue, accentChroma, neutralChroma)
        }

        return finalState.copy(artworkHash = extraction.artworkHash)
    }

    /**
     * Extracts a vibrant, AMOLED-optimized 4-role [VisualizerPalette] directly from album art.
     * Avoids dark/muddy background colors by scoring clusters on chroma and mid-tone visibility,
     * promoting colors in OKLCH within the sRGB gamut, and returning Nothing Red accents for B&W art.
     */
    fun computeVisualizerPalette(bitmap: Bitmap?): VisualizerPalette {
        if (bitmap == null || bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            return VisualizerPalette.NOTHING
        }
        val extraction = extract(bitmap) ?: return VisualizerPalette.NOTHING
        if (extraction.isMono || extraction.clusters.isEmpty()) {
            return VisualizerPalette.NOTHING
        }

        val ranked = extraction.clusters
            .filter { it.population >= 0.015f }
            .ifEmpty { extraction.clusters }
            .sortedByDescending { visualizerVibeScore(it) }
        val primary = ranked.firstOrNull { it.chroma >= 0.045f } ?: ranked.first()

        // Only pick a secondary/tertiary cluster if it genuinely exists with meaningful area in the art;
        // otherwise stay within the art's own hue family (analogous +/-24 deg) instead of inventing opposite hues (like blue on warm covers).
        val secondaryCluster = ranked.firstOrNull {
            it.population >= 0.03f && it.chroma >= 0.05f && hueDiff(it.hueDeg, primary.hueDeg) >= 25f
        }
        val secondaryHue = secondaryCluster?.hueDeg ?: ((primary.hueDeg + 24f) % 360f)
        val secondaryChroma = secondaryCluster?.chroma ?: primary.chroma

        val tertiaryCluster = ranked.firstOrNull {
            it.population >= 0.025f && it.chroma >= 0.05f &&
                hueDiff(it.hueDeg, primary.hueDeg) >= 25f &&
                hueDiff(it.hueDeg, secondaryHue) >= 25f
        }
        val tertiaryHue = tertiaryCluster?.hueDeg ?: ((primary.hueDeg + 340f) % 360f)
        val tertiaryChroma = tertiaryCluster?.chroma ?: maxOf(primary.chroma, secondaryChroma)

        val hotCluster = ranked.firstOrNull {
            it.population >= 0.03f && it.chroma >= 0.07f && hueDiff(it.hueDeg, primary.hueDeg) >= 50f
        }
        val hotHue = hotCluster?.hueDeg ?: primary.hueDeg

        val a = oklchGamutSafe(0.56, maxOf(0.18f, primary.chroma * 1.35f).toDouble(), primary.hueDeg)
        val b = oklchGamutSafe(0.68, maxOf(0.18f, secondaryChroma * 1.30f).toDouble(), secondaryHue)
        val c = oklchGamutSafe(0.79, maxOf(0.17f, tertiaryChroma * 1.25f).toDouble(), tertiaryHue)
        val hot = oklchGamutSafe(0.88, if (hotCluster != null) 0.22 else 0.16, hotHue)
        val ink = oklchGamutSafe(0.92, 0.07, primary.hueDeg)

        return VisualizerPalette(
            a = a,
            b = b,
            c = c,
            hot = hot,
            ink = ink,
            isAlbum = true
        )
    }

    private fun visualizerVibeScore(cluster: ExtractedCluster): Float {
        val chromaScore = (cluster.chroma / 0.18f).coerceIn(0f, 1f)
        val popScore = sqrt(cluster.population).coerceIn(0f, 1f)
        val visibilityScore = when {
            cluster.lightness < 0.22f -> (cluster.lightness / 0.22f).coerceIn(0f, 1f) * 0.35f
            cluster.lightness > 0.90f -> ((1f - cluster.lightness) / 0.10f).coerceIn(0f, 1f) * 0.40f
            else -> 1f
        }
        return 0.50f * chromaScore + 0.30f * popScore + 0.20f * visibilityScore
    }

    private fun oklchGamutSafe(lightness: Double, targetChroma: Double, hueDeg: Float): Int {
        val rad = Math.toRadians(hueDeg.toDouble())
        val cosH = cos(rad)
        val sinH = sin(rad)
        var lo = 0.0
        var hi = targetChroma.coerceIn(0.0, 0.35)
        repeat(10) {
            val mid = (lo + hi) * 0.5
            if (isOkLabInSrgbGamut(lightness, mid * cosH, mid * sinH)) {
                lo = mid
            } else {
                hi = mid
            }
        }
        return ThemeStateHolder.okLabToRgb(lightness, lo * cosH, lo * sinH)
    }

    private fun isOkLabInSrgbGamut(L: Double, a: Double, b: Double): Boolean {
        val l = (L + 0.3963377774 * a + 0.2158037573 * b).pow(3)
        val m = (L - 0.1055613458 * a - 0.0638541728 * b).pow(3)
        val s = (L - 0.0894841775 * a - 1.2914855480 * b).pow(3)
        val r = +4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s
        val g = -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s
        val bl = -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s
        return r in -0.002..1.002 && g in -0.002..1.002 && bl in -0.002..1.002
    }

    private fun buildAppTheme(
        base: ThemeState,
        config: ColourEngineConfig,
        pHue: Float,
        sHue: Float,
        tHue: Float,
        accentChroma: Float,
        neutralChroma: Float,
        pToneDark: Int,
        pToneLight: Int
    ): ThemeState {
        val dark = config.isDark
        val accent = oklch(if (dark) pToneDark else pToneLight, accentChroma, pHue)
        val secAccent = oklch(if (dark) 80 else 40, accentChroma * 0.85f, sHue)
        val terAccent = oklch(if (dark) 80 else 40, accentChroma * 0.9f, tHue)
        val onAccent = ThemeStateHolder.maxContrastText(accent)

        if (config.appDepth == AppColourDepth.ACCENT) {
            return base.copy(
                accent = accent,
                accentText = ensureContrast(accent, base.bg, 4.5, base.text1),
                onAccent = onAccent,
                secondaryAccent = secAccent,
                tertiaryAccent = terAccent
            )
        }

        val bg = when {
            config.appDepth == AppColourDepth.TINTED -> base.bg
            dark && config.amoledBlack -> Color.BLACK
            dark -> oklch(6, neutralChroma * 0.6f, pHue)
            else -> oklch(98, neutralChroma * 0.4f, pHue)
        }
        val s1 = oklch(if (dark) 10 else 96, neutralChroma * 0.8f, pHue)
        val s2 = oklch(if (dark) 12 else 94, neutralChroma, pHue)
        val s3 = oklch(if (dark) 17 else 92, neutralChroma, pHue)
        val outline = oklch(if (dark) 30 else 80, neutralChroma * 1.2f, pHue)
        val text1 = ensureContrast(oklch(if (dark) 98 else 10, neutralChroma * 0.5f, pHue), bg, 7.0, base.text1)
        val text2 = ensureContrast(oklch(if (dark) 80 else 30, neutralChroma, pHue), s2, 4.5, base.text2)
        val text3 = oklch(if (dark) 60 else 50, neutralChroma, pHue)
        val accentText = ensureContrast(accent, s2, 4.5, text1)

        val primaryFill = if (config.appDepth == AppColourDepth.FULL) accent else if (dark) oklch(95, neutralChroma, pHue) else oklch(10, neutralChroma, pHue)
        val onPrimaryFill = ThemeStateHolder.maxContrastText(primaryFill)
        val accentContainer = if (config.appDepth == AppColourDepth.FULL) oklch(if (dark) 30 else 90, accentChroma * 0.7f, pHue) else s3
        val onAccentContainer = ensureContrast(oklch(if (dark) 90 else 10, accentChroma * 0.3f, pHue), accentContainer, 4.5, text1)

        return base.copy(
            bg = bg,
            surface1 = s1,
            surface2 = s2,
            surface3 = s3,
            outline = outline,
            text1 = text1,
            text2 = text2,
            text3 = text3,
            accent = accent,
            accentText = accentText,
            onAccent = onAccent,
            primaryFill = primaryFill,
            onPrimaryFill = onPrimaryFill,
            accentContainer = accentContainer,
            onAccentContainer = onAccentContainer,
            secondaryAccent = secAccent,
            tertiaryAccent = terAccent
        )
    }

    private fun applyOverlayTheme(
        state: ThemeState,
        config: ColourEngineConfig,
        pHue: Float,
        tHue: Float,
        accentChroma: Float,
        neutralChroma: Float
    ): ThemeState {
        val activeLyric = oklch(90, accentChroma * 0.5f, pHue)
        val sungWords = oklch(82, accentChroma, pHue)
        val secondaryLine = oklch(80, neutralChroma, pHue)
        val playhead = oklch(80, accentChroma, tHue)
        val interlude = ThemeStateHolder.withAlpha(sungWords, 0.70f)

        if (config.overlayDepth == OverlayColourDepth.TEXT) {
            return state.copy(
                overlayActiveLyric = activeLyric,
                overlaySungWords = sungWords,
                overlaySecondaryLine = secondaryLine,
                overlayPlayhead = playhead,
                overlayInterludeDots = interlude
            )
        }

        val panelBase = oklch(8, neutralChroma * 0.8f, pHue)
        val panelBg = ThemeStateHolder.withAlpha(panelBase, config.overlayOpacity)
        val panelOutline = ThemeStateHolder.withAlpha(sungWords, 0.16f)
        val editBg = oklch(17, neutralChroma, pHue)
        val editOutline = oklch(30, neutralChroma * 1.2f, pHue)

        return state.copy(
            overlayPanelBg = panelBg,
            overlayPanelOutline = panelOutline,
            overlayActiveLyric = ensureContrast(activeLyric, panelBase, 4.5, Color.WHITE),
            overlaySungWords = sungWords,
            overlaySecondaryLine = secondaryLine,
            overlayPlayhead = playhead,
            overlayInterludeDots = interlude,
            overlayEditBg = editBg,
            overlayEditOutline = editOutline
        )
    }

    fun extract(bitmap: Bitmap): ColourExtractionResult? {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        val swBitmap = if (bitmap.config == Bitmap.Config.HARDWARE) {
            runCatching { bitmap.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() ?: return null
        } else {
            bitmap
        }
        val scaled = downscale(swBitmap, 128)
        if (swBitmap !== bitmap && swBitmap !== scaled) {
            swBitmap.recycle()
        }
        if (scaled.isRecycled) return null
        val hash = hashBitmap(scaled)
        cache.get(hash)?.let { return it }

        val w = scaled.width
        val h = scaled.height
        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)

        val samples = mutableListOf<Triple<DoubleArray, Float, Int>>() // okLab, centrality, argb
        val cx = w / 2f
        val cy = h / 2f
        val maxDist = hypot(cx, cy).coerceAtLeast(1f)

        for (y in 0 until h) {
            for (x in 0 until w) {
                val c = pixels[y * w + x]
                if (Color.alpha(c) < 128) continue
                val lab = ThemeStateHolder.rgbToOkLab(c)
                val dist = hypot(x - cx, y - cy) / maxDist
                val centrality = (1f - dist).coerceIn(0f, 1f)
                samples += Triple(lab, centrality, c)
            }
        }
        if (samples.isEmpty()) return null

        val clusters = kMeansOkLab(samples, k = 10)
        val isMono = clusters.all { it.chroma < 0.03f }
        val result = ColourExtractionResult(hash, clusters, isMono)
        cache.put(hash, result)
        return result
    }

    private fun kMeansOkLab(samples: List<Triple<DoubleArray, Float, Int>>, k: Int): List<ExtractedCluster> {
        val step = (samples.size / k).coerceAtLeast(1)
        val centroids = Array(k) { i -> samples[(i * step) % samples.size].first.clone() }
        val counts = IntArray(k)
        val centralitySums = FloatArray(k)

        repeat(6) {
            val sums = Array(k) { DoubleArray(3) }
            counts.fill(0)
            centralitySums.fill(0f)
            for ((lab, cent, _) in samples) {
                var bestIdx = 0
                var bestDist = Double.MAX_VALUE
                for (c in 0 until k) {
                    val d = (lab[0] - centroids[c][0]) * (lab[0] - centroids[c][0]) +
                        (lab[1] - centroids[c][1]) * (lab[1] - centroids[c][1]) +
                        (lab[2] - centroids[c][2]) * (lab[2] - centroids[c][2])
                    if (d < bestDist) {
                        bestDist = d
                        bestIdx = c
                    }
                }
                sums[bestIdx][0] += lab[0]
                sums[bestIdx][1] += lab[1]
                sums[bestIdx][2] += lab[2]
                counts[bestIdx]++
                centralitySums[bestIdx] += cent
            }
            for (c in 0 until k) {
                if (counts[c] > 0) {
                    centroids[c][0] = sums[c][0] / counts[c]
                    centroids[c][1] = sums[c][1] / counts[c]
                    centroids[c][2] = sums[c][2] / counts[c]
                }
            }
        }

        val total = samples.size.toFloat().coerceAtLeast(1f)
        return centroids.indices.mapNotNull { i ->
            if (counts[i] == 0) return@mapNotNull null
            val L = centroids[i][0]
            val a = centroids[i][1]
            val b = centroids[i][2]
            val chroma = hypot(a, b).toFloat()
            val hueRad = atan2(b, a)
            val hueDeg = ((Math.toDegrees(hueRad) + 360.0) % 360.0).toFloat()
            val pop = counts[i] / total
            val cent = centralitySums[i] / counts[i]
            val prom = 0.40f * sqrt(pop) + 0.30f * (chroma / 0.25f).coerceIn(0f, 1f) + 0.20f * cent + 0.10f * abs(L.toFloat() - 0.5f)
            ExtractedCluster(
                argb = ThemeStateHolder.okLabToRgb(L, a, b),
                population = pop,
                hueDeg = hueDeg,
                chroma = chroma,
                lightness = L.toFloat(),
                centrality = cent,
                prominence = prom
            )
        }.sortedByDescending { it.prominence }
    }

    private fun selectSeeds(clusters: List<ExtractedCluster>, overrideHue: Float?): List<ExtractedCluster> {
        if (overrideHue != null) {
            return listOf(ExtractedCluster(Color.WHITE, 1f, overrideHue, 0.12f, 0.6f, 1f, 1f))
        }
        val seeds = mutableListOf<ExtractedCluster>()
        val dominant = clusters.filter { it.chroma >= 0.03f }.maxByOrNull { it.population } ?: clusters.firstOrNull()
        if (dominant != null) seeds += dominant
        val vibrant = clusters.firstOrNull { it.chroma >= 0.08f && (dominant == null || hueDiff(it.hueDeg, dominant.hueDeg) > 15f) }
        if (vibrant != null) seeds += vibrant
        val contrast = clusters.firstOrNull { c -> seeds.all { hueDiff(c.hueDeg, it.hueDeg) >= 40f } }
        if (contrast != null) seeds += contrast
        return seeds
    }

    private fun hueDiff(h1: Float, h2: Float): Float {
        val d = abs(h1 - h2) % 360f
        return if (d > 180f) 360f - d else d
    }

    private fun oklch(tone0to100: Int, chroma: Float, hueDeg: Float): Int {
        val L = (tone0to100.coerceIn(0, 100) / 100.0)
        val rad = Math.toRadians(hueDeg.toDouble())
        val a = chroma * cos(rad)
        val b = chroma * sin(rad)
        return ThemeStateHolder.okLabToRgb(L, a, b)
    }

    private fun ensureContrast(fg: Int, bg: Int, minRatio: Double, fallback: Int): Int {
        if (ColorUtils.calculateContrast(fg, bg) >= minRatio) return fg
        val lab = ThemeStateHolder.rgbToOkLab(fg)
        val lighten = ColorUtils.calculateLuminance(bg) < 0.5
        for (step in 1..15) {
            val l = (lab[0] + (if (lighten) 0.05 else -0.05) * step).coerceIn(0.0, 1.0)
            val candidate = ThemeStateHolder.okLabToRgb(l, lab[1], lab[2])
            if (ColorUtils.calculateContrast(candidate, bg) >= minRatio) return candidate
        }
        return fallback
    }

    private fun downscale(bitmap: Bitmap, maxDim: Int): Bitmap {
        val maxSide = maxOf(bitmap.width, bitmap.height)
        if (maxSide <= maxDim) return bitmap
        val scale = maxDim.toFloat() / maxSide
        return Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1), (bitmap.height * scale).toInt().coerceAtLeast(1), true)
    }

    private fun hashBitmap(bitmap: Bitmap): String {
        val md = MessageDigest.getInstance("SHA-256")
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val bytes = ByteArray(pixels.size * 4)
        pixels.forEachIndexed { i, p ->
            bytes[i * 4] = (p ushr 24).toByte()
            bytes[i * 4 + 1] = (p ushr 16).toByte()
            bytes[i * 4 + 2] = (p ushr 8).toByte()
            bytes[i * 4 + 3] = p.toByte()
        }
        return md.digest(bytes).joinToString("") { "%02x".format(it) }.take(16)
    }
}

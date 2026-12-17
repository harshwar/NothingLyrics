package com.andsi.airlyrics.design.theme

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.animation.PathInterpolator
import androidx.core.graphics.ColorUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.cbrt
import kotlin.math.max
import kotlin.math.pow

enum class AppColourDepth { OFF, ACCENT, TINTED, FULL }
enum class OverlayColourDepth { OFF, TEXT, FULL }
enum class AccentSource { RED, MONO }

data class ThemeState(
    val isDark: Boolean = true,
    val bg: Int = NothingPalette.DARK_BG,
    val surface1: Int = NothingPalette.DARK_SURFACE1,
    val surface2: Int = NothingPalette.DARK_SURFACE2,
    val surface3: Int = NothingPalette.DARK_SURFACE3,
    val outline: Int = NothingPalette.DARK_OUTLINE,
    val text1: Int = NothingPalette.DARK_TEXT1,
    val text2: Int = NothingPalette.DARK_TEXT2,
    val text3: Int = NothingPalette.DARK_TEXT3,
    val accent: Int = NothingPalette.RED,
    val accentText: Int = NothingPalette.DARK_ACCENT_TEXT,
    val onAccent: Int = Color.WHITE,
    val primaryFill: Int = Color.WHITE,
    val onPrimaryFill: Int = Color.BLACK,
    val accentContainer: Int = NothingPalette.DARK_SURFACE3,
    val onAccentContainer: Int = Color.WHITE,
    val secondaryAccent: Int = NothingPalette.DARK_TEXT2,
    val tertiaryAccent: Int = NothingPalette.RED,
    val alert: Int = NothingPalette.RED,
    val alertContainer: Int = 0xFF4D090C.toInt(),
    val pressedOverlay: Int = 0x14FFFFFF,
    // Overlay roles
    val overlayPanelBg: Int = 0xCC000000.toInt(),
    val overlayPanelOutline: Int = 0x1FFFFFFF,
    val overlayActiveLyric: Int = Color.WHITE,
    val overlaySungWords: Int = Color.WHITE,
    val overlayUpcomingWords: Int = 0x73FFFFFF,
    val overlayNeighbourLines: Int = 0x8CFFFFFF.toInt(),
    val overlaySecondaryLine: Int = 0xFFD0D0D0.toInt(),
    val overlayPlayhead: Int = NothingPalette.RED,
    val overlayInterludeDots: Int = 0xB3FFFFFF.toInt(),
    val overlayGrip: Int = 0x66FFFFFF,
    val overlayEditBg: Int = NothingPalette.DARK_SURFACE3,
    val overlayEditOutline: Int = NothingPalette.DARK_OUTLINE,
    val overlayEditIcons: Int = Color.WHITE,
    val overlayHalo: Int = 0xD9000000.toInt(),
    val artworkHash: String = "nothing-default"
)

object NothingPalette {
    const val RED = 0xFFD71921.toInt()
    const val DARK_ACCENT_TEXT = 0xFFFF5252.toInt()

    const val DARK_BG = 0xFF000000.toInt()
    const val DARK_SURFACE1 = 0xFF0D0D0D.toInt()
    const val DARK_SURFACE2 = 0xFF161616.toInt()
    const val DARK_SURFACE3 = 0xFF212121.toInt()
    const val DARK_OUTLINE = 0xFF2E2E2E.toInt()
    const val DARK_TEXT1 = 0xFFFFFFFF.toInt()
    const val DARK_TEXT2 = 0xFFA3A3A3.toInt()
    const val DARK_TEXT3 = 0xFF7A7A7A.toInt()

    const val LIGHT_BG = 0xFFFFFFFF.toInt()
    const val LIGHT_SURFACE1 = 0xFFF5F5F5.toInt()
    const val LIGHT_SURFACE2 = 0xFFEDEDED.toInt()
    const val LIGHT_SURFACE3 = 0xFFE0E0E0.toInt()
    const val LIGHT_OUTLINE = 0xFFD0D0D0.toInt()
    const val LIGHT_TEXT1 = 0xFF000000.toInt()
    const val LIGHT_TEXT2 = 0xFF555555.toInt()
    const val LIGHT_TEXT3 = 0xFF767676.toInt()

    fun fixed(isDark: Boolean, accentSource: AccentSource = AccentSource.RED): ThemeState {
        val accent = if (accentSource == AccentSource.RED) RED else if (isDark) Color.WHITE else Color.BLACK
        val accentText = if (accentSource == AccentSource.RED) (if (isDark) DARK_ACCENT_TEXT else RED) else accent
        return if (isDark) {
            ThemeState(
                isDark = true,
                accent = accent,
                accentText = accentText,
                onAccent = if (accentSource == AccentSource.RED) Color.WHITE else Color.BLACK,
                primaryFill = Color.WHITE,
                onPrimaryFill = Color.BLACK,
                tertiaryAccent = accent,
                overlayPlayhead = accent
            )
        } else {
            ThemeState(
                isDark = false,
                bg = LIGHT_BG,
                surface1 = LIGHT_SURFACE1,
                surface2 = LIGHT_SURFACE2,
                surface3 = LIGHT_SURFACE3,
                outline = LIGHT_OUTLINE,
                text1 = LIGHT_TEXT1,
                text2 = LIGHT_TEXT2,
                text3 = LIGHT_TEXT3,
                accent = accent,
                accentText = accentText,
                onAccent = Color.WHITE,
                primaryFill = Color.BLACK,
                onPrimaryFill = Color.WHITE,
                accentContainer = LIGHT_SURFACE3,
                onAccentContainer = LIGHT_TEXT1,
                secondaryAccent = LIGHT_TEXT2,
                tertiaryAccent = accent,
                alert = RED,
                alertContainer = 0xFFFFDAD6.toInt(),
                pressedOverlay = 0x14000000,
                overlayPlayhead = accent
            )
        }
    }
}

object ThemeStateHolder {
    private val _state = MutableStateFlow(NothingPalette.fixed(isDark = true))
    val state: StateFlow<ThemeState> = _state.asStateFlow()

    private var activeAnimator: ValueAnimator? = null
    private val interpolator = PathInterpolator(0.2f, 0f, 0f, 1f)

    fun current(): ThemeState = _state.value

    fun applyImmediate(next: ThemeState) {
        if (!Looper.getMainLooper().isCurrentThread) {
            Handler(Looper.getMainLooper()).post { applyImmediate(next) }
            return
        }
        activeAnimator?.cancel()
        activeAnimator = null
        _state.value = next
    }

    fun transitionTo(next: ThemeState, durationMs: Long = 400L) {
        if (!Looper.getMainLooper().isCurrentThread) {
            Handler(Looper.getMainLooper()).post { transitionTo(next, durationMs) }
            return
        }
        val prev = _state.value
        if (durationMs <= 0L || prev.artworkHash == next.artworkHash || maxOkLabDelta(prev, next) < 0.02) {
            applyImmediate(next)
            return
        }
        activeAnimator?.cancel()
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs.coerceIn(0L, 1500L)
            interpolator = this@ThemeStateHolder.interpolator
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                _state.value = interpolate(prev, next, t)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (activeAnimator === animation) activeAnimator = null
                }
            })
        }
        activeAnimator = animator
        animator.start()
    }

    private fun maxOkLabDelta(a: ThemeState, b: ThemeState): Double {
        return maxOf(
            okLabDistance(a.bg, b.bg),
            okLabDistance(a.accent, b.accent),
            okLabDistance(a.overlayActiveLyric, b.overlayActiveLyric),
            okLabDistance(a.overlayPanelBg, b.overlayPanelBg)
        )
    }

    private fun interpolate(a: ThemeState, b: ThemeState, t: Float): ThemeState {
        if (t <= 0f) return a
        if (t >= 1f) return b
        return b.copy(
            bg = lerpOkLab(a.bg, b.bg, t),
            surface1 = lerpOkLab(a.surface1, b.surface1, t),
            surface2 = lerpOkLab(a.surface2, b.surface2, t),
            surface3 = lerpOkLab(a.surface3, b.surface3, t),
            outline = lerpOkLab(a.outline, b.outline, t),
            text1 = lerpOkLab(a.text1, b.text1, t),
            text2 = lerpOkLab(a.text2, b.text2, t),
            text3 = lerpOkLab(a.text3, b.text3, t),
            accent = lerpOkLab(a.accent, b.accent, t),
            accentText = lerpOkLab(a.accentText, b.accentText, t),
            onAccent = lerpOkLab(a.onAccent, b.onAccent, t),
            primaryFill = lerpOkLab(a.primaryFill, b.primaryFill, t),
            onPrimaryFill = lerpOkLab(a.onPrimaryFill, b.onPrimaryFill, t),
            accentContainer = lerpOkLab(a.accentContainer, b.accentContainer, t),
            onAccentContainer = lerpOkLab(a.onAccentContainer, b.onAccentContainer, t),
            secondaryAccent = lerpOkLab(a.secondaryAccent, b.secondaryAccent, t),
            tertiaryAccent = lerpOkLab(a.tertiaryAccent, b.tertiaryAccent, t),
            overlayPanelBg = lerpOkLab(a.overlayPanelBg, b.overlayPanelBg, t),
            overlayPanelOutline = lerpOkLab(a.overlayPanelOutline, b.overlayPanelOutline, t),
            overlayActiveLyric = lerpOkLab(a.overlayActiveLyric, b.overlayActiveLyric, t),
            overlaySungWords = lerpOkLab(a.overlaySungWords, b.overlaySungWords, t),
            overlayUpcomingWords = lerpOkLab(a.overlayUpcomingWords, b.overlayUpcomingWords, t),
            overlayNeighbourLines = lerpOkLab(a.overlayNeighbourLines, b.overlayNeighbourLines, t),
            overlaySecondaryLine = lerpOkLab(a.overlaySecondaryLine, b.overlaySecondaryLine, t),
            overlayPlayhead = lerpOkLab(a.overlayPlayhead, b.overlayPlayhead, t),
            overlayInterludeDots = lerpOkLab(a.overlayInterludeDots, b.overlayInterludeDots, t)
        )
    }

    internal fun lerpOkLab(c1: Int, c2: Int, t: Float): Int {
        val a1 = Color.alpha(c1)
        val a2 = Color.alpha(c2)
        val alpha = (a1 + (a2 - a1) * t).toInt().coerceIn(0, 255)
        val lab1 = rgbToOkLab(c1)
        val lab2 = rgbToOkLab(c2)
        val l = lab1[0] + (lab2[0] - lab1[0]) * t
        val a = lab1[1] + (lab2[1] - lab1[1]) * t
        val b = lab1[2] + (lab2[2] - lab1[2]) * t
        return okLabToRgb(l, a, b, alpha)
    }

    internal fun okLabDistance(c1: Int, c2: Int): Double {
        val lab1 = rgbToOkLab(c1)
        val lab2 = rgbToOkLab(c2)
        val dl = lab1[0] - lab2[0]
        val da = lab1[1] - lab2[1]
        val db = lab1[2] - lab2[2]
        return kotlin.math.sqrt(dl * dl + da * da + db * db)
    }

    internal fun rgbToOkLab(color: Int): DoubleArray {
        val r = linearize(Color.red(color) / 255.0)
        val g = linearize(Color.green(color) / 255.0)
        val b = linearize(Color.blue(color) / 255.0)
        val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        return doubleArrayOf(
            0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s,
            1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s,
            0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s
        )
    }

    internal fun okLabToRgb(L: Double, a: Double, b: Double, alpha: Int = 255): Int {
        val l = (L + 0.3963377774 * a + 0.2158037573 * b).pow(3)
        val m = (L - 0.1055613458 * a - 0.0638541728 * b).pow(3)
        val s = (L - 0.0894841775 * a - 1.2914855480 * b).pow(3)
        val r = unlinearize(+4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s)
        val g = unlinearize(-1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s)
        val bl = unlinearize(-0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s)
        return Color.argb(alpha, (r * 255).toInt().coerceIn(0, 255), (g * 255).toInt().coerceIn(0, 255), (bl * 255).toInt().coerceIn(0, 255))
    }

    private fun linearize(c: Double): Double =
        if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)

    private fun unlinearize(c: Double): Double {
        val clamped = c.coerceIn(0.0, 1.0)
        return if (clamped <= 0.0031308) 12.92 * clamped else 1.055 * clamped.pow(1.0 / 2.4) - 0.055
    }

    fun wcagContrast(fg: Int, bg: Int): Double = ColorUtils.calculateContrast(fg, bg)

    fun isLightColor(color: Int): Boolean = ColorUtils.calculateLuminance(color) > 0.5

    fun withAlpha(color: Int, alphaFraction: Float): Int =
        ColorUtils.setAlphaComponent(color, (alphaFraction.coerceIn(0f, 1f) * 255).toInt())

    fun maxContrastText(bg: Int): Int =
        if (wcagContrast(Color.WHITE, bg) >= wcagContrast(Color.BLACK, bg)) Color.WHITE else Color.BLACK
}

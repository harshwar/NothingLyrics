package com.andsi.airlyrics.ui.theme

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.View
import android.view.animation.PathInterpolator
import androidx.lifecycle.lifecycleScope
import com.andsi.airlyrics.R
import com.andsi.airlyrics.core.model.ButtonStyle
import com.andsi.airlyrics.core.model.ThemeAccent
import com.andsi.airlyrics.design.theme.NothingPalette
import com.andsi.airlyrics.design.theme.ThemeState
import com.andsi.airlyrics.design.theme.ThemeStateHolder
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.ui.model.MainUiHost
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.WeakHashMap

internal data class AppearanceFrame(
    val themeState: ThemeState,
    val palette: AirLyricsPalette,
    val accentText: Int,
    val darkFraction: Float,
    val solidButtonFraction: Float,
    private val accentSelection: Map<ThemeAccent, Float>,
) {
    fun accentSelectionFraction(accent: ThemeAccent): Float = accentSelection[accent] ?: 0f

    fun interpolate(to: AppearanceFrame, fraction: Float): AppearanceFrame {
        val t = fraction.coerceIn(0f, 1f)
        return AppearanceFrame(
            if (t >= 0.5f) to.themeState else themeState,
            palette.interpolate(to.palette, t),
            androidx.core.graphics.ColorUtils.blendARGB(accentText, to.accentText, t),
            darkFraction + (to.darkFraction - darkFraction) * t,
            solidButtonFraction + (to.solidButtonFraction - solidButtonFraction) * t,
            (accentSelection.keys + to.accentSelection.keys).associateWith { accent ->
                val from = accentSelectionFraction(accent)
                from + (to.accentSelectionFraction(accent) - from) * t
            },
        )
    }

    companion object {
        fun resolve(host: MainUiHost, state: ThemeState = ThemeStateHolder.current()): AppearanceFrame {
            val dark = host.isDarkTheme()
            val resolvedState = if (state.isDark == dark) {
                state
            } else {
                val cfg = ColourEnginePreferences.load(host, dark)
                NothingPalette.fixed(dark, cfg.accentSource)
            }
            val accent = host.themeAccent()
            val palette = AirLyricsPalette.fromThemeState(resolvedState)
            return AppearanceFrame(
                themeState = resolvedState,
                palette = palette,
                accentText = resolvedState.accentText,
                darkFraction = if (resolvedState.isDark) 1f else 0f,
                solidButtonFraction = if (host.buttonStyle() == ButtonStyle.SOLID) 1f else 0f,
                accentSelection = mapOf(accent to 1f),
            )
        }
    }
}

/**
 * Recolors mounted Views in place. Reads ThemeStateHolder.state and updates bound views
 * whenever ThemeState transitions.
 */
internal class AppearanceTransition(private val host: MainUiHost) {
    var frame = AppearanceFrame.resolve(host)
        private set
    private var destination = frame
    private var animator: ValueAnimator? = null
    val isAnimating: Boolean get() = animator != null
    private val bindings = WeakHashMap<View, Unit>()
    private var themeObserverJob: Job? = null

    init {
        val initialDark = host.isDarkTheme()
        if (ThemeStateHolder.current().isDark != initialDark) {
            ColourEngineController.reapplyConfig(host, initialDark, immediate = true)
        }
        themeObserverJob = host.activity.lifecycleScope.launch {
            ThemeStateHolder.state.collectLatest { state ->
                val next = AppearanceFrame.resolve(host, state)
                if (next != frame) {
                    cancel()
                    frame = next
                    destination = next
                    refresh()
                }
            }
        }
    }

    fun <V : View> bind(view: V, update: (V) -> Unit) {
        @Suppress("UNCHECKED_CAST")
        val callback: (View) -> Unit = { update(it as V) }
        view.setTag(R.id.appearance_color_binding, callback)
        bindings[view] = Unit
        update(view)
    }

    fun transition(
        animate: Boolean,
        durationMs: Long = AirUiTokens.Motion.ThemeColorChangeMs,
    ) {
        ColourEngineController.reapplyConfig(host, host.isDarkTheme(), immediate = !animate)
        val target = AppearanceFrame.resolve(host)
        if (target == destination && animator != null) {
            refresh()
            return
        }
        cancel()
        destination = target
        val from = frame
        if (!animate || !ValueAnimator.areAnimatorsEnabled() || from == target) {
            frame = target
            refresh()
            return
        }
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = PathInterpolator(0.2f, 0f, 0f, 1f)
            addUpdateListener {
                frame = from.interpolate(target, it.animatedValue as Float)
                refresh()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    animator = null
                    frame = target
                    refresh()
                }
            })
            start()
        }
    }

    fun refresh() {
        bindings.keys.toList().forEach { view ->
            if (view.isAttachedToWindow) {
                @Suppress("UNCHECKED_CAST")
                val update = view.getTag(R.id.appearance_color_binding) as? (View) -> Unit
                update?.invoke(view)
            }
        }
    }

    fun finish() {
        cancel()
        frame = destination
        refresh()
    }

    fun dispose() {
        themeObserverJob?.cancel()
        themeObserverJob = null
        cancel()
        bindings.clear()
    }

    private fun cancel() {
        animator?.removeAllListeners()
        animator?.removeAllUpdateListeners()
        animator?.cancel()
        animator = null
    }
}

internal fun <V : View> MainUiHost.bindAppearance(view: V, update: (V) -> Unit) =
    appearance.bind(view, update)

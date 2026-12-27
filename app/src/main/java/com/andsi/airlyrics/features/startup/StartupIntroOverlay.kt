package com.andsi.airlyrics.features.startup

import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.andsi.airlyrics.features.settings.StartupSettingsStore
import com.andsi.airlyrics.settings.store.ThemeSettingsStore
import com.andsi.airlyrics.ui.theme.NothingTypography

/**
 * Non-blocking Nothing-style startup intro overlay shown over the Activity window
 * while initialization runs underneath.
 */
internal object StartupIntroOverlay {
    private val easeOut = PathInterpolator(0.2f, 0f, 0f, 1f)

    fun attachIfEnabled(activity: Activity) {
        val config = StartupSettingsStore.load(activity)
        if (!config.enabled || config.durationMs <= 0L || !ValueAnimator.areAnimatorsEnabled()) return
        val decor = activity.window?.decorView as? ViewGroup ?: return

        val isDark = ThemeSettingsStore.isDark(activity)
        val bg = if (isDark) Color.BLACK else Color.WHITE
        val fg = if (isDark) Color.WHITE else Color.BLACK
        val density = activity.resources.displayMetrics.density

        val overlay = FrameLayout(activity).apply {
            setBackgroundColor(bg)
            isClickable = false
            isFocusable = false
            elevation = 32f * density
        }

        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            alpha = 0f
            scaleX = 0.94f
            scaleY = 0.94f
        }

        val title = TextView(activity).apply {
            text = "NOTHING LYRICS"
            textSize = 24f
            letterSpacing = 0.14f
            typeface = NothingTypography.doto(activity)
            setTextColor(fg)
            gravity = Gravity.CENTER
        }

        val sub = TextView(activity).apply {
            text = "AUDIO · LYRICS · VISUALS"
            textSize = 11f
            letterSpacing = 0.18f
            typeface = NothingTypography.spaceMono(activity)
            setTextColor(fg)
            alpha = 0.55f
            gravity = Gravity.CENTER
            setPadding(0, (8 * density).toInt(), 0, 0)
        }

        content.addView(title)
        content.addView(sub)
        overlay.addView(
            content,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )
        decor.addView(
            overlay,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        val inMs = (config.durationMs * 0.45f).toLong().coerceAtLeast(100L)
        val outMs = (config.durationMs * 0.55f).toLong().coerceAtLeast(120L)

        content.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(inMs)
            .setInterpolator(easeOut)
            .withEndAction {
                overlay.animate()
                    .alpha(0f)
                    .setDuration(outMs)
                    .setInterpolator(easeOut)
                    .withEndAction {
                        (overlay.parent as? ViewGroup)?.removeView(overlay)
                    }
                    .start()
            }
            .start()
    }
}

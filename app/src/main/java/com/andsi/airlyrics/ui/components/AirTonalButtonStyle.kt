package com.andsi.airlyrics.ui.components

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.andsi.airlyrics.core.model.ButtonStyle
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.theme.AirLyricsPalette
import com.andsi.airlyrics.ui.theme.AirLyricsTheme
import com.andsi.airlyrics.ui.theme.appearancePreferences
import com.andsi.airlyrics.ui.theme.bindAppearance
import kotlin.math.roundToInt

internal enum class AirTonalButtonTone {
    PRIMARY,
    DEFAULT,
    SELECTED,
    SOURCE_SELECTED,
    SUCCESS,
    DANGER
}

internal data class AirTonalButtonStyle(
    val fillColor: Int,
    val strokeColor: Int,
    val textColor: Int,
    val strokeWidthDp: Int
) {
    fun interpolate(target: AirTonalButtonStyle, amount: Float): AirTonalButtonStyle {
        if (amount <= 0f) return this
        if (amount >= 1f) return target
        return AirTonalButtonStyle(
            ColorUtils.blendARGB(fillColor, target.fillColor, amount),
            ColorUtils.blendARGB(strokeColor, target.strokeColor, amount),
            ColorUtils.blendARGB(textColor, target.textColor, amount),
            (strokeWidthDp + (target.strokeWidthDp - strokeWidthDp) * amount).roundToInt(),
        )
    }
}

internal fun MainUiHost.airTonalButtonStyle(
    tone: AirTonalButtonTone,
    @Suppress("UNUSED_PARAMETER") buttonStyle: ButtonStyle? = null,
): AirTonalButtonStyle {
    return appearance.frame.palette.airTonalButtonStyle(tone, ButtonStyle.SOLID, isDarkTheme())
}

internal fun Context.airTonalButtonStyle(tone: AirTonalButtonTone): AirTonalButtonStyle {
    val (dark, accent, _) = appearancePreferences()
    return AirLyricsTheme.palette(dark, accent).airTonalButtonStyle(tone, ButtonStyle.SOLID, dark)
}

internal fun AirLyricsPalette.airTonalButtonStyle(
    tone: AirTonalButtonTone,
    @Suppress("UNUSED_PARAMETER") buttonStyle: ButtonStyle,
    @Suppress("UNUSED_PARAMETER") isDark: Boolean,
    @Suppress("UNUSED_PARAMETER") darkFraction: Float = if (isDark) 1f else 0f
): AirTonalButtonStyle = when (tone) {
    AirTonalButtonTone.PRIMARY, AirTonalButtonTone.SUCCESS -> AirTonalButtonStyle(
        fillColor = primaryFill,
        strokeColor = primaryFill,
        textColor = onPrimaryFill,
        strokeWidthDp = 0
    )
    AirTonalButtonTone.SELECTED, AirTonalButtonTone.SOURCE_SELECTED -> AirTonalButtonStyle(
        fillColor = primaryFill,
        strokeColor = primaryFill,
        textColor = onPrimaryFill,
        strokeWidthDp = AirUiTokens.Stroke.Hairline
    )
    AirTonalButtonTone.DEFAULT -> AirTonalButtonStyle(
        fillColor = Color.TRANSPARENT,
        strokeColor = stroke,
        textColor = textStrong,
        strokeWidthDp = AirUiTokens.Stroke.Hairline
    )
    AirTonalButtonTone.DANGER -> AirTonalButtonStyle(
        fillColor = Color.TRANSPARENT,
        strokeColor = danger,
        textColor = danger,
        strokeWidthDp = AirUiTokens.Stroke.Hairline
    )
}

internal fun MainUiHost.styleAirTonalButton(
    view: View,
    tone: AirTonalButtonTone = AirTonalButtonTone.DEFAULT,
    radiusDp: Int = AirUiTokens.Radius.Pill,
    buttonStyle: ButtonStyle? = null,
) {
    bindAppearance(view) {
        applyAirTonalButtonStyle(it, tone, radiusDp, buttonStyle)
    }
}

internal fun MainUiHost.applyAirTonalButtonStyle(
    view: View,
    tone: AirTonalButtonTone = AirTonalButtonTone.DEFAULT,
    radiusDp: Int = AirUiTokens.Radius.Pill,
    buttonStyle: ButtonStyle? = null,
    @Suppress("UNUSED_PARAMETER") selectionOutlineAmount: Float = 0f,
) {
    applyAirTonalButtonStyle(view, airTonalButtonStyle(tone, buttonStyle), radiusDp)
}

internal fun Context.applyAirTonalButtonStyle(
    view: View,
    style: AirTonalButtonStyle,
    radiusDp: Int = AirUiTokens.Radius.Pill,
) {
    val density = resources.displayMetrics.density
    view.background = GradientDrawable().apply {
        cornerRadius = radiusDp * density
        setColor(style.fillColor)
        if (style.strokeWidthDp > 0) {
            setStroke((style.strokeWidthDp * density).roundToInt(), style.strokeColor)
        }
    }
    if (view is TextView) {
        view.setTextColor(style.textColor)
    }
}

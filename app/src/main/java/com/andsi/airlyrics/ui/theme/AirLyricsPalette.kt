package com.andsi.airlyrics.ui.theme

import com.andsi.airlyrics.design.theme.ThemeState

internal data class AirLyricsPalette(
    val background: Int,
    val surface: Int,
    val surfaceLight: Int,
    val card: Int,
    val bubble: Int,
    val stroke: Int,
    val accent: Int,
    val onAccent: Int,
    val accentLight: Int,
    val accentSoft: Int,
    val accentPink: Int,
    val accentMint: Int,
    val successIcon: Int,
    val danger: Int,
    val textStrong: Int,
    val text: Int,
    val textMuted: Int,
    val primaryFill: Int = accent,
    val onPrimaryFill: Int = onAccent,
    val accentContainer: Int = surfaceLight,
    val onAccentContainer: Int = textStrong
) {
    fun interpolate(to: AirLyricsPalette, fraction: Float): AirLyricsPalette {
        fun mix(from: Int, target: Int) = androidx.core.graphics.ColorUtils.blendARGB(from, target, fraction)
        return AirLyricsPalette(
            mix(background, to.background), mix(surface, to.surface),
            mix(surfaceLight, to.surfaceLight), mix(card, to.card), mix(bubble, to.bubble),
            mix(stroke, to.stroke), mix(accent, to.accent), mix(onAccent, to.onAccent),
            mix(accentLight, to.accentLight), mix(accentSoft, to.accentSoft),
            mix(accentPink, to.accentPink), mix(accentMint, to.accentMint),
            mix(successIcon, to.successIcon), mix(danger, to.danger),
            mix(textStrong, to.textStrong), mix(text, to.text), mix(textMuted, to.textMuted),
            mix(primaryFill, to.primaryFill), mix(onPrimaryFill, to.onPrimaryFill),
            mix(accentContainer, to.accentContainer), mix(onAccentContainer, to.onAccentContainer)
        )
    }

    companion object {
        fun fromThemeState(state: ThemeState): AirLyricsPalette = AirLyricsPalette(
            background = state.bg,
            surface = state.surface1,
            surfaceLight = state.surface3,
            card = state.surface2,
            bubble = state.overlayPanelBg,
            stroke = state.outline,
            accent = state.accent,
            onAccent = state.onAccent,
            accentLight = state.accentText,
            accentSoft = state.secondaryAccent,
            accentPink = state.tertiaryAccent,
            accentMint = state.tertiaryAccent,
            successIcon = state.text1,
            danger = state.alert,
            textStrong = state.text1,
            text = state.text2,
            textMuted = state.text3,
            primaryFill = state.primaryFill,
            onPrimaryFill = state.onPrimaryFill,
            accentContainer = state.accentContainer,
            onAccentContainer = state.onAccentContainer
        )
    }
}

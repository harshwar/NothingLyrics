package com.andsi.airlyrics.ui.theme

import com.andsi.airlyrics.core.model.ThemeAccent
import com.andsi.airlyrics.design.theme.AccentSource
import com.andsi.airlyrics.design.theme.NothingPalette
import com.andsi.airlyrics.design.theme.ThemeState
import com.andsi.airlyrics.design.theme.ThemeStateHolder

internal object AirLyricsTheme {
    fun palette(isDark: Boolean, @Suppress("UNUSED_PARAMETER") accent: ThemeAccent = ThemeAccent.DEFAULT): AirLyricsPalette {
        val current = ThemeStateHolder.current()
        val state: ThemeState = if (current.isDark == isDark) {
            current
        } else {
            NothingPalette.fixed(isDark, AccentSource.RED)
        }
        return AirLyricsPalette.fromThemeState(state)
    }
}

package com.andsi.airlyrics.ui.theme

import android.content.res.ColorStateList
import androidx.appcompat.widget.SwitchCompat
import com.andsi.airlyrics.ui.model.MainUiHost

internal fun SwitchCompat.applyAirThemeTint(host: MainUiHost) {
    fun apply() {
        val states = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf()
        )
        // Nothing OS switch: Off = surface3 track + text3 thumb; On = inverted primaryFill track + onPrimaryFill thumb.
        thumbTintList = ColorStateList(
            states,
            intArrayOf(host.colorOnPrimaryFill, host.colorTextMuted)
        )
        trackTintList = ColorStateList(
            states,
            intArrayOf(host.colorPrimaryFill, host.colorSurfaceLight)
        )
    }
    apply()
    host.bindAppearance(this) { apply() }
}

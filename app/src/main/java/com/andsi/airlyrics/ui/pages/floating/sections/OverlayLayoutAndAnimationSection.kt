package com.andsi.airlyrics.ui.pages.floating.sections

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.andsi.airlyrics.floating.OverlayPreset
import com.andsi.airlyrics.ui.components.card
import com.andsi.airlyrics.ui.components.label
import com.andsi.airlyrics.ui.components.nothingChip
import com.andsi.airlyrics.ui.components.nothingSectionHeader
import com.andsi.airlyrics.ui.components.nothingSegmentedControl
import com.andsi.airlyrics.ui.components.spacer
import com.andsi.airlyrics.ui.pages.floating.FloatingPageScope
import com.andsi.airlyrics.ui.theme.bindAppearance
import com.andsi.airlyrics.ui.theme.colorTextMuted

internal fun createOverlayLayoutAndAnimationSection(scope: FloatingPageScope): View {
    val host = scope.host
    val layoutPrefs = host.getSharedPreferences("overlay_layout_prefs", Context.MODE_PRIVATE)

    val root = LinearLayout(host).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    root.addView(nothingSectionHeader(host, "LAYOUT & MODE"))
    root.addView(card(host) {
        val currentStyle = scope.style()
        addView(label(host, "MODE", host.colorTextMuted).apply {
            host.bindAppearance(this) { it.setTextColor(host.colorTextMuted) }
        })
        addView(nothingSegmentedControl(
            host = host,
            options = listOf("TRANSPARENT", "PANEL"),
            selectedIndex = if (currentStyle.backgroundEnabled) 1 else 0
        ) { idx ->
            host.applyFloatingBackgroundEnabled(idx == 1)
        })

        addView(spacer(host, 12))
        addView(label(host, "LAYOUT", host.colorTextMuted).apply {
            host.bindAppearance(this) { it.setTextColor(host.colorTextMuted) }
        })
        val isVertical = layoutPrefs.getBoolean("is_vertical_strip", false)
        addView(nothingSegmentedControl(
            host = host,
            options = listOf("HORIZONTAL", "VERTICAL"),
            selectedIndex = if (isVertical) 1 else 0
        ) { idx ->
            layoutPrefs.edit().putBoolean("is_vertical_strip", idx == 1).apply()
            host.applyFloatingStyle(scope.style())
        })

        addView(spacer(host, 12))
        addView(label(host, "VERTICAL EDGE", host.colorTextMuted).apply {
            host.bindAppearance(this) { it.setTextColor(host.colorTextMuted) }
        })
        val isLeft = layoutPrefs.getString("strip_edge", "RIGHT") == "LEFT"
        addView(nothingSegmentedControl(
            host = host,
            options = listOf("LEFT", "RIGHT"),
            selectedIndex = if (isLeft) 0 else 1
        ) { idx ->
            layoutPrefs.edit().putString("strip_edge", if (idx == 0) "LEFT" else "RIGHT").apply()
            host.applyFloatingStyle(scope.style())
        })
    })

    root.addView(nothingSectionHeader(host, "ANIMATION PRESET"))
    root.addView(card(host) {
        val presets = OverlayPreset.entries.filter { it != OverlayPreset.CUSTOM }
        val savedName = layoutPrefs.getString("overlay_animation_preset", OverlayPreset.SOFT.name)
        var selectedPreset = presets.firstOrNull { it.name == savedName } ?: OverlayPreset.SOFT

        val chipRow = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val chips = mutableMapOf<OverlayPreset, TextView>()
        presets.forEachIndexed { index, preset ->
            val chip = nothingChip(host, preset.displayName.uppercase(), preset == selectedPreset) {
                selectedPreset = preset
                chips.forEach { (p, view) -> view.isSelected = (p == selectedPreset) }
                host.appearance.refresh()
                layoutPrefs.edit().putString("overlay_animation_preset", preset.name).apply()
                host.applyFloatingStyle(scope.style())
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                if (index > 0) marginStart = host.dp(8)
            }
            chips[preset] = chip
            chipRow.addView(chip, lp)
        }
        addView(HorizontalScrollView(host).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipRow)
        })
    })

    return root
}

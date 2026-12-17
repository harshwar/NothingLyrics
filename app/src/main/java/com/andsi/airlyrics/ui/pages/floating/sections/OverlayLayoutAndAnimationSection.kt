package com.andsi.airlyrics.ui.pages.floating.sections

import android.content.Context
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.andsi.airlyrics.design.visualizer.VisualizerBackgroundMode
import com.andsi.airlyrics.design.visualizer.VisualizerPattern
import com.andsi.airlyrics.floating.InterludeStyle
import com.andsi.airlyrics.floating.OverlayPreset
import com.andsi.airlyrics.lyrics.romanization.IndicStyle
import com.andsi.airlyrics.settings.store.RomanizationDisplayMode
import com.andsi.airlyrics.settings.store.RomanizationEngineMode
import com.andsi.airlyrics.settings.store.RomanizationSettingsStore
import com.andsi.airlyrics.settings.store.VisualizerSettingsStore
import com.andsi.airlyrics.ui.blackscreen.VisualizerDebugActivity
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
        val panelMode = layoutPrefs.getBoolean("panel_mode", currentStyle.backgroundEnabled)
        addView(label(host, "MODE", host.colorTextMuted).apply {
            host.bindAppearance(this) { it.setTextColor(host.colorTextMuted) }
        })
        addView(nothingSegmentedControl(
            host = host,
            options = listOf("TRANSPARENT", "PANEL"),
            selectedIndex = if (panelMode) 1 else 0
        ) { idx ->
            val enabled = idx == 1
            layoutPrefs.edit().putBoolean("panel_mode", enabled).apply()
            host.applyFloatingBackgroundEnabled(enabled)
        })

        addView(spacer(host, 12))
        addView(label(host, "LAYOUT", host.colorTextMuted).apply {
            host.bindAppearance(this) { it.setTextColor(host.colorTextMuted) }
        })
        val isVertical = layoutPrefs.getBoolean("is_vertical", layoutPrefs.getBoolean("is_vertical_strip", false))
        addView(nothingSegmentedControl(
            host = host,
            options = listOf("HORIZONTAL", "VERTICAL"),
            selectedIndex = if (isVertical) 1 else 0
        ) { idx ->
            val vertical = idx == 1
            layoutPrefs.edit()
                .putBoolean("is_vertical", vertical)
                .putBoolean("is_vertical_strip", vertical)
                .apply()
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

    root.addView(nothingSectionHeader(host, "ROMANIZATION"))
    root.addView(card(host) {
        val romSettings = RomanizationSettingsStore.getSettings(host)
        addView(label(host, "DISPLAY MODE", host.colorTextMuted).apply {
            host.bindAppearance(this) { it.setTextColor(host.colorTextMuted) }
        })
        val modes = listOf(
            RomanizationDisplayMode.ORIGINAL to "ORIGINAL",
            RomanizationDisplayMode.ROMANIZED to "ROMANIZED",
            RomanizationDisplayMode.BOTH to "BOTH",
            RomanizationDisplayMode.AUTOMATIC to "AUTO"
        )
        var selectedMode = romSettings.displayMode
        val modeChipRow = LinearLayout(host).apply { orientation = LinearLayout.HORIZONTAL }
        val modeChips = mutableMapOf<RomanizationDisplayMode, TextView>()
        modes.forEachIndexed { index, (mode, title) ->
            val chip = nothingChip(host, title, mode == selectedMode) {
                selectedMode = mode
                modeChips.forEach { (m, view) -> view.isSelected = (m == selectedMode) }
                host.appearance.refresh()
                RomanizationSettingsStore.setDisplayMode(host, mode)
                host.applyFloatingStyle(scope.style())
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                if (index > 0) marginStart = host.dp(8)
            }
            modeChips[mode] = chip
            modeChipRow.addView(chip, lp)
        }
        addView(HorizontalScrollView(host).apply {
            isHorizontalScrollBarEnabled = false
            addView(modeChipRow)
        })

        addView(spacer(host, 12))
        addView(label(host, "INDIC STYLE", host.colorTextMuted).apply {
            host.bindAppearance(this) { it.setTextColor(host.colorTextMuted) }
        })
        val styles = listOf(IndicStyle.CASUAL, IndicStyle.ACADEMIC)
        addView(nothingSegmentedControl(
            host = host,
            options = listOf("CASUAL", "ACADEMIC"),
            selectedIndex = styles.indexOf(romSettings.indicStyle).coerceAtLeast(0)
        ) { idx ->
            RomanizationSettingsStore.setIndicStyle(host, styles[idx])
            host.applyFloatingStyle(scope.style())
        })

        addView(spacer(host, 12))
        addView(label(host, "TRANSLITERATION ENGINE", host.colorTextMuted).apply {
            host.bindAppearance(this) { it.setTextColor(host.colorTextMuted) }
        })
        val engines = listOf(RomanizationEngineMode.RULE_BASED, RomanizationEngineMode.INDICXLIT)
        addView(nothingSegmentedControl(
            host = host,
            options = listOf("RULE-BASED", "INDICXLIT (NEURAL)"),
            selectedIndex = engines.indexOf(romSettings.engineMode).coerceAtLeast(0)
        ) { idx ->
            RomanizationSettingsStore.setEngineMode(host, engines[idx])
            host.applyFloatingStyle(scope.style())
        })
    })

    root.addView(nothingSectionHeader(host, "ANIMATION PRESET"))
    root.addView(card(host) {
        val presets = OverlayPreset.entries.filter { it != OverlayPreset.CUSTOM }
        val savedName = layoutPrefs.getString(
            "anim_preset",
            layoutPrefs.getString("overlay_animation_preset", OverlayPreset.SOFT.name)
        )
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
                layoutPrefs.edit()
                    .putString("anim_preset", preset.name)
                    .putString("overlay_animation_preset", preset.name)
                    .apply()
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

        addView(spacer(host, 12))
        addView(label(host, "INTERLUDE EFFECT", host.colorTextMuted).apply {
            host.bindAppearance(this) { it.setTextColor(host.colorTextMuted) }
        })
        val interludeStyles = InterludeStyle.entries
        val savedInterludeName = layoutPrefs.getString("interlude_style", InterludeStyle.DOT_ROW_FILLING.name)
        var selectedInterlude = interludeStyles.firstOrNull { it.name == savedInterludeName }
            ?: InterludeStyle.DOT_ROW_FILLING
        val interludeRow = LinearLayout(host).apply { orientation = LinearLayout.HORIZONTAL }
        val interludeChips = mutableMapOf<InterludeStyle, TextView>()
        interludeStyles.forEachIndexed { index, style ->
            val chip = nothingChip(host, style.displayName.uppercase(), style == selectedInterlude) {
                selectedInterlude = style
                interludeChips.forEach { (s, view) -> view.isSelected = (s == selectedInterlude) }
                host.appearance.refresh()
                layoutPrefs.edit().putString("interlude_style", style.name).apply()
                host.applyFloatingStyle(scope.style())
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                if (index > 0) marginStart = host.dp(8)
            }
            interludeChips[style] = chip
            interludeRow.addView(chip, lp)
        }
        addView(HorizontalScrollView(host).apply {
            isHorizontalScrollBarEnabled = false
            addView(interludeRow)
        })
    })

    root.addView(nothingSectionHeader(host, "BLACK-SCREEN & VISUALIZER"))
    root.addView(card(host) {
        val vizSettings = VisualizerSettingsStore.load(host)
        val bgModes = listOf(
            VisualizerBackgroundMode.PROCEDURAL,
            VisualizerBackgroundMode.VINYL,
            VisualizerBackgroundMode.OFF
        )
        addView(label(host, "BACKGROUND", host.colorTextMuted).apply {
            host.bindAppearance(this) { it.setTextColor(host.colorTextMuted) }
        })
        addView(nothingSegmentedControl(
            host = host,
            options = bgModes.map { it.displayName.uppercase() },
            selectedIndex = bgModes.indexOf(vizSettings.backgroundMode).coerceAtLeast(0)
        ) { idx ->
            VisualizerSettingsStore.update(host) { it.copy(backgroundMode = bgModes[idx]) }
        })

        addView(spacer(host, 12))
        addView(label(host, "PATTERN", host.colorTextMuted).apply {
            host.bindAppearance(this) { it.setTextColor(host.colorTextMuted) }
        })
        val patterns = VisualizerPattern.entries
        var selectedPattern = vizSettings.pattern
        val patRow = LinearLayout(host).apply { orientation = LinearLayout.HORIZONTAL }
        val patChips = mutableMapOf<VisualizerPattern, TextView>()
        patterns.forEachIndexed { index, pat ->
            val chip = nothingChip(host, pat.displayName.uppercase(), pat == selectedPattern) {
                selectedPattern = pat
                patChips.forEach { (p, view) -> view.isSelected = (p == selectedPattern) }
                host.appearance.refresh()
                VisualizerSettingsStore.update(host) { it.copy(pattern = pat) }
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { if (index > 0) marginStart = host.dp(8) }
            patChips[pat] = chip
            patRow.addView(chip, lp)
        }
        addView(HorizontalScrollView(host).apply {
            isHorizontalScrollBarEnabled = false
            addView(patRow)
        })

        addView(spacer(host, 12))
        addView(nothingChip(host, "OPEN VISUALIZER DEBUGGER", false) {
            host.startActivity(Intent(host, VisualizerDebugActivity::class.java))
        })
    })

    return root
}

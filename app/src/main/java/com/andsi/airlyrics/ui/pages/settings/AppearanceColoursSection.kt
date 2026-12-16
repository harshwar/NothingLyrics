package com.andsi.airlyrics.ui.pages.settings

import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import com.andsi.airlyrics.design.colour.ColourVariant
import com.andsi.airlyrics.design.theme.AccentSource
import com.andsi.airlyrics.design.theme.AppColourDepth
import com.andsi.airlyrics.design.theme.OverlayColourDepth
import com.andsi.airlyrics.ui.blackscreen.BlackScreenLyricsActivity
import com.andsi.airlyrics.ui.components.card
import com.andsi.airlyrics.ui.components.nothingChip
import com.andsi.airlyrics.ui.components.nothingDottedDivider
import com.andsi.airlyrics.ui.components.nothingSectionHeader
import com.andsi.airlyrics.ui.components.nothingSegmentedControl
import com.andsi.airlyrics.ui.components.secondaryActionButton
import com.andsi.airlyrics.ui.components.settingSwitch
import com.andsi.airlyrics.ui.components.spacer
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.theme.ColourEngineController
import com.andsi.airlyrics.ui.theme.ColourEnginePreferences
import com.andsi.airlyrics.ui.theme.bindAppearance
import com.andsi.airlyrics.ui.theme.colorTextMuted
import com.andsi.airlyrics.ui.components.label

internal fun createAppearanceColoursSection(activity: MainUiHost): View = with(activity) {
    val section = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    section.addView(nothingSectionHeader(activity, "APPEARANCE & COLOURS"))

    val config = ColourEnginePreferences.load(activity, isDarkTheme())

    section.addView(card(activity) {
        addView(settingSwitch(activity, "Album colours in app", config.appColoursEnabled) { checked ->
            ColourEnginePreferences.update(activity) { it.copy(appColoursEnabled = checked) }
            ColourEngineController.reapplyConfig(activity, isDarkTheme())
        })

        addView(settingSwitch(activity, "Overlay colours", config.overlayColoursEnabled) { checked ->
            ColourEnginePreferences.update(activity) { it.copy(overlayColoursEnabled = checked) }
            ColourEngineController.reapplyConfig(activity, isDarkTheme())
        })

        addView(settingSwitch(activity, "AMOLED black background", config.amoledBlack) { checked ->
            ColourEnginePreferences.update(activity) { it.copy(amoledBlack = checked) }
            ColourEngineController.reapplyConfig(activity, isDarkTheme())
        })

        addView(nothingDottedDivider(activity))

        addView(label(activity, "ACCENT SOURCE", colorTextMuted).apply {
            bindAppearance(this) { it.setTextColor(colorTextMuted) }
        })
        addView(nothingSegmentedControl(
            host = activity,
            options = listOf("RED", "MONO"),
            selectedIndex = AccentSource.entries.indexOf(config.accentSource)
        ) { idx ->
            val source = AccentSource.entries[idx]
            ColourEnginePreferences.update(activity) { it.copy(accentSource = source) }
            ColourEngineController.reapplyConfig(activity, isDarkTheme())
        })

        addView(spacer(activity, 12))
        addView(label(activity, "APP DEPTH", colorTextMuted).apply {
            bindAppearance(this) { it.setTextColor(colorTextMuted) }
        })
        val appDepthOptions = listOf(AppColourDepth.ACCENT, AppColourDepth.TINTED, AppColourDepth.FULL)
        addView(nothingSegmentedControl(
            host = activity,
            options = appDepthOptions.map { it.name },
            selectedIndex = appDepthOptions.indexOf(config.appDepth).coerceAtLeast(0)
        ) { idx ->
            val depth = appDepthOptions[idx]
            ColourEnginePreferences.update(activity) { it.copy(appDepth = depth) }
            ColourEngineController.reapplyConfig(activity, isDarkTheme())
        })

        addView(spacer(activity, 12))
        addView(label(activity, "OVERLAY DEPTH", colorTextMuted).apply {
            bindAppearance(this) { it.setTextColor(colorTextMuted) }
        })
        val overlayDepthOptions = OverlayColourDepth.entries
        addView(nothingSegmentedControl(
            host = activity,
            options = overlayDepthOptions.map { it.name },
            selectedIndex = overlayDepthOptions.indexOf(config.overlayDepth).coerceAtLeast(0)
        ) { idx ->
            val depth = overlayDepthOptions[idx]
            ColourEnginePreferences.update(activity) { it.copy(overlayDepth = depth) }
            ColourEngineController.reapplyConfig(activity, isDarkTheme())
        })

        addView(spacer(activity, 12))
        addView(label(activity, "COLOUR VARIANT", colorTextMuted).apply {
            bindAppearance(this) { it.setTextColor(colorTextMuted) }
        })

        var selectedVariant = config.variant
        val chipRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val chips = mutableMapOf<ColourVariant, android.widget.TextView>()
        ColourVariant.entries.forEachIndexed { index, variant ->
            val chip = nothingChip(activity, variant.name, variant == selectedVariant) {
                selectedVariant = variant
                chips.forEach { (v, view) ->
                    view.isSelected = (v == selectedVariant)
                }
                appearance.refresh()
                ColourEnginePreferences.update(activity) { it.copy(variant = variant) }
                ColourEngineController.reapplyConfig(activity, isDarkTheme())
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                if (index > 0) marginStart = dp(8)
            }
            chips[variant] = chip
            chipRow.addView(chip, lp)
        }
        addView(HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipRow)
        })

        addView(spacer(activity, 16))
        addView(secondaryActionButton(activity, "LAUNCH BLACK-SCREEN MODE") {
            val media = mediaPageState()
            val title = media.selectedTitle.orEmpty()
            val meta = listOfNotNull(media.selectedTitle, media.selectedArtist)
                .filter { it.isNotBlank() }
                .joinToString(" · ")
            val intent = BlackScreenLyricsActivity.createIntent(
                context = activity.activity,
                currentLine = currentLyricsState().plainLyricsTitle?.ifBlank { null } ?: title.ifBlank { "No active lyrics" },
                nextLine = "",
                meta = meta
            )
            activity.startActivity(intent)
        })
    })

    return section
}

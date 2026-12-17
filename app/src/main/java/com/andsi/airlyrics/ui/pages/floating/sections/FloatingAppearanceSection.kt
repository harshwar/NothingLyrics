package com.andsi.airlyrics.ui.pages.floating.sections

import android.graphics.Color
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.andsi.airlyrics.R
import com.andsi.airlyrics.ui.state.FloatingPanelId
import com.andsi.airlyrics.core.color.AirColorUtils
import com.andsi.airlyrics.core.model.FloatingLyricsFontWeight
import com.andsi.airlyrics.core.model.FloatingLyricsRotation
import com.andsi.airlyrics.core.model.FloatingLyricsStyle
import com.andsi.airlyrics.core.model.FloatingLyricsTextSize
import com.andsi.airlyrics.ui.components.card
import com.andsi.airlyrics.ui.components.label
import com.andsi.airlyrics.ui.components.nothingChip
import com.andsi.airlyrics.ui.components.nothingSectionHeader
import com.andsi.airlyrics.ui.theme.colorTextMuted
import com.andsi.airlyrics.ui.pages.floating.FloatingColorPanelContent
import com.andsi.airlyrics.ui.pages.floating.FloatingFontPanelContent
import com.andsi.airlyrics.ui.pages.floating.FloatingPageScope
import com.andsi.airlyrics.ui.pages.floating.FloatingPanelNavigation
import com.andsi.airlyrics.ui.pages.floating.alphaToOpacityPercent
import com.andsi.airlyrics.ui.pages.floating.compactColorSummary
import com.andsi.airlyrics.ui.pages.floating.opacityPercentToAlpha
import com.andsi.airlyrics.ui.pages.floating.openPanel
import com.andsi.airlyrics.ui.pages.floating.openStylePanel
import com.andsi.airlyrics.ui.pages.floating.presetGrid

internal fun FloatingPageScope.addAppearanceSection(list: LinearLayout) = with(host) {
    list.addView(nothingSectionHeader(host, getString(R.string.ui_appearance)))

    val gap = dp(8)
    fun chipColumn(): LinearLayout = LinearLayout(host).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
    }

    fun addChipRow(parent: LinearLayout, view: View) {
        view.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = gap
        }
        parent.addView(view)
    }

    list.addView(card(host) {
        addView(label(host, getString(R.string.ui_skin_preset) + " & " + getString(R.string.ui_text_color), host.colorTextMuted))
        val col = chipColumn()

        lateinit var presetChip: TextView
        presetChip = nothingChip(
            host,
            "${getString(R.string.ui_skin_preset)}  ·  ${localizedPresetTitle(style().presetName)}",
            false
        ) {
            openingPanelId = FloatingPanelId.PRESET
            openPanel(presetChip, getString(R.string.ui_skin_preset), "") {
                addView(presetGrid())
            }
        }
        presetChip.setTag(R.id.interaction_anchor, "panel:${FloatingPanelId.PRESET.name}")
        panelOpeners[FloatingPanelId.PRESET] = { presetChip.performClick() }
        addChipRow(col, presetChip)

        lateinit var textColorChip: TextView
        textColorChip = nothingChip(
            host,
            "${getString(R.string.ui_text_color)}  ·  ${compactColorSummary(style().textColor)}",
            false
        ) {
            openingPanelId = FloatingPanelId.TEXT_COLOR
            val navigation = FloatingPanelNavigation()
            openStylePanel(
                textColorChip,
                getString(R.string.ui_text_color),
                navigation = navigation,
                restoreDefaults = { current, defaults -> current.copy(textColor = defaults.textColor) }
            ) { edits ->
                addView(FloatingColorPanelContent(
                    host = host,
                    navigation = navigation,
                    edits = edits,
                    colorLabel = R.string.ui_text_color,
                    readColor = FloatingLyricsStyle::textColor,
                    withColor = { style, color -> style.copy(textColor = color) },
                    onColorChanged = { color ->
                        applyFloatingTextColor(color, refreshPage = false)
                        refreshFloatingPreview()
                    }
                ))
            }
        }
        textColorChip.setTag(R.id.interaction_anchor, "panel:${FloatingPanelId.TEXT_COLOR.name}")
        panelOpeners[FloatingPanelId.TEXT_COLOR] = { textColorChip.performClick() }
        addChipRow(col, textColorChip)

        lateinit var bgChip: TextView
        bgChip = nothingChip(
            host,
            "${getString(R.string.ui_background_bubble)}  ·  ${getString(if (style().backgroundEnabled) R.string.ui_on else R.string.ui_off)}",
            style().backgroundEnabled
        ) {
            openingPanelId = FloatingPanelId.BACKGROUND
            val navigation = FloatingPanelNavigation()
            openStylePanel(
                bgChip,
                getString(R.string.ui_background_bubble),
                navigation = navigation,
                restoreDefaults = { current, defaults ->
                    current.copy(
                        backgroundEnabled = defaults.backgroundEnabled,
                        backgroundColor = defaults.backgroundColor,
                        backgroundAlpha = defaults.backgroundAlpha,
                        backgroundBlurPercent = defaults.backgroundBlurPercent,
                        cornerRadiusDp = defaults.cornerRadiusDp
                    )
                }
            ) { edits ->
                val controls = LinearLayout(host).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(edits.toggle(
                        getString(R.string.ui_background),
                        FloatingLyricsStyle::backgroundEnabled,
                        ::applyFloatingBackgroundEnabled
                    ))
                    addView(edits.slider(
                        title = getString(R.string.ui_opacity),
                        read = { alphaToOpacityPercent(it.backgroundAlpha) },
                        min = 0, max = 100, suffix = "%",
                        write = { applyFloatingBackgroundAlpha(it.backgroundAlpha) }
                    ) { style, value -> style.copy(backgroundAlpha = opacityPercentToAlpha(value)) })
                    addView(edits.slider(
                        title = getString(R.string.ui_blur_amount),
                        read = FloatingLyricsStyle::backgroundBlurPercent,
                        min = 0, max = 100, suffix = "%",
                        write = { applyFloatingBackgroundBlurPercent(it.backgroundBlurPercent) }
                    ) { style, value -> style.copy(backgroundBlurPercent = value) })
                    addView(edits.slider(
                        getString(R.string.ui_corner_radius), FloatingLyricsStyle::cornerRadiusDp,
                        min = 0, max = 36, suffix = "dp",
                        write = { applyFloatingCornerRadius(it.cornerRadiusDp) }
                    ) { style, value -> style.copy(cornerRadiusDp = value) })
                }
                addView(FloatingColorPanelContent(
                    host = host,
                    navigation = navigation,
                    edits = edits,
                    colorLabel = R.string.ui_background_bubble,
                    readColor = FloatingLyricsStyle::backgroundColor,
                    withColor = { style, color -> style.copy(backgroundColor = color) },
                    onColorChanged = { color ->
                        applyFloatingBackgroundColor(color, refreshPage = false)
                        refreshFloatingPreview()
                    },
                    leadingControls = controls
                ))
            }
        }
        bgChip.setTag(R.id.interaction_anchor, "panel:${FloatingPanelId.BACKGROUND.name}")
        panelOpeners[FloatingPanelId.BACKGROUND] = { bgChip.performClick() }
        addChipRow(col, bgChip)

        lateinit var shadowChip: TextView
        shadowChip = nothingChip(
            host,
            "${getString(R.string.ui_shadow_stroke)}  ·  ${getString(R.string.ui_radius)} ${style().shadowRadius.toInt()}",
            style().shadowRadius > 0f
        ) {
            openingPanelId = FloatingPanelId.SHADOW
            val navigation = FloatingPanelNavigation()
            openStylePanel(
                shadowChip,
                getString(R.string.ui_shadow_stroke),
                navigation = navigation,
                restoreDefaults = { current, defaults ->
                    current.copy(
                        shadowRadius = defaults.shadowRadius,
                        shadowColor = defaults.shadowColor
                    )
                }
            ) { edits ->
                val controls = LinearLayout(host).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(edits.slider(
                        title = getString(R.string.ui_shadow_radius),
                        read = { it.shadowRadius.toInt() },
                        min = 0, max = 24, suffix = "", compact = true,
                        write = { applyFloatingShadowRadius(it.shadowRadius) }
                    ) { style, value -> style.copy(shadowRadius = value.toFloat()) })
                    addView(edits.slider(
                        title = getString(R.string.ui_opacity),
                        read = { alphaToOpacityPercent(Color.alpha(it.shadowColor)) },
                        min = 0, max = 100, suffix = "%", compact = true,
                        write = { applyFloatingShadowColor(it.shadowColor) }
                    ) { style, value ->
                        style.copy(shadowColor = AirColorUtils.withAlpha(style.shadowColor, opacityPercentToAlpha(value)))
                    })
                }
                addView(FloatingColorPanelContent(
                    host = host,
                    navigation = navigation,
                    edits = edits,
                    colorLabel = R.string.ui_shadow_stroke,
                    readColor = FloatingLyricsStyle::shadowColor,
                    withColor = { style, color -> style.copy(shadowColor = color) },
                    onColorChanged = { color ->
                        applyFloatingShadowColor(color)
                        refreshFloatingPreview()
                    },
                    additionalControls = controls
                ))
            }
        }
        shadowChip.setTag(R.id.interaction_anchor, "panel:${FloatingPanelId.SHADOW.name}")
        panelOpeners[FloatingPanelId.SHADOW] = { shadowChip.performClick() }
        addChipRow(col, shadowChip)

        chipRefreshCallbacks += {
            val s = style()
            presetChip.text = "${getString(R.string.ui_skin_preset)}  ·  ${localizedPresetTitle(s.presetName)}"
            textColorChip.text = "${getString(R.string.ui_text_color)}  ·  ${compactColorSummary(s.textColor)}"
            bgChip.text = "${getString(R.string.ui_background_bubble)}  ·  ${getString(if (s.backgroundEnabled) R.string.ui_on else R.string.ui_off)}"
            bgChip.isSelected = s.backgroundEnabled
            shadowChip.text = "${getString(R.string.ui_shadow_stroke)}  ·  ${getString(R.string.ui_radius)} ${s.shadowRadius.toInt()}"
            shadowChip.isSelected = s.shadowRadius > 0f
            host.appearance.refresh()
        }

        addView(col)
    })

    list.addView(card(host) {
        addView(label(host, getString(R.string.ui_font) + " & " + getString(R.string.ui_window_layout), host.colorTextMuted))
        val col = chipColumn()

        lateinit var textSizeChip: TextView
        textSizeChip = nothingChip(
            host,
            "${getString(R.string.ui_font_size)}  ·  ${style().textSizeSp.toInt()} sp",
            false
        ) {
            openingPanelId = FloatingPanelId.TEXT_SIZE
            openStylePanel(
                textSizeChip,
                getString(R.string.ui_font_size),
                restoreDefaults = { current, defaults -> current.copy(textSizeSp = defaults.textSizeSp) }
            ) { edits ->
                addView(edits.slider(
                    title = getString(R.string.ui_size),
                    read = { it.textSizeSp.toInt() },
                    min = FloatingLyricsTextSize.MIN_SP,
                    max = FloatingLyricsTextSize.MAX_SP,
                    suffix = " sp",
                    write = { applyFloatingTextSize(it.textSizeSp, refreshPage = false) }
                ) { style, value -> style.copy(textSizeSp = value.toFloat()) })
            }
        }
        textSizeChip.setTag(R.id.interaction_anchor, "panel:${FloatingPanelId.TEXT_SIZE.name}")
        panelOpeners[FloatingPanelId.TEXT_SIZE] = { textSizeChip.performClick() }
        addChipRow(col, textSizeChip)

        lateinit var fontChip: TextView
        fontChip = nothingChip(
            host,
            "${getString(R.string.ui_font)}  ·  ${fontFamilySubtitle()}",
            false
        ) {
            openingPanelId = FloatingPanelId.FONT
            val navigation = FloatingPanelNavigation()
            openStylePanel(
                fontChip,
                getString(R.string.ui_font),
                navigation = navigation,
                restoreDefaults = { current, defaults ->
                    current.copy(
                        fontFamily = defaults.fontFamily,
                        customFontId = defaults.customFontId
                    )
                }
            ) { edits ->
                val manager = FloatingFontPanelContent(
                    host, navigation,
                    onChanged = {
                        refreshFloatingPreview()
                        notifyFloatingStyleChanged()
                    },
                    edits = edits
                )
                pageRefs.refreshFonts = manager::showImportedFont
                addView(manager)
            }
        }
        fontChip.setTag(R.id.interaction_anchor, "panel:${FloatingPanelId.FONT.name}")
        panelOpeners[FloatingPanelId.FONT] = { fontChip.performClick() }
        addChipRow(col, fontChip)

        lateinit var fontWeightChip: TextView
        fontWeightChip = nothingChip(
            host,
            "${getString(R.string.ui_font_weight)}  ·  ${fontWeightSubtitle()}",
            false
        ) {
            openingPanelId = FloatingPanelId.FONT_WEIGHT
            openStylePanel(
                fontWeightChip,
                getString(R.string.ui_font_weight),
                restoreDefaults = { current, defaults -> current.copy(fontWeight = defaults.fontWeight) }
            ) { edits ->
                addView(edits.slider(
                    title = getString(R.string.ui_font_weight),
                    read = { FloatingLyricsFontWeight.toLevel(it.fontWeight) },
                    min = FloatingLyricsFontWeight.LEVEL_MIN,
                    max = FloatingLyricsFontWeight.LEVEL_MAX,
                    suffix = "",
                    step = FloatingLyricsFontWeight.LEVEL_STEP
                ) { style, level -> style.copy(fontWeight = FloatingLyricsFontWeight.fromLevel(level)) })
            }
        }
        fontWeightChip.setTag(R.id.interaction_anchor, "panel:${FloatingPanelId.FONT_WEIGHT.name}")
        panelOpeners[FloatingPanelId.FONT_WEIGHT] = { fontWeightChip.performClick() }
        addChipRow(col, fontWeightChip)

        lateinit var opacityChip: TextView
        opacityChip = nothingChip(
            host,
            "${getString(R.string.ui_font_opacity)}  ·  ${fontOpacitySubtitle()}",
            false
        ) {
            openingPanelId = FloatingPanelId.TEXT_OPACITY
            openStylePanel(
                opacityChip,
                getString(R.string.ui_font_opacity),
                restoreDefaults = { current, defaults ->
                    current.copy(
                        textColor = AirColorUtils.withAlpha(current.textColor, Color.alpha(defaults.textColor))
                    )
                }
            ) { edits ->
                addView(edits.slider(
                    title = getString(R.string.ui_opacity),
                    read = { alphaToOpacityPercent(Color.alpha(it.textColor)) },
                    min = 0, max = 100, suffix = "%",
                    write = { applyFloatingTextAlpha(Color.alpha(it.textColor), refreshPage = false) }
                ) { style, percent ->
                    style.copy(textColor = AirColorUtils.withAlpha(style.textColor, opacityPercentToAlpha(percent)))
                })
            }
        }
        opacityChip.setTag(R.id.interaction_anchor, "panel:${FloatingPanelId.TEXT_OPACITY.name}")
        panelOpeners[FloatingPanelId.TEXT_OPACITY] = { opacityChip.performClick() }
        addChipRow(col, opacityChip)

        lateinit var windowLayoutChip: TextView
        windowLayoutChip = nothingChip(
            host,
            "${getString(R.string.ui_window_layout)}  ·  ${getString(R.string.ui_width)} ${style().maxWidthPercent}%",
            false
        ) {
            openingPanelId = FloatingPanelId.WINDOW_LAYOUT
            openStylePanel(
                windowLayoutChip,
                getString(R.string.ui_window_layout),
                restoreDefaults = { current, defaults ->
                    current.copy(
                        maxWidthPercent = defaults.maxWidthPercent,
                        rotationDegrees = defaults.rotationDegrees,
                        paddingHorizontalDp = defaults.paddingHorizontalDp,
                        paddingVerticalDp = defaults.paddingVerticalDp
                    )
                }
            ) { edits ->
                addView(edits.slider(
                    getString(R.string.ui_max_width), FloatingLyricsStyle::maxWidthPercent,
                    min = 45, max = 100, suffix = "%",
                    write = { applyFloatingMaxWidthPercent(it.maxWidthPercent) }
                ) { style, value -> style.copy(maxWidthPercent = value) })
                addView(edits.slider(
                    getString(R.string.ui_rotation_angle), FloatingLyricsStyle::rotationDegrees,
                    min = FloatingLyricsRotation.MIN_DEGREES,
                    max = FloatingLyricsRotation.MAX_DEGREES,
                    suffix = "°",
                ) { style, degrees ->
                    style.copy(rotationDegrees = degrees)
                })
                addView(edits.slider(
                    getString(R.string.ui_horizontal_padding), FloatingLyricsStyle::paddingHorizontalDp,
                    min = 0, max = 36, suffix = "dp",
                    write = { applyFloatingPaddingHorizontal(it.paddingHorizontalDp) }
                ) { style, value -> style.copy(paddingHorizontalDp = value) })
                addView(edits.slider(
                    getString(R.string.ui_vertical_padding), FloatingLyricsStyle::paddingVerticalDp,
                    min = 0, max = 28, suffix = "dp",
                    write = { applyFloatingPaddingVertical(it.paddingVerticalDp) }
                ) { style, value -> style.copy(paddingVerticalDp = value) })
            }
        }
        windowLayoutChip.setTag(R.id.interaction_anchor, "panel:${FloatingPanelId.WINDOW_LAYOUT.name}")
        panelOpeners[FloatingPanelId.WINDOW_LAYOUT] = { windowLayoutChip.performClick() }
        addChipRow(col, windowLayoutChip)

        chipRefreshCallbacks += {
            val s = style()
            textSizeChip.text = "${getString(R.string.ui_font_size)}  ·  ${s.textSizeSp.toInt()} sp"
            fontChip.text = "${getString(R.string.ui_font)}  ·  ${fontFamilySubtitle(s.fontFamily)}"
            fontWeightChip.text = "${getString(R.string.ui_font_weight)}  ·  ${fontWeightSubtitle(s.fontWeight)}"
            opacityChip.text = "${getString(R.string.ui_font_opacity)}  ·  ${fontOpacitySubtitle(s.textColor)}"
            windowLayoutChip.text = "${getString(R.string.ui_window_layout)}  ·  ${getString(R.string.ui_width)} ${s.maxWidthPercent}%"
        }

        addView(col)
    })
}

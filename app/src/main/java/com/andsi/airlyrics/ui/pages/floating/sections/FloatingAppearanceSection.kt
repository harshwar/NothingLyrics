package com.andsi.airlyrics.ui.pages.floating.sections

import android.graphics.Color
import android.view.View
import android.widget.LinearLayout
import com.andsi.airlyrics.R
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

        lateinit var presetChip: View
        presetChip = nothingChip(
            host,
            "${getString(R.string.ui_skin_preset)}  ·  ${localizedPresetTitle(style().presetName)}",
            false
        ) {
            openPanel(presetChip, getString(R.string.ui_skin_preset), "") {
                addView(presetGrid())
            }
        }
        addChipRow(col, presetChip)

        lateinit var textColorChip: View
        textColorChip = nothingChip(
            host,
            "${getString(R.string.ui_text_color)}  ·  ${compactColorSummary(style().textColor)}",
            false
        ) {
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
        addChipRow(col, textColorChip)

        lateinit var bgChip: View
        bgChip = nothingChip(
            host,
            "${getString(R.string.ui_background_bubble)}  ·  ${getString(if (style().backgroundEnabled) R.string.ui_on else R.string.ui_off)}",
            style().backgroundEnabled
        ) {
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
        addChipRow(col, bgChip)

        lateinit var shadowChip: View
        shadowChip = nothingChip(
            host,
            "${getString(R.string.ui_shadow_stroke)}  ·  ${getString(R.string.ui_radius)} ${style().shadowRadius.toInt()}",
            style().shadowRadius > 0f
        ) {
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
        addChipRow(col, shadowChip)

        addView(col)
    })

    list.addView(card(host) {
        addView(label(host, getString(R.string.ui_font) + " & " + getString(R.string.ui_window_layout), host.colorTextMuted))
        val col = chipColumn()

        lateinit var textSizeChip: View
        textSizeChip = nothingChip(
            host,
            "${getString(R.string.ui_font_size)}  ·  ${style().textSizeSp.toInt()} sp",
            false
        ) {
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
        addChipRow(col, textSizeChip)

        lateinit var fontChip: View
        fontChip = nothingChip(
            host,
            "${getString(R.string.ui_font)}  ·  ${fontFamilySubtitle()}",
            false
        ) {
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
        addChipRow(col, fontChip)

        lateinit var fontWeightChip: View
        fontWeightChip = nothingChip(
            host,
            "${getString(R.string.ui_font_weight)}  ·  ${fontWeightSubtitle()}",
            false
        ) {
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
        addChipRow(col, fontWeightChip)

        lateinit var opacityChip: View
        opacityChip = nothingChip(
            host,
            "${getString(R.string.ui_font_opacity)}  ·  ${fontOpacitySubtitle()}",
            false
        ) {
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
        addChipRow(col, opacityChip)

        lateinit var windowLayoutChip: View
        windowLayoutChip = nothingChip(
            host,
            "${getString(R.string.ui_window_layout)}  ·  ${getString(R.string.ui_width)} ${style().maxWidthPercent}%",
            false
        ) {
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
        addChipRow(col, windowLayoutChip)

        addView(col)
    })
}

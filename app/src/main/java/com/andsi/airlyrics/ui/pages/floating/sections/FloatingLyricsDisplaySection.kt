package com.andsi.airlyrics.ui.pages.floating.sections

import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePaddingRelative
import com.andsi.airlyrics.R
import com.andsi.airlyrics.core.model.ButtonStyle
import com.andsi.airlyrics.core.model.LyricsContentDisplayMode
import com.andsi.airlyrics.core.model.LyricsLineDisplayMode
import com.andsi.airlyrics.core.model.LyricsScriptPreference
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.i18n.localizedLyricsContentModeTitle
import com.andsi.airlyrics.i18n.localizedLyricsLineModeTitle
import com.andsi.airlyrics.i18n.localizedScriptPreferenceTitle
import com.andsi.airlyrics.ui.components.AdaptiveGridLayout
import com.andsi.airlyrics.ui.components.AdaptiveLabelValueLayout
import com.andsi.airlyrics.ui.components.actionButton
import com.andsi.airlyrics.ui.components.airIconView
import com.andsi.airlyrics.ui.components.beginFloatingPanelChange
import com.andsi.airlyrics.ui.components.card
import com.andsi.airlyrics.ui.components.label
import com.andsi.airlyrics.ui.components.nothingChip
import com.andsi.airlyrics.ui.components.nothingSectionHeader
import com.andsi.airlyrics.ui.components.nothingSegmentedControl
import com.andsi.airlyrics.ui.components.normalText
import com.andsi.airlyrics.ui.components.panelResetButton
import com.andsi.airlyrics.ui.components.spacer
import com.andsi.airlyrics.ui.model.KeyedOptionItem
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.pages.floating.FloatingPageScope
import com.andsi.airlyrics.ui.pages.floating.FloatingPageTokens
import com.andsi.airlyrics.ui.pages.floating.floatingSectionTitle
import com.andsi.airlyrics.ui.pages.floating.openPanel
import com.andsi.airlyrics.ui.state.FloatingPanelId
import com.andsi.airlyrics.ui.theme.bindAppearance
import com.andsi.airlyrics.ui.theme.colorAccentText
import com.andsi.airlyrics.ui.theme.colorStroke
import com.andsi.airlyrics.ui.theme.colorTextMuted
import com.andsi.airlyrics.ui.theme.colorTextStrong
import java.text.NumberFormat
import kotlin.math.abs

internal fun FloatingPageScope.addLyricsDisplaySection(list: LinearLayout) = with(host) {
    list.addView(nothingSectionHeader(host, getString(R.string.ui_lyrics_display).uppercase()))
    list.addView(card(host) {
        addView(label(host, "LINE MODE", host.colorTextMuted).apply {
            host.bindAppearance(this) { it.setTextColor(host.colorTextMuted) }
        })
        val lineModes = LyricsLineDisplayMode.entries
        var currentLineMode = lineDisplayMode()
        val lineRow = LinearLayout(host).apply { orientation = LinearLayout.HORIZONTAL }
        val lineChips = mutableMapOf<LyricsLineDisplayMode, TextView>()
        lineModes.forEachIndexed { idx, mode ->
            val chip = nothingChip(host, localizedLyricsLineModeTitle(mode).uppercase(), mode == currentLineMode) {
                currentLineMode = mode
                lineChips.forEach { (m, view) -> view.isSelected = (m == currentLineMode) }
                setLyricsLineDisplayMode(mode)
                applyLyricsDisplaySettingsChanged()
                host.appearance.refresh()
            }
            val lp = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { if (idx > 0) marginStart = host.dp(8) }
            lineChips[mode] = chip
            lineRow.addView(chip, lp)
        }
        addView(android.widget.HorizontalScrollView(host).apply {
            isHorizontalScrollBarEnabled = false
            addView(lineRow)
        })

        addView(spacer(host, 12))
        addView(label(host, "ALIGNMENT", host.colorTextMuted).apply {
            host.bindAppearance(this) { it.setTextColor(host.colorTextMuted) }
        })
        val gravities = listOf(
            Gravity.START or Gravity.CENTER_VERTICAL,
            Gravity.CENTER,
            Gravity.END or Gravity.CENTER_VERTICAL
        )
        addView(nothingSegmentedControl(
            host = host,
            options = listOf("LEFT", "CENTER", "RIGHT"),
            selectedIndex = gravities.indexOf(style().gravity).let { if (it >= 0) it else 1 }
        ) { idx ->
            applyFloatingGravity(gravities[idx])
            refreshFloatingPreview()
            refreshFloatingSettingTiles()
        })

        addView(spacer(host, 12))
        addView(label(host, "MORE OPTIONS", host.colorTextMuted).apply {
            host.bindAppearance(this) { it.setTextColor(host.colorTextMuted) }
        })
        val moreRow = LinearLayout(host).apply { orientation = LinearLayout.HORIZONTAL }
        val contentChip = nothingChip(host, "CONTENT & SCRIPT", false) {}
        contentChip.setTag(R.id.interaction_anchor, "panel:${FloatingPanelId.CONTENT.name}")
        contentChip.setOnClickListener {
            openingPanelId = FloatingPanelId.CONTENT
            openPanel(contentChip, getString(R.string.ui_content), "") {
                addContentControls(this)
            }
        }
        panelOpeners[FloatingPanelId.CONTENT] = { contentChip.performClick() }

        val offsetChip = nothingChip(host, "LYRICS OFFSET", false) {}
        offsetChip.setTag(R.id.interaction_anchor, "panel:${FloatingPanelId.OFFSET.name}")
        offsetChip.setOnClickListener {
            openingPanelId = FloatingPanelId.OFFSET
            openPanel(offsetChip, getString(R.string.ui_lyrics_offset), "") {
                addOffsetControls(this)
            }
        }
        panelOpeners[FloatingPanelId.OFFSET] = { offsetChip.performClick() }
        chipRefreshCallbacks += {
            contentChip.text = "CONTENT  ·  ${localizedScriptPreferenceTitle(scriptPreference()).uppercase()}"
            offsetChip.text = "OFFSET  ·  ${currentLyricsOffsetSummary().uppercase()}"
        }

        moreRow.addView(contentChip)
        moreRow.addView(offsetChip, LinearLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = host.dp(8) })
        addView(android.widget.HorizontalScrollView(host).apply {
            isHorizontalScrollBarEnabled = false
            addView(moreRow)
        })
    })
}

private fun FloatingPageScope.addContentControls(content: LinearLayout) = with(host) {
    val modes = listOf(
        LyricsContentDisplayMode.ORIGINAL_ONLY,
        LyricsContentDisplayMode.TRANSLATION_ONLY,
        LyricsContentDisplayMode.ORIGINAL_WITH_TRANSLATION,
        LyricsContentDisplayMode.TRANSLATION_WITH_ORIGINAL
    )
    content.addView(liveOptionGrid(modes.map { mode ->
        val title = when (mode) {
            LyricsContentDisplayMode.ORIGINAL_ONLY -> R.string.ui_content_original
            LyricsContentDisplayMode.TRANSLATION_ONLY -> R.string.ui_content_translation
            LyricsContentDisplayMode.ORIGINAL_WITH_TRANSLATION,
            LyricsContentDisplayMode.TRANSLATION_WITH_ORIGINAL -> R.string.ui_content_both
        }
        KeyedOptionItem(
            key = mode.key,
            title = getString(title),
            selected = mode == contentDisplayMode(),
            accessibilityLabel = localizedLyricsContentModeTitle(mode),
            mirrorContent = mode == LyricsContentDisplayMode.TRANSLATION_WITH_ORIGINAL
        ) {
            setLyricsContentDisplayMode(mode)
            applyLyricsDisplaySettingsChanged()
        }
    }, comfortableLines = 2))

    val scriptLabel = TextView(host).apply {
        text = getString(R.string.ui_script_preference)
        textSize = AirUiTokens.TextSize.Button
        host.bindAppearance(this) { it.setTextColor(colorTextStrong) }
    }
    val scriptValue = TextView(host).apply {
        text = localizedScriptPreferenceTitle(scriptPreference())
        textSize = AirUiTokens.TextSize.Body
        host.bindAppearance(this) { it.setTextColor(colorTextMuted) }
    }
    val chevron = airIconView(R.drawable.ic_air_chevron_right, colorTextMuted).apply {
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        rotation = 90f
        layoutParams = LinearLayout.LayoutParams(dp(AirUiTokens.Layout.IconSize), dp(AirUiTokens.Layout.IconSize))
        host.bindAppearance(this) { it.imageTintList = ColorStateList.valueOf(colorTextMuted) }
    }
    val scriptRow = AdaptiveLabelValueLayout(
        context = host,
        labelView = scriptLabel,
        valueView = scriptValue,
        trailingView = chevron,
        horizontalGapPx = dp(AirUiTokens.SettingsPanel.ControlGap),
        verticalGapPx = dp(AirUiTokens.Space.Lg),
        trailingGapPx = dp(AirUiTokens.Space.Sm)
    ).apply {
        minimumHeight = dp(AirUiTokens.Layout.IconTouchSize)
        setPadding(0, dp(AirUiTokens.Space.Xl), 0, dp(AirUiTokens.Space.Xl))
        isFocusable = true
        ViewCompat.setScreenReaderFocusable(this, true)
    }

    lateinit var scriptOptions: LinearLayout
    fun setScriptChoicesExpanded(expanded: Boolean) {
        scriptOptions.beginFloatingPanelChange()
        if (!expanded && scriptOptions.hasFocus()) scriptRow.requestFocus()
        scriptOptions.isVisible = expanded
        chevron.rotation = if (expanded) -90f else 90f
    }
    scriptOptions = liveOptionGrid(LyricsScriptPreference.entries.map { preference ->
        KeyedOptionItem(
            preference.key, localizedScriptPreferenceTitle(preference), preference == scriptPreference()
        ) {
            setLyricsScriptPreference(preference)
            scriptValue.text = localizedScriptPreferenceTitle(preference)
            setScriptChoicesExpanded(false)
            applyLyricsDisplaySettingsChanged()
        }
    }).apply {
        isVisible = false
    }
    scriptRow.setOnClickListener { setScriptChoicesExpanded(!scriptOptions.isVisible) }
    content.addView(View(host).apply {
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, dp(AirUiTokens.Stroke.Hairline)).apply {
            topMargin = dp(AirUiTokens.Space.Xl)
        }
        host.bindAppearance(this) { it.setBackgroundColor(colorStroke) }
    })
    content.addView(scriptRow)
    content.addView(scriptOptions)
}

private fun FloatingPageScope.addOffsetControls(content: LinearLayout) = with(host) {
    val statusText = normalText(host, "").apply {
        textSize = FloatingPageTokens.OFFSET_STATUS_TEXT_SP
        gravity = Gravity.CENTER
        fontFeatureSettings = "tnum"
        typeface = Typeface.DEFAULT_BOLD
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        host.bindAppearance(this) { it.setTextColor(colorTextStrong) }
        setPadding(
            0, dp(FloatingPageTokens.OFFSET_STATUS_PADDING_TOP_DP),
            0, dp(FloatingPageTokens.OFFSET_STATUS_PADDING_BOTTOM_DP)
        )
    }
    content.addView(statusText)

    val secondsFormat = NumberFormat.getNumberInstance(resources.configuration.locales[0])
    fun offsetColumn(@StringRes title: Int, vararg steps: Pair<Long, Int>) = LinearLayout(host).apply {
        orientation = LinearLayout.VERTICAL
        addView(TextView(host).apply {
            text = getString(title)
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            textSize = AirUiTokens.TextSize.Body
            host.bindAppearance(this) { it.setTextColor(colorTextMuted) }
            ViewCompat.setAccessibilityHeading(this, true)
        })
        steps.forEach { (stepMs, label) ->
            val seconds = secondsFormat.format(abs(stepMs) / 1_000.0)
            addView(actionButton(host, getString(R.string.ui_offset_step_seconds, seconds)) {
                if (uiActions.adjustLyricsOffsetForCurrentMedia(stepMs) == null) {
                    showMessage(R.string.ui_please_play_and_select_a_song_first)
                }
                refreshLyricsOffset()
            }.apply { contentDescription = getText(label) })
        }
    }
    content.addView(AdaptiveGridLayout(
        host, AirUiTokens.Layout.OptionColumns, dp(AirUiTokens.SettingsPanel.ControlGap), dp(AirUiTokens.SettingsPanel.ControlGap)
    ).apply {
        addView(offsetColumn(R.string.ui_delay, -100L to R.string.ui_delay_0_1s, -1_000L to R.string.ui_delay_1s))
        addView(offsetColumn(R.string.ui_advance, 100L to R.string.ui_advance_0_1s, 1_000L to R.string.ui_advance_1s))
    })

    val resetButton = panelResetButton(host, R.string.ui_reset_current_song_offset) {
        if (!uiActions.resetLyricsOffsetForCurrentMedia()) {
            showMessage(R.string.ui_please_play_and_select_a_song_first)
        }
        refreshLyricsOffset()
    }
    content.updatePaddingRelative(bottom = 0)
    content.addView(resetButton)
    renderLyricsOffsetControls = { summary, canReset ->
        if (statusText.text != summary) statusText.text = summary
        resetButton.isEnabled = canReset
    }
    refreshLyricsOffset()
}

private fun MainUiHost.lineRangeIllustration(mode: LyricsLineDisplayMode, button: TextView): Drawable {
    val lines = when (mode) {
        LyricsLineDisplayMode.CURRENT_ONLY -> listOf(0)
        LyricsLineDisplayMode.PREVIOUS_AND_CURRENT -> listOf(-1, 0)
        LyricsLineDisplayMode.CURRENT_AND_NEXT -> listOf(0, 1)
        LyricsLineDisplayMode.PREVIOUS_CURRENT_NEXT -> listOf(-1, 0, 1)
    }
    val lineSpacing = dp(AirUiTokens.Space.Lg).toFloat()
    val currentHalfWidth = dp(AirUiTokens.Space.ButtonH).toFloat()
    val adjacentHalfWidth = dp(AirUiTokens.Space.Xxl).toFloat()
    return object : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeWidth = dp(AirUiTokens.Space.Xs).toFloat()
            strokeCap = Paint.Cap.ROUND
        }
        private var drawableAlpha = 255

        override fun draw(canvas: Canvas) {
            val centerX = bounds.exactCenterX()
            val centerY = bounds.exactCenterY() - (lines.first() + lines.last()) * lineSpacing / 2
            val solidSelection = button.isSelected && buttonStyle() == ButtonStyle.SOLID
            for (line in lines) {
                val current = line == 0
                val halfWidth = if (current) currentHalfWidth else adjacentHalfWidth
                val y = centerY + line * lineSpacing
                paint.color = when {
                    solidSelection && current -> button.currentTextColor
                    solidSelection -> ColorUtils.setAlphaComponent(button.currentTextColor, 153)
                    current -> colorAccentText
                    else -> colorTextMuted
                }
                paint.alpha = paint.alpha * drawableAlpha / 255
                canvas.drawLine(centerX - halfWidth, y, centerX + halfWidth, y, paint)
            }
        }

        override fun setAlpha(alpha: Int) {
            drawableAlpha = alpha
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
            invalidateSelf()
        }

        @Suppress("OVERRIDE_DEPRECATION")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }.apply {
        setBounds(0, 0, dp(36), dp(18))
    }
}

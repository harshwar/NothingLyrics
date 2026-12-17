package com.andsi.airlyrics.ui.pages.floating.sections

import com.andsi.airlyrics.ui.state.FloatingPanelId
import android.widget.LinearLayout
import com.andsi.airlyrics.ui.components.TextDisplayPolicy
import com.andsi.airlyrics.R
import com.andsi.airlyrics.i18n.localizedLyricsContentModeTitle
import com.andsi.airlyrics.i18n.localizedLyricsLineModeTitle
import com.andsi.airlyrics.i18n.localizedLyricsSwitchAnimationTitle
import com.andsi.airlyrics.ui.components.actionButton
import com.andsi.airlyrics.ui.components.card
import com.andsi.airlyrics.ui.components.horizontalButtons
import com.andsi.airlyrics.ui.components.label
import com.andsi.airlyrics.ui.components.nothingChip
import com.andsi.airlyrics.ui.components.nothingSectionHeader
import com.andsi.airlyrics.ui.components.nothingSegmentedControl
import com.andsi.airlyrics.ui.components.settingRow
import com.andsi.airlyrics.ui.components.panelSwitch
import com.andsi.airlyrics.ui.components.panelSectionLabel
import com.andsi.airlyrics.ui.components.smallHint
import com.andsi.airlyrics.ui.components.spacer
import com.andsi.airlyrics.ui.pages.floating.FloatingPageScope
import com.andsi.airlyrics.ui.pages.floating.openPanel
import com.andsi.airlyrics.ui.theme.bindAppearance
import com.andsi.airlyrics.ui.theme.colorTextMuted
import com.andsi.airlyrics.core.color.AirColorUtils
import com.andsi.airlyrics.design.tokens.AirUiTokens

internal fun FloatingPageScope.addBehaviorSection(list: LinearLayout) = with(host) {
    list.addView(nothingSectionHeader(host, getString(R.string.ui_behavior).uppercase()))
    list.addView(card(host) {
        addView(label(host, "POSITION LOCK", host.colorTextMuted).apply {
            host.bindAppearance(this) { it.setTextColor(host.colorTextMuted) }
        })
        addView(nothingSegmentedControl(
            host = host,
            options = listOf("UNLOCKED", "LOCKED"),
            selectedIndex = if (uiState.locked) 1 else 0
        ) { idx ->
            if ((idx == 1) != uiState.locked) {
                uiActions.toggleLock()
                refreshFloatingSettingTiles()
            }
        })

        addView(spacer(host, 12))
        addView(label(host, "AUTO-HIDE WHEN PAUSED", host.colorTextMuted).apply {
            host.bindAppearance(this) { it.setTextColor(host.colorTextMuted) }
        })
        addView(nothingSegmentedControl(
            host = host,
            options = listOf("OFF", "ON"),
            selectedIndex = if (autoHideWhenPausedEnabled()) 1 else 0
        ) { idx ->
            uiActions.setAutoHideWhenPaused(idx == 1)
            refreshFloatingSettingTiles()
        })

        addView(spacer(host, 12))
        addView(label(host, "CONTROLS & SCOPE", host.colorTextMuted).apply {
            host.bindAppearance(this) { it.setTextColor(host.colorTextMuted) }
        })
        val row = LinearLayout(host).apply { orientation = LinearLayout.HORIZONTAL }

        lateinit var showChip: android.widget.TextView
        lateinit var hideChip: android.widget.TextView
        showChip = nothingChip(host, "SHOW", uiState.quickFloatingDesiredVisible) {
            uiActions.showFloatingLyrics()
            showChip.isSelected = true
            hideChip.isSelected = false
            refreshFloatingPreview()
            host.appearance.refresh()
        }
        hideChip = nothingChip(host, "HIDE", !uiState.quickFloatingDesiredVisible) {
            uiActions.hideFloatingLyrics()
            showChip.isSelected = false
            hideChip.isSelected = true
            refreshFloatingPreview()
            host.appearance.refresh()
        }
        val scopeChip = nothingChip(host, "APP SCOPE", displayScopeEnabled()) {}
        scopeChip.isEnabled = displayScopeSupported()
        scopeChip.setTag(R.id.interaction_anchor, "panel:${FloatingPanelId.DISPLAY_SCOPE.name}")
        scopeChip.setOnClickListener {
            openingPanelId = FloatingPanelId.DISPLAY_SCOPE
            activeDisplayScopePanelRefresh = openPanel(
                scopeChip,
                getString(R.string.ui_display_scope),
                ""
            ) {
                val usageAccessGranted = hasUsageStatsAccess()
                addView(
                    settingRow(
                        host,
                        getString(R.string.ui_choose_apps),
                        resources.getQuantityString(
                            R.plurals.ui_selected_apps_count,
                            displayScopeSelectedCount(),
                            displayScopeSelectedCount()
                        )
                    )
                )
                addView(
                    settingRow(
                        host,
                        getString(R.string.ui_usage_access),
                        getString(if (usageAccessGranted) R.string.ui_on else R.string.ui_off)
                    )
                )
                if (!usageAccessGranted) {
                    addView(smallHint(host, getString(R.string.ui_display_scope_usage_hint)))
                    addView(actionButton(host, getString(R.string.ui_grant_usage_access)) {
                        uiActions.openUsageAccessSettings()
                    })
                }
                if (usageAccessGranted) {
                    addView(actionButton(host, getString(R.string.ui_choose_apps)) {
                        uiActions.chooseDisplayScopeApps()
                    })
                }
                val canToggle = displayScopeEnabled() ||
                    (usageAccessGranted && displayScopeSelectedCount() > 0)
                addView(
                    actionButton(
                        host,
                        getString(
                            when {
                                displayScopeEnabled() -> R.string.ui_disable_display_scope
                                displayScopeSelectedCount() == 0 -> R.string.ui_select_apps_first
                                else -> R.string.ui_enable_display_scope
                            }
                        )
                    ) {
                        uiActions.toggleDisplayScope()
                    }.apply {
                        isEnabled = canToggle
                        alpha = if (canToggle) 1f else AirUiTokens.Button.DisabledAlpha
                    }
                )
            }
        }
        panelOpeners[FloatingPanelId.DISPLAY_SCOPE] = { scopeChip.performClick() }

        val autoHideChip = nothingChip(host, "AUTO-HIDE OPTIONS", autoHideWhenPausedEnabled() || autoHideWhenLyricsUnavailableEnabled()) {}
        autoHideChip.setTag(R.id.interaction_anchor, "panel:${FloatingPanelId.AUTO_HIDE.name}")
        autoHideChip.setOnClickListener {
            openingPanelId = FloatingPanelId.AUTO_HIDE
            openPanel(autoHideChip, getString(R.string.ui_auto_hide), "") {
                addView(
                    panelSwitch(
                        host,
                        getString(R.string.ui_auto_hide_when_paused),
                        autoHideWhenPausedEnabled()
                    ) { enabled ->
                        uiActions.setAutoHideWhenPaused(enabled)
                        refreshFloatingSettingTiles()
                    }
                )
                addView(
                    panelSwitch(
                        host,
                        getString(R.string.ui_auto_hide_when_lyrics_unavailable),
                        autoHideWhenLyricsUnavailableEnabled()
                    ) { enabled ->
                        uiActions.setAutoHideWhenLyricsUnavailable(enabled)
                        refreshFloatingSettingTiles()
                    }
                )
            }
        }
        panelOpeners[FloatingPanelId.AUTO_HIDE] = { autoHideChip.performClick() }
        chipRefreshCallbacks += {
            showChip.isSelected = uiState.quickFloatingDesiredVisible
            hideChip.isSelected = !uiState.quickFloatingDesiredVisible
            scopeChip.isSelected = displayScopeEnabled()
            autoHideChip.isSelected = autoHideWhenPausedEnabled() || autoHideWhenLyricsUnavailableEnabled()
            host.appearance.refresh()
        }

        listOf(showChip, hideChip, scopeChip, autoHideChip).forEachIndexed { idx, chip ->
            val lp = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { if (idx > 0) marginStart = host.dp(8) }
            row.addView(chip, lp)
        }
        addView(android.widget.HorizontalScrollView(host).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        })
    })
    addSetupSummaryButton(list)
}

private fun FloatingPageScope.addSetupSummaryButton(list: LinearLayout) = with(host) {
    val summaryButton = actionButton(host, getString(R.string.ui_view_current_setup)) { }
    summaryButton.setOnClickListener {
        openingPanelId = FloatingPanelId.SUMMARY
        openPanel(summaryButton, getString(R.string.ui_current_setup), "") {
            addView(panelSectionLabel(host, getString(R.string.ui_appearance)).apply {
                setPadding(0, 0, 0, dp(AirUiTokens.SettingsPanel.ControlGap))
            })
            addView(settingRow(host, getString(R.string.ui_skin_preset), localizedPresetTitle(style().presetName)))
            addView(settingRow(host, getString(R.string.ui_font_size), "${style().textSizeSp.toInt()}sp"))
            addView(settingRow(host, getString(R.string.ui_font), fontFamilySubtitle(), valuePolicy = TextDisplayPolicy.SingleLineSummary))
            addView(settingRow(host, getString(R.string.ui_font_weight), fontWeightSubtitle()))
            addView(settingRow(host, getString(R.string.ui_font_opacity), fontOpacitySubtitle()))
            addView(settingRow(host, getString(R.string.ui_text), AirColorUtils.colorSummary(style().textColor)))
            addView(settingRow(host, getString(R.string.ui_highlight), AirColorUtils.colorSummary(style().wordByWordHighlightColor)))
            addView(settingRow(host, getString(R.string.ui_background), onOff(style().backgroundEnabled)))
            addView(settingRow(host, getString(R.string.ui_width), "${style().maxWidthPercent}%"))
            addView(panelSectionLabel(host, getString(R.string.ui_lyrics_display)))
            addView(settingRow(host, getString(R.string.ui_content), localizedLyricsContentModeTitle(contentDisplayMode())))
            addView(settingRow(host, getString(R.string.ui_range), localizedLyricsLineModeTitle(lineDisplayMode())))
            addView(settingRow(host, getString(R.string.ui_alignment), localizedGravityTitle(style().gravity)))
            addView(settingRow(host, getString(R.string.ui_lyrics_offset), currentLyricsOffsetSummary()))
            addView(panelSectionLabel(host, getString(R.string.ui_animation)))
            addView(settingRow(host, getString(R.string.ui_animation), localizedLyricsSwitchAnimationTitle(switchAnimationMode())))
            addView(settingRow(host, getString(R.string.ui_word_by_word_lyrics), wordByWordLyricsSubtitle()))
            addView(panelSectionLabel(host, getString(R.string.ui_behavior)))
            addView(settingRow(host, getString(R.string.ui_locked), onOff(uiState.locked)))
            addView(settingRow(host, getString(R.string.ui_click_through), onOff(uiState.clickThrough)))
            addView(settingRow(host, getString(R.string.ui_auto_hide), autoHideSummary()))
            addView(settingRow(host, getString(R.string.ui_display_scope), host.displayScopeSummary()))
        }
    }
    panelOpeners[FloatingPanelId.SUMMARY] = { summaryButton.performClick() }
    list.addView(summaryButton)
}

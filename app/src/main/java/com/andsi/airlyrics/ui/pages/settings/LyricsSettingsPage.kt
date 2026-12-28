package com.andsi.airlyrics.ui.pages.settings

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import com.andsi.airlyrics.ui.state.confirmOperation
import com.andsi.airlyrics.ui.model.ConfirmationAction
import com.andsi.airlyrics.ui.theme.colorAccent
import com.andsi.airlyrics.R
import com.andsi.airlyrics.core.model.LyricsSearchSource
import com.andsi.airlyrics.i18n.localizedLyricsSourceCompactTitle
import com.andsi.airlyrics.i18n.localizedLyricsSourceTitle
import com.andsi.airlyrics.lyrics.romanization.IndicStyle
import com.andsi.airlyrics.settings.store.RomanizationDisplayMode
import com.andsi.airlyrics.settings.store.RomanizationSettingsStore
import com.andsi.airlyrics.ui.components.*
import com.andsi.airlyrics.ui.layout.ResponsiveColumns
import com.andsi.airlyrics.ui.layout.ResponsivePage
import com.andsi.airlyrics.ui.model.LyricsSettingsUiState
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.theme.bindAppearance
import com.andsi.airlyrics.ui.theme.colorTextMuted
import com.andsi.airlyrics.design.tokens.AirUiTokens

internal fun createLyricsSettingsPage(activity: MainUiHost): View  = with(activity) createLyricsSettingsPage@ {
    val container = pageContainer(activity, animateChanges = false)
    val settings = lyricsSettingsState()

    container.addView(settingsBackHeader(getString(R.string.ui_lyrics)).apply {
        setTag(R.id.interaction_anchor, "lyrics.settings.heading")
    })
    val cards = ResponsiveColumns(activity)

    val currentLyricsCard = createCurrentLyricsCard(activity)
    cards.addLeading(currentLyricsCard.view)

    cards.addView(
        card(activity) {
            addView(bigText(activity, getString(R.string.ui_search_strategy)))

            val autoSearchButton = actionButton(activity, getString(if (settings.autoSearchOnline) R.string.ui_online_fallback_on else R.string.ui_online_fallback_off)) { }
            autoSearchButton.setOnClickListener {
                val enabled = uiActions.toggleLyricsAutoSearch()
                autoSearchButton.setText(if (enabled) R.string.ui_online_fallback_on else R.string.ui_online_fallback_off)
                playLocalRefreshFeedback(activity, autoSearchButton, null, getString(R.string.ui_updated))
            }
            addView(autoSearchButton)

            val autoSaveButton = actionButton(activity, getString(if (settings.autoSaveLocal) R.string.ui_auto_save_on else R.string.ui_auto_save_off)) { }
            autoSaveButton.setOnClickListener {
                val enabled = uiActions.toggleLyricsAutoSave()
                autoSaveButton.setText(if (enabled) R.string.ui_auto_save_on else R.string.ui_auto_save_off)
                playLocalRefreshFeedback(activity, autoSaveButton, null, getString(R.string.ui_updated))
            }
            addView(autoSaveButton)
        }
    )

    cards.addView(createLyricsSourceOrderCard(activity, settings))
    cards.addView(createRomanizationSettingsCard(activity))

    val directoryLabel = getString(R.string.ui_save_folder)
    val directoryPath = normalText(activity, directoryLabel + settings.lyricsDirectoryPath)
    cards.addView(
        card(activity) {
            addView(bigText(activity, getString(R.string.ui_local_lyrics_folder)))
            addView(directoryPath)
            addView(smallHint(activity, getString(R.string.ui_lyrics_folder_scope_hint)))
            addView(actionButton(activity, getString(R.string.ui_choose_lyrics_save_folder)) {
                uiActions.selectLyricsDirectory()
            })
            addView(secondaryActionButton(activity, getString(R.string.ui_copy_lyrics_save_folder)) {
                uiActions.copyLyricsDirectory()
            })
        }
    )

    val recentLyricsCard = createRecentLyricsCard(activity)
    cards.addLeading(recentLyricsCard.view)

    cards.addView(
        card(activity) {
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL

                addView(bigText(activity, getString(R.string.ui_delete_all_saved_lyrics)).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        1f
                    )
                })
                addView(dangerActionButton(activity, getString(R.string.ui_delete)) {
                    activity.confirmOperation(
                        action = ConfirmationAction.DeleteAll,
                        title = getString(R.string.ui_delete_all_saved_lyrics_confirm),
                        message = getString(R.string.ui_delete_all_saved_lyrics_message),
                        positiveText = getString(R.string.ui_delete)
                    )
                }.apply {
                    (layoutParams as LinearLayout.LayoutParams).setMargins(
                        dp(AirUiTokens.Space.Xxl),
                        0,
                        0,
                        0
                    )
                })
            })
        }
    )

    val pageRefresh: () -> Unit = {
        val latestPath = directoryLabel + lyricsSettingsState().lyricsDirectoryPath
        if (directoryPath.text != latestPath) directoryPath.text = latestPath
        currentLyricsCard.refreshContent()
        recentLyricsCard.refreshContent()
    }
    lyricsSettingsContentRefresh = pageRefresh
    cards.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {
            lyricsSettingsContentRefresh = pageRefresh
        }
        override fun onViewDetachedFromWindow(v: View) {
            if (lyricsSettingsContentRefresh === pageRefresh) lyricsSettingsContentRefresh = null
        }
    })

    listOf("current", "search", "sources", "romanization", "directory", "recent", "delete").forEachIndexed { index, name ->
        cards.getChildAt(index).setTag(R.id.interaction_anchor, "lyrics.settings.$name")
    }
    container.addView(cards)
    return ResponsivePage(activity, container, "scroll.SETTINGS.LYRICS")
}

private fun createRomanizationSettingsCard(activity: MainUiHost): View = with(activity) {
    val romSettings = RomanizationSettingsStore.getSettings(activity)
    card(activity) {
        addView(nothingSectionHeader(activity, "ROMANIZATION").apply {
            setPadding(0, 0, 0, dp(8))
        })
        addView(label(activity, "DISPLAY MODE", colorTextMuted).apply {
            bindAppearance(this) { it.setTextColor(colorTextMuted) }
        })
        val modes = listOf(
            RomanizationDisplayMode.ORIGINAL to "ORIGINAL",
            RomanizationDisplayMode.ROMANIZED to "ROMANIZED",
            RomanizationDisplayMode.BOTH to "BOTH",
            RomanizationDisplayMode.AUTOMATIC to "AUTO"
        )
        var selectedMode = romSettings.displayMode
        val modeRow = android.widget.HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            val chips = mutableMapOf<RomanizationDisplayMode, android.widget.TextView>()
            modes.forEachIndexed { index, (mode, title) ->
                val chip = nothingChip(activity, title, mode == selectedMode) {
                    selectedMode = mode
                    chips.forEach { (m, view) -> view.isSelected = (m == selectedMode) }
                    appearance.refresh()
                    RomanizationSettingsStore.setDisplayMode(activity, mode)
                }
                val lp = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (index > 0) marginStart = dp(8)
                }
                chips[mode] = chip
                row.addView(chip, lp)
            }
            addView(row)
        }
        addView(modeRow)

        addView(spacer(activity, 12))
        addView(label(activity, "INDIC STYLE", colorTextMuted).apply {
            bindAppearance(this) { it.setTextColor(colorTextMuted) }
        })
        val styles = listOf(IndicStyle.CASUAL, IndicStyle.ACADEMIC)
        addView(nothingSegmentedControl(
            host = activity,
            options = listOf("CASUAL", "ACADEMIC"),
            selectedIndex = styles.indexOf(romSettings.indicStyle).coerceAtLeast(0)
        ) { idx ->
            RomanizationSettingsStore.setIndicStyle(activity, styles[idx])
        })
        addView(nothingChip(
            host = activity,
            text = "CLEAR ROMANIZED CACHE",
            selected = false
        ) {
            val cleared = com.andsi.airlyrics.lyrics.romanization.RomanizedLyricsCacheStore.clearAll(activity)
            android.widget.Toast.makeText(
                activity,
                if (cleared > 0) "Cleared $cleared cached romanized lyric files" else "Romanized lyrics cache is already empty",
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(AirUiTokens.Space.Sm)
            }
        })
    }
}

internal fun createLyricsSourceOrderCard(
    activity: MainUiHost,
    settings: LyricsSettingsUiState
): View = with(activity) {
    card(activity) {
        var selectedSources = settings.selectedLyricsSources.distinct()

        addView(bigText(activity, getString(R.string.ui_plain_lyrics_source)))
        lateinit var refreshSourceOptions: (Boolean) -> Unit
        val sourceButtons = settings.lyricsSourceOptions.associateWith { source ->
            LyricsSourceOptionButton(
                host = activity,
                source = source,
                compactTitle = localizedLyricsSourceCompactTitle(source)
            ).apply {
                setOnClickListener {
                    val updatedSources = toggleOrderedLyricsSource(
                        selectedSources = selectedSources,
                        source = source
                    )
                    selectedSources = updatedSources
                    uiActions.setLyricsSources(selectedSources)
                    refreshSourceOptions(true)
                    playTinyPulse(this)
                }
            }
        }
        val sourceGrid = LyricsSourceOrderRow(activity)
        refreshSourceOptions = { animateOrder ->
            sourceButtons.forEach { (source, button) ->
                val selectedIndex = selectedSources.indexOf(source)
                button.render(
                    selectedPriority = (selectedIndex + 1).takeIf { selectedIndex >= 0 },
                    fullTitle = localizedLyricsSourceTitle(source),
                    deferHighlight = animateOrder
                )
            }
            val displayedSources = orderedLyricsSourceOptions(
                selectedSources = selectedSources,
                sourceOptions = settings.lyricsSourceOptions
            )
            sourceGrid.setSourceOrder(
                orderedButtons = displayedSources.map(sourceButtons::getValue),
                animate = animateOrder
            )
        }

        addView(sourceGrid)
        refreshSourceOptions(false)
    }
}

internal fun toggleOrderedLyricsSource(
    selectedSources: List<LyricsSearchSource>,
    source: LyricsSearchSource
): List<LyricsSearchSource> {
    val normalizedSources = selectedSources.distinct()
    return if (source in normalizedSources) {
        normalizedSources - source
    } else {
        normalizedSources + source
    }
}

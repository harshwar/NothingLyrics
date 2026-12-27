package com.andsi.airlyrics.ui.pages.settings

import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import com.andsi.airlyrics.R
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.layout.ResponsiveColumns
import com.andsi.airlyrics.ui.layout.ResponsivePage
import com.andsi.airlyrics.ui.navigation.SettingsSubPage
import com.andsi.airlyrics.ui.components.*
import com.andsi.airlyrics.i18n.localizedLyricsSourceList
import com.andsi.airlyrics.ui.theme.bindAppearance
import com.andsi.airlyrics.ui.theme.colorAccentText
import com.andsi.airlyrics.ui.theme.colorTextMuted

internal fun createSettingsHomePage(activity: MainUiHost, animateChildren: Boolean = true): View  = with(activity) createSettingsHomePage@ {
    // The accent picker owns its height animation. A second CHANGING
    // LayoutTransition here would animate the same layout work twice.
    val container = pageContainer(activity, animateChanges = false)
    val lyricsSettings = lyricsSettingsState()

    container.addView(settingsHomeHeader())
    val filterCallbacks = mutableListOf<(String) -> Unit>()
    container.addView(nothingSearchBar(activity, "Search settings...") { query ->
        filterCallbacks.forEach { it(query) }
    })
    val categories = ResponsiveColumns(activity)

    fun registerCardFilter(view: View, searchText: String) {
        val hay = searchText.lowercase()
        filterCallbacks += { q ->
            val trimmed = q.trim().lowercase()
            view.visibility = if (trimmed.isEmpty() || hay.contains(trimmed)) View.VISIBLE else View.GONE
        }
    }

    val lyricsCard = settingsCategoryCard(
        title = getString(R.string.ui_lyrics),
        subtitle = getString(R.string.ui_lyrics_settings_summary),
        status = "${localizedLyricsSourceList(lyricsSettings.selectedLyricsSources)} · ${getString(if (lyricsSettings.autoSaveLocal) R.string.ui_auto_save else R.string.ui_no_auto_save)}",
        iconRes = R.drawable.ic_air_music_note
    ) {
        uiActions.openSettingsSubPage(SettingsSubPage.LYRICS)
    }
    registerCardFilter(lyricsCard, "${getString(R.string.ui_lyrics)} ${getString(R.string.ui_lyrics_settings_summary)} cache preview providers")
    categories.addLeading(lyricsCard)

    val systemCard = settingsCategoryCard(
        title = getString(R.string.ui_system),
        subtitle = getString(R.string.ui_overlay_and_notification_permissions),
        status = permissionSummary(),
        iconRes = R.drawable.ic_air_shield
    ) {
        uiActions.openSettingsSubPage(SettingsSubPage.SYSTEM)
    }
    registerCardFilter(systemCard, "${getString(R.string.ui_system)} ${getString(R.string.ui_overlay_and_notification_permissions)} permissions")
    categories.addView(systemCard)

    val logsCard = settingsCategoryCard(
        title = "Logs",
        subtitle = "Button actions, lyrics lookups & update events",
        status = "${com.andsi.airlyrics.core.logging.AppLogStore.count()} entries",
        iconRes = R.drawable.ic_air_info
    ) {
        com.andsi.airlyrics.core.logging.AppLogStore.log("UI", "Opened Settings -> Logs")
        uiActions.openSettingsSubPage(SettingsSubPage.LOGS)
    }
    registerCardFilter(logsCard, "logs diagnostics button actions lyrics lookups update events")
    categories.addView(logsCard)

    val aboutCard = aboutSettingsCard()
    registerCardFilter(aboutCard, "${getString(R.string.ui_about)} ${getString(R.string.ui_version_project_link_and_changelog)} whats new")
    categories.addLeading(aboutCard)
    container.addView(categories)

    val (appearanceDropdown, appearanceFilter) = nothingDropdownCard(
        host = activity,
        title = "App Appearance, Accent & Startup",
        summary = "Theme mode, accent colors, startup intro animation",
        defaultExpanded = false,
        keywords = "appearance theme accent color dark light nothing red startup intro animation"
    ) {
        addView(createAppearanceColoursSection(activity))
        var startupCfg = com.andsi.airlyrics.features.settings.StartupSettingsStore.load(activity)
        addView(settingSwitch(activity, "Startup Intro Animation", startupCfg.enabled) { checked ->
            startupCfg = com.andsi.airlyrics.features.settings.StartupSettingsStore.update(activity) { it.copy(enabled = checked) }
        })
        addView(nothingSegmentedControl(
            host = activity,
            options = listOf("1000MS", "1400MS", "1800MS", "2200MS"),
            selectedIndex = when {
                startupCfg.durationMs <= 1150L -> 0
                startupCfg.durationMs <= 1550L -> 1
                startupCfg.durationMs <= 1950L -> 2
                else -> 3
            }
        ) { idx ->
            val ms = listOf(1000L, 1400L, 1800L, 2200L)[idx]
            startupCfg = com.andsi.airlyrics.features.settings.StartupSettingsStore.update(activity) { it.copy(durationMs = ms) }
        })
    }
    filterCallbacks += appearanceFilter
    container.addView(appearanceDropdown)

    var wordSyncCfg = com.andsi.airlyrics.features.settings.WordSyncSettingsStore.load(activity)
    val (wordSyncDropdown, wordSyncFilter) = nothingDropdownCard(
        host = activity,
        title = "Word Synchronization",
        summary = "Auto-loop, auto-advance, local speed & highlighting",
        defaultExpanded = false,
        keywords = "word sync editor loop advance speed precision highlight"
    ) {
        addView(settingSwitch(activity, "Auto-Loop Current Line", wordSyncCfg.autoLoopLine) { checked ->
            wordSyncCfg = com.andsi.airlyrics.features.settings.WordSyncSettingsStore.update(activity) { it.copy(autoLoopLine = checked) }
        })
        addView(settingSwitch(activity, "Auto-Advance on Line Complete", wordSyncCfg.autoAdvanceLine) { checked ->
            wordSyncCfg = com.andsi.airlyrics.features.settings.WordSyncSettingsStore.update(activity) { it.copy(autoAdvanceLine = checked) }
        })
        addView(settingSwitch(activity, "Auto-Save Every Word Tap", wordSyncCfg.autoSaveOnTap) { checked ->
            wordSyncCfg = com.andsi.airlyrics.features.settings.WordSyncSettingsStore.update(activity) { it.copy(autoSaveOnTap = checked) }
        })
        addView(settingSwitch(activity, "Word-Level Highlighting in Playback", wordSyncCfg.highlightEnabled) { checked ->
            wordSyncCfg = com.andsi.airlyrics.features.settings.WordSyncSettingsStore.update(activity) { it.copy(highlightEnabled = checked) }
        })
        addView(nothingSegmentedControl(
            host = activity,
            options = listOf("10MS", "25MS", "50MS"),
            selectedIndex = when (wordSyncCfg.nudgePrecisionMs) {
                10L -> 0
                50L -> 2
                else -> 1
            }
        ) { idx ->
            val p = listOf(10L, 25L, 50L)[idx]
            wordSyncCfg = com.andsi.airlyrics.features.settings.WordSyncSettingsStore.update(activity) { it.copy(nudgePrecisionMs = p) }
        })
        addView(spacer(activity, 10))
        addView(label(activity, "TAP REACTION COMPENSATION", activity.colorTextMuted))
        addView(nothingSegmentedControl(
            host = activity,
            options = listOf("0MS", "50MS", "80MS"),
            selectedIndex = when (wordSyncCfg.reactionOffsetMs) {
                0L -> 0
                80L -> 2
                else -> 1
            }
        ) { idx ->
            val r = listOf(0L, 50L, 80L)[idx]
            wordSyncCfg = com.andsi.airlyrics.features.settings.WordSyncSettingsStore.update(activity) { it.copy(reactionOffsetMs = r) }
        })
    }
    filterCallbacks += wordSyncFilter
    container.addView(wordSyncDropdown)
    return ResponsivePage(activity, container, "scroll.SETTINGS.HOME").apply {
        if (animateChildren) post { animateChildrenCascade(activity, container) }
    }
}

private fun MainUiHost.aboutSettingsCard(): View {
    return settingsCategoryCard(
        title = getString(R.string.ui_about),
        subtitle = getString(R.string.ui_version_project_link_and_changelog),
        status = "Nothing Lyrics ${getAppVersionName()}",
        iconRes = R.drawable.ic_air_info
    ) { uiActions.openSettingsSubPage(SettingsSubPage.ABOUT) }
}

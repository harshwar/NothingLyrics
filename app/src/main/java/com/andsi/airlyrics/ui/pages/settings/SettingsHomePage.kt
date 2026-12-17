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
        title = "App Appearance & Accent",
        summary = "Theme mode, accent colors, monochrome style",
        defaultExpanded = false,
        keywords = "appearance theme accent color dark light nothing red"
    ) {
        addView(createAppearanceColoursSection(activity))
    }
    filterCallbacks += appearanceFilter
    container.addView(appearanceDropdown)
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

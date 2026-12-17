package com.andsi.airlyrics.ui.pages.settings

import com.andsi.airlyrics.ui.state.rememberAuxiliaryDialog
import com.andsi.airlyrics.ui.state.isAuxiliaryDialogShowing
import com.andsi.airlyrics.ui.state.forgetAuxiliaryDialog

import com.andsi.airlyrics.R

import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.SwitchCompat
import com.andsi.airlyrics.settings.backup.SettingsBackup
import com.google.android.material.snackbar.Snackbar
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.components.*
import com.andsi.airlyrics.ui.theme.ColourEngineController
import com.andsi.airlyrics.ui.theme.colorAccentText
import com.andsi.airlyrics.ui.theme.colorText
import com.andsi.airlyrics.ui.theme.colorTextMuted
import com.andsi.airlyrics.ui.theme.applyAirThemeTint
import com.andsi.airlyrics.design.tokens.AirUiTokens

internal fun createSystemSettingsPage(activity: MainUiHost, animateChildren: Boolean): View = with(activity) createSystemSettingsPage@ {
    val container = pageContainer(activity)
    container.addView(settingsBackHeader(getString(R.string.ui_system)))

    container.addView(languageChoiceCard(activity))
    container.addView(statusPopupsMuteCard(activity))

    container.addView(systemPermissionCard())
    container.addView(backupSettingsCard(activity))

    return scroll(activity, container, animateChildren = animateChildren)
}

private fun backupSettingsCard(activity: MainUiHost): View = with(activity) backupSettingsCard@ {
    val hostActivity = activity.activity
    var exportLauncher: ActivityResultLauncher<String>? = null
    var importLauncher: ActivityResultLauncher<Array<String>>? = null

    val cardView = card(activity) {
        addView(label(activity, "BACKUP & PRIVACY", colorTextMuted))
        addView(bigText(activity, "Settings Backup"))
        addView(normalText(activity, "Export or import settings, overlay layout, and colour preferences as JSON. Lyrics and artwork caches are excluded."))
        addView(actionButton(activity, "EXPORT SETTINGS") {
            exportLauncher?.launch("nothing_lyrics_backup.json")
        })
        addView(secondaryActionButton(activity, "IMPORT SETTINGS") {
            importLauncher?.launch(arrayOf("application/json", "text/plain", "*/*"))
        })
    }

    cardView.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {
            exportLauncher = hostActivity.activityResultRegistry.register(
                "nothing_backup_export",
                ActivityResultContracts.CreateDocument("application/json")
            ) { uri ->
                if (uri != null) {
                    kotlin.concurrent.thread(start = true) {
                        val res = SettingsBackup.exportToUri(activity, uri)
                        cardView.post {
                            if (!cardView.isAttachedToWindow) return@post
                            res.onSuccess { Snackbar.make(cardView, "Settings exported", Snackbar.LENGTH_SHORT).show() }
                                .onFailure { Snackbar.make(cardView, "Export failed: ${it.message}", Snackbar.LENGTH_SHORT).show() }
                        }
                    }
                }
            }
            importLauncher = hostActivity.activityResultRegistry.register(
                "nothing_backup_import",
                ActivityResultContracts.OpenDocument()
            ) { uri ->
                if (uri != null) {
                    kotlin.concurrent.thread(start = true) {
                        val res = SettingsBackup.importFromUri(activity, uri)
                        cardView.post {
                            if (!cardView.isAttachedToWindow) return@post
                            res.onSuccess { count ->
                                ColourEngineController.reapplyConfig(activity, isDarkTheme(), immediate = false)
                                Snackbar.make(cardView, "Imported $count settings", Snackbar.LENGTH_SHORT).show()
                            }.onFailure {
                                Snackbar.make(cardView, "Import failed: ${it.message}", Snackbar.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            }
        }

        override fun onViewDetachedFromWindow(v: View) {
            exportLauncher?.unregister()
            exportLauncher = null
            importLauncher?.unregister()
            importLauncher = null
        }
    })

    return cardView
}

private fun statusPopupsMuteCard(activity: MainUiHost): View = with(activity) statusPopupsMuteCard@ {
    val statusPopupsSwitch = SwitchCompat(activity).apply {
        isChecked = areStatusPopupsMuted()
        applyAirThemeTint(activity)
        contentDescription = getString(R.string.ui_status_popups_mute)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    return card(activity) {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true
        isFocusable = true
        enableSoftPressFeedback(AirUiTokens.Motion.DefaultPressScale)

        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(0, 0, dp(AirUiTokens.Space.Xl + AirUiTokens.Space.Lg), 0)
            }
            addView(bigText(activity, getString(R.string.ui_status_popups_mute)))
        })

        addView(statusPopupsSwitch)

        statusPopupsSwitch.setOnCheckedChangeListener { _, checked ->
            setStatusPopupsMuted(checked)
        }
        setOnClickListener {
            statusPopupsSwitch.isChecked = !statusPopupsSwitch.isChecked
        }
    }
}

private fun languageChoiceCard(activity: MainUiHost): View = with(activity) languageChoiceCard@ {
    return card(activity) {
        setPadding(dp(AirUiTokens.Space.CardH), dp(AirUiTokens.Space.CardV), dp(AirUiTokens.Space.CardH), dp(AirUiTokens.Space.CardV))
        isClickable = true
        isFocusable = true
        enableSoftPressFeedback(AirUiTokens.Motion.DefaultPressScale)
        setOnClickListener { showLanguageDialog(activity) }

        val labelView = bigText(activity, getString(R.string.ui_language))

        val valueView = TextView(activity).apply {
            text = languageSettingsState().displayName
            textSize = AirUiTokens.TextSize.Body
            setTextColor(colorText)
            gravity = Gravity.START
        }

        val chevron = airIconView(R.drawable.ic_air_chevron_right, colorAccentText).apply {
            layoutParams = ViewGroup.LayoutParams(
                dp(AirUiTokens.Layout.IconSize),
                dp(AirUiTokens.Layout.IconSize)
            )
        }

        addView(AdaptiveLabelValueLayout(
            context = activity,
            labelView = labelView,
            valueView = valueView,
            trailingView = chevron,
            horizontalGapPx = dp(AirUiTokens.Space.Xxl + AirUiTokens.Space.Xxs),
            verticalGapPx = dp(AirUiTokens.Space.Sm),
            trailingGapPx = dp(AirUiTokens.Space.Lg)
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        })
    }
}

internal fun showLanguageDialog(activity: MainUiHost) = with(activity) showLanguageDialog@ {
    if (isAuxiliaryDialogShowing("language")) return@showLanguageDialog
    val languageState = languageSettingsState()
    rememberAuxiliaryDialog("language")
    var selectedMode: String? = null
    lateinit var dialog: android.app.Dialog
    dialog = showAirDialog(
        title = getString(R.string.ui_language),
        message = null,
        positiveText = null,
        onUserDismiss = { forgetAuxiliaryDialog("language") },
        scrollStateKey = "aux.language.scroll",
        afterUserDismiss = {
            selectedMode?.let { mode ->
                setLanguageMode(mode)
                activity.reloadFloatingLyricsAfterLanguageChanged()
            }
        },
        body = {
            val selectMode: (String) -> Unit = { mode ->
                if (mode == languageState.currentMode) {
                    dialog.dismiss()
                } else {
                    // Applying an app locale recreates the Activity. Let the dialog
                    // finish leaving the old window before triggering recreation.
                    selectedMode = mode
                    dialog.dismiss()
                }
            }
            languageState.options.forEach { option ->
                addLanguageOption(activity, option.title, option.mode, languageState.currentMode, selectMode)
            }
        }
    )
    auxiliaryDialogs["language"] = dialog
}

private fun LinearLayout.addLanguageOption(
    activity: MainUiHost,
    title: String,
    mode: String,
    currentMode: String,
    onSelect: (String) -> Unit
) {
    val selected = mode == currentMode
    addView(TextView(activity).apply {
        text = title
        textSize = AirUiTokens.TextSize.Button
        typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        val tone = if (selected) AirTonalButtonTone.SELECTED else AirTonalButtonTone.DEFAULT
        val style = activity.airTonalButtonStyle(tone)
        setTextColor(style.textColor)
        setAirStartIcon(
            host = activity,
            iconRes = R.drawable.ic_air_check.takeIf { selected },
            tint = style.textColor
        )
        gravity = Gravity.CENTER_VERTICAL
        setPadding(activity.dp(AirUiTokens.Space.Xl + AirUiTokens.Space.Lg), activity.dp(AirUiTokens.Space.ControlV), activity.dp(AirUiTokens.Space.Xl + AirUiTokens.Space.Lg), activity.dp(AirUiTokens.Space.ControlV))
        val params = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        params.setMargins(0, activity.dp(AirUiTokens.Space.Xxl), 0, 0)
        layoutParams = params
        activity.styleAirTonalButton(this, tone)
        enableSoftPressFeedback(AirUiTokens.Motion.DefaultPressScale)
        setOnClickListener {
            onSelect(mode)
        }
    })
}

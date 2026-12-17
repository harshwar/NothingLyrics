package com.andsi.airlyrics.ui.pages.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.andsi.airlyrics.core.logging.AppLogStore
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.ui.components.card
import com.andsi.airlyrics.ui.components.label
import com.andsi.airlyrics.ui.components.pageContainer
import com.andsi.airlyrics.ui.components.scroll
import com.andsi.airlyrics.ui.components.secondaryActionButton
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.theme.bindAppearance
import com.andsi.airlyrics.ui.theme.colorStroke
import com.andsi.airlyrics.ui.theme.colorSurfaceLight
import com.andsi.airlyrics.ui.theme.colorTextMuted
import com.andsi.airlyrics.ui.theme.colorTextStrong

internal fun createLogsSettingsPage(activity: MainUiHost): View = with(activity) {
    val container = pageContainer(activity)
    container.addView(settingsBackHeader("Logs"))

    lateinit var countLabel: TextView
    lateinit var logView: TextView
    lateinit var logScroll: ScrollView

    fun refreshLogs() {
        val text = AppLogStore.snapshot()
        countLabel.text = "${AppLogStore.count()} ENTRIES"
        logView.text = text
        logScroll.post { logScroll.fullScroll(View.FOCUS_DOWN) }
    }

    container.addView(card(activity) {
        countLabel = label(activity, "${AppLogStore.count()} ENTRIES", colorTextMuted)
        addView(countLabel)

        val logBoxBg = GradientDrawable().apply {
            cornerRadius = dp(AirUiTokens.Radius.Card).toFloat()
        }
        logView = TextView(activity).apply {
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setLineSpacing(dp(2).toFloat(), 1f)
            bindAppearance(this) { it.setTextColor(colorTextStrong) }
        }
        logScroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(360)
            ).apply { topMargin = dp(8) }
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = logBoxBg
            bindAppearance(this) {
                logBoxBg.setColor(colorSurfaceLight)
                logBoxBg.setStroke(dp(AirUiTokens.Stroke.Hairline), colorStroke)
            }
            addView(logView)
        }
        addView(logScroll)

        val actions = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
            addView(secondaryActionButton(activity, "REFRESH") {
                AppLogStore.log("UI", "Logs -> Refresh pressed")
                refreshLogs()
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            })
            addView(secondaryActionButton(activity, "COPY") {
                val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("Nothing Lyrics Logs", AppLogStore.snapshot()))
                Toast.makeText(activity, "Logs copied", Toast.LENGTH_SHORT).show()
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            })
            addView(secondaryActionButton(activity, "CLEAR") {
                AppLogStore.clear()
                AppLogStore.log("UI", "Logs cleared")
                refreshLogs()
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        addView(actions)
    })

    refreshLogs()
    return scroll(activity, container, animateChildren = false)
}

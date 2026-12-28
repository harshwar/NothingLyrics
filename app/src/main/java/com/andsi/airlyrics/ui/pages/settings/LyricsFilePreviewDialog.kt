package com.andsi.airlyrics.ui.pages.settings

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.andsi.airlyrics.R
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.i18n.localizedOffsetDescription
import com.andsi.airlyrics.lyrics.WordByWordLine
import com.andsi.airlyrics.lyrics.storage.LyricsFileStore
import com.andsi.airlyrics.lyrics.storage.LyricsTextStorageOps
import com.andsi.airlyrics.lyrics.storage.WordByWordLyricsStorageOps
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.theme.colorAccent
import com.andsi.airlyrics.ui.theme.colorStroke
import com.andsi.airlyrics.ui.theme.colorSurface
import com.andsi.airlyrics.ui.theme.colorSurfaceLight
import com.andsi.airlyrics.ui.theme.colorTextMuted
import com.andsi.airlyrics.ui.theme.colorTextStrong
import java.util.Locale
import kotlin.concurrent.thread

internal fun showLyricsFilePreviewDialog(
    activity: MainUiHost,
    headerTitle: String,
    songTitle: String,
    songArtist: String,
    durationMs: Long,
    offsetMs: Long = 0L,
    sourceLabel: String? = null,
    fallbackFileName: String? = null
): Unit = with(activity) {
    val pad = dp(AirUiTokens.Space.Xl)
    val root = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(pad, pad, pad, pad)
        background = GradientDrawable().apply {
            setColor(colorSurface)
            setStroke(dp(1), colorStroke)
            cornerRadius = dp(AirUiTokens.Radius.Card).toFloat()
        }
    }

    val titleView = TextView(activity).apply {
        text = headerTitle
        textSize = 15f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(colorTextStrong)
    }
    root.addView(titleView)

    val metaParts = buildList {
        sourceLabel?.takeIf { it.isNotBlank() }?.let { add(it) }
        if (offsetMs != 0L) add(localizedOffsetDescription(offsetMs))
    }
    val metaView = TextView(activity).apply {
        text = metaParts.joinToString("  •  ").ifBlank { getString(R.string.ui_loading) }
        textSize = 12f
        setTextColor(colorTextMuted)
        setPadding(0, dp(4), 0, dp(10))
    }
    root.addView(metaView)

    val modeRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        visibility = View.GONE
        setPadding(0, 0, 0, dp(8))
    }
    root.addView(modeRow)

    val contentView = TextView(activity).apply {
        text = getString(R.string.ui_loading)
        textSize = 12.5f
        typeface = Typeface.MONOSPACE
        setTextColor(colorTextStrong)
        setTextIsSelectable(true)
        setLineSpacing(dp(3).toFloat(), 1f)
    }

    val scrollView = ScrollView(activity).apply {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(360)
        )
        background = GradientDrawable().apply {
            setColor(colorSurfaceLight)
            setStroke(dp(1), colorStroke)
            cornerRadius = dp(10).toFloat()
        }
        setPadding(dp(12), dp(10), dp(12), dp(10))
        addView(contentView)
    }
    root.addView(scrollView)

    val footer = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END
        setPadding(0, dp(12), 0, 0)
    }

    var activePreviewText = ""
    val copyBtn = TextView(activity).apply {
        text = "COPY"
        textSize = 12f
        setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
        setTextColor(colorAccent)
        setPadding(dp(12), dp(8), dp(12), dp(8))
        isEnabled = false
        alpha = 0.4f
        setOnClickListener {
            if (activePreviewText.isBlank()) return@setOnClickListener
            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("Lyrics Preview", activePreviewText))
            Toast.makeText(activity, "Copied lyrics preview", Toast.LENGTH_SHORT).show()
        }
    }
    val closeBtn = TextView(activity).apply {
        text = "CLOSE"
        textSize = 12f
        setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
        setTextColor(colorTextStrong)
        setPadding(dp(12), dp(8), dp(4), dp(8))
    }
    footer.addView(copyBtn)
    footer.addView(closeBtn)
    root.addView(footer)

    val dialog = AlertDialog.Builder(activity)
        .setView(root)
        .create()
    dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
    closeBtn.setOnClickListener { dialog.dismiss() }
    val hostActivity = activity.activity
    if (hostActivity.isFinishing || hostActivity.isDestroyed) return@with
    activity.interactionUi.register(dialog, dialog::dismiss)
    dialog.setOnDismissListener { activity.interactionUi.forget(dialog) }
    dialog.show()

    val mainHandler = Handler(Looper.getMainLooper())
    thread(start = true) {
        val plainText = LyricsTextStorageOps.readLyricsText(activity, songTitle, songArtist, durationMs)
            ?: fallbackFileName?.let { LyricsFileStore.readRootLyricsTextFileByName(activity, it) }
        val wordLines = WordByWordLyricsStorageOps.readWordByWordLyrics(activity, songTitle, songArtist, durationMs)
        val formattedWbw = if (wordLines.isNotEmpty()) formatWordByWordPreview(wordLines) else null

        mainHandler.post {
            if (hostActivity.isFinishing || hostActivity.isDestroyed || !dialog.isShowing) return@post

            val hasPlain = !plainText.isNullOrBlank()
            val hasWbw = !formattedWbw.isNullOrBlank()
            var cachedRomanizedText: String? = null
            var romanizingInFlight = false
            // 0 = ORIGINAL, 1 = ROMANIZED, 2 = WBW
            var currentMode = if (!hasPlain && hasWbw) 2 else 0

            fun updateMeta(mode: Int) {
                val formatLabel = when {
                    mode == 2 -> "WORD-BY-WORD (${wordLines.size} lines)"
                    mode == 1 && hasPlain && Regex("\\[\\d{1,2}:\\d{2}").containsMatchIn(plainText!!) -> "ROMANIZED LRC"
                    mode == 1 -> "ROMANIZED TEXT"
                    hasPlain && Regex("\\[\\d{1,2}:\\d{2}").containsMatchIn(plainText!!) -> "SYNCED LRC"
                    hasPlain -> "PLAIN TEXT"
                    else -> "EMPTY"
                }
                val updatedMeta = buildList {
                    add(formatLabel)
                    sourceLabel?.takeIf { it.isNotBlank() }?.let { add(it) }
                    if (offsetMs != 0L) add(localizedOffsetDescription(offsetMs))
                }
                metaView.text = updatedMeta.joinToString("  •  ")
            }

            fun showMode(mode: Int) {
                currentMode = mode
                updateMeta(mode)
                when (mode) {
                    2 -> {
                        activePreviewText = formattedWbw.orEmpty()
                        contentView.text = activePreviewText.ifBlank { "No saved lyrics file found for this track." }
                        copyBtn.isEnabled = activePreviewText.isNotBlank()
                        copyBtn.alpha = if (copyBtn.isEnabled) 1f else 0.4f
                    }
                    1 -> {
                        val ready = cachedRomanizedText
                        if (ready != null) {
                            activePreviewText = ready
                            contentView.text = ready.ifBlank { "No saved lyrics file found for this track." }
                            copyBtn.isEnabled = ready.isNotBlank()
                            copyBtn.alpha = if (copyBtn.isEnabled) 1f else 0.4f
                        } else if (hasPlain && !romanizingInFlight) {
                            romanizingInFlight = true
                            activePreviewText = ""
                            contentView.text = "Generating romanized lyrics..."
                            copyBtn.isEnabled = false
                            copyBtn.alpha = 0.4f
                            val sourcePlain = plainText!!
                            thread(start = true) {
                                val generated = runCatching {
                                    com.andsi.airlyrics.lyrics.romanization.RomanizedLyricsCacheStore.getOrGenerate(
                                        context = activity,
                                        title = songTitle,
                                        artist = songArtist,
                                        originalLrc = sourcePlain
                                    ).romanizedLrc
                                }.getOrDefault(sourcePlain)
                                mainHandler.post {
                                    romanizingInFlight = false
                                    cachedRomanizedText = generated
                                    if (hostActivity.isFinishing || hostActivity.isDestroyed || !dialog.isShowing) return@post
                                    if (currentMode == 1) {
                                        activePreviewText = generated
                                        contentView.text = generated.ifBlank { "No saved lyrics file found for this track." }
                                        copyBtn.isEnabled = generated.isNotBlank()
                                        copyBtn.alpha = if (copyBtn.isEnabled) 1f else 0.4f
                                    }
                                }
                            }
                        }
                    }
                    else -> {
                        activePreviewText = plainText.orEmpty()
                        contentView.text = activePreviewText.ifBlank { "No saved lyrics file found for this track." }
                        copyBtn.isEnabled = activePreviewText.isNotBlank()
                        copyBtn.alpha = if (copyBtn.isEnabled) 1f else 0.4f
                    }
                }
            }

            if (hasPlain) {
                modeRow.visibility = View.VISIBLE
                fun makeTab(label: String, selected: Boolean, onClick: () -> Unit): TextView {
                    return TextView(activity).apply {
                        text = label
                        textSize = 11f
                        setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
                        setTextColor(if (selected) colorAccent else colorTextMuted)
                        setPadding(dp(10), dp(5), dp(10), dp(5))
                        background = GradientDrawable().apply {
                            setColor(colorSurfaceLight)
                            setStroke(dp(1), if (selected) colorAccent else colorStroke)
                            cornerRadius = dp(8).toFloat()
                        }
                        setOnClickListener { onClick() }
                    }
                }
                lateinit var origTab: TextView
                lateinit var romTab: TextView
                var wbwTab: TextView? = null
                fun styleTab(tab: TextView, selected: Boolean) {
                    tab.setTextColor(if (selected) colorAccent else colorTextMuted)
                    (tab.background as? GradientDrawable)?.setStroke(dp(1), if (selected) colorAccent else colorStroke)
                }
                fun selectTab(mode: Int) {
                    styleTab(origTab, mode == 0)
                    styleTab(romTab, mode == 1)
                    wbwTab?.let { styleTab(it, mode == 2) }
                    showMode(mode)
                }
                origTab = makeTab("ORIGINAL", true) { selectTab(0) }
                romTab = makeTab("ROMANIZED", false) { selectTab(1) }
                modeRow.addView(origTab, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(8) })
                modeRow.addView(romTab, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = if (hasWbw) dp(8) else 0 })
                if (hasWbw) {
                    wbwTab = makeTab("WORD-BY-WORD", false) { selectTab(2) }
                    modeRow.addView(wbwTab)
                }
                showMode(0)
            } else {
                showMode(if (hasWbw) 2 else 0)
            }
        }
    }
}

private fun formatWordByWordPreview(lines: List<WordByWordLine>): String {
    return lines.joinToString("\n") { line ->
        val start = formatPreviewTimestamp(line.startMs)
        val end = formatPreviewTimestamp(line.endMs)
        val bgTag = if (line.isBackground) " (bg)" else ""
        "[$start → $end]$bgTag ${line.text.trim()}"
    }
}

private fun formatPreviewTimestamp(ms: Long): String {
    val safe = ms.coerceAtLeast(0L)
    val mins = (safe / 60_000L)
    val secs = (safe % 60_000L) / 1000L
    val centis = (safe % 1000L) / 10L
    return String.format(Locale.US, "%02d:%02d.%02d", mins, secs, centis)
}

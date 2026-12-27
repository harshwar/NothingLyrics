package com.andsi.airlyrics.ui.pages.floating.sections

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.andsi.airlyrics.BuildConfig
import com.andsi.airlyrics.settings.store.FloatingLyricsStyleStore
import com.andsi.airlyrics.design.visualizer.VisualizerBackgroundMode
import com.andsi.airlyrics.design.visualizer.VisualizerPattern
import com.andsi.airlyrics.floating.InterludeStyle
import com.andsi.airlyrics.floating.OverlayPreset
import com.andsi.airlyrics.lyrics.romanization.IndicStyle
import com.andsi.airlyrics.lyrics.romanization.IndicXlitEngine
import com.andsi.airlyrics.settings.ota.AppUpdateChecker
import com.andsi.airlyrics.settings.ota.OtaDictionaryManager
import com.andsi.airlyrics.settings.store.RomanizationDisplayMode
import com.andsi.airlyrics.settings.store.RomanizationEngineMode
import com.andsi.airlyrics.settings.store.RomanizationSettingsStore
import com.andsi.airlyrics.settings.store.VisualizerSettingsStore
import com.andsi.airlyrics.ui.blackscreen.VisualizerDebugActivity
import com.andsi.airlyrics.ui.components.card
import com.andsi.airlyrics.ui.components.label
import com.andsi.airlyrics.ui.components.nothingChip
import com.andsi.airlyrics.ui.components.nothingSectionHeader
import com.andsi.airlyrics.ui.components.nothingSegmentedControl
import com.andsi.airlyrics.ui.components.spacer
import com.andsi.airlyrics.ui.pages.floating.FloatingPageScope
import com.andsi.airlyrics.ui.theme.bindAppearance
import com.andsi.airlyrics.ui.theme.colorTextMuted

internal fun createOverlayLayoutAndAnimationSection(scope: FloatingPageScope): View {
    val host = scope.host
    val layoutPrefs = host.getSharedPreferences("overlay_layout_prefs", Context.MODE_PRIVATE)

    val root = LinearLayout(host).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    root.addView(nothingSectionHeader(host, "LAYOUT & MODE"))
    root.addView(card(host) {
        val currentStyle = scope.style()
        val panelMode = layoutPrefs.getBoolean("panel_mode", currentStyle.backgroundEnabled)
        addView(label(host, "MODE", host.colorTextMuted).apply {
            host.bindAppearance(this) { it.setTextColor(host.colorTextMuted) }
        })
        addView(nothingSegmentedControl(
            host = host,
            options = listOf("TRANSPARENT", "PANEL"),
            selectedIndex = if (panelMode) 1 else 0
        ) { idx ->
            val enabled = idx == 1
            layoutPrefs.edit().putBoolean("panel_mode", enabled).apply()
            host.applyFloatingBackgroundEnabled(enabled)
        })

        addView(spacer(host, 12))
        addView(label(host, "LAYOUT", host.colorTextMuted).apply {
            host.bindAppearance(this) { it.setTextColor(host.colorTextMuted) }
        })
        val isVertical = layoutPrefs.getBoolean("is_vertical", layoutPrefs.getBoolean("is_vertical_strip", false))
        addView(nothingSegmentedControl(
            host = host,
            options = listOf("HORIZONTAL", "VERTICAL"),
            selectedIndex = if (isVertical) 1 else 0
        ) { idx ->
            val vertical = idx == 1
            layoutPrefs.edit()
                .putBoolean("is_vertical", vertical)
                .putBoolean("is_vertical_strip", vertical)
                .apply()
            host.applyFloatingStyle(scope.style())
        })

        addView(spacer(host, 12))
        addView(label(host, "VERTICAL EDGE", host.colorTextMuted).apply {
            host.bindAppearance(this) { it.setTextColor(host.colorTextMuted) }
        })
        val isLeft = layoutPrefs.getString("strip_edge", "RIGHT") == "LEFT"
        addView(nothingSegmentedControl(
            host = host,
            options = listOf("LEFT", "RIGHT"),
            selectedIndex = if (isLeft) 0 else 1
        ) { idx ->
            layoutPrefs.edit().putString("strip_edge", if (idx == 0) "LEFT" else "RIGHT").apply()
            host.applyFloatingStyle(scope.style())
        })

        fun addLayoutSlider(titlePrefix: String, minVal: Int, maxVal: Int, suffix: String, currentVal: Int, onUpdate: (Int) -> Unit) {
            addView(spacer(host, 12))
            val lbl = label(host, "$titlePrefix ($currentVal$suffix)", host.colorTextMuted).apply {
                host.bindAppearance(this) { it.setTextColor(host.colorTextMuted) }
            }
            addView(lbl)
            addView(SeekBar(host).apply {
                max = maxVal - minVal
                progress = (currentVal - minVal).coerceIn(0, maxVal - minVal)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        val value = minVal + progress
                        lbl.text = "$titlePrefix ($value$suffix)"
                        if (fromUser) {
                            onUpdate(value)
                            host.applyFloatingStyle(FloatingLyricsStyleStore.getStyle(host))
                            scope.refreshFloatingPreview()
                        }
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                    override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
                })
            })
        }

        addLayoutSlider("WINDOW WIDTH", 45, 100, "%", currentStyle.maxWidthPercent) {
            FloatingLyricsStyleStore.setMaxWidthPercent(host, it)
        }
        addLayoutSlider("CORNER RADIUS", 0, 40, " dp", currentStyle.cornerRadiusDp) {
            FloatingLyricsStyleStore.setCornerRadius(host, it)
        }
        addLayoutSlider("HORIZONTAL PADDING", 4, 40, " dp", currentStyle.paddingHorizontalDp) {
            FloatingLyricsStyleStore.setPaddingHorizontal(host, it)
        }
        addLayoutSlider("VERTICAL PADDING", 4, 32, " dp", currentStyle.paddingVerticalDp) {
            FloatingLyricsStyleStore.setPaddingVertical(host, it)
        }
    })

    root.addView(nothingSectionHeader(host, "ROMANIZATION"))
    root.addView(card(host) {
        val romSettings = RomanizationSettingsStore.getSettings(host)
        addView(label(host, "DISPLAY MODE", host.colorTextMuted).apply {
            host.bindAppearance(this) { it.setTextColor(host.colorTextMuted) }
        })
        val modes = listOf(
            RomanizationDisplayMode.ORIGINAL to "ORIGINAL",
            RomanizationDisplayMode.ROMANIZED to "ROMANIZED",
            RomanizationDisplayMode.BOTH to "BOTH",
            RomanizationDisplayMode.AUTOMATIC to "AUTO"
        )
        var selectedMode = romSettings.displayMode
        val modeChipRow = LinearLayout(host).apply { orientation = LinearLayout.HORIZONTAL }
        val modeChips = mutableMapOf<RomanizationDisplayMode, TextView>()
        modes.forEachIndexed { index, (mode, title) ->
            val chip = nothingChip(host, title, mode == selectedMode) {
                selectedMode = mode
                modeChips.forEach { (m, view) -> view.isSelected = (m == selectedMode) }
                host.appearance.refresh()
                RomanizationSettingsStore.setDisplayMode(host, mode)
                host.applyFloatingStyle(scope.style())
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                if (index > 0) marginStart = host.dp(8)
            }
            modeChips[mode] = chip
            modeChipRow.addView(chip, lp)
        }
        addView(HorizontalScrollView(host).apply {
            isHorizontalScrollBarEnabled = false
            addView(modeChipRow)
        })

        addView(spacer(host, 12))
        addView(label(host, "INDIC STYLE", host.colorTextMuted).apply {
            host.bindAppearance(this) { it.setTextColor(host.colorTextMuted) }
        })
        val styles = listOf(IndicStyle.CASUAL, IndicStyle.ACADEMIC)
        addView(nothingSegmentedControl(
            host = host,
            options = listOf("CASUAL", "ACADEMIC"),
            selectedIndex = styles.indexOf(romSettings.indicStyle).coerceAtLeast(0)
        ) { idx ->
            RomanizationSettingsStore.setIndicStyle(host, styles[idx])
            host.applyFloatingStyle(scope.style())
        })

        addView(spacer(host, 12))
        addView(label(host, "TRANSLITERATION ENGINE", host.colorTextMuted).apply {
            host.bindAppearance(this) { it.setTextColor(host.colorTextMuted) }
        })
        val engines = listOf(RomanizationEngineMode.RULE_BASED, RomanizationEngineMode.INDICXLIT)
        addView(nothingSegmentedControl(
            host = host,
            options = listOf("RULE-BASED", "INDICXLIT (NEURAL)"),
            selectedIndex = engines.indexOf(romSettings.engineMode).coerceAtLeast(0)
        ) { idx ->
            RomanizationSettingsStore.setEngineMode(host, engines[idx])
            host.applyFloatingStyle(scope.style())
        })

        addView(spacer(host, 12))
        val modelStatus = label(host, "MODEL: ${IndicXlitEngine.modelStatusLabel(host)}", host.colorTextMuted).apply {
            host.bindAppearance(this) { it.setTextColor(host.colorTextMuted) }
        }
        addView(modelStatus)
        val modelActionRow = LinearLayout(host).apply { orientation = LinearLayout.HORIZONTAL }
        lateinit var downloadBtn: TextView
        downloadBtn = nothingChip(
            host,
            if (IndicXlitEngine.areModelsDownloaded(host)) "RE-CHECK MODEL" else "DOWNLOAD MODEL (13 MB)",
            false
        ) {
            downloadBtn.isEnabled = false
            downloadBtn.text = "DOWNLOADING 0%"
            Thread {
                val res = IndicXlitEngine.downloadModels(host) { pct ->
                    root.post { downloadBtn.text = "DOWNLOADING $pct%" }
                }
                root.post {
                    downloadBtn.isEnabled = true
                    if (res.isSuccess) {
                        downloadBtn.text = "RE-CHECK MODEL"
                        modelStatus.text = "MODEL: ${IndicXlitEngine.modelStatusLabel(host)}"
                        Toast.makeText(host, "IndicXlit neural model ready", Toast.LENGTH_SHORT).show()
                        host.applyFloatingStyle(scope.style())
                    } else {
                        downloadBtn.text = "RETRY DOWNLOAD"
                        Toast.makeText(host, "Download failed: ${res.exceptionOrNull()?.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }.start()
        }
        val deleteBtn = nothingChip(host, "DELETE MODEL", false) {
            IndicXlitEngine.deleteModels(host)
            downloadBtn.text = "DOWNLOAD MODEL (13 MB)"
            modelStatus.text = "MODEL: ${IndicXlitEngine.modelStatusLabel(host)}"
            Toast.makeText(host, "IndicXlit model removed (freed 13 MB)", Toast.LENGTH_SHORT).show()
        }
        modelActionRow.addView(downloadBtn)
        modelActionRow.addView(deleteBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = host.dp(8) })
        addView(HorizontalScrollView(host).apply {
            isHorizontalScrollBarEnabled = false
            addView(modelActionRow)
        })
    })

    root.addView(nothingSectionHeader(host, "ANIMATION PRESET"))
    root.addView(card(host) {
        val presets = listOf(
            OverlayPreset.INSTANT,
            OverlayPreset.SOFT,
            OverlayPreset.BOUNCE,
            OverlayPreset.TYPEWRITER,
            OverlayPreset.CINEMATIC,
            OverlayPreset.COOL
        )
        val savedName = layoutPrefs.getString(
            "anim_preset",
            layoutPrefs.getString("overlay_animation_preset", OverlayPreset.SOFT.name)
        )
        var selectedPreset = presets.firstOrNull { it.name == savedName } ?: OverlayPreset.SOFT

        val chipRow = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val chips = mutableMapOf<OverlayPreset, TextView>()
        presets.forEachIndexed { index, preset ->
            val labelText = when (preset) {
                OverlayPreset.SOFT -> "SLIDE UP"
                OverlayPreset.COOL -> "LED STEP"
                else -> preset.displayName.uppercase()
            }
            val chip = nothingChip(host, labelText, preset == selectedPreset) {
                selectedPreset = preset
                chips.forEach { (p, view) -> view.isSelected = (p == selectedPreset) }
                host.appearance.refresh()
                layoutPrefs.edit()
                    .putString("anim_preset", preset.name)
                    .putString("overlay_animation_preset", preset.name)
                    .apply()
                host.applyFloatingStyle(scope.style())
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                if (index > 0) marginStart = host.dp(8)
            }
            chips[preset] = chip
            chipRow.addView(chip, lp)
        }
        addView(HorizontalScrollView(host).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipRow)
        })

        addView(spacer(host, 12))
        addView(label(host, "INTERLUDE EFFECT", host.colorTextMuted).apply {
            host.bindAppearance(this) { it.setTextColor(host.colorTextMuted) }
        })
        val interludeStyles = InterludeStyle.entries
        val savedInterludeName = layoutPrefs.getString("interlude_style", InterludeStyle.DOT_ROW_FILLING.name)
        var selectedInterlude = interludeStyles.firstOrNull { it.name == savedInterludeName }
            ?: InterludeStyle.DOT_ROW_FILLING
        val interludeRow = LinearLayout(host).apply { orientation = LinearLayout.HORIZONTAL }
        val interludeChips = mutableMapOf<InterludeStyle, TextView>()
        interludeStyles.forEachIndexed { index, style ->
            val chip = nothingChip(host, style.displayName.uppercase(), style == selectedInterlude) {
                selectedInterlude = style
                interludeChips.forEach { (s, view) -> view.isSelected = (s == selectedInterlude) }
                host.appearance.refresh()
                layoutPrefs.edit().putString("interlude_style", style.name).apply()
                host.applyFloatingStyle(scope.style())
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                if (index > 0) marginStart = host.dp(8)
            }
            interludeChips[style] = chip
            interludeRow.addView(chip, lp)
        }
        addView(HorizontalScrollView(host).apply {
            isHorizontalScrollBarEnabled = false
            addView(interludeRow)
        })
    })

    root.addView(nothingSectionHeader(host, "OTA & APP UPDATES"))
    root.addView(card(host) {
        val otaRow = LinearLayout(host).apply { orientation = LinearLayout.HORIZONTAL }
        val syncDictBtn = nothingChip(host, "SYNC DICT OTA", false) {
            if (OtaDictionaryManager.getUrl(host).isBlank()) {
                val input = EditText(host).apply { hint = "https://.../overrides.json" }
                AlertDialog.Builder(host)
                    .setTitle("OTA Dictionary URL")
                    .setView(input)
                    .setPositiveButton("Save & Sync") { _, _ ->
                        OtaDictionaryManager.setUrl(host, input.text.toString())
                        Thread {
                            val r = OtaDictionaryManager.syncNow(host)
                            root.post {
                                val msg = if (r.isSuccess) "Synced ${r.getOrNull()} overrides" else "Sync failed: ${r.exceptionOrNull()?.message}"
                                Toast.makeText(host, msg, Toast.LENGTH_LONG).show()
                            }
                        }.start()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            } else {
                Thread {
                    val r = OtaDictionaryManager.syncNow(host)
                    root.post {
                        val msg = if (r.isSuccess) "Synced ${r.getOrNull()} overrides" else "Sync failed: ${r.exceptionOrNull()?.message}"
                        Toast.makeText(host, msg, Toast.LENGTH_LONG).show()
                    }
                }.start()
            }
        }
        val setDictUrlBtn = nothingChip(host, "DICT URL", false) {
            val input = EditText(host).apply {
                setText(OtaDictionaryManager.getUrl(host))
                hint = "https://.../overrides.json"
            }
            AlertDialog.Builder(host)
                .setTitle("OTA Dictionary URL")
                .setView(input)
                .setPositiveButton("Save") { _, _ -> OtaDictionaryManager.setUrl(host, input.text.toString()) }
                .setNegativeButton("Cancel", null)
                .show()
        }
        otaRow.addView(syncDictBtn)
        otaRow.addView(setDictUrlBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = host.dp(8) })
        addView(HorizontalScrollView(host).apply {
            isHorizontalScrollBarEnabled = false
            addView(otaRow)
        })

        addView(spacer(host, 10))
        val appRow = LinearLayout(host).apply { orientation = LinearLayout.HORIZONTAL }
        lateinit var updateBtn: TextView
        var updateInFlight = false
        val checkLabel = "CHECK UPDATE (v${BuildConfig.VERSION_NAME})"
        updateBtn = nothingChip(host, checkLabel, false) {
            if (updateInFlight) return@nothingChip
            if (AppUpdateChecker.getUrl(host).isBlank()) {
                val input = EditText(host).apply { hint = "https://.../version.json" }
                AlertDialog.Builder(host)
                    .setTitle("App Update Manifest URL")
                    .setView(input)
                    .setPositiveButton("Save") { _, _ -> AppUpdateChecker.setUrl(host, input.text.toString()) }
                    .setNegativeButton("Cancel", null)
                    .show()
                return@nothingChip
            }
            updateInFlight = true
            updateBtn.isEnabled = false
            updateBtn.alpha = 0.65f
            updateBtn.text = "CHECKING..."
            com.andsi.airlyrics.core.logging.AppLogStore.log("OTA", "Check Update pressed (current v${BuildConfig.VERSION_NAME})")
            val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
            Thread {
                val check = AppUpdateChecker.checkForUpdate(host)
                mainHandler.post {
                    updateInFlight = false
                    updateBtn.isEnabled = true
                    updateBtn.alpha = 1f
                    val info = check.getOrNull()
                    if (check.isFailure) {
                        val msg = check.exceptionOrNull()?.message ?: "Unknown error"
                        com.andsi.airlyrics.core.logging.AppLogStore.log("OTA", "Check failed: $msg")
                        updateBtn.text = checkLabel
                        Toast.makeText(host, "Check failed: $msg", Toast.LENGTH_LONG).show()
                    } else if (info == null) {
                        com.andsi.airlyrics.core.logging.AppLogStore.log("OTA", "Up to date (v${BuildConfig.VERSION_NAME})")
                        updateBtn.text = "UP TO DATE (v${BuildConfig.VERSION_NAME})"
                    } else {
                        com.andsi.airlyrics.core.logging.AppLogStore.log("OTA", "Update found: v${info.versionName} (${info.versionCode})")
                        updateBtn.text = checkLabel
                        showLockedUpdateModal(host, root, info)
                    }
                }
            }.start()
        }
        val setUpdateUrlBtn = nothingChip(host, "UPDATE URL", false) {
            val input = EditText(host).apply {
                setText(AppUpdateChecker.getUrl(host))
                hint = "https://.../version.json"
            }
            AlertDialog.Builder(host)
                .setTitle("App Update Manifest URL")
                .setView(input)
                .setPositiveButton("Save") { _, _ -> AppUpdateChecker.setUrl(host, input.text.toString()) }
                .setNegativeButton("Cancel", null)
                .show()
        }
        appRow.addView(updateBtn)
        appRow.addView(setUpdateUrlBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = host.dp(8) })
        addView(HorizontalScrollView(host).apply {
            isHorizontalScrollBarEnabled = false
            addView(appRow)
        })
    })

    return root
}

private fun findHostActivity(context: Context): android.app.Activity? {
    var cur: Context? = context
    while (cur is android.content.ContextWrapper) {
        if (cur is android.app.Activity) return cur
        cur = cur.baseContext
    }
    return cur as? android.app.Activity
}

private fun showLockedUpdateModal(
    host: com.andsi.airlyrics.ui.model.FloatingUiHost,
    root: android.view.View,
    info: AppUpdateChecker.UpdateInfo
) {
    val activity = findHostActivity(root.context) ?: return
    if (activity.isFinishing || activity.isDestroyed) return

    val density = activity.resources.displayMetrics.density
    val pad = (20 * density).toInt()
    val container = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(pad, pad, pad, pad)
    }
    val titleView = TextView(activity).apply {
        text = "UPDATE AVAILABLE"
        textSize = 14f
        typeface = android.graphics.Typeface.MONOSPACE
        setTypeface(typeface, android.graphics.Typeface.BOLD)
    }
    val messageView = TextView(activity).apply {
        text = "Install Nothing Lyrics v${info.versionName}?\n(Current: v${BuildConfig.VERSION_NAME})"
        textSize = 13f
        setPadding(0, (8 * density).toInt(), 0, (12 * density).toInt())
    }
    val progressText = TextView(activity).apply {
        text = "PREPARING..."
        textSize = 12f
        typeface = android.graphics.Typeface.MONOSPACE
        fontFeatureSettings = "tnum"
        visibility = android.view.View.GONE
        setPadding(0, 0, 0, (8 * density).toInt())
    }
    val progressBar = com.andsi.airlyrics.ui.components.DottedProgressBarView(activity).apply {
        progress = 0f
        visibility = android.view.View.GONE
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            (20 * density).toInt()
        )
    }
    container.addView(titleView)
    container.addView(messageView)
    container.addView(progressText)
    container.addView(progressBar)

    val dialog = AlertDialog.Builder(activity)
        .setView(container)
        .setPositiveButton("Install", null)
        .setNegativeButton("Later", null)
        .create()

    dialog.setOnShowListener {
        val installBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        val laterBtn = dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
        installBtn.setOnClickListener {
            if (!activity.packageManager.canRequestPackageInstalls()) {
                Toast.makeText(activity, "Allow installing unknown apps to update", Toast.LENGTH_LONG).show()
                runCatching {
                    activity.startActivity(
                        android.content.Intent(
                            android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            android.net.Uri.parse("package:${activity.packageName}")
                        )
                    )
                }
                return@setOnClickListener
            }

            // Lock user on this screen until download + verification finishes
            dialog.setCancelable(false)
            dialog.setCanceledOnTouchOutside(false)
            installBtn.visibility = android.view.View.GONE
            laterBtn.visibility = android.view.View.GONE
            titleView.text = "UPDATING TO v${info.versionName}"
            messageView.text = "Downloading and verifying update. Please stay on this screen..."
            progressText.visibility = android.view.View.VISIBLE
            progressText.text = "DOWNLOADING 0%"
            progressBar.visibility = android.view.View.VISIBLE
            progressBar.progress = 0f

            Thread {
                val dl = AppUpdateChecker.downloadAndPromptInstall(activity, info) { pct: Int ->
                    root.post {
                        if (!dialog.isShowing) return@post
                        if (pct < 0) {
                            progressText.text = "DOWNLOADING..."
                            progressBar.progress = 0.5f
                        } else {
                            progressText.text = "DOWNLOADING $pct%"
                            progressBar.progress = (pct / 100f).coerceIn(0f, 1f)
                        }
                    }
                }
                root.post {
                    if (activity.isFinishing || activity.isDestroyed) return@post
                    if (dl.isSuccess) {
                        progressText.text = "READY TO INSTALL"
                        progressBar.progress = 1f
                        dialog.setCancelable(true)
                        dialog.dismiss()
                    } else {
                        dialog.setCancelable(true)
                        dialog.setCanceledOnTouchOutside(true)
                        titleView.text = "UPDATE FAILED"
                        messageView.text = dl.exceptionOrNull()?.message ?: "Unable to download update"
                        progressText.visibility = android.view.View.GONE
                        progressBar.visibility = android.view.View.GONE
                        laterBtn.text = "Close"
                        laterBtn.visibility = android.view.View.VISIBLE
                    }
                }
            }.start()
        }
    }
    dialog.show()
}

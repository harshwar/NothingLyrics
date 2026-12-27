package com.andsi.airlyrics.ui.pages.blackscreen

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.design.visualizer.VisualizerBackgroundMode
import com.andsi.airlyrics.design.visualizer.VisualizerColorMode
import com.andsi.airlyrics.design.visualizer.VisualizerPattern
import com.andsi.airlyrics.settings.store.VisualizerSettingsStore
import com.andsi.airlyrics.ui.blackscreen.BlackScreenLyricsActivity
import com.andsi.airlyrics.ui.blackscreen.BlackScreenLyricsBus
import com.andsi.airlyrics.ui.blackscreen.VisualizerDebugActivity
import com.andsi.airlyrics.ui.components.DottedSliderView
import com.andsi.airlyrics.ui.components.label
import com.andsi.airlyrics.ui.components.nothingChip
import com.andsi.airlyrics.ui.components.nothingDropdownCard
import com.andsi.airlyrics.ui.components.nothingSearchBar
import com.andsi.airlyrics.ui.components.nothingSegmentedControl
import com.andsi.airlyrics.ui.components.pageContainer
import com.andsi.airlyrics.ui.components.scroll
import com.andsi.airlyrics.ui.components.secondaryActionButton
import com.andsi.airlyrics.ui.components.sectionTitle
import com.andsi.airlyrics.ui.components.settingSwitch
import com.andsi.airlyrics.ui.components.spacer
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.theme.bindAppearance
import com.andsi.airlyrics.ui.theme.colorTextMuted
import com.andsi.airlyrics.ui.theme.colorTextStrong
import kotlin.math.roundToInt

internal fun createBlackScreenSettingsPage(activity: MainUiHost): View = with(activity) {
    val container = pageContainer(activity)
    container.addView(sectionTitle(activity, "Black Screen"))

    val filters = mutableListOf<(String) -> Unit>()
    container.addView(nothingSearchBar(activity, "Search black screen & visualizer...") { q ->
        filters.forEach { it(q) }
    })

    container.addView(secondaryActionButton(activity, "LAUNCH BLACK SCREEN MODE") {
        val bus = BlackScreenLyricsBus.state.value
        val intent = BlackScreenLyricsActivity.createIntent(
            context = activity,
            currentLine = bus.currentLine,
            nextLine = bus.nextLine,
            meta = bus.meta,
            showOverLockScreen = true
        )
        activity.startActivity(intent)
    })
    container.addView(spacer(activity, 12))

    var current = VisualizerSettingsStore.load(activity)

    // 1. Visualizer & Pattern
    val (vizCard, vizFilter) = nothingDropdownCard(
        host = activity,
        title = "Visualizer & Pattern",
        summary = "${current.backgroundMode.displayName} · ${current.pattern.displayName} · ${current.colorMode.displayName}",
        defaultExpanded = true,
        keywords = "visualizer pattern background dot field flow terrain vinyl album nothing color"
    ) {
        val bgModes = listOf(
            VisualizerBackgroundMode.PROCEDURAL,
            VisualizerBackgroundMode.VINYL,
            VisualizerBackgroundMode.OFF
        )
        addView(label(activity, "BACKGROUND MODE", colorTextMuted))
        addView(nothingSegmentedControl(
            host = activity,
            options = bgModes.map { it.displayName.uppercase() },
            selectedIndex = bgModes.indexOf(current.backgroundMode).coerceAtLeast(0)
        ) { idx ->
            current = VisualizerSettingsStore.update(activity) { it.copy(backgroundMode = bgModes[idx]) }
        })

        addView(spacer(activity, 12))
        addView(label(activity, "PATTERN", colorTextMuted))
        val patterns = VisualizerPattern.entries
        val patRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val patChips = mutableMapOf<VisualizerPattern, TextView>()
        patterns.forEachIndexed { index, pat ->
            val chip = nothingChip(activity, pat.displayName.uppercase(), pat == current.pattern) {
                current = VisualizerSettingsStore.update(activity) { it.copy(pattern = pat) }
                patChips.forEach { (p, v) -> v.isSelected = (p == pat) }
                activity.appearance.refresh()
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { if (index > 0) marginStart = dp(8) }
            patChips[pat] = chip
            patRow.addView(chip, lp)
        }
        addView(HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            addView(patRow)
        })

        addView(spacer(activity, 12))
        addView(label(activity, "COLOR MODE", colorTextMuted))
        val colorModes = listOf(VisualizerColorMode.ALBUM, VisualizerColorMode.NOTHING)
        addView(nothingSegmentedControl(
            host = activity,
            options = colorModes.map { it.displayName.uppercase() },
            selectedIndex = colorModes.indexOf(current.colorMode).coerceAtLeast(0)
        ) { idx ->
            current = VisualizerSettingsStore.update(activity) { it.copy(colorMode = colorModes[idx]) }
        })
    }
    filters += vizFilter
    container.addView(vizCard)
    container.addView(spacer(activity, 10))

    // 2. Visuals & Performance
    val (perfCard, perfFilter) = nothingDropdownCard(
        host = activity,
        title = "Visuals & Performance",
        summary = "Energy ${(current.energy * 100).roundToInt()}% · ${current.fpsCap} FPS",
        defaultExpanded = false,
        keywords = "energy brightness fps cap dimming performance battery"
    ) {
        fun addSliderRow(title: String, initialFrac: Float, formatVal: (Float) -> String, onChanged: (Float) -> Unit) {
            val valLabel = label(activity, formatVal(initialFrac), colorTextStrong)
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(6), 0, dp(2))
                addView(label(activity, title, colorTextMuted), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(valLabel)
            })
            addView(DottedSliderView(activity).apply {
                value = initialFrac.coerceIn(0f, 1f)
                onValueChanged = { f ->
                    valLabel.text = formatVal(f)
                    onChanged(f)
                }
            })
        }

        addSliderRow("ENERGY", ((current.energy - 0.2f) / 0.8f), { f -> "${((0.2f + f * 0.8f) * 100).roundToInt()}%" }) { f ->
            val v = (0.2f + f * 0.8f).coerceIn(0.2f, 1.0f)
            current = VisualizerSettingsStore.update(activity) { it.copy(energy = v) }
        }
        addSliderRow("BRIGHTNESS CAP", ((current.brightnessCap - 0.2f) / 0.5f), { f -> "${((0.2f + f * 0.5f) * 100).roundToInt()}%" }) { f ->
            val v = (0.2f + f * 0.5f).coerceIn(0.2f, 0.7f)
            current = VisualizerSettingsStore.update(activity) { it.copy(brightnessCap = v) }
        }
        addSliderRow("FPS CAP", ((current.fpsCap - 10) / 20f), { f -> "${(10 + (f * 20f).roundToInt())} FPS" }) { f ->
            val v = (10 + (f * 20f).roundToInt()).coerceIn(10, 30)
            current = VisualizerSettingsStore.update(activity) { it.copy(fpsCap = v) }
        }
        addView(settingSwitch(activity, "Dim Visualizer Behind Lyrics", current.lyricDimming) { checked ->
            current = VisualizerSettingsStore.update(activity) { it.copy(lyricDimming = checked) }
        })
    }
    filters += perfFilter
    container.addView(perfCard)
    container.addView(spacer(activity, 10))

    // 3. Audio & Adaptive Motion
    val (motionCard, motionFilter) = nothingDropdownCard(
        host = activity,
        title = "Audio & Adaptive Motion",
        summary = "Audio ${if (current.audioReactive) "On" else "Off"} · Adaptive ${if (current.adaptiveMotionEnabled) "On" else "Off"}",
        defaultExpanded = false,
        keywords = "audio reactive bpm shake kick adaptive motion strength delay"
    ) {
        addView(settingSwitch(activity, "Audio Reactive (Live Mic / Mix)", current.audioReactive) { checked ->
            current = VisualizerSettingsStore.update(activity) { it.copy(audioReactive = checked) }
        })
        addView(settingSwitch(activity, "Adaptive Motion", current.adaptiveMotionEnabled) { checked ->
            current = VisualizerSettingsStore.update(activity) { it.copy(adaptiveMotionEnabled = checked) }
        })
        addView(settingSwitch(activity, "Text Shake / Kick Bounce", current.textShakeEnabled) { checked ->
            current = VisualizerSettingsStore.update(activity) { it.copy(textShakeEnabled = checked) }
        })
        val shakeLabel = label(activity, "${(current.textShakeStrength * 100).roundToInt()}%", colorTextStrong)
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, dp(2))
            addView(label(activity, "TEXT SHAKE INTENSITY", colorTextMuted), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(shakeLabel)
        })
        addView(DottedSliderView(activity).apply {
            value = current.textShakeStrength.coerceIn(0f, 1f)
            onValueChanged = { f ->
                val v = f.coerceIn(0f, 1f)
                shakeLabel.text = "${(v * 100).roundToInt()}%"
                current = VisualizerSettingsStore.update(activity) { it.copy(textShakeStrength = v) }
            }
        })
        val strengthLabel = label(activity, "${(current.adaptiveMotionStrength * 100).roundToInt()}%", colorTextStrong)
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, dp(2))
            addView(label(activity, "MOTION & SHAKE STRENGTH", colorTextMuted), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(strengthLabel)
        })
        addView(DottedSliderView(activity).apply {
            value = current.adaptiveMotionStrength.coerceIn(0f, 1f)
            onValueChanged = { f ->
                strengthLabel.text = "${(f * 100).roundToInt()}%"
                current = VisualizerSettingsStore.update(activity) { it.copy(adaptiveMotionStrength = f) }
            }
        })
        val delayLabel = label(activity, "${current.audioDelayMs} ms", colorTextStrong)
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, dp(2))
            addView(label(activity, "AUDIO SYNC OFFSET", colorTextMuted), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(delayLabel)
        })
        addView(DottedSliderView(activity).apply {
            value = ((current.audioDelayMs + 200) / 400f).coerceIn(0f, 1f)
            onValueChanged = { f ->
                val ms = (-200 + (f * 400f).roundToInt()).coerceIn(-200, 200)
                delayLabel.text = "$ms ms"
                current = VisualizerSettingsStore.update(activity) { it.copy(audioDelayMs = ms) }
            }
        })
    }
    filters += motionFilter
    container.addView(motionCard)
    container.addView(spacer(activity, 10))

    // 3.5 Album Artwork Animation (#9-22, #49)
    var animCfg = com.andsi.airlyrics.features.settings.AlbumAnimationSettingsStore.load(activity)
    val (animCard, animFilter) = nothingDropdownCard(
        host = activity,
        title = "Album Artwork Animation",
        summary = "${animCfg.style.displayName} · ${animCfg.totalDurationMs}ms",
        defaultExpanded = false,
        keywords = "album artwork animation particle monochrome diffusion rgb glitch light sweep wave"
    ) {
        addView(label(activity, "ANIMATION STYLE", colorTextMuted))
        val styles = com.andsi.airlyrics.features.settings.AlbumAnimationStyle.entries
        val styleRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val styleChips = mutableListOf<Pair<com.andsi.airlyrics.features.settings.AlbumAnimationStyle, android.widget.TextView>>()
        styles.forEachIndexed { idx, st ->
            val chip = nothingChip(activity, st.displayName.uppercase(), st == animCfg.style) {
                animCfg = com.andsi.airlyrics.features.settings.AlbumAnimationSettingsStore.update(activity) {
                    it.copy(style = st)
                }
                styleChips.forEach { (s, v) -> v.isSelected = (s == st) }
                appearance.refresh()
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { if (idx > 0) marginStart = dp(8) }
            styleChips += st to chip
            styleRow.addView(chip, lp)
        }
        addView(HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            addView(styleRow)
        })

        fun addAnimSlider(title: String, frac: Float, format: (Float) -> String, onChange: (Float) -> Unit) {
            val lbl = label(activity, format(frac), colorTextStrong)
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(6), 0, dp(2))
                addView(label(activity, title, colorTextMuted), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(lbl)
            })
            addView(DottedSliderView(activity).apply {
                value = frac.coerceIn(0f, 1f)
                onValueChanged = { f ->
                    lbl.text = format(f)
                    onChange(f)
                }
            })
        }

        addAnimSlider("ANIMATION DURATION", ((animCfg.totalDurationMs - 400f) / 2600f), { f -> "${(400 + (f * 2600f).roundToInt())} ms" }) { f ->
            animCfg = com.andsi.airlyrics.features.settings.AlbumAnimationSettingsStore.update(activity) {
                it.copy(totalDurationMs = (400L + (f * 2600f).toLong()).coerceIn(400L, 3000L))
            }
        }
        addAnimSlider("PARTICLE COUNT", ((animCfg.particleCount - 64f) / 512f), { f -> "${(64 + (f * 512f).roundToInt())}" }) { f ->
            animCfg = com.andsi.airlyrics.features.settings.AlbumAnimationSettingsStore.update(activity) {
                it.copy(particleCount = (64 + (f * 512f).roundToInt()).coerceIn(64, 576))
            }
        }
        addAnimSlider("PARTICLE SIZE", ((animCfg.particleSizeDp - 1.5f) / 6.5f), { f -> String.format("%.1f dp", 1.5f + f * 6.5f) }) { f ->
            animCfg = com.andsi.airlyrics.features.settings.AlbumAnimationSettingsStore.update(activity) {
                it.copy(particleSizeDp = (1.5f + f * 6.5f).coerceIn(1.5f, 8f))
            }
        }
        addAnimSlider("COLOUR WAVE OPACITY", (animCfg.colorWaveOpacity / 0.6f), { f -> "${(f * 60f).roundToInt()}%" }) { f ->
            animCfg = com.andsi.airlyrics.features.settings.AlbumAnimationSettingsStore.update(activity) {
                it.copy(colorWaveOpacity = (f * 0.6f).coerceIn(0f, 0.6f))
            }
        }
        addView(settingSwitch(activity, "Adaptive Speed & Auto-Skip for Lyrics", animCfg.adaptiveSpeedEnabled) { checked ->
            animCfg = com.andsi.airlyrics.features.settings.AlbumAnimationSettingsStore.update(activity) {
                it.copy(adaptiveSpeedEnabled = checked, autoSkipForLyrics = checked)
            }
        })
        addView(settingSwitch(activity, "RGB Chromatic Separation", animCfg.rgbSeparationEnabled) { checked ->
            animCfg = com.andsi.airlyrics.features.settings.AlbumAnimationSettingsStore.update(activity) { it.copy(rgbSeparationEnabled = checked) }
        })
        addView(settingSwitch(activity, "Light-Sweep Reveal", animCfg.lightSweepEnabled) { checked ->
            animCfg = com.andsi.airlyrics.features.settings.AlbumAnimationSettingsStore.update(activity) { it.copy(lightSweepEnabled = checked) }
        })
        addView(settingSwitch(activity, "Persistent Colour Waves", animCfg.colorWavesEnabled) { checked ->
            animCfg = com.andsi.airlyrics.features.settings.AlbumAnimationSettingsStore.update(activity) { it.copy(colorWavesEnabled = checked) }
        })
    }
    filters += animFilter
    container.addView(animCard)
    container.addView(spacer(activity, 10))

    // 4. Diagnostics
    val (diagCard, diagFilter) = nothingDropdownCard(
        host = activity,
        title = "Visualizer Diagnostics",
        summary = "Live BPM, pace & wave debugger",
        defaultExpanded = false,
        keywords = "debug bpm tap tempo phase diagnostics"
    ) {
        addView(secondaryActionButton(activity, "OPEN VISUALIZER DEBUGGER") {
            activity.startActivity(Intent(activity, VisualizerDebugActivity::class.java))
        })
    }
    filters += diagFilter
    container.addView(diagCard)

    return scroll(activity, container, animateChildren = false)
}

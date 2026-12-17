package com.andsi.airlyrics.ui.blackscreen

import android.Manifest
import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.andsi.airlyrics.design.visualizer.VisualizerBackgroundMode
import com.andsi.airlyrics.design.visualizer.VisualizerColorMode
import com.andsi.airlyrics.design.visualizer.VisualizerPattern
import com.andsi.airlyrics.settings.store.VisualizerSettings
import com.andsi.airlyrics.settings.store.VisualizerSettingsStore
import com.andsi.airlyrics.ui.theme.NothingTypography
import kotlin.random.Random

/**
 * C16: Visualizer debug screen for comparing Dot Field, Flow, and Terrain
 * against the reference spec with live energy, seed, colour mode, FPS, and draw-time readout.
 */
class VisualizerDebugActivity : Activity() {
    private lateinit var vizView: BlackScreenVisualizerView
    private lateinit var statsText: TextView
    private lateinit var audioChip: TextView
    private val handler = Handler(Looper.getMainLooper())
    private var settings = VisualizerSettings()
    private var lastPaceLogMs = 0L
    private val tapTimestamps = ArrayDeque<Long>(8)
    private var tapBpm = 0f

    private val statsRunnable = object : Runnable {
        override fun run() {
            if (::vizView.isInitialized && ::statsText.isInitialized) {
                val busState = BlackScreenLyricsBus.state.value
                val tempo = vizView.tempoSnapshot
                val dynTag = when {
                    tempo.isDrop -> "DROP"
                    tempo.isBreakdown -> "BRK"
                    else -> "NORM"
                }
                statsText.text = String.format(
                    java.util.Locale.US,
                    "%.2fms | %dFPS | %s | pace=%.2f | bpm=%.1f(%.2f) %s(%.2f)",
                    vizView.lastDrawTimeMs,
                    settings.fpsCap,
                    vizView.audioStatusLabel,
                    busState.paceFactor,
                    tempo.bpm,
                    tempo.confidence,
                    dynTag,
                    tempo.energyRatio
                )
                val now = android.os.SystemClock.uptimeMillis()
                if (now - lastPaceLogMs >= 1000L) {
                    lastPaceLogMs = now
                    android.util.Log.d(
                        "NothingPace",
                        String.format(
                            java.util.Locale.US,
                            "paceFactor=%.3f bpm=%.1f conf=%.2f phase=%.2f tapBpm=%.1f dyn=%s(%.2f,scale=%.2f)",
                            busState.paceFactor, tempo.bpm, tempo.confidence, tempo.beatPhase, tapBpm,
                            dynTag, tempo.energyRatio, tempo.dynamicEnergyScale
                        )
                    )
                }
                handler.postDelayed(this, 400L)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        settings = VisualizerSettingsStore.load(this)
            .let { if (it.backgroundMode == VisualizerBackgroundMode.OFF) it.copy(backgroundMode = VisualizerBackgroundMode.PROCEDURAL) else it }

        val density = resources.displayMetrics.density
        vizView = BlackScreenVisualizerView(this).apply {
            reloadSettings(settings)
            setAlbumArt(BlackScreenLyricsBus.state.value.albumArt)
        }

        statsText = TextView(this).apply {
            textSize = 11f
            setTextColor(0xFFCCCCCC.toInt())
            typeface = NothingTypography.spaceMono(this@VisualizerDebugActivity)
        }

        val sampleLyric = TextView(this).apply {
            text = "SAMPLE LYRIC DIMMING ZONE"
            textSize = 26f
            setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.SANS_SERIF, 900, false)
            paint.isFakeBoldText = true
            letterSpacing = -0.02f
            setShadowLayer(4f * density, 0f, 0f, Color.BLACK)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPadding((32 * density).toInt(), 0, (32 * density).toInt(), 0)
        }

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (12 * density).toInt()
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                cornerRadius = 18f * density
                setColor(0xCC121212.toInt())
                setStroke((1f * density).toInt().coerceAtLeast(1), 0x33FFFFFF)
            }
        }

        // Row 1: Pattern chips + Reseed + Color Mode + Close
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val patternChips = mutableMapOf<VisualizerPattern, TextView>()
        VisualizerPattern.entries.forEach { pat ->
            val chip = makeChip(pat.displayName.uppercase(), pat == settings.pattern) {
                settings = settings.copy(pattern = pat)
                VisualizerSettingsStore.save(this, settings)
                patternChips.forEach { (p, v) -> styleChip(v, p == settings.pattern) }
                vizView.reloadSettings(settings)
            }
            patternChips[pat] = chip
            topRow.addView(chip, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = (6 * density).toInt() })
        }

        lateinit var colorChip: TextView
        colorChip = makeChip(settings.colorMode.displayName.uppercase(), settings.colorMode == VisualizerColorMode.ALBUM) {
            val nextColor = if (settings.colorMode == VisualizerColorMode.NOTHING) {
                VisualizerColorMode.ALBUM
            } else {
                VisualizerColorMode.NOTHING
            }
            settings = settings.copy(colorMode = nextColor)
            VisualizerSettingsStore.save(this, settings)
            colorChip.text = nextColor.displayName.uppercase()
            styleChip(colorChip, nextColor == VisualizerColorMode.ALBUM)
            vizView.reloadSettings(settings)
        }
        topRow.addView(colorChip, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = (6 * density).toInt() })

        lateinit var bgModeChip: TextView
        bgModeChip = makeChip(settings.backgroundMode.displayName.uppercase(), settings.backgroundMode == VisualizerBackgroundMode.VINYL) {
            val nextMode = when (settings.backgroundMode) {
                VisualizerBackgroundMode.PROCEDURAL -> VisualizerBackgroundMode.VINYL
                VisualizerBackgroundMode.VINYL -> VisualizerBackgroundMode.OFF
                VisualizerBackgroundMode.OFF -> VisualizerBackgroundMode.PROCEDURAL
            }
            settings = settings.copy(backgroundMode = nextMode)
            VisualizerSettingsStore.save(this, settings)
            bgModeChip.text = nextMode.displayName.uppercase()
            styleChip(bgModeChip, nextMode == VisualizerBackgroundMode.VINYL)
            vizView.reloadSettings(settings)
        }
        topRow.addView(bgModeChip, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = (6 * density).toInt() })

        audioChip = makeChip(if (settings.audioReactive) "AUDIO ON" else "AUDIO OFF", settings.audioReactive) {
            val nextAudio = !settings.audioReactive
            if (nextAudio && ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(
                    this,
                    "Audio Reactive uses on-device FFT only while Black-Screen Mode is open; never stored or sent.",
                    Toast.LENGTH_LONG
                ).show()
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 401)
                return@makeChip
            }
            settings = settings.copy(audioReactive = nextAudio)
            VisualizerSettingsStore.save(this, settings)
            audioChip.text = if (nextAudio) "AUDIO ON" else "AUDIO OFF"
            styleChip(audioChip, nextAudio)
            vizView.reloadSettings(settings)
        }
        topRow.addView(audioChip, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = (6 * density).toInt() })

        val tapChip = makeChip("TAP", false) {
            val now = android.os.SystemClock.uptimeMillis()
            if (tapTimestamps.isNotEmpty() && now - tapTimestamps.last() > 2500L) {
                tapTimestamps.clear()
            }
            if (tapTimestamps.size >= 8) tapTimestamps.removeFirst()
            tapTimestamps.addLast(now)
            if (tapTimestamps.size >= 2) {
                val avgIntervalMs = (tapTimestamps.last() - tapTimestamps.first()).toFloat() / (tapTimestamps.size - 1)
                if (avgIntervalMs > 250f) {
                    tapBpm = (60_000f / avgIntervalMs).coerceIn(40f, 220f)
                }
            }
        }
        topRow.addView(tapChip, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = (6 * density).toInt() })

        val reseedChip = makeChip("RESEED", false) {
            vizView.setTrackSeed(Random.nextLong())
        }
        topRow.addView(reseedChip, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = (6 * density).toInt() })

        val closeChip = makeChip("CLOSE", false) { finish() }
        topRow.addView(closeChip)
        panel.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(topRow)
        })

        // Row 2: Energy + Brightness + FPS + Audio Delay sliders + Stats
        val sliderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (8 * density).toInt(), 0, 0)
        }
        sliderRow.addView(makeLabel("ENERGY"))
        sliderRow.addView(SeekBar(this).apply {
            max = 80
            progress = ((settings.energy - 0.2f) * 100f).toInt().coerceIn(0, 80)
            layoutParams = LinearLayout.LayoutParams((100 * density).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
            setOnSeekBarChangeListener(simpleSeek { p ->
                settings = settings.copy(energy = 0.2f + p / 100f)
                VisualizerSettingsStore.save(this@VisualizerDebugActivity, settings)
                vizView.reloadSettings(settings)
            })
        })
        sliderRow.addView(makeLabel("CAP"))
        sliderRow.addView(SeekBar(this).apply {
            max = 50
            progress = ((settings.brightnessCap - 0.2f) * 100f).toInt().coerceIn(0, 50)
            layoutParams = LinearLayout.LayoutParams((90 * density).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
            setOnSeekBarChangeListener(simpleSeek { p ->
                settings = settings.copy(brightnessCap = 0.2f + p / 100f)
                VisualizerSettingsStore.save(this@VisualizerDebugActivity, settings)
                vizView.reloadSettings(settings)
            })
        })
        sliderRow.addView(makeLabel("FPS"))
        sliderRow.addView(SeekBar(this).apply {
            max = 20
            progress = (settings.fpsCap - 10).coerceIn(0, 20)
            layoutParams = LinearLayout.LayoutParams((80 * density).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
            setOnSeekBarChangeListener(simpleSeek { p ->
                settings = settings.copy(fpsCap = 10 + p)
                VisualizerSettingsStore.save(this@VisualizerDebugActivity, settings)
                vizView.reloadSettings(settings)
            })
        })
        sliderRow.addView(makeLabel("DELAY"))
        sliderRow.addView(SeekBar(this).apply {
            max = 400
            progress = (settings.audioDelayMs + 200).coerceIn(0, 400)
            layoutParams = LinearLayout.LayoutParams((90 * density).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
            setOnSeekBarChangeListener(simpleSeek { p ->
                settings = settings.copy(audioDelayMs = p - 200)
                VisualizerSettingsStore.save(this@VisualizerDebugActivity, settings)
                vizView.reloadSettings(settings)
            })
        })
        sliderRow.addView(statsText, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = (10 * density).toInt() })
        panel.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(sliderRow)
        })

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(vizView, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ))
            addView(sampleLyric, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ))
            addView(panel, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                bottomMargin = (14 * density).toInt()
            })
        }
        setContentView(root)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 401 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            settings = settings.copy(audioReactive = true)
            VisualizerSettingsStore.save(this, settings)
            if (::audioChip.isInitialized) {
                audioChip.text = "AUDIO ON"
                styleChip(audioChip, true)
            }
            if (::vizView.isInitialized) vizView.reloadSettings(settings)
        }
    }

    override fun onResume() {
        super.onResume()
        vizView.setVisualizerActive(true)
        handler.post(statsRunnable)
    }

    override fun onPause() {
        super.onPause()
        vizView.setVisualizerActive(false)
        handler.removeCallbacks(statsRunnable)
    }

    private fun makeLabel(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 10f
        setTextColor(0xFF999999.toInt())
        typeface = NothingTypography.spaceMono(this@VisualizerDebugActivity)
        setPadding((6 * resources.displayMetrics.density).toInt(), 0, (4 * resources.displayMetrics.density).toInt(), 0)
    }

    private fun makeChip(title: String, selected: Boolean, onClick: () -> Unit): TextView {
        val density = resources.displayMetrics.density
        return TextView(this).apply {
            text = title
            textSize = 10f
            typeface = NothingTypography.spaceMono(this@VisualizerDebugActivity)
            setPadding((9 * density).toInt(), (5 * density).toInt(), (9 * density).toInt(), (5 * density).toInt())
            styleChip(this, selected)
            setOnClickListener { onClick() }
        }
    }

    private fun styleChip(view: TextView, selected: Boolean) {
        val density = resources.displayMetrics.density
        view.setTextColor(if (selected) Color.BLACK else 0xFFD8D8D8.toInt())
        view.background = GradientDrawable().apply {
            cornerRadius = 12f * density
            setColor(if (selected) Color.WHITE else 0x26FFFFFF)
        }
    }

    private fun simpleSeek(onChange: (Int) -> Unit) = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
            if (fromUser) onChange(progress)
        }
        override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
        override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
    }
}

package com.andsi.airlyrics.ui.blackscreen

import android.animation.ValueAnimator
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.widget.TextViewCompat
import com.andsi.airlyrics.design.theme.ThemeState
import com.andsi.airlyrics.design.theme.ThemeStateHolder
import com.andsi.airlyrics.design.visualizer.VisualizerColorMode
import com.andsi.airlyrics.design.visualizer.VisualizerNoise
import com.andsi.airlyrics.lyrics.pace.AdaptiveMotionBlender
import com.andsi.airlyrics.lyrics.pace.LyricPaceAnalyzer
import com.andsi.airlyrics.lyrics.romanization.IndicXlitEngine
import com.andsi.airlyrics.lyrics.romanization.RomanizationEngine
import com.andsi.airlyrics.lyrics.romanization.RomanizationOptions
import com.andsi.airlyrics.lyrics.romanization.RomanizationScript
import com.andsi.airlyrics.media.MediaNotificationListenerService
import com.andsi.airlyrics.media.MediaSourceStore
import com.andsi.airlyrics.settings.store.LyricsOffsetStore
import com.andsi.airlyrics.settings.store.RomanizationEngineMode
import com.andsi.airlyrics.settings.store.RomanizationSettingsStore
import com.andsi.airlyrics.settings.store.VisualizerSettingsStore
import com.andsi.airlyrics.ui.theme.NothingTypography
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.random.Random

/**
 * Dedicated AMOLED Black-Screen Lyrics Mode (Section 11).
 * Independent of the floating overlay and the album-art colour engine.
 */
class BlackScreenLyricsActivity : Activity(), SensorEventListener {
    private lateinit var rootView: FrameLayout
    private lateinit var visualizerView: BlackScreenVisualizerView
    private lateinit var contentGroup: LinearLayout
    private lateinit var currentLineView: TextView
    private lateinit var nextLineView: TextView
    private lateinit var metaView: TextView
    private lateinit var trackCardView: LinearLayout
    private lateinit var trackArtView: ImageView
    private lateinit var trackTitleView: TextView
    private lateinit var trackArtistView: TextView
    private lateinit var controlsBar: LinearLayout
    private lateinit var brightnessSeekBar: SeekBar
    private lateinit var brightnessLabel: TextView
    private lateinit var volumeSeekBar: SeekBar
    private lateinit var volumeLabel: TextView
    private var audioManager: android.media.AudioManager? = null
    private var volumeObserver: android.database.ContentObserver? = null
    private lateinit var tintToggleChip: TextView
    private lateinit var hudFeedbackPill: TextView
    private lateinit var lockIndicatorView: TextView
    private var isScreenLocked = false
    private val handler = Handler(Looper.getMainLooper())
    private var sensorManager: SensorManager? = null
    private var proximitySensor: Sensor? = null
    private var isPocketCovered = false
    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var busJob: Job? = null
    private var themeJob: Job? = null
    private var currentBrightness = 0.2f
    private var albumTintEnabled = false
    private var baseTextColor = Color.WHITE
    private var gapPulseAnimator: ValueAnimator? = null
    private var currentPaceFactor: Float = 0.5f
    private var lastPaceLogMs: Long = 0L
    private var lastDisplayedLyric: String = ""
    private val hideFeedbackRunnable = Runnable {
        if (::hudFeedbackPill.isInitialized) {
            hudFeedbackPill.animate().alpha(0f).setDuration(200L).withEndAction {
                hudFeedbackPill.visibility = View.GONE
            }.start()
        }
    }
    private val hideControlsRunnable = Runnable {
        if (::controlsBar.isInitialized) {
            controlsBar.animate().alpha(0f).setDuration(220L).withEndAction {
                controlsBar.visibility = View.GONE
            }.start()
        }
    }

    private var baseShiftX = 0f
    private var baseShiftY = 0f
    private val pixelShiftRunnable = object : Runnable {
        override fun run() {
            val density = resources.displayMetrics.density
            val maxShift = (8 * density).toInt().coerceAtLeast(1)
            baseShiftX = Random.nextInt(-maxShift, maxShift + 1).toFloat()
            baseShiftY = Random.nextInt(-maxShift, maxShift + 1).toFloat()
            contentGroup.translationX = baseShiftX
            contentGroup.translationY = baseShiftY
            handler.postDelayed(this, 45_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        if (intent.getBooleanExtra(EXTRA_SHOW_OVER_LOCK, false)) {
            setShowWhenLocked(true)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val defaultBrightness = intent.getFloatExtra(EXTRA_BRIGHTNESS_CAP, 0.2f).coerceIn(MIN_BRIGHTNESS, 1.0f)
        currentBrightness = prefs.getFloat(KEY_BRIGHTNESS, defaultBrightness).coerceIn(MIN_BRIGHTNESS, 1.0f)
        albumTintEnabled = prefs.getBoolean(KEY_ALBUM_TINT, false)
        applyWindowBrightness(currentBrightness)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        baseTextColor = intent.getIntExtra(EXTRA_TEXT_COLOR, Color.WHITE)
        val density = resources.displayMetrics.density

        contentGroup = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            val hPad = (16 * density).toInt()
            val vPad = (12 * density).toInt()
            setPadding(hPad, vPad, hPad, vPad)
        }

        metaView = TextView(this).apply {
            visibility = View.GONE
        }
        val initialLine = formatBlackScreenLyric(
            intent.getStringExtra(EXTRA_CURRENT_LINE).orEmpty().ifBlank { "No active lyrics" }
        )
        currentLineView = TextView(this).apply {
    text = initialLine
    setTextColor(baseTextColor)

    typeface = Typeface.create(Typeface.SANS_SERIF, 900, false)
    paint.isFakeBoldText = true
    letterSpacing = -0.02f
    setShadowLayer(4f * density, 0f, 0f, Color.BLACK)

    gravity = Gravity.START or Gravity.CENTER_VERTICAL
    textAlignment = View.TEXT_ALIGNMENT_VIEW_START
    includeFontPadding = false
    maxLines = 8

    setPadding(
        (8 * density).toInt(),
        (4 * density).toInt(),
        (8 * density).toInt(),
        (4 * density).toInt()
    )

    layoutParams = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        0,
        1f
    )

    TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
        this,
        24,
        160,
        2,
        TypedValue.COMPLEX_UNIT_SP
    )
}
        nextLineView = TextView(this).apply {
            visibility = View.GONE
        }

        contentGroup.addView(metaView)
        
        val artSizePx = (112 * density).toInt()

        trackArtView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = LinearLayout.LayoutParams(
                artSizePx,
                artSizePx
            ).apply {
                bottomMargin = (14 * density).toInt()
            }
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(
                        0,
                        0,
                        view.width,
                        view.height,
                        22f * density
                    )
                }
            }
        }

        trackTitleView = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 28f
            typeface = Typeface.create(
                NothingTypography.geistSans(this@BlackScreenLyricsActivity),
                900,
                false
            )
            maxLines = 2
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
        }

        trackArtistView = TextView(this).apply {
            setTextColor(0xFF999999.toInt())
            textSize = 18f
            typeface = NothingTypography.geistSans(this@BlackScreenLyricsActivity)
            maxLines = 1
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
        }

        val trackTextCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            addView(trackTitleView)
            addView(trackArtistView)
        }

        trackCardView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
            addView(trackArtView)
            addView(trackTextCol)
        }

        contentGroup.addView(trackCardView)
        contentGroup.addView(currentLineView)
        contentGroup.addView(nextLineView)


        brightnessLabel = TextView(this).apply {
            text = "${(currentBrightness * 100).toInt()}%"
            setTextColor(0xFFCCCCCC.toInt())
            textSize = 11f
            typeface = NothingTypography.spaceMono(this@BlackScreenLyricsActivity)
            setPadding(0, 0, (10 * density).toInt(), 0)
        }

        brightnessSeekBar = SeekBar(this).apply {
            max = 94
            progress = ((currentBrightness - MIN_BRIGHTNESS) / (1f - MIN_BRIGHTNESS) * 94f).toInt().coerceIn(0, 94)
            layoutParams = LinearLayout.LayoutParams((160 * density).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val next = (MIN_BRIGHTNESS + (progress / 94f) * (1f - MIN_BRIGHTNESS)).coerceIn(MIN_BRIGHTNESS, 1.0f)
                    updateBrightness(next, save = false)
                    scheduleControlsAutoHide()
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {
                    handler.removeCallbacks(hideControlsRunnable)
                }
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    saveBrightness(currentBrightness)
                    scheduleControlsAutoHide()
                }
            })
        }

        tintToggleChip = TextView(this).apply {
            textSize = 11f
            typeface = NothingTypography.spaceMono(this@BlackScreenLyricsActivity)
            setPadding((10 * density).toInt(), (6 * density).toInt(), (10 * density).toInt(), (6 * density).toInt())
            setOnClickListener {
                albumTintEnabled = !albumTintEnabled
                prefs.edit().putBoolean(KEY_ALBUM_TINT, albumTintEnabled).apply()
                VisualizerSettingsStore.update(this@BlackScreenLyricsActivity) { s ->
                    s.copy(colorMode = if (albumTintEnabled) VisualizerColorMode.ALBUM else VisualizerColorMode.NOTHING)
                }
                refreshTintChip()
                applyBlackScreenTheme(ThemeStateHolder.current())
                if (::visualizerView.isInitialized) {
                    visualizerView.reloadSettings()
                }
                showHudFeedback(if (albumTintEnabled) "THEME: ALBUM" else "THEME: NOTHING")
                scheduleControlsAutoHide()
            }
        }
        refreshTintChip()

        val vizChip = TextView(this).apply {
            text = "VIZ"
            textSize = 11f
            typeface = NothingTypography.spaceMono(this@BlackScreenLyricsActivity)
            setTextColor(0xFFE0E0E0.toInt())
            setPadding((10 * density).toInt(), (6 * density).toInt(), (10 * density).toInt(), (6 * density).toInt())
            background = GradientDrawable().apply {
                cornerRadius = 14f * density
                setColor(0x26FFFFFF)
            }
            setOnClickListener {
                startActivity(Intent(this@BlackScreenLyricsActivity, VisualizerDebugActivity::class.java))
            }
        }

        val exitChip = TextView(this).apply {
            text = "EXIT"
            textSize = 11f
            typeface = NothingTypography.spaceMono(this@BlackScreenLyricsActivity)
            setTextColor(0xFFE0E0E0.toInt())
            setPadding((10 * density).toInt(), (6 * density).toInt(), (10 * density).toInt(), (6 * density).toInt())
            background = GradientDrawable().apply {
                cornerRadius = 14f * density
                setColor(0x26FFFFFF)
            }
            setOnClickListener { finish() }
        }

        hudFeedbackPill = TextView(this).apply {
            textSize = 12f
            typeface = NothingTypography.spaceMono(this@BlackScreenLyricsActivity)
            setTextColor(Color.WHITE)
            visibility = View.GONE
            alpha = 0f
            setPadding((14 * density).toInt(), (7 * density).toInt(), (14 * density).toInt(), (7 * density).toInt())
            background = GradientDrawable().apply {
                cornerRadius = 18f * density
                setColor(0xCC181818.toInt())
                setStroke((1f * density).toInt().coerceAtLeast(1), 0x33FFFFFF)
            }
        }

        audioManager = getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager
        val maxVol = (audioManager?.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC) ?: 15).coerceAtLeast(1)
        val curVol = (audioManager?.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) ?: 0).coerceIn(0, maxVol)

        volumeLabel = TextView(this).apply {
            text = "VOL"
            textSize = 11f
            typeface = NothingTypography.spaceMono(this@BlackScreenLyricsActivity)
            setTextColor(0xFFB0B0B0.toInt())
            setPadding((8 * density).toInt(), 0, (4 * density).toInt(), 0)
        }

        volumeSeekBar = SeekBar(this).apply {
            max = maxVol
            progress = curVol
            layoutParams = LinearLayout.LayoutParams((110 * density).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        audioManager?.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, progress, 0)
                        val pct = ((progress.toFloat() / maxVol) * 100f).toInt().coerceIn(0, 100)
                        showHudFeedback(if (progress == 0) "VOLUME MUTED" else "VOLUME $pct%")
                        scheduleControlsAutoHide()
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {
                    handler.removeCallbacks(hideControlsRunnable)
                }
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    scheduleControlsAutoHide()
                }
            })
        }

        val volObserver = object : android.database.ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                syncVolumeSlider()
            }
        }
        volumeObserver = volObserver
        runCatching {
            contentResolver.registerContentObserver(
                android.provider.Settings.System.CONTENT_URI,
                true,
                volObserver
            )
        }

        controlsBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            alpha = 0f
            val pH = (14 * density).toInt()
            val pV = (8 * density).toInt()
            setPadding(pH, pV, pH, pV)
            background = GradientDrawable().apply {
                cornerRadius = 24f * density
                setColor(0xCC141414.toInt())
                setStroke((1f * density).toInt().coerceAtLeast(1), 0x33FFFFFF)
            }
            val slidersRow = LinearLayout(this@BlackScreenLyricsActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(brightnessLabel)
                addView(brightnessSeekBar)
                addView(volumeLabel)
                addView(volumeSeekBar)
            }
            val chipsRow = LinearLayout(this@BlackScreenLyricsActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, (6 * density).toInt(), 0, 0)
                addView(tintToggleChip)
                addView(vizChip, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginStart = (8 * density).toInt()
                })
                addView(exitChip, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginStart = (8 * density).toInt()
                })
            }
            addView(slidersRow)
            addView(chipsRow)
        }

        var swipeStartY = 0f
        var swipeStartX = 0f
        var swipeStartBrightness = currentBrightness
        var swipeStartOffsetMs = 0L
        var swipeMode = 0 // 0=none, 1=brightness (left), 2=offset (right)
        val touchSlopPx = (16 * density)

        val gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (isScreenLocked) {
                    showHudFeedback("LOCKED · HOLD 2S TO UNLOCK")
                    return true
                }
                toggleControlsVisibility()
                return true
            }
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (isScreenLocked) return true
                val width = rootView.width.coerceAtLeast(1).toFloat()
                when {
                    e.x < width * 0.33f -> handleMediaAction(MediaAction.PREVIOUS)
                    e.x > width * 0.67f -> handleMediaAction(MediaAction.NEXT)
                    else -> handleMediaAction(MediaAction.PLAY_PAUSE)
                }
                return true
            }
        })

        val kickSpringY = androidx.dynamicanimation.animation.SpringAnimation(
            contentGroup,
            androidx.dynamicanimation.animation.DynamicAnimation.TRANSLATION_Y,
            baseShiftY
        ).apply {
            spring.stiffness = 650f
            spring.dampingRatio = 0.58f
        }
        val kickSpringX = androidx.dynamicanimation.animation.SpringAnimation(
            contentGroup,
            androidx.dynamicanimation.animation.DynamicAnimation.TRANSLATION_X,
            baseShiftX
        ).apply {
            spring.stiffness = 650f
            spring.dampingRatio = 0.58f
        }

        visualizerView = BlackScreenVisualizerView(this).apply {
            onBeatKick = { bounceYDp, wobbleXDp, _ ->
                if (!kickSpringY.isRunning) {
                    contentGroup.translationY = baseShiftY
                }
                kickSpringY.setStartVelocity(bounceYDp * density * 24f)
                kickSpringY.animateToFinalPosition(baseShiftY)
                if (wobbleXDp != 0f) {
                    kickSpringX.setStartVelocity(wobbleXDp * density * 20f)
                    kickSpringX.animateToFinalPosition(baseShiftX)
                }
            }
            onSongReactiveFrame = { shakeXDp, shakeYDp, punchScale, glowNorm ->
                val sx = shakeXDp * density
                val sy = shakeYDp * density
                translationX = sx * 0.35f
                translationY = sy * 0.35f
                if (currentLineView.visibility == View.VISIBLE) {
                    currentLineView.scaleX = punchScale
                    currentLineView.scaleY = punchScale
                    val glowRadius = (4f + glowNorm * 10f) * density
                    currentLineView.setShadowLayer(glowRadius, 0f, 0f, if (albumTintEnabled) baseTextColor else Color.BLACK)
                }
            }
        }

        lockIndicatorView = TextView(this).apply {
            textSize = 12f
            text = "🔓"
            alpha = 0.12f
            setTextColor(Color.WHITE)
            setPadding((10 * density).toInt(), (10 * density).toInt(), (10 * density).toInt(), (10 * density).toInt())
        }

        val toggleLockRunnable = Runnable {
            isScreenLocked = !isScreenLocked
            swipeMode = 0
            if (isScreenLocked) {
                controlsBar.visibility = View.GONE
                handler.removeCallbacks(hideControlsRunnable)
                lockIndicatorView.text = "🔒"
                lockIndicatorView.alpha = 0.24f
            } else {
                lockIndicatorView.text = "🔓"
                lockIndicatorView.alpha = 0.12f
            }
            rootView.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            showHudFeedback(if (isScreenLocked) "SCREEN LOCKED" else "SCREEN UNLOCKED")
        }

        rootView = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            keepScreenOn = true
            addView(visualizerView, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ))
            addView(contentGroup, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.START or Gravity.CENTER_VERTICAL
            ))
            addView(hudFeedbackPill, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply {
                topMargin = (20 * density).toInt()
            })
            addView(lockIndicatorView, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply {
                topMargin = (14 * density).toInt()
                marginEnd = (14 * density).toInt()
            })
            addView(controlsBar, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                bottomMargin = (20 * density).toInt()
            })
            setOnTouchListener { view, event ->
                gestureDetector.onTouchEvent(event)
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        swipeStartY = event.y
                        swipeStartX = event.x
                        swipeStartBrightness = currentBrightness
                        val song = BlackScreenLyricsBus.state.value.song
                        swipeStartOffsetMs = if (song != null) LyricsOffsetStore.getOffsetMs(this@BlackScreenLyricsActivity, song) else 0L
                        swipeMode = 0
                        handler.removeCallbacks(toggleLockRunnable)
                        handler.postDelayed(toggleLockRunnable, 2000L)
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.x - swipeStartX
                        val dy = swipeStartY - event.y
                        if (kotlin.math.hypot(dx.toDouble(), dy.toDouble()) > touchSlopPx) {
                            handler.removeCallbacks(toggleLockRunnable)
                        }
                        if (isScreenLocked) return@setOnTouchListener true
                        if (swipeMode == 0 && kotlin.math.abs(dy) > touchSlopPx) {
                            swipeMode = if (swipeStartX < (view.width / 2f)) 1 else 2
                        }
                        when (swipeMode) {
                            1 -> {
                                val heightSpan = (view.height.coerceAtLeast(300) * 0.65f)
                                val next = (swipeStartBrightness + (dy / heightSpan)).coerceIn(MIN_BRIGHTNESS, 1.0f)
                                updateBrightness(next, save = false)
                                showHudFeedback("BRIGHTNESS ${(next * 100).toInt()}%")
                            }
                            2 -> {
                                val song = BlackScreenLyricsBus.state.value.song
                                if (song != null) {
                                    val heightSpan = (view.height.coerceAtLeast(300) * 0.65f)
                                    val deltaMs = ((dy / heightSpan) * 5000f).toLong()
                                    val snappedMs = (((swipeStartOffsetMs + deltaMs) / 100L) * 100L).coerceIn(-15_000L, 15_000L)
                                    LyricsOffsetStore.setOffsetMs(this@BlackScreenLyricsActivity, song, snappedMs)
                                    val sign = if (snappedMs > 0) "+" else ""
                                    val sec = snappedMs / 1000.0
                                    showHudFeedback(String.format("OFFSET %s%.1fs", sign, sec))
                                } else {
                                    showHudFeedback("NO ACTIVE SONG")
                                }
                            }
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        handler.removeCallbacks(toggleLockRunnable)
                        if (!isScreenLocked && swipeMode == 1) {
                            saveBrightness(currentBrightness)
                        }
                        swipeMode = 0
                    }
                }
                true
            }
        }
        setContentView(rootView)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(rootView) { _, insets ->
            val cutout = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.displayCutout())
            val sideInset = maxOf(cutout.left, cutout.right)
            val vInset = maxOf(cutout.top, cutout.bottom)
            val hPad = (16 * density).toInt()
            val vPad = (12 * density).toInt()
            contentGroup.setPadding(
                hPad + sideInset,
                vPad + vInset,
                hPad + sideInset,
                vPad + vInset
            )
            (hudFeedbackPill.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                lp.topMargin = (20 * density).toInt() + cutout.top
                hudFeedbackPill.layoutParams = lp
            }
            (controlsBar.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                lp.bottomMargin = (20 * density).toInt() + cutout.bottom
                controlsBar.layoutParams = lp
            }
            insets
        }
        applyBlackScreenTheme(ThemeStateHolder.current())
        activityScope.launch(Dispatchers.IO) {
            IndicXlitEngine.init(this@BlackScreenLyricsActivity)
        }

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        proximitySensor = sensorManager?.getDefaultSensor(Sensor.TYPE_PROXIMITY)
    }

    override fun onResume() {
        super.onResume()
        isPocketCovered = false
        contentGroup.visibility = View.VISIBLE
        albumTintEnabled = VisualizerSettingsStore.load(this).colorMode == VisualizerColorMode.ALBUM
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ALBUM_TINT, albumTintEnabled).apply()
        refreshTintChip()
        applyBlackScreenTheme(ThemeStateHolder.current())
        if (::visualizerView.isInitialized) {
            visualizerView.reloadSettings()
            visualizerView.setVisualizerActive(true)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        handler.removeCallbacks(pixelShiftRunnable)
        handler.postDelayed(pixelShiftRunnable, 45_000L)
        busJob?.cancel()
        busJob = activityScope.launch {
            BlackScreenLyricsBus.state.collectLatest { state ->
                currentPaceFactor = state.paceFactor
                val nowUptime = android.os.SystemClock.uptimeMillis()
                if (nowUptime - lastPaceLogMs >= 1000L) {
                    lastPaceLogMs = nowUptime
                    val tempo = if (::visualizerView.isInitialized) visualizerView.tempoSnapshot else com.andsi.airlyrics.design.visualizer.AudioTempoSnapshot()
                    android.util.Log.d(
                        "NothingPace",
                        String.format(
                            Locale.US,
                            "paceFactor=%.3f bpm=%.1f conf=%.2f phase=%.2f tapBpm=%.1f",
                            currentPaceFactor, tempo.bpm, tempo.confidence, tempo.beatPhase, 0f
                        )
                    )
                }
                if (::visualizerView.isInitialized) {
                    state.song?.let { s ->
                        visualizerView.setTrackSeed(VisualizerNoise.trackSeed(s.title, s.artist, s.album, s.durationMs))
                        visualizerView.setTrackKey("${s.title.trim().lowercase()}|${s.artist.trim().lowercase()}|${s.durationMs}")
                    }
                    visualizerView.setAlbumArt(state.albumArt)
                    visualizerView.setPlaybackPlaying(state.isPlaying)
                }
                if ((state.isLoadingLyrics || state.isBeforeFirstLine) && state.title.isNotBlank()) {
                    stopGapPulse()
                    lastDisplayedLyric = ""
                    currentLineView.visibility = View.GONE
                    trackCardView.visibility = View.VISIBLE
                    trackTitleView.text = state.title.uppercase(Locale.getDefault())
                    trackArtistView.text = state.artist
                    trackArtistView.visibility = if (state.artist.isNotBlank()) View.VISIBLE else View.GONE
                    if (state.albumArt != null && !state.albumArt.isRecycled) {
                        trackArtView.setImageBitmap(state.albumArt)
                        trackArtView.visibility = View.VISIBLE
                    } else {
                        trackArtView.visibility = View.GONE
                    }
                } else {
                    trackCardView.visibility = View.GONE
                    val wasGone = currentLineView.visibility != View.VISIBLE
                    currentLineView.visibility = View.VISIBLE
                    currentLineView.alpha = 1f
                    if (wasGone) currentLineView.requestLayout()
                    if (state.currentLine.isNotBlank()) {
                        val formatted = formatBlackScreenLyric(state.currentLine)
                        updateBlackScreenLine(formatted)
                    } else if (currentLineView.text.isNullOrBlank()) {
                        updateBlackScreenLine(formatBlackScreenLyric("No active lyrics"))
                    }
                    metaView.visibility = View.GONE
                    nextLineView.visibility = View.GONE
                }
            }
        }
        themeJob?.cancel()
        themeJob = activityScope.launch {
            ThemeStateHolder.state.collectLatest { theme ->
                applyBlackScreenTheme(theme)
                if (::visualizerView.isInitialized) {
                    visualizerView.onThemeChanged(theme)
                }
            }
        }
    }

    private fun updateBlackScreenLine(formatted: String) {
        if (!::currentLineView.isInitialized) return
        if (formatted == lastDisplayedLyric) return
        lastDisplayedLyric = formatted

        stopGapPulse()
        currentLineView.animate().cancel()
        currentLineView.text = formatted

        if (formatted == "•••") {
            startGapPulse()
        } else {
            val density = resources.displayMetrics.density
            val vizSettings = VisualizerSettingsStore.load(this)
            val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
            val tempo = if (::visualizerView.isInitialized) visualizerView.tempoSnapshot else com.andsi.airlyrics.design.visualizer.AudioTempoSnapshot()
            val blendedPace = AdaptiveMotionBlender.blendPace(currentPaceFactor, tempo.bpm, tempo.confidence)
            val (durScale, distScale) = LyricPaceAnalyzer.computeMotionScaling(
                paceFactor = blendedPace,
                adaptiveEnabled = vizSettings.adaptiveMotionEnabled,
                strength = vizSettings.adaptiveMotionStrength,
                reducedMotionActive = reducedMotion
            )
            if (reducedMotion || durScale <= 0f) {
                currentLineView.alpha = 1f
                currentLineView.translationY = 0f
                currentLineView.scaleX = 1f
                currentLineView.scaleY = 1f
            } else {
                val durationMs = (180L * durScale).toLong().coerceIn(85L, 340L)
                val slidePx = 6f * density * distScale
                val curve = when {
                    !vizSettings.adaptiveMotionEnabled -> DecelerateInterpolator()
                    blendedPace > 0.65f -> android.view.animation.PathInterpolator(0.15f, 0.85f, 0.25f, 1.0f)
                    blendedPace < 0.35f -> android.view.animation.PathInterpolator(0.35f, 0.0f, 0.2f, 1.0f)
                    else -> DecelerateInterpolator()
                }
                currentLineView.alpha = 0.75f
                currentLineView.translationY = slidePx
                currentLineView.scaleX = 1f
                currentLineView.scaleY = 1f
                currentLineView.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(durationMs)
                    .setInterpolator(curve)
                    .withEndAction { currentLineView.alpha = 1f }
                    .start()
            }
        }
    }

    private fun startGapPulse() {
        stopGapPulse()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            currentLineView.alpha = 0.8f
            currentLineView.scaleX = 1f
            currentLineView.scaleY = 1f
            return
        }
        val vizSettings = VisualizerSettingsStore.load(this)
        val tempo = if (::visualizerView.isInitialized) visualizerView.tempoSnapshot else com.andsi.airlyrics.design.visualizer.AudioTempoSnapshot()
        val blendedPace = AdaptiveMotionBlender.blendPace(currentPaceFactor, tempo.bpm, tempo.confidence)
        val periodMs = AdaptiveMotionBlender.computeInterludePulsePeriodMs(
            blendedPace = blendedPace,
            bpm = tempo.bpm,
            confidence = tempo.confidence,
            adaptiveEnabled = vizSettings.adaptiveMotionEnabled,
            strength = vizSettings.adaptiveMotionStrength
        )
        gapPulseAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = periodMs
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                currentLineView.alpha = 0.32f + (0.63f * t)
                val s = 0.96f + (0.05f * t)
                currentLineView.scaleX = s
                currentLineView.scaleY = s
            }
            start()
        }
    }

    private fun stopGapPulse() {
        gapPulseAnimator?.cancel()
        gapPulseAnimator = null
    }

    private enum class MediaAction { PREVIOUS, PLAY_PAUSE, NEXT }

    private fun activeMediaController(): MediaController? {
        val manager = getSystemService(MediaSessionManager::class.java) ?: return null
        val component = ComponentName(this, MediaNotificationListenerService::class.java)
        val sessions = runCatching { manager.getActiveSessions(component) }.getOrNull().orEmpty()
        val selectedPkg = MediaSourceStore.getSelectedPackage(this)
        return sessions.firstOrNull { it.packageName == selectedPkg } ?: sessions.firstOrNull()
    }

    private fun handleMediaAction(action: MediaAction) {
        val controller = activeMediaController() ?: run {
            showHudFeedback("NO MEDIA SESSION")
            return
        }
        val controls = controller.transportControls
        when (action) {
            MediaAction.PREVIOUS -> {
                BlackScreenLyricsBus.markManualRestartPending()
                controls.skipToPrevious()
                showHudFeedback("« PREV")
            }
            MediaAction.NEXT -> {
                controls.skipToNext()
                showHudFeedback("NEXT »")
            }
            MediaAction.PLAY_PAUSE -> {
                val isPlaying = controller.playbackState?.state == PlaybackState.STATE_PLAYING
                if (isPlaying) {
                    controls.pause()
                    if (::visualizerView.isInitialized) visualizerView.setPlaybackPlaying(false)
                    showHudFeedback("❚❚ PAUSE")
                } else {
                    controls.play()
                    if (::visualizerView.isInitialized) visualizerView.setPlaybackPlaying(true)
                    showHudFeedback("▶ PLAY")
                }
            }
        }
    }

    private fun showHudFeedback(text: String) {
        if (!::hudFeedbackPill.isInitialized) return
        hudFeedbackPill.animate().cancel()
        hudFeedbackPill.text = text
        hudFeedbackPill.visibility = View.VISIBLE
        hudFeedbackPill.alpha = 1f
        handler.removeCallbacks(hideFeedbackRunnable)
        handler.postDelayed(hideFeedbackRunnable, 1600L)
    }

    private fun applyWindowBrightness(brightness: Float) {
        window.attributes = window.attributes.apply { screenBrightness = brightness }
    }

    private fun updateBrightness(brightness: Float, save: Boolean) {
        currentBrightness = brightness.coerceIn(MIN_BRIGHTNESS, 1.0f)
        applyWindowBrightness(currentBrightness)
        if (::brightnessLabel.isInitialized) {
            brightnessLabel.text = "${(currentBrightness * 100).toInt()}%"
        }
        if (::brightnessSeekBar.isInitialized) {
            val targetProgress = ((currentBrightness - MIN_BRIGHTNESS) / (1f - MIN_BRIGHTNESS) * 94f).toInt().coerceIn(0, 94)
            if (brightnessSeekBar.progress != targetProgress) {
                brightnessSeekBar.progress = targetProgress
            }
        }
        if (save) saveBrightness(currentBrightness)
    }

    private fun saveBrightness(brightness: Float) {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putFloat(KEY_BRIGHTNESS, brightness)
            .apply()
    }

    private fun showControls() {
        if (!::controlsBar.isInitialized) return
        controlsBar.animate().cancel()
        controlsBar.visibility = View.VISIBLE
        controlsBar.animate().alpha(1f).setDuration(160L).start()
        scheduleControlsAutoHide()
    }

    private fun toggleControlsVisibility() {
        if (!::controlsBar.isInitialized) return
        if (controlsBar.visibility == View.VISIBLE && controlsBar.alpha > 0.5f) {
            handler.removeCallbacks(hideControlsRunnable)
            hideControlsRunnable.run()
        } else {
            showControls()
        }
    }

    private fun scheduleControlsAutoHide() {
        handler.removeCallbacks(hideControlsRunnable)
        handler.postDelayed(hideControlsRunnable, 3000L)
    }

    private fun refreshTintChip() {
        if (!::tintToggleChip.isInitialized) return
        val density = resources.displayMetrics.density
        tintToggleChip.text = if (albumTintEnabled) "ALBUM" else "NOTHING"
        tintToggleChip.setTextColor(if (albumTintEnabled) Color.BLACK else 0xFFCCCCCC.toInt())
        tintToggleChip.background = GradientDrawable().apply {
            cornerRadius = 14f * density
            setColor(if (albumTintEnabled) Color.WHITE else 0x26FFFFFF)
        }
    }

    private fun applyBlackScreenTheme(theme: ThemeState) {
        if (!::rootView.isInitialized || !::currentLineView.isInitialized) return
        if (albumTintEnabled) {
            val tintedText = ColorUtils.blendARGB(Color.WHITE, theme.accentText, 0.25f)
            rootView.setBackgroundColor(Color.BLACK)
            currentLineView.setTextColor(tintedText)
        } else {
            rootView.setBackgroundColor(Color.BLACK)
            currentLineView.setTextColor(baseTextColor)
        }
    }

    private fun formatBlackScreenLyric(raw: String): String {
        val firstLine = raw.lines().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        if (firstLine.isBlank()) return raw.uppercase(Locale.getDefault())
        if (firstLine == "•••") return firstLine
        val script = RomanizationEngine.detectScript(firstLine)
        val resolved = if (script == RomanizationScript.LATIN || script == RomanizationScript.OTHER) {
            firstLine
        } else {
            val romSettings = RomanizationSettingsStore.getSettings(this)
            RomanizationEngine.romanize(
                firstLine,
                RomanizationOptions(
                    indicStyle = romSettings.indicStyle,
                    useNeuralIndicXlit = romSettings.engineMode == RomanizationEngineMode.INDICXLIT,
                    allowNeuralInference = false
                )
            ).text.ifBlank { firstLine }
        }
        return resolved.uppercase(Locale.getDefault())
    }

    override fun onPause() {
        super.onPause()
        if (::visualizerView.isInitialized) {
            visualizerView.setVisualizerActive(false)
        }
        busJob?.cancel()
        busJob = null
        themeJob?.cancel()
        themeJob = null
        stopGapPulse()
        handler.removeCallbacks(hideControlsRunnable)
        handler.removeCallbacks(hideFeedbackRunnable)
        if (::controlsBar.isInitialized) {
            controlsBar.animate().cancel()
            controlsBar.visibility = View.GONE
            controlsBar.alpha = 0f
        }
        sensorManager?.unregisterListener(this)
        handler.removeCallbacks(pixelShiftRunnable)
        contentGroup.translationX = 0f
        contentGroup.translationY = 0f
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_SHOW_OVER_LOCK, false)) {
            setShowWhenLocked(true)
        }
        val line = intent.getStringExtra(EXTRA_CURRENT_LINE).orEmpty()
        if (line.isNotBlank()) {
            updateBlackScreenLine(formatBlackScreenLyric(line))
        }
    }

    private fun syncVolumeSlider() {
        val am = audioManager ?: return
        if (!::volumeSeekBar.isInitialized) return
        val maxVol = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val curVol = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC).coerceIn(0, maxVol)
        volumeSeekBar.max = maxVol
        volumeSeekBar.progress = curVol
    }

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        val am = audioManager
        if (am != null && (keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP || keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN)) {
            val dir = if (keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP) {
                android.media.AudioManager.ADJUST_RAISE
            } else {
                android.media.AudioManager.ADJUST_LOWER
            }
            am.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, dir, 0)
            syncVolumeSlider()
            val maxVol = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val curVol = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC).coerceIn(0, maxVol)
            val pct = ((curVol.toFloat() / maxVol) * 100f).toInt().coerceIn(0, 100)
            showHudFeedback(if (curVol == 0) "VOLUME MUTED" else "VOLUME $pct%")
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        volumeObserver?.let { obs ->
            runCatching { contentResolver.unregisterContentObserver(obs) }
        }
        volumeObserver = null
        activityScope.cancel()
        super.onDestroy()
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_PROXIMITY) return
        val maxRange = event.sensor.maximumRange.coerceAtLeast(1f)
        val covered = event.values.firstOrNull()?.let { it < minOf(5f, maxRange) } ?: false
        if (covered == isPocketCovered) return
        isPocketCovered = covered
        if (covered) {
            if (::visualizerView.isInitialized) visualizerView.setVisualizerActive(false)
        } else {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (::visualizerView.isInitialized) visualizerView.setVisualizerActive(true)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    companion object {
        private const val MIN_BRIGHTNESS = 0.06f
        private const val PREFS_NAME = "black_screen_prefs"
        private const val KEY_BRIGHTNESS = "brightness"
        private const val KEY_ALBUM_TINT = "album_tint_enabled"
        const val EXTRA_CURRENT_LINE = "current_line"
        const val EXTRA_NEXT_LINE = "next_line"
        const val EXTRA_META = "meta"
        const val EXTRA_BRIGHTNESS_CAP = "brightness_cap"
        const val EXTRA_TEXT_COLOR = "text_color"
        const val EXTRA_SHOW_OVER_LOCK = "show_over_lock"

        fun createIntent(
            context: Context,
            currentLine: String,
            nextLine: String = "",
            meta: String = "",
            brightnessCap: Float = 0.15f,
            showOverLockScreen: Boolean = false
        ): Intent = Intent(context, BlackScreenLyricsActivity::class.java).apply {
            putExtra(EXTRA_CURRENT_LINE, currentLine)
            putExtra(EXTRA_NEXT_LINE, nextLine)
            putExtra(EXTRA_META, meta)
            putExtra(EXTRA_BRIGHTNESS_CAP, brightnessCap)
            putExtra(EXTRA_SHOW_OVER_LOCK, showOverLockScreen)
        }
    }
}

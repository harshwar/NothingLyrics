package com.andsi.airlyrics.ui.blackscreen

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.graphics.Typeface
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.widget.TextViewCompat
import com.andsi.airlyrics.lyrics.romanization.RomanizationEngine
import com.andsi.airlyrics.lyrics.romanization.RomanizationOptions
import com.andsi.airlyrics.lyrics.romanization.RomanizationScript
import com.andsi.airlyrics.settings.store.RomanizationSettingsStore
import com.andsi.airlyrics.ui.theme.NothingTypography
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.random.Random

/**
 * Dedicated AMOLED Black-Screen Lyrics Mode (Section 11).
 * Independent of the floating overlay and the album-art colour engine.
 */
class BlackScreenLyricsActivity : Activity(), SensorEventListener {
    private lateinit var contentGroup: LinearLayout
    private lateinit var currentLineView: TextView
    private lateinit var nextLineView: TextView
    private lateinit var metaView: TextView
    private val handler = Handler(Looper.getMainLooper())
    private var sensorManager: SensorManager? = null
    private var proximitySensor: Sensor? = null
    private var isPocketCovered = false
    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var busJob: Job? = null

    private val pixelShiftRunnable = object : Runnable {
        override fun run() {
            val density = resources.displayMetrics.density
            val maxShift = (8 * density).toInt().coerceAtLeast(1)
            contentGroup.translationX = Random.nextInt(-maxShift, maxShift + 1).toFloat()
            contentGroup.translationY = Random.nextInt(-maxShift, maxShift + 1).toFloat()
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
        val brightness = intent.getFloatExtra(EXTRA_BRIGHTNESS_CAP, 0.15f).coerceIn(0.02f, 0.6f)
        window.attributes = window.attributes.apply { screenBrightness = brightness }

        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        val textColor = intent.getIntExtra(EXTRA_TEXT_COLOR, 0xFFBFBFBF.toInt())
        val secondaryColor = 0xFF7A7A7A.toInt()

        contentGroup = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            val pad = (24 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
        }

        metaView = TextView(this).apply {
            visibility = View.GONE
        }
        val initialLine = formatBlackScreenLyric(
            intent.getStringExtra(EXTRA_CURRENT_LINE).orEmpty().ifBlank { "No active lyrics" }
        )
        currentLineView = TextView(this).apply {
            text = initialLine
            setTextColor(textColor)
            typeface = Typeface.create(NothingTypography.geistSans(this@BlackScreenLyricsActivity), Typeface.BOLD)
            gravity = Gravity.CENTER
            maxLines = 8
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
            TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                this,
                28,
                96,
                2,
                TypedValue.COMPLEX_UNIT_SP
            )
        }
        nextLineView = TextView(this).apply {
            visibility = View.GONE
        }

        contentGroup.addView(metaView)
        contentGroup.addView(currentLineView)
        contentGroup.addView(nextLineView)

        val gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                finish()
                return true
            }
        })

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(contentGroup, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            ))
            setOnTouchListener { _, event ->
                gestureDetector.onTouchEvent(event)
                true
            }
        }
        setContentView(root)

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        proximitySensor = sensorManager?.getDefaultSensor(Sensor.TYPE_PROXIMITY)
    }

    override fun onResume() {
        super.onResume()
        proximitySensor?.let { sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
        handler.postDelayed(pixelShiftRunnable, 45_000L)
        busJob?.cancel()
        busJob = activityScope.launch {
            BlackScreenLyricsBus.state.collectLatest { state ->
                if (state.currentLine.isNotBlank()) {
                    currentLineView.text = formatBlackScreenLyric(state.currentLine)
                    metaView.visibility = View.GONE
                    nextLineView.visibility = View.GONE
                }
            }
        }
    }

    private fun formatBlackScreenLyric(raw: String): String {
        val firstLine = raw.lines().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        if (firstLine.isBlank()) return raw
        val script = RomanizationEngine.detectScript(firstLine)
        if (script == RomanizationScript.LATIN || script == RomanizationScript.OTHER) {
            return firstLine
        }
        val indicStyle = RomanizationSettingsStore.getIndicStyle(this)
        val rom = RomanizationEngine.romanize(firstLine, RomanizationOptions(indicStyle = indicStyle)).text
        return rom.ifBlank { firstLine }
    }

    override fun onPause() {
        super.onPause()
        busJob?.cancel()
        busJob = null
        sensorManager?.unregisterListener(this)
        handler.removeCallbacks(pixelShiftRunnable)
    }

    override fun onSensorChanged(event: SensorEvent) {
        val maxRange = proximitySensor?.maximumRange ?: 5f
        val covered = event.values.firstOrNull()?.let { it < maxRange } == true
        if (covered != isPocketCovered) {
            isPocketCovered = covered
            contentGroup.visibility = if (covered) View.INVISIBLE else View.VISIBLE
            if (covered) window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    companion object {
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

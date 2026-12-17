package com.andsi.airlyrics.ui.blackscreen

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import com.andsi.airlyrics.design.theme.ThemeStateHolder
import com.andsi.airlyrics.design.visualizer.AudioFeatures
import com.andsi.airlyrics.design.visualizer.AudioReactiveEngine
import com.andsi.airlyrics.design.visualizer.BackgroundVisualizer
import com.andsi.airlyrics.design.visualizer.DotBucketRenderer
import com.andsi.airlyrics.design.visualizer.DotFieldVisualizer
import com.andsi.airlyrics.design.visualizer.FlowVisualizer
import com.andsi.airlyrics.design.visualizer.SimulatedAudioSource
import com.andsi.airlyrics.design.visualizer.SpinningVinylBackground
import com.andsi.airlyrics.design.visualizer.TerrainVisualizer
import com.andsi.airlyrics.design.visualizer.VisualizerBackgroundMode
import com.andsi.airlyrics.design.visualizer.VisualizerPalette
import com.andsi.airlyrics.design.visualizer.VisualizerPattern
import com.andsi.airlyrics.settings.store.VisualizerSettings
import com.andsi.airlyrics.settings.store.VisualizerSettingsStore
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * AMOLED-safe procedural dot visualizer host for Black-Screen Mode.
 * Enforces FPS cap (10..30), brightness cap (20..70%), lyric-area dimming,
 * 2px sine burn-in pixel shift, and pause/idle dimming.
 */
class BlackScreenVisualizerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val sharedBuckets = DotBucketRenderer()
    private val dotField = DotFieldVisualizer(sharedBuckets)
    private val flow = FlowVisualizer(sharedBuckets)
    private val terrain = TerrainVisualizer(sharedBuckets)
    private val vinyl = SpinningVinylBackground()
    private val simulatedAudio = SimulatedAudioSource()
    private val audioEngine = AudioReactiveEngine(context.applicationContext)

    private val loopHandler = Handler(Looper.getMainLooper())
    private var running = false
    private var active = true
    private var isPlaying = true
    private var pausedAtMs = 0L
    private var lastFrameMs = 0L
    private var seed: Long = 0x4E4F5448L
    private var seedCrossfadeRemainingMs: Long = 0L
    private var pendingSeed: Long? = null
    private var settings: VisualizerSettings = VisualizerSettingsStore.load(context)
    private var palette: VisualizerPalette = VisualizerPalette.NOTHING

    @Volatile
    var lastDrawTimeMs: Float = 0f
        private set

    val audioStatusLabel: String
        get() = if (!settings.audioReactive) "SIMULATED" else audioEngine.status.label

    var externalAudioProvider: (() -> AudioFeatures?)? = null

    private val frameRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            val now = SystemClock.uptimeMillis()
            val dt = (now - lastFrameMs).coerceIn(1L, 250L)
            lastFrameMs = now

            val dimFactor = computePauseDimFactor(now) * computeSeedCrossfadeFactor(dt)
            sharedBuckets.globalDimFactor = dimFactor

            if (dimFactor > 0.02f) {
                if (settings.backgroundMode == VisualizerBackgroundMode.VINYL) {
                    vinyl.update(dt, isPlaying)
                } else {
                    val effectiveDt = if (isPlaying) dt else (dt / 3L).coerceAtLeast(1L)
                    val audio = externalAudioProvider?.invoke()
                        ?: if (settings.audioReactive && isPlaying) {
                            audioEngine.sample(effectiveDt, settings.energy, settings.audioDelayMs)
                        } else {
                            simulatedAudio.step(effectiveDt, settings.energy)
                        }
                    activeVisualizer().update(effectiveDt, audio)
                }
                invalidate()
            }

            // Freeze after 10s pause-dim completes (C11) until playback resumes
            if (!isPlaying && pausedAtMs > 0L && (now - pausedAtMs) >= 10_200L) {
                running = false
                audioEngine.stop()
                return
            }

            val intervalMs = (1000L / settings.fpsCap.coerceIn(10, 30)).coerceAtLeast(33L)
            loopHandler.postDelayed(this, intervalMs)
        }
    }

    init {
        setBackgroundColor(Color.BLACK)
        reloadSettings()
    }

    fun reloadSettings(overrideSettings: VisualizerSettings? = null) {
        settings = overrideSettings ?: VisualizerSettingsStore.load(context)
        sharedBuckets.brightnessCap = settings.brightnessCap
        sharedBuckets.lyricDimmingEnabled = false
        dotField.energy = settings.energy
        flow.energy = settings.energy
        terrain.energy = settings.energy
        palette = VisualizerPalette.resolve(settings.colorMode, ThemeStateHolder.current())
        if (running && settings.audioReactive && isPlaying) {
            audioEngine.start()
        } else if (!settings.audioReactive || !isPlaying) {
            audioEngine.stop()
        }
        configureActive()
        updateLoopState()
        invalidate()
    }

    fun onThemeChanged(theme: com.andsi.airlyrics.design.theme.ThemeState) {
        val next = VisualizerPalette.resolve(settings.colorMode, theme)
        if (next != palette) {
            palette = next
            configureActive()
        }
    }

    fun setAlbumArt(bitmap: android.graphics.Bitmap?) {
        vinyl.setAlbumArt(bitmap)
        if (settings.backgroundMode == VisualizerBackgroundMode.VINYL) {
            invalidate()
        }
    }

    fun setTrackSeed(newSeed: Long) {
        if (seed == newSeed || pendingSeed == newSeed) return
        if (!running || width <= 0 || height <= 0) {
            seed = newSeed
            configureActive()
            return
        }
        pendingSeed = newSeed
        seedCrossfadeRemainingMs = 600L
    }

    private fun computeSeedCrossfadeFactor(dtMs: Long): Float {
        if (seedCrossfadeRemainingMs <= 0L) return 1f
        val prev = seedCrossfadeRemainingMs
        seedCrossfadeRemainingMs = (prev - dtMs).coerceAtLeast(0L)
        val half = 300L
        if (prev > half && seedCrossfadeRemainingMs <= half) {
            pendingSeed?.let { nextSeed ->
                seed = nextSeed
                pendingSeed = null
                configureActive()
            }
        }
        return if (seedCrossfadeRemainingMs > half) {
            ((seedCrossfadeRemainingMs - half) / half.toFloat()).coerceIn(0.05f, 1f)
        } else {
            (1f - (seedCrossfadeRemainingMs / half.toFloat())).coerceIn(0.05f, 1f)
        }
    }

    fun setPlaybackPlaying(playing: Boolean) {
        if (isPlaying == playing) return
        isPlaying = playing
        pausedAtMs = if (playing) 0L else SystemClock.uptimeMillis()
        if (playing) {
            if (running && settings.audioReactive) audioEngine.start()
            updateLoopState()
        } else {
            audioEngine.stop()
        }
    }

    fun setVisualizerActive(isActive: Boolean) {
        if (active == isActive) return
        active = isActive
        updateLoopState()
    }

    private fun computePauseDimFactor(nowMs: Long): Float {
        if (isPlaying) return 1f
        val elapsedPause = (nowMs - pausedAtMs).coerceAtLeast(0L)
        return when {
            elapsedPause < 10_000L -> {
                val t = elapsedPause / 10_000f
                1f - 0.7f * t
            }
            else -> 0.3f
        }
    }

    private fun activeVisualizer(): BackgroundVisualizer {
        val chosen = when (settings.pattern) {
            VisualizerPattern.DOT_FIELD -> dotField
            VisualizerPattern.FLOW -> flow
            VisualizerPattern.TERRAIN -> terrain
            VisualizerPattern.AUTO -> {
                when ((abs(seed) % 3L).toInt()) {
                    0 -> dotField
                    1 -> flow
                    else -> terrain
                }
            }
        }
        return chosen
    }

    private fun configureActive() {
        if (width <= 0 || height <= 0) return
        activeVisualizer().configure(seed, width, height, palette)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        configureActive()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateLoopState()
    }

    override fun onDetachedFromWindow() {
        stopLoop()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        updateLoopState()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        updateLoopState()
    }

    private fun updateLoopState() {
        val shouldRun = active &&
            isAttachedToWindow &&
            visibility == VISIBLE &&
            windowVisibility == VISIBLE &&
            settings.backgroundMode != VisualizerBackgroundMode.OFF
        if (shouldRun) startLoop() else stopLoop()
    }

    private fun startLoop() {
        if (running) return
        running = true
        if (settings.audioReactive && isPlaying) {
            audioEngine.start()
        }
        lastFrameMs = SystemClock.uptimeMillis()
        loopHandler.removeCallbacks(frameRunnable)
        loopHandler.post(frameRunnable)
    }

    private fun stopLoop() {
        running = false
        audioEngine.stop()
        loopHandler.removeCallbacks(frameRunnable)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (settings.backgroundMode == VisualizerBackgroundMode.OFF) return

        val startNs = System.nanoTime()
        // Burn-in protection: slow sine path <= 2px shift
        val tSec = SystemClock.uptimeMillis() / 1000.0
        val shiftX = (sin(tSec * 0.13) * 2.0).toFloat()
        val shiftY = (cos(tSec * 0.11) * 2.0).toFloat()

        canvas.save()
        canvas.translate(shiftX, shiftY)
        if (settings.backgroundMode == VisualizerBackgroundMode.VINYL) {
            vinyl.draw(canvas, width, height, settings.brightnessCap, sharedBuckets.globalDimFactor)
        } else {
            activeVisualizer().draw(canvas)
        }
        canvas.restore()

        lastDrawTimeMs = (System.nanoTime() - startNs) / 1_000_000f
    }
}

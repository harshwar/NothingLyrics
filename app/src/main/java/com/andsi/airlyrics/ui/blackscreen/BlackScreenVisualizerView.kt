package com.andsi.airlyrics.ui.blackscreen

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import com.andsi.airlyrics.design.colour.AlbumColourEngine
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
import com.andsi.airlyrics.design.visualizer.VisualizerColorMode
import com.andsi.airlyrics.design.visualizer.VisualizerPalette
import com.andsi.airlyrics.design.visualizer.VisualizerPattern
import com.andsi.airlyrics.lyrics.pace.AdaptiveMotionBlender
import com.andsi.airlyrics.settings.store.VisualizerSettings
import com.andsi.airlyrics.settings.store.VisualizerSettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
    private var startPalette: VisualizerPalette = VisualizerPalette.NOTHING
    private var targetPalette: VisualizerPalette = VisualizerPalette.NOTHING
    private var paletteFadeElapsedMs: Long = 0L
    private val paletteFadeDurationMs: Long = 700L
    private var currentAlbumArt: Bitmap? = null
    private val paletteScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var paletteJob: Job? = null

    @Volatile
    var lastDrawTimeMs: Float = 0f
        private set

    val audioStatusLabel: String
        get() = if (!settings.audioReactive) "SIMULATED" else audioEngine.status.label

    val tempoSnapshot: com.andsi.airlyrics.design.visualizer.AudioTempoSnapshot
        get() = audioEngine.tempoSnapshot

    fun setTrackKey(trackKey: String?) {
        audioEngine.setTrackKey(trackKey)
    }

    var externalAudioProvider: (() -> AudioFeatures?)? = null
    var onSongReactiveFrame: ((shakeXDp: Float, shakeYDp: Float, punchScale: Float, glowNorm: Float) -> Unit)? = null
    var onBeatKick: ((bounceYDp: Float, wobbleXDp: Float, punchScale: Float) -> Unit)? = null
    private var shakeImpulse = 0f
    private var dropWobbleImpulse = 0f
    private var dropWobbleSign = 1f
    private var punchImpulse = 0f
    private var breakdownDim = 1f
    private var prevBass = 0f
    private var prevBeatPhase = 0f
    private var prevEnergyRatio = 1f

    private val frameRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            val now = SystemClock.uptimeMillis()
            val dt = (now - lastFrameMs).coerceIn(1L, 250L)
            lastFrameMs = now

            val dimFactor = computePauseDimFactor(now) * computeSeedCrossfadeFactor(dt)
            sharedBuckets.globalDimFactor = dimFactor
            stepPaletteFade(dt)

            if (dimFactor > 0.02f) {
                if (settings.backgroundMode == VisualizerBackgroundMode.VINYL) {
                    vinyl.update(dt, isPlaying)
                } else {
                    val baseDt = if (isPlaying) dt else (dt / 3L).coerceAtLeast(1L)
                    val tempo = audioEngine.tempoSnapshot
                    val targetBkDim = if (tempo.isBreakdown && !tempo.isDrop) 0.75f else 1.0f
                    breakdownDim += (targetBkDim - breakdownDim) * (1f - kotlin.math.exp(-dt / 450f))
                    sharedBuckets.globalDimFactor = dimFactor * breakdownDim
                    val lyricPace = BlackScreenLyricsBus.state.value.paceFactor
                    val blendedPace = AdaptiveMotionBlender.blendPace(lyricPace, tempo.bpm, tempo.confidence)
                    val speedScale = AdaptiveMotionBlender.computeVisualizerSpeedScale(
                        blendedPace = blendedPace,
                        adaptiveEnabled = settings.adaptiveMotionEnabled,
                        strength = settings.adaptiveMotionStrength,
                        reducedMotionActive = !android.animation.ValueAnimator.areAnimatorsEnabled()
                    )
                    val dynScale = if (settings.audioReactive && settings.adaptiveMotionEnabled &&
                        audioEngine.status == AudioReactiveEngine.SourceStatus.LIVE
                    ) {
                        1f + (tempo.dynamicEnergyScale - 1f) * settings.adaptiveMotionStrength
                    } else 1f
                    val dynamicEnergy = (settings.energy * dynScale).coerceIn(0.2f, 1.0f)
                    dotField.energy = dynamicEnergy
                    flow.energy = dynamicEnergy
                    terrain.energy = dynamicEnergy
                    val effectiveDt = (baseDt * speedScale * dynScale.coerceIn(0.75f, 1.35f)).toLong().coerceAtLeast(1L)
                    val rawAudio = externalAudioProvider?.invoke()
                        ?: if (settings.audioReactive && isPlaying) {
                            audioEngine.sample(effectiveDt, dynamicEnergy, settings.audioDelayMs)
                        } else {
                            simulatedAudio.step(effectiveDt, dynamicEnergy)
                        }
                    val audio = if (tempo.confidence >= AdaptiveMotionBlender.HIGH_PHASE_CONFIDENCE) {
                        rawAudio.copy(beatPhase = tempo.beatPhase, beatPhaseConfidence = tempo.confidence)
                    } else {
                        rawAudio
                    }
                    activeVisualizer().update(effectiveDt, audio)

                    val reducedMotion = !android.animation.ValueAnimator.areAnimatorsEnabled()
                    if (isPlaying && settings.adaptiveMotionEnabled && !reducedMotion) {
                        val downbeatWrapped = tempo.confidence >= AdaptiveMotionBlender.HIGH_PHASE_CONFIDENCE &&
                            prevBeatPhase > 0.7f && tempo.beatPhase < 0.3f
                        prevBeatPhase = tempo.beatPhase
                        val bassSpike = (rawAudio.bass - prevBass) > 0.14f && rawAudio.bass > 0.60f
                        val risingHype = tempo.energyRatio in 1.15f..1.40f || (tempo.energyRatio - prevEnergyRatio) > 0.08f
                        prevEnergyRatio = tempo.energyRatio

                        if (rawAudio.beat || bassSpike || downbeatWrapped) {
                            val isSteadyGroove = tempo.confidence >= AdaptiveMotionBlender.HIGH_PHASE_CONFIDENCE &&
                                tempo.energyRatio in 0.80f..1.20f && !tempo.isDrop && rawAudio.beatStrength < 0.78f
                            val rawHit = when {
                                tempo.isDrop || rawAudio.beatStrength >= 0.78f -> {
                                    // Heavy drop or surprise slam: impactful 6.5..9.0dp
                                    (6.5f + rawAudio.beatStrength * 2.5f).coerceAtMost(9.0f)
                                }
                                risingHype -> {
                                    // Build-up / hyping up: progressive 3.5..5.5dp
                                    (3.5f + rawAudio.bass * 2.0f).coerceAtMost(5.5f)
                                }
                                isSteadyGroove -> {
                                    // Steady rhythmic groove: lighter, crisp 1.2..2.8dp
                                    (1.2f + rawAudio.bass * 1.6f).coerceAtMost(2.8f)
                                }
                                else -> {
                                    (1.8f + rawAudio.beatStrength * 3.0f).coerceAtMost(5.0f)
                                }
                            }
                            val shakeScale = if (settings.textShakeEnabled) {
                                settings.adaptiveMotionStrength * settings.textShakeStrength * 0.4f
                            } else {
                                0f
                            }
                            val hit = rawHit * shakeScale
                            val isHeavyDrop = tempo.isDrop || rawAudio.beatStrength >= 0.78f
                            if (hit > shakeImpulse) {
                                shakeImpulse = hit
                                if (isHeavyDrop && shakeScale > 0f) {
                                    dropWobbleSign = -dropWobbleSign
                                    dropWobbleImpulse = hit * 0.35f * dropWobbleSign
                                }
                            }
                            val rawPunch = if (isSteadyGroove) 0.012f else (0.016f + rawAudio.bass * 0.020f).coerceAtMost(0.036f)
                            val punch = rawPunch * shakeScale
                            if (punch > punchImpulse) punchImpulse = punch
                            if (shakeScale > 0f) {
                                onBeatKick?.invoke(
                                    hit,
                                    if (isHeavyDrop) dropWobbleImpulse else 0f,
                                    1f + punch
                                )
                            }
                        }
                        prevBass = rawAudio.bass
                        shakeImpulse *= kotlin.math.exp(-dt / 85f)
                        dropWobbleImpulse *= kotlin.math.exp(-dt / 85f)
                        punchImpulse *= kotlin.math.exp(-dt / 110f)
                        val glow = (rawAudio.mid * 0.6f + rawAudio.bass * 0.4f).coerceIn(0f, 1f)
                        onSongReactiveFrame?.invoke(
                            dropWobbleImpulse,
                            shakeImpulse,
                            1f + punchImpulse,
                            glow
                        )
                    } else {
                        shakeImpulse = 0f
                        dropWobbleImpulse = 0f
                        punchImpulse = 0f
                        onSongReactiveFrame?.invoke(0f, 0f, 1f, 0f)
                    }
                }
                invalidate()
            }

            // Freeze after 2.5s pause-dim completes until playback resumes
            if (!isPlaying && pausedAtMs > 0L && (now - pausedAtMs) >= 2_500L) {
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
        resolveAndTransitionPalette(immediate = !running)
        val needsAudio = settings.backgroundMode != VisualizerBackgroundMode.VINYL
        if (running && settings.audioReactive && isPlaying && needsAudio) {
            audioEngine.start()
        } else if (!settings.audioReactive || !isPlaying || !needsAudio) {
            audioEngine.stop()
        }
        configureActive()
        updateLoopState()
        invalidate()
    }

    fun onThemeChanged(theme: com.andsi.airlyrics.design.theme.ThemeState) {
        if (settings.colorMode == VisualizerColorMode.ALBUM && currentAlbumArt?.takeUnless { it.isRecycled } != null) {
            return
        }
        val next = VisualizerPalette.resolve(settings.colorMode, theme)
        transitionPaletteTo(next, immediate = !running)
    }

    fun setAlbumArt(bitmap: Bitmap?) {
        vinyl.setAlbumArt(bitmap)
        currentAlbumArt = bitmap
        if (settings.colorMode == VisualizerColorMode.ALBUM) {
            resolveAndTransitionPalette(immediate = !running)
        }
        if (settings.backgroundMode == VisualizerBackgroundMode.VINYL) {
            invalidate()
        }
    }

    private fun resolveAndTransitionPalette(immediate: Boolean) {
        paletteJob?.cancel()
        if (settings.colorMode == VisualizerColorMode.NOTHING) {
            transitionPaletteTo(VisualizerPalette.NOTHING, immediate = immediate)
            return
        }
        val art = currentAlbumArt?.takeUnless { it.isRecycled }
        if (art == null) {
            val fallback = VisualizerPalette.resolve(settings.colorMode, ThemeStateHolder.current())
            transitionPaletteTo(fallback, immediate = immediate)
            return
        }
        val snapshotArt = runCatching {
            val sw = if (art.config == Bitmap.Config.HARDWARE) art.copy(Bitmap.Config.ARGB_8888, false) else art
            if (sw == null || sw.isRecycled) null
            else if (maxOf(sw.width, sw.height) > 128) {
                val scale = 128f / maxOf(sw.width, sw.height)
                Bitmap.createScaledBitmap(sw, (sw.width * scale).toInt().coerceAtLeast(1), (sw.height * scale).toInt().coerceAtLeast(1), true)
            } else {
                sw.copy(Bitmap.Config.ARGB_8888, false)
            }
        }.getOrNull()
        paletteJob = paletteScope.launch {
            val extracted = withContext(Dispatchers.Default) {
                val target = snapshotArt?.takeUnless { it.isRecycled }
                if (target != null) AlbumColourEngine.computeVisualizerPalette(target)
                else VisualizerPalette.resolve(settings.colorMode, ThemeStateHolder.current())
            }
            if (snapshotArt != null && snapshotArt !== art && !snapshotArt.isRecycled) {
                snapshotArt.recycle()
            }
            if (currentAlbumArt === art && settings.colorMode == VisualizerColorMode.ALBUM) {
                transitionPaletteTo(extracted, immediate = immediate)
            }
        }
    }

    private fun transitionPaletteTo(next: VisualizerPalette, immediate: Boolean) {
        if (next == targetPalette && (immediate || palette == targetPalette)) return
        if (immediate || width <= 0 || height <= 0) {
            palette = next
            startPalette = next
            targetPalette = next
            paletteFadeElapsedMs = paletteFadeDurationMs
            activeVisualizer().setPalette(palette)
            invalidate()
            return
        }
        startPalette = palette
        targetPalette = next
        paletteFadeElapsedMs = 0L
    }

    private fun stepPaletteFade(dtMs: Long) {
        if (palette == targetPalette) return
        paletteFadeElapsedMs = (paletteFadeElapsedMs + dtMs).coerceAtMost(paletteFadeDurationMs)
        val t = (paletteFadeElapsedMs / paletteFadeDurationMs.toFloat()).coerceIn(0f, 1f)
        // Smoothstep easing for organic color melt
        val eased = t * t * (3f - 2f * t)
        palette = if (t >= 1f) targetPalette else VisualizerPalette.lerp(startPalette, targetPalette, eased)
        activeVisualizer().setPalette(palette)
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
        paletteJob?.cancel()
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

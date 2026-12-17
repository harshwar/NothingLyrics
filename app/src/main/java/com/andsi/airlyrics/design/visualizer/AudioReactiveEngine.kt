package com.andsi.airlyrics.design.visualizer

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.audiofx.Visualizer
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/**
 * C17-C21: On-device real-time FFT audio analyzer using Android Visualizer API.
 * - Never records, stores, or transmits audio.
 * - 32 log-spaced bands (20Hz-8kHz) with 3s decaying AGC and fast-attack/slow-decay smoothing.
 * - Spectral flux bass beat detection (mean + 1.5*stdDev, 250ms cooldown).
 * - Ring buffer for -200..+200ms audio delay alignment.
 * - Falls back to Calm Mode if silent for 2s, or Simulated if unavailable.
 */
internal class AudioReactiveEngine(private val context: Context) {

    enum class SourceStatus(val label: String) {
        OFF("OFF"),
        LIVE("LIVE AUDIO"),
        CALM("CALM"),
        SIMULATED("SIMULATED")
    }

    private var visualizer: Visualizer? = null
    private var running = false
    private val simulatedFallback = SimulatedAudioSource()

    @Volatile
    var status: SourceStatus = SourceStatus.OFF
        private set

    @Volatile
    var tempoSnapshot: AudioTempoSnapshot = AudioTempoSnapshot()
        private set

    @Volatile
    var measuredCaptureRateMhz: Int = 0
        private set

    @Volatile
    var measuredCaptureSize: Int = 0
        private set

    @Volatile
    var measuredFrameIntervalMs: Float = 0f
        private set

    private val tempoAnalyzer = AudioTempoAnalyzer()
    private val bpmPrefs by lazy {
        context.applicationContext.getSharedPreferences("track_bpm_cache", Context.MODE_PRIVATE)
    }
    private var currentTrackKey: String? = null
    private var lastFftCallbackMs: Long = 0L
    private var lastProbeLogMs: Long = 0L

    // 32 log-spaced bands & AGC state
    private val smoothedBands = FloatArray(32)
    private var agcPeak = 12f
    private var prevBassEnergy = 0f
    private val fluxWindow = FloatArray(45) // ~1s at ~45Hz
    private var fluxHead = 0
    private var fluxCount = 0
    private var lastBeatMs = 0L
    private var lastNonZeroMs = 0L

    // Ring buffer for audio delay (-200..+200ms)
    private class Snapshot(
        var timestampMs: Long = 0L,
        var level: Float = 0f,
        var bass: Float = 0f,
        var mid: Float = 0f,
        var treble: Float = 0f,
        var beat: Boolean = false,
        var beatStrength: Float = 0f,
        val spectrum: FloatArray = FloatArray(32)
    )

    private val ringSize = 24
    private val ring = Array(ringSize) { Snapshot() }
    private var ringHead = 0
    private val lock = Any()
    private val lifecycleLock = Any()
    private var pendingBeat = false
    private var pendingBeatStrength = 0f
    private val outputSpectrum = FloatArray(32)
    private val rawBands = FloatArray(32)

    fun hasPermission(): Boolean = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.RECORD_AUDIO
    ) == PackageManager.PERMISSION_GRANTED

    fun setTrackKey(trackKey: String?) {
        if (currentTrackKey == trackKey) return
        currentTrackKey = trackKey
        val cached = if (!trackKey.isNullOrBlank()) bpmPrefs.getFloat(trackKey, 0f) else 0f
        synchronized(lock) {
            tempoAnalyzer.reset(cached)
            tempoSnapshot = tempoAnalyzer.currentSnapshot()
        }
    }

    fun start(sessionId: Int = 0) = synchronized(lifecycleLock) {
        if (running) return
        if (!hasPermission()) {
            status = SourceStatus.SIMULATED
            return
        }
        var createdVisualizer: Visualizer? = null
        val created = runCatching {
            val v = Visualizer(sessionId)
            createdVisualizer = v
            val range = Visualizer.getCaptureSizeRange()
            val targetSize = 1024.coerceIn(range[0], range[1])
            v.captureSize = targetSize
            val rate = Visualizer.getMaxCaptureRate().coerceAtLeast(1000)
            measuredCaptureRateMhz = rate
            measuredCaptureSize = targetSize
            lastFftCallbackMs = 0L
            android.util.Log.d(
                "NothingAudioProbe",
                "Visualizer.start captureSize=$targetSize maxRateMhz=$rate (${rate / 1000f}Hz)"
            )
            v.setDataCaptureListener(object : Visualizer.OnDataCaptureListener {
                override fun onWaveFormDataCapture(v: Visualizer?, waveform: ByteArray?, samplingRate: Int) = Unit
                override fun onFftDataCapture(v: Visualizer?, fft: ByteArray?, samplingRate: Int) {
                    if (running && fft != null && fft.size >= 4) {
                        processFft(fft, samplingRate / 1000f)
                    }
                }
            }, rate, false, true)
            v.enabled = true
            v
        }.onFailure {
            runCatching { createdVisualizer?.setDataCaptureListener(null, 0, false, false) }
            runCatching { createdVisualizer?.enabled = false }
            runCatching { createdVisualizer?.release() }
        }.getOrNull()

        if (created != null) {
            visualizer = created
            running = true
            lastNonZeroMs = SystemClock.uptimeMillis()
            status = SourceStatus.LIVE
        } else {
            status = SourceStatus.SIMULATED
        }
    }

    fun stop() = synchronized(lifecycleLock) {
        running = false
        val v = visualizer
        visualizer = null
        if (v != null) {
            runCatching { v.setDataCaptureListener(null, 0, false, false) }
            runCatching { v.enabled = false }
            runCatching { v.release() }
        }
        status = SourceStatus.OFF
    }

    fun sample(dtMs: Long, energy: Float, delayMs: Int): AudioFeatures {
        val now = SystemClock.uptimeMillis()
        if (!running) {
            status = SourceStatus.SIMULATED
            return simulatedFallback.step(dtMs, energy)
        }

        if (now - lastNonZeroMs > 2000L) {
            status = SourceStatus.CALM
            return AudioFeatures(
                level = 0.08f,
                bass = 0.08f,
                mid = 0.08f,
                treble = 0.05f,
                beat = false,
                beatStrength = 0f,
                spectrum = AudioFeatures.EMPTY_SPECTRUM
            )
        }

        status = SourceStatus.LIVE
        val clampedDelay = delayMs.coerceIn(-200, 200)
        val targetTs = now - clampedDelay.coerceAtLeast(0)

        synchronized(lock) {
            val latest = ring[(ringHead - 1 + ringSize) % ringSize]
            val prev = ring[(ringHead - 2 + ringSize) % ringSize]
            var best = latest
            if (clampedDelay > 0) {
                var bestDiff = Long.MAX_VALUE
                for (s in ring) {
                    if (s.timestampMs <= 0L) continue
                    val diff = kotlin.math.abs(s.timestampMs - targetTs)
                    if (diff < bestDiff) {
                        bestDiff = diff
                        best = s
                    }
                }
            } else if (clampedDelay < 0 && prev.timestampMs > 0L) {
                // Negative delay: slight lead extrapolation bounded to [0, 1]
                val leadFrac = (-clampedDelay / 200f) * 0.35f
                for (i in 0 until 32) {
                    val v = latest.spectrum[i] + (latest.spectrum[i] - prev.spectrum[i]) * leadFrac
                    outputSpectrum[i] = v.coerceIn(0f, 1f)
                }
                val latchedBeat = pendingBeat
                val latchedStrength = pendingBeatStrength
                pendingBeat = false
                pendingBeatStrength = 0f
                return AudioFeatures(
                    level = (latest.level + (latest.level - prev.level) * leadFrac).coerceIn(0f, 1f),
                    bass = (latest.bass + (latest.bass - prev.bass) * leadFrac).coerceIn(0f, 1f),
                    mid = (latest.mid + (latest.mid - prev.mid) * leadFrac).coerceIn(0f, 1f),
                    treble = (latest.treble + (latest.treble - prev.treble) * leadFrac).coerceIn(0f, 1f),
                    beat = latest.beat || latchedBeat,
                    beatStrength = maxOf(latest.beatStrength, latchedStrength),
                    spectrum = outputSpectrum
                )
            }
            val latchedBeat = pendingBeat
            val latchedStrength = pendingBeatStrength
            pendingBeat = false
            pendingBeatStrength = 0f
            System.arraycopy(best.spectrum, 0, outputSpectrum, 0, 32)
            return AudioFeatures(
                level = best.level,
                bass = best.bass,
                mid = best.mid,
                treble = best.treble,
                beat = best.beat || latchedBeat,
                beatStrength = maxOf(best.beatStrength, latchedStrength),
                spectrum = outputSpectrum
            )
        }
    }

    private fun processFft(fft: ByteArray, sampleRateHz: Float) {
        val now = SystemClock.uptimeMillis()
        if (lastFftCallbackMs > 0L) {
            val interval = (now - lastFftCallbackMs).toFloat()
            measuredFrameIntervalMs = if (measuredFrameIntervalMs <= 0f) interval
            else measuredFrameIntervalMs * 0.85f + interval * 0.15f
        }
        lastFftCallbackMs = now
        if (now - lastProbeLogMs >= 2000L) {
            lastProbeLogMs = now
            android.util.Log.d(
                "NothingAudioProbe",
                String.format(
                    java.util.Locale.US,
                    "rateMhz=%d size=%d srHz=%.0f avgIntervalMs=%.1f",
                    measuredCaptureRateMhz, measuredCaptureSize, sampleRateHz, measuredFrameIntervalMs
                )
            )
        }
        val bins = fft.size / 2
        val nyquist = (sampleRateHz / 2f).coerceAtLeast(8000f)
        val minFreq = 20f
        val maxFreq = 8000f.coerceAtMost(nyquist)
        val logRatio = ln((maxFreq / minFreq).toDouble()).toFloat()

        var framePeak = 0.001f
        synchronized(lock) {
            rawBands.fill(0f)
            for (b in 0 until 32) {
                val fLow = minFreq * kotlin.math.exp((logRatio * b / 32f).toDouble()).toFloat()
                val fHigh = minFreq * kotlin.math.exp((logRatio * (b + 1) / 32f).toDouble()).toFloat()
                val binLow = ((fLow / nyquist) * bins).toInt().coerceIn(1, bins - 1)
                val binHigh = ((fHigh / nyquist) * bins).toInt().coerceIn(binLow, bins - 1)
                var sum = 0f
                var cnt = 0
                for (k in binLow..binHigh) {
                    val re = fft[2 * k].toFloat()
                    val im = fft[2 * k + 1].toFloat()
                    sum += hypot(re, im)
                    cnt++
                }
                val mag = if (cnt > 0) sum / cnt else 0f
                rawBands[b] = mag
                if (mag > framePeak) framePeak = mag
            }

            // Faster decaying AGC so drops don't compress quiet verses
            agcPeak = max(framePeak, agcPeak * 0.975f).coerceAtLeast(8f)

            var rawBassSum = 0f
            var bassSum = 0f
            var midSum = 0f
            var trebleSum = 0f
            for (b in 0 until 32) {
                val norm = (rawBands[b] / agcPeak).coerceIn(0f, 1f)
                val coeff = if (norm > smoothedBands[b]) 0.82f else 0.16f
                smoothedBands[b] += (norm - smoothedBands[b]) * coeff
                when {
                    b < 10 -> {
                        rawBassSum += norm
                        bassSum += smoothedBands[b]   // ~20-150 Hz
                    }
                    b < 24 -> midSum += smoothedBands[b]    // ~150Hz-2kHz
                    else -> trebleSum += smoothedBands[b]   // ~2-8kHz
                }
            }

            val rawBass = (rawBassSum / 10f).coerceIn(0f, 1f)
            val bass = (bassSum / 10f).coerceIn(0f, 1f)
            val mid = (midSum / 14f).coerceIn(0f, 1f)
            val treble = (trebleSum / 8f).coerceIn(0f, 1f)
            val level = (bass * 0.55f + mid * 0.3f + treble * 0.15f).coerceIn(0f, 1f)
            if (level > 0.02f) {
                lastNonZeroMs = now
            }

            // Un-smeared raw bass flux beat detection
            val flux = max(0f, rawBass - prevBassEnergy)
            prevBassEnergy = rawBass
            fluxWindow[fluxHead] = flux
            fluxHead = (fluxHead + 1) % fluxWindow.size
            if (fluxCount < fluxWindow.size) fluxCount++

            var mean = 0f
            for (i in 0 until fluxCount) mean += fluxWindow[i]
            mean /= fluxCount.coerceAtLeast(1)
            var varSum = 0f
            for (i in 0 until fluxCount) {
                val d = fluxWindow[i] - mean
                varSum += d * d
            }
            val stdDev = sqrt(varSum / fluxCount.coerceAtLeast(1))
            val threshold = mean + 1.35f * stdDev
            val isBeat = flux > threshold && flux > 0.025f && (now - lastBeatMs) >= 160L
            val beatStr = if (isBeat) (flux * 3.5f).coerceIn(0.3f, 1f) else 0f
            if (isBeat) {
                lastBeatMs = now
                pendingBeat = true
                if (beatStr > pendingBeatStrength) pendingBeatStrength = beatStr
            }

            var lowBand = 0f
            var midBand = 0f
            var highBand = 0f
            for (b in 0 until 32) {
                val v = rawBands[b] / agcPeak
                when {
                    b <= 8 -> lowBand += v    // ~20-120 Hz
                    b in 13..24 -> midBand += v // ~250-2500 Hz
                    b >= 28 -> highBand += v  // ~4-8 kHz
                }
            }
            val snap = tempoAnalyzer.processBands(lowBand / 9f, midBand / 12f, highBand / 4f, now)
            tempoSnapshot = snap
            val key = currentTrackKey
            if (snap.locked && !key.isNullOrBlank() && snap.confidence >= AudioTempoAnalyzer.CONFIDENCE_THRESHOLD) {
                val prevCached = bpmPrefs.getFloat(key, 0f)
                if (kotlin.math.abs(prevCached - snap.bpm) > 0.5f) {
                    bpmPrefs.edit().putFloat(key, snap.bpm).apply()
                }
            }

            val slot = ring[ringHead]
            slot.timestampMs = now
            slot.level = level
            slot.bass = bass
            slot.mid = mid
            slot.treble = treble
            slot.beat = isBeat
            slot.beatStrength = if (isBeat) (flux * 3f).coerceIn(0.3f, 1f) else 0f
            System.arraycopy(smoothedBands, 0, slot.spectrum, 0, 32)
            ringHead = (ringHead + 1) % ringSize
        }
    }
}

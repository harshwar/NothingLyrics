package com.andsi.airlyrics.design.visualizer

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

data class AudioTempoSnapshot(
    val bpm: Float = 0f,
    val rawBpm: Float = 0f,
    val confidence: Float = 0f,
    val beatPhase: Float = 0f,
    val percussiveness: Float = 0f,
    val onsetStrength: Float = 0f,
    val locked: Boolean = false,
    val energyRatio: Float = 1f,
    val isDrop: Boolean = false,
    val isBreakdown: Boolean = false,
    val dynamicEnergyScale: Float = 1f
)

/**
 * Pure Kotlin, Android-free tempo & beat-phase estimator for Stage 2.
 *
 * - Builds a 3-band onset envelope (low 20..120Hz, mid 250..2500Hz, high 4..8kHz)
 *   using half-wave rectified log-spectral flux.
 * - Resamples onto a uniform 50 Hz (20 ms) grid over a 7.0 s rolling window.
 * - Estimates BPM (60..180 BPM) via autocorrelation with a ~110 BPM prior,
 *   parabolic sub-sample peak interpolation, and double/half-tempo octave check.
 * - Maintains beatPhase [0..1) via a simple PLL nudged by detected onsets.
 * - Applies 4% / 3 s hysteresis with confidence >= 0.6 before switching locked BPM.
 */
class AudioTempoAnalyzer(
    initialCachedBpm: Float = 0f
) {
    companion object {
        const val GRID_HZ = 50f
        const val GRID_STEP_MS = 20L
        const val WINDOW_SECONDS = 7.0f
        const val WINDOW_SIZE = 350 // 7.0s * 50Hz
        const val MIN_BPM = 60f
        const val MAX_BPM = 180f
        const val PRIOR_BPM = 110f
        const val CONFIDENCE_THRESHOLD = 0.6f
        const val HYSTERESIS_REL_DIFF = 0.04f
        const val HYSTERESIS_HOLD_MS = 3000L
        const val DROP_RATIO_THRESHOLD = 1.4f
        const val BREAKDOWN_RATIO_THRESHOLD = 0.6f

        /**
         * Pure Kotlin radix-2 Cooley-Tukey FFT magnitude spectrum for PCM sample frames.
         * Used in JVM unit tests and raw-PCM paths without Android dependencies.
         */
        fun computePcmBandEnergies(samples: FloatArray, sampleRateHz: Int): FloatArray {
            val n = Integer.highestOneBit(samples.size).coerceAtLeast(64)
            val re = FloatArray(n)
            val im = FloatArray(n)
            val sampleLimit = minOf(n, samples.size)
            for (i in 0 until sampleLimit) {
                // Hann window
                val w = 0.5f * (1f - cos((2.0 * PI * i) / (n - 1)).toFloat())
                re[i] = samples[i] * w
            }
            fftInPlace(re, im)

            var low = 0f
            var mid = 0f
            var high = 0f
            var lowCount = 0
            var midCount = 0
            var highCount = 0
            val half = n / 2
            for (k in 1 until half) {
                val freq = (k.toFloat() * sampleRateHz) / n
                val mag = sqrt(re[k] * re[k] + im[k] * im[k]) / n
                when {
                    freq in 20f..120f -> { low += mag; lowCount++ }
                    freq in 250f..2500f -> { mid += mag; midCount++ }
                    freq in 4000f..8000f -> { high += mag; highCount++ }
                }
            }
            return floatArrayOf(
                if (lowCount > 0) low / lowCount else 0f,
                if (midCount > 0) mid / midCount else 0f,
                if (highCount > 0) high / highCount else 0f
            )
        }

        private fun fftInPlace(re: FloatArray, im: FloatArray) {
            val n = re.size
            var j = 0
            for (i in 1 until n) {
                var bit = n shr 1
                while (j and bit != 0) {
                    j = j xor bit
                    bit = bit shr 1
                }
                j = j xor bit
                if (i < j) {
                    val tr = re[i]; re[i] = re[j]; re[j] = tr
                    val ti = im[i]; im[i] = im[j]; im[j] = ti
                }
            }
            var len = 2
            while (len <= n) {
                val ang = -2.0 * PI / len
                val wLenRe = cos(ang).toFloat()
                val wLenIm = sin(ang).toFloat()
                var i = 0
                while (i < n) {
                    var wRe = 1f
                    var wIm = 0f
                    val half = len shr 1
                    for (k in 0 until half) {
                        val uRe = re[i + k]
                        val uIm = im[i + k]
                        val vRe = re[i + k + half] * wRe - im[i + k + half] * wIm
                        val vIm = re[i + k + half] * wIm + im[i + k + half] * wRe
                        re[i + k] = uRe + vRe
                        im[i + k] = uIm + vIm
                        re[i + k + half] = uRe - vRe
                        im[i + k + half] = uIm - vIm
                        val nextWRe = wRe * wLenRe - wIm * wLenIm
                        wIm = wRe * wLenIm + wIm * wLenRe
                        wRe = nextWRe
                    }
                    i += len
                }
                len = len shl 1
            }
        }
    }

    private var prevLogLow = 0f
    private var prevLogMid = 0f
    private var prevLogHigh = 0f
    private var hasPrev = false

    private val envelope = FloatArray(WINDOW_SIZE)
    private var envHead = 0
    private var envCount = 0
    private var lastGridTimeMs = -1L
    private var lastEstimateTimeMs = -1L

    private var lockedBpm = initialCachedBpm.takeIf { it in MIN_BPM..MAX_BPM } ?: 0f
    private var candidateBpm = 0f
    private var candidateSinceMs = -1L
    private var rawBpm = lockedBpm
    private var confidence = if (lockedBpm > 0f) 0.65f else 0f
    private var beatPhase = 0f
    private var lastPhaseTimeMs = -1L
    private var lastOnsetStrength = 0f
    private var percussiveness = 0f
    private var shortEnergyEma = 0f
    private var longEnergyEma = 0f
    private var lastEnergyTimeMs = -1L
    private var energyRatio = 1f
    private var dynamicEnergyScale = 1f

    private val acfWork = FloatArray(60)
    private val lagScores = FloatArray(60)
    private val smoothedEnv = FloatArray(WINDOW_SIZE)

    fun reset(cachedBpm: Float = 0f) {
        prevLogLow = 0f
        prevLogMid = 0f
        prevLogHigh = 0f
        hasPrev = false
        envelope.fill(0f)
        envHead = 0
        envCount = 0
        lastGridTimeMs = -1L
        lastEstimateTimeMs = -1L
        lockedBpm = cachedBpm.takeIf { it in MIN_BPM..MAX_BPM } ?: 0f
        candidateBpm = 0f
        candidateSinceMs = -1L
        rawBpm = lockedBpm
        confidence = if (lockedBpm > 0f) 0.65f else 0f
        beatPhase = 0f
        lastPhaseTimeMs = -1L
        lastOnsetStrength = 0f
        percussiveness = 0f
        shortEnergyEma = 0f
        longEnergyEma = 0f
        lastEnergyTimeMs = -1L
        energyRatio = 1f
        dynamicEnergyScale = 1f
    }

    /**
     * Feed 3-band linear energies (low 20..120Hz, mid 250..2500Hz, high 4..8kHz)
     * at [timestampMs]. Call this from live Visualizer/PCM or unit tests.
     */
    fun processBands(lowEnergy: Float, midEnergy: Float, highEnergy: Float, timestampMs: Long): AudioTempoSnapshot {
        val logLow = ln(1f + 40f * max(0f, lowEnergy))
        val logMid = ln(1f + 40f * max(0f, midEnergy))
        val logHigh = ln(1f + 40f * max(0f, highEnergy))

        val osf = if (!hasPrev) {
            hasPrev = true
            0f
        } else {
            val fLow = max(0f, logLow - prevLogLow)
            val fMid = max(0f, logMid - prevLogMid)
            val fHigh = max(0f, logHigh - prevLogHigh)
            0.50f * fLow + 0.30f * fMid + 0.20f * fHigh
        }
        prevLogLow = logLow
        prevLogMid = logMid
        prevLogHigh = logHigh
        lastOnsetStrength = osf

        // Stage 4: 0.5s vs 8.0s linear energy ratio for drop (>1.4) and breakdown (<0.6) detection
        val instantEnergy = 0.50f * max(0f, lowEnergy) + 0.30f * max(0f, midEnergy) + 0.20f * max(0f, highEnergy)
        if (lastEnergyTimeMs < 0L) {
            lastEnergyTimeMs = timestampMs
            shortEnergyEma = instantEnergy
            longEnergyEma = instantEnergy
            energyRatio = 1f
            dynamicEnergyScale = 1f
        } else {
            val dtSec = ((timestampMs - lastEnergyTimeMs).coerceIn(1L, 500L)) / 1000f
            lastEnergyTimeMs = timestampMs
            val alphaShort = 1f - exp(-dtSec / 0.5f)
            val alphaLong = 1f - exp(-dtSec / 8.0f)
            shortEnergyEma += (instantEnergy - shortEnergyEma) * alphaShort
            longEnergyEma += (instantEnergy - longEnergyEma) * alphaLong
            energyRatio = if (longEnergyEma > 0.02f) {
                (shortEnergyEma / longEnergyEma).coerceIn(0.25f, 3.0f)
            } else 1f
            val targetScale = when {
                energyRatio > DROP_RATIO_THRESHOLD -> 1.40f
                energyRatio < BREAKDOWN_RATIO_THRESHOLD -> 0.65f
                else -> (0.65f + ((energyRatio - BREAKDOWN_RATIO_THRESHOLD) /
                    (DROP_RATIO_THRESHOLD - BREAKDOWN_RATIO_THRESHOLD)) * 0.75f).coerceIn(0.65f, 1.40f)
            }
            val scaleAlpha = 1f - exp(-dtSec / 0.35f)
            dynamicEnergyScale += (targetScale - dynamicEnergyScale) * scaleAlpha
        }

        // Advance uniform 50 Hz (20 ms) grid accurately at any input frame rate
        if (lastGridTimeMs < 0L) {
            lastGridTimeMs = timestampMs
            pushEnvelope(osf)
        } else {
            val elapsed = (timestampMs - lastGridTimeMs).coerceIn(0L, 1000L)
            if (elapsed < GRID_STEP_MS) {
                val curIdx = (envHead - 1 + WINDOW_SIZE) % WINDOW_SIZE
                if (osf > envelope[curIdx]) envelope[curIdx] = osf
            } else {
                val steps = (elapsed / GRID_STEP_MS).toInt()
                for (s in 0 until steps) {
                    pushEnvelope(if (s == 0) osf else 0f)
                }
                lastGridTimeMs += steps * GRID_STEP_MS
            }
        }

        // Advance beatPhase PLL
        if (lastPhaseTimeMs < 0L) {
            lastPhaseTimeMs = timestampMs
        } else {
            val dtSec = ((timestampMs - lastPhaseTimeMs).coerceIn(0L, 250L)) / 1000f
            lastPhaseTimeMs = timestampMs
            val activeBpm = if (lockedBpm > 0f) lockedBpm else rawBpm
            if (activeBpm in MIN_BPM..MAX_BPM) {
                beatPhase = (beatPhase + dtSec * (activeBpm / 60f)) % 1f
                if (isStrongOnset(osf)) {
                    // Nudge phase toward 0 (downbeat) smoothly
                    val err = if (beatPhase > 0.5f) 1f - beatPhase else -beatPhase
                    beatPhase = (beatPhase + err * 0.22f + 1f) % 1f
                }
            }
        }

        // Re-estimate BPM every 200 ms while locking, then relax to 500 ms once confidently locked
        val estimateIntervalMs = if (lockedBpm > 0f && confidence >= 0.75f) 500L else 200L
        if (envCount >= 125 && (lastEstimateTimeMs < 0L || timestampMs - lastEstimateTimeMs >= estimateIntervalMs)) {
            lastEstimateTimeMs = timestampMs
            estimateTempo(timestampMs)
        }

        return currentSnapshot()
    }

    fun processPcmFrame(samples: FloatArray, sampleRateHz: Int, timestampMs: Long): AudioTempoSnapshot {
        val bands = computePcmBandEnergies(samples, sampleRateHz)
        return processBands(bands[0], bands[1], bands[2], timestampMs)
    }

    fun currentSnapshot(): AudioTempoSnapshot {
        val activeBpm = if (lockedBpm > 0f) lockedBpm else rawBpm
        return AudioTempoSnapshot(
            bpm = activeBpm,
            rawBpm = rawBpm,
            confidence = confidence,
            beatPhase = beatPhase,
            percussiveness = percussiveness,
            onsetStrength = lastOnsetStrength,
            locked = lockedBpm > 0f && confidence >= CONFIDENCE_THRESHOLD,
            energyRatio = energyRatio,
            isDrop = energyRatio > DROP_RATIO_THRESHOLD,
            isBreakdown = energyRatio < BREAKDOWN_RATIO_THRESHOLD,
            dynamicEnergyScale = dynamicEnergyScale
        )
    }

    private fun pushEnvelope(v: Float) {
        envelope[envHead] = v
        envHead = (envHead + 1) % WINDOW_SIZE
        if (envCount < WINDOW_SIZE) envCount++
    }

    private fun isStrongOnset(osf: Float): Boolean {
        if (envCount < 25) return false
        var sum = 0f
        var sumSq = 0f
        val n = envCount.coerceAtMost(75)
        for (i in 0 until n) {
            val idx = (envHead - 1 - i + WINDOW_SIZE) % WINDOW_SIZE
            val x = envelope[idx]
            sum += x
            sumSq += x * x
        }
        val mean = sum / n
        val variance = max(0f, sumSq / n - mean * mean)
        val std = sqrt(variance)
        return osf > mean + 1.5f * std && osf > 0.04f
    }

    private fun estimateTempo(timestampMs: Long) {
        val n = envCount
        // Smooth onset envelope with [0.25, 0.5, 0.25] so ±1 grid-step jitter doesn't miss narrow impulses
        var mean = 0f
        var sumSq = 0f
        var peakCount = 0
        for (i in 0 until n) {
            val prev = envelope[(envHead - n + (i - 1).coerceAtLeast(0) + WINDOW_SIZE) % WINDOW_SIZE]
            val cur = envelope[(envHead - n + i + WINDOW_SIZE) % WINDOW_SIZE]
            val next = envelope[(envHead - n + (i + 1).coerceAtMost(n - 1) + WINDOW_SIZE) % WINDOW_SIZE]
            val s = 0.25f * prev + 0.5f * cur + 0.25f * next
            smoothedEnv[i] = s
            mean += s
            sumSq += s * s
        }
        mean /= n
        val variance = max(0f, sumSq / n - mean * mean)

        // Percussiveness from onset density + onset-strength variance (no crest factor)
        for (i in 1 until n - 1) {
            val prev = smoothedEnv[i - 1]
            val cur = smoothedEnv[i]
            val next = smoothedEnv[i + 1]
            if (cur > prev && cur >= next && cur > mean * 1.4f && cur > 0.015f) {
                peakCount++
            }
        }
        val onsetDensity = peakCount / (n / GRID_HZ) // peaks/sec
        percussiveness = (0.55f * (onsetDensity / 6f).coerceIn(0f, 1f) +
            0.45f * (sqrt(variance) / 0.12f).coerceIn(0f, 1f)).coerceIn(0f, 1f)

        if (variance < 1e-6f) {
            confidence = 0f
            return
        }

        val minLag = 16 // ~187.5 BPM
        val maxLag = 52 // ~57.7 BPM

        var normDenom = 0f
        for (i in 0 until n) {
            val d = smoothedEnv[i] - mean
            normDenom += d * d
        }
        if (normDenom <= 1e-6f) {
            confidence = 0f
            return
        }

        var bestLag = minLag
        var bestScore = Float.NEGATIVE_INFINITY
        var bestRawCorr = 0f
        val rawCorrList = FloatArray(maxLag + 1)

        for (lag in minLag..maxLag) {
            var acf = 0f
            val count = n - lag
            for (i in 0 until count) {
                val x1 = smoothedEnv[i] - mean
                val x2 = smoothedEnv[i + lag] - mean
                acf += x1 * x2
            }
            val rawCorr = (acf / normDenom).coerceAtLeast(0f)
            rawCorrList[lag] = rawCorr
            acfWork[lag] = rawCorr

            val bpmAtLag = (60f * GRID_HZ) / lag
            val prior = exp(-0.5 * ((bpmAtLag - PRIOR_BPM) / 42.0) * ((bpmAtLag - PRIOR_BPM) / 42.0)).toFloat()
            val score = rawCorr * (0.75f + 0.25f * prior)
            lagScores[lag] = score
            if (score > bestScore && bpmAtLag in MIN_BPM..MAX_BPM) {
                bestScore = score
                bestLag = lag
                bestRawCorr = rawCorr
            }
        }

        // Parabolic sub-sample peak interpolation
        val refinedLag = if (bestLag in (minLag + 1) until maxLag) {
            val y0 = lagScores[bestLag - 1]
            val y1 = lagScores[bestLag]
            val y2 = lagScores[bestLag + 1]
            val denom = 2f * (y0 - 2f * y1 + y2)
            if (kotlin.math.abs(denom) > 1e-6f) {
                val delta = ((y0 - y2) / denom).coerceIn(-0.5f, 0.5f)
                bestLag + delta
            } else bestLag.toFloat()
        } else bestLag.toFloat()

        var estBpm = ((60f * GRID_HZ) / refinedLag).coerceIn(MIN_BPM, MAX_BPM)

        // Octave check using double-tempo neighborhood peak
        if (estBpm < 95f) {
            val center = (refinedLag / 2f).toInt()
            var doublePeak = 0f
            var bestDoubleLag = center
            for (dl in (center - 1)..(center + 1)) {
                if (dl in minLag..maxLag && rawCorrList[dl] > doublePeak) {
                    doublePeak = rawCorrList[dl]
                    bestDoubleLag = dl
                }
            }
            if (doublePeak >= 0.55f * bestRawCorr) {
                val refinedDouble = if (bestDoubleLag in (minLag + 1) until maxLag) {
                    val y0 = rawCorrList[bestDoubleLag - 1]
                    val y1 = rawCorrList[bestDoubleLag]
                    val y2 = rawCorrList[bestDoubleLag + 1]
                    val denom = 2f * (y0 - 2f * y1 + y2)
                    if (kotlin.math.abs(denom) > 1e-6f) {
                        bestDoubleLag + ((y0 - y2) / denom).coerceIn(-0.5f, 0.5f)
                    } else bestDoubleLag.toFloat()
                } else bestDoubleLag.toFloat()
                estBpm = ((60f * GRID_HZ) / refinedDouble).coerceIn(MIN_BPM, MAX_BPM)
            }
        }

        // Confidence from peak prominence over median lag correlation
        val sortedCorrs = (minLag..maxLag).map { rawCorrList[it] }.sorted()
        val medianCorr = sortedCorrs[sortedCorrs.size / 2]
        val prominence = if (bestRawCorr > 1e-4f) ((bestRawCorr - medianCorr) / bestRawCorr).coerceIn(0f, 1f) else 0f
        confidence = (prominence * 1.15f).coerceIn(0f, 1f)
        rawBpm = estBpm

        // 4% / 3s hysteresis
        if (lockedBpm <= 0f) {
            if (confidence >= CONFIDENCE_THRESHOLD) {
                lockedBpm = estBpm
                candidateBpm = 0f
                candidateSinceMs = -1L
            }
        } else {
            val relDiff = kotlin.math.abs(estBpm - lockedBpm) / lockedBpm
            if (relDiff > HYSTERESIS_REL_DIFF && confidence >= CONFIDENCE_THRESHOLD) {
                if (candidateBpm <= 0f || kotlin.math.abs(estBpm - candidateBpm) / candidateBpm > HYSTERESIS_REL_DIFF) {
                    candidateBpm = estBpm
                    candidateSinceMs = timestampMs
                } else if (timestampMs - candidateSinceMs >= HYSTERESIS_HOLD_MS) {
                    lockedBpm = estBpm
                    candidateBpm = 0f
                    candidateSinceMs = -1L
                }
            } else {
                candidateBpm = 0f
                candidateSinceMs = -1L
            }
        }
    }
}

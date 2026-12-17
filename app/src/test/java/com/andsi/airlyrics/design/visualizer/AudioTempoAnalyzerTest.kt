package com.andsi.airlyrics.design.visualizer

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

class AudioTempoAnalyzerTest {

    private fun runSyntheticPcm(
        durationSec: Float,
        sampleRate: Int = 44100,
        generator: (tSec: Float) -> Float
    ): AudioTempoSnapshot {
        val analyzer = AudioTempoAnalyzer()
        val frameSize = 1024
        val hopSize = 512
        val frame = FloatArray(frameSize)
        val totalSamples = (durationSec * sampleRate).toInt()
        var pos = 0
        var snap = AudioTempoSnapshot()
        while (pos + frameSize <= totalSamples) {
            for (i in 0 until frameSize) {
                frame[i] = generator((pos + i) / sampleRate.toFloat())
            }
            val tsMs = (pos * 1000L) / sampleRate
            snap = analyzer.processPcmFrame(frame, sampleRate, tsMs)
            pos += hopSize
        }
        return snap
    }

    private fun clickTrackSample(tSec: Float, bpm: Float, gain: Float = 0.8f): Float {
        val period = 60f / bpm
        val phaseSec = tSec % period
        return if (phaseSec < 0.025f) {
            gain * exp(-phaseSec * 140f) * sin(2.0 * PI * 900.0 * phaseSec).toFloat()
        } else 0f
    }

    @Test
    fun clickTracks70To170BpmWithin4Percent() {
        for (target in listOf(70f, 90f, 120f, 140f, 170f)) {
            val snap = runSyntheticPcm(10f) { t -> clickTrackSample(t, target) }
            val errPct = abs(snap.bpm - target) / target * 100f
            assertTrue("Target $target BPM -> got ${snap.bpm} (err=${errPct}%)", errPct <= 4.0f)
        }
    }

    @Test
    fun quietAndNoisyDrumLoopWithin4Percent() {
        val rng = Random(42)
        val target = 116f
        val period = 60f / target
        val snap = runSyntheticPcm(10f) { t ->
            val beatPos = (t % period) / period
            val kick = if (beatPos < 0.1f) 0.06f * exp(-beatPos * 35f) * sin(2 * PI * 65.0 * t).toFloat() else 0f
            val hat = if ((beatPos * 2f) % 1f < 0.05f) 0.02f * (rng.nextFloat() * 2f - 1f) else 0f
            val noise = 0.008f * (rng.nextFloat() * 2f - 1f)
            kick + hat + noise
        }
        val errPct = abs(snap.bpm - target) / target * 100f
        assertTrue("Quiet+noisy $target BPM -> got ${snap.bpm} (err=${errPct}%)", errPct <= 4.0f)
    }
}

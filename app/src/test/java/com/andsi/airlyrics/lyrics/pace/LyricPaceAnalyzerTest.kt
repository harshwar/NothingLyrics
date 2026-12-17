package com.andsi.airlyrics.lyrics.pace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class LyricPaceAnalyzerTest {

    private fun buildFixedIntervalLrc(intervalMs: Long, lineText: String, count: Int = 12): String {
        return (0 until count).joinToString("\n") { i ->
            val t = i * intervalMs
            val min = t / 60_000L
            val sec = (t % 60_000L) / 1000L
            val centis = (t % 1000L) / 10L
            "[%02d:%02d.%02d]%s".format(min, sec, centis, lineText)
        }
    }

    @Test
    fun fixedIntervalsRankFastAboveSlow() {
        val fastAnalyzer = LyricPaceAnalyzer().apply {
            setLyrics(LyricPaceAnalyzer.parseLrcToPaceLines(buildFixedIntervalLrc(1000L, "Moving fast through the night")))
        }
        val midAnalyzer = LyricPaceAnalyzer().apply {
            setLyrics(LyricPaceAnalyzer.parseLrcToPaceLines(buildFixedIntervalLrc(2000L, "Moving steady through the night")))
        }
        val slowAnalyzer = LyricPaceAnalyzer().apply {
            setLyrics(LyricPaceAnalyzer.parseLrcToPaceLines(buildFixedIntervalLrc(5000L, "Slowly drifting away")))
        }

        val fastPace = fastAnalyzer.step(6_000L, 100L).paceFactor
        val midPace = midAnalyzer.step(10_000L, 100L).paceFactor
        val slowPace = slowAnalyzer.step(20_000L, 100L).paceFactor

        assertTrue("Expected fast ($fastPace) > mid ($midPace)", fastPace > midPace)
        assertTrue("Expected mid ($midPace) > slow ($slowPace)", midPace > slowPace)
    }

    @Test
    fun rapStyle14WordsEvery3SecondsScoresHigh() {
        val rapLine = "Every single word is coming faster than the beat can drop inside the room"
        val slowLine = "Hold on now"
        val rapAnalyzer = LyricPaceAnalyzer().apply {
            setLyrics(LyricPaceAnalyzer.parseLrcToPaceLines(buildFixedIntervalLrc(3000L, rapLine)))
        }
        val slowAnalyzer = LyricPaceAnalyzer().apply {
            setLyrics(LyricPaceAnalyzer.parseLrcToPaceLines(buildFixedIntervalLrc(3000L, slowLine)))
        }

        val rapPace = rapAnalyzer.step(12_000L, 100L).paceFactor
        val slowPace = slowAnalyzer.step(12_000L, 100L).paceFactor

        assertTrue("Expected rap 14-word line ($rapPace) > 0.65", rapPace > 0.65f)
        assertTrue("Expected rap ($rapPace) >> sparse ($slowPace)", rapPace - slowPace > 0.25f)
    }

    @Test
    fun adLibsAndLongInstrumentalGapsDoNotCorruptPace() {
        val lrc = """
            [00:00.00]Walking down the boulevard under city lights
            [00:02.00]Every shadow dancing on the wet pavement tonight
            [00:04.00]Yeah
            [00:04.50]Oh
            [00:05.00]Heart is beating faster as we run through the rain
            [00:35.00]Instrumental break ends and the chorus hits again
            [00:37.00]Singing out loud until the morning sun arrives
        """.trimIndent()

        val analyzer = LyricPaceAnalyzer().apply {
            setLyrics(LyricPaceAnalyzer.parseLrcToPaceLines(lrc))
        }
        val initial = analyzer.currentSnapshot().paceFactor
        var pos = 0L
        var maxJumpPerSec = 0f
        var prev = initial
        while (pos <= 40_000L) {
            val dt = 250L
            val next = analyzer.step(pos, dt).paceFactor
            val jumpPerSec = abs(next - prev) / (dt / 1000f)
            if (jumpPerSec > maxJumpPerSec) maxJumpPerSec = jumpPerSec
            prev = next
            pos += dt
        }
        assertTrue("Expected paceFactor to stay above 0.45 despite gap/ad-libs, got $prev", prev > 0.45f)
        assertTrue("Expected max jump <= 0.1/s, got $maxJumpPerSec", maxJumpPerSec <= 0.101f)
    }

    @Test
    fun cjkScriptNormalizationMatchesDenseVocals() {
        val cjkNorm = LyricPaceAnalyzer.scriptNormalizedCharCount("君の声が聞こえる夜")
        assertTrue("Expected CJK normalized count >= 18f, got $cjkNorm", cjkNorm >= 18f)
    }

    @Test
    fun motionScalingRespectsClampsStrengthAndReducedMotion() {
        val (rmDur, rmDist) = LyricPaceAnalyzer.computeMotionScaling(1f, adaptiveEnabled = true, strength = 1f, reducedMotionActive = true)
        assertEquals(0f, rmDur, 0.001f)
        assertEquals(0f, rmDist, 0.001f)

        val (offDur, offDist) = LyricPaceAnalyzer.computeMotionScaling(1f, adaptiveEnabled = false, strength = 1f, reducedMotionActive = false)
        assertEquals(1f, offDur, 0.001f)
        assertEquals(1f, offDist, 0.001f)

        val (fastDur, fastDist) = LyricPaceAnalyzer.computeMotionScaling(1f, adaptiveEnabled = true, strength = 1f, reducedMotionActive = false)
        assertEquals(0.5f, fastDur, 0.001f)
        assertEquals(0.5f, fastDist, 0.001f)

        val (slowDur, slowDist) = LyricPaceAnalyzer.computeMotionScaling(0f, adaptiveEnabled = true, strength = 1f, reducedMotionActive = false)
        assertEquals(1.4f, slowDur, 0.001f)
        assertTrue(slowDist in 0.5f..1.4f)
    }

    @Test
    fun adaptiveMotionBlenderFollowsStage3Rules() {
        // Confidence < 0.6 ignores audio BPM
        assertEquals(0.25f, AdaptiveMotionBlender.blendPace(0.25f, 180f, 0.59f), 0.001f)
        // Confidence >= 0.6 blends 70% lyric + 30% audio
        assertEquals(0.7f * 0.2f + 0.3f * 1.0f, AdaptiveMotionBlender.blendPace(0.2f, 180f, 0.8f), 0.001f)

        // Pulse period locks to 60000/BPM halved/doubled into [500, 1400] ms
        assertEquals(500L, AdaptiveMotionBlender.computeInterludePulsePeriodMs(0.5f, 120f, 0.9f, true, 1f))
        assertEquals(667L, AdaptiveMotionBlender.computeInterludePulsePeriodMs(0.5f, 180f, 0.9f, true, 1f))
        // Visualizer speed scale in [0.7, 1.4]
        assertEquals(0.7f, AdaptiveMotionBlender.computeVisualizerSpeedScale(0f, true, 1f, false), 0.001f)
        assertEquals(1.4f, AdaptiveMotionBlender.computeVisualizerSpeedScale(1f, true, 1f, false), 0.001f)
    }
}

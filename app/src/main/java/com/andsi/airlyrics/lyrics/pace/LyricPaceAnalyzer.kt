package com.andsi.airlyrics.lyrics.pace

import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * Pure Kotlin, Android-free lyric pace analyzer for Stage 1.
 *
 * Computes a smoothed [paceFactor] in [0f, 1f] (0 = slow ballad, 1 = fast rap/uptempo)
 * from three signals, renormalizing weights when a signal is unavailable:
 * 1. Song-wide baseline (median line duration + median script-normalized CPS, ignoring >10s gaps and ad-libs)
 * 2. Rolling line density (smoothed over the last 3-4 valid lines)
 * 3. Word-by-word velocity (when word/line end timestamps exist)
 */
data class LyricPaceLine(
    val startMs: Long,
    val endMs: Long = -1L,
    val originalText: String,
    val wordCountHint: Int = -1
)

data class LyricPaceSnapshot(
    val paceFactor: Float = 0.5f,
    val baselinePace: Float = 0.5f,
    val rollingPace: Float = 0.5f,
    val wordPace: Float? = null,
    val rawTargetPace: Float = 0.5f,
    val baselineMedianDurationMs: Long = 0L,
    val baselineMedianCps: Float = 0f,
    val validLineCount: Int = 0
)

class LyricPaceAnalyzer(
    private val smoothingTauSec: Float = 1.8f,
    private val maxRatePerSec: Float = 0.095f
) {
    private var lines: List<LyricPaceLine> = emptyList()
    private var baselinePace: Float = 0.5f
    private var baselineMedianDurationMs: Long = 0L
    private var baselineMedianCps: Float = 0f
    private var validLineCount: Int = 0

    private val recentLinePaces = ArrayDeque<Float>(4)
    private var lastAnalyzedIndex: Int = -1
    private var smoothedPace: Float = 0.5f
    private var hasInitializedSmooth: Boolean = false
    private var lastSnapshot = LyricPaceSnapshot()

    fun setLyrics(rawLines: List<LyricPaceLine>) {
        lines = rawLines.sortedBy { it.startMs }
        recentLinePaces.clear()
        lastAnalyzedIndex = -1
        hasInitializedSmooth = false

        val durations = mutableListOf<Long>()
        val cpsValues = mutableListOf<Float>()

        for (i in lines.indices) {
            val line = lines[i]
            val durMs = resolveLineDurationMs(i) ?: continue
            if (durMs > MAX_LYRIC_GAP_MS || durMs < MIN_LINE_DURATION_MS) continue
            val normChars = scriptNormalizedCharCount(line.originalText)
            if (normChars < MIN_ADLIB_NORM_CHARS) continue

            durations += durMs
            cpsValues += (normChars / (durMs / 1000f))
        }

        validLineCount = durations.size
        if (durations.isEmpty()) {
            baselineMedianDurationMs = 0L
            baselineMedianCps = 0f
            baselinePace = 0.5f
        } else {
            baselineMedianDurationMs = medianLong(durations)
            baselineMedianCps = medianFloat(cpsValues)
            val durPace = durationToPace(baselineMedianDurationMs)
            val cpsPace = cpsToPace(baselineMedianCps)
            baselinePace = (0.55f * cpsPace + 0.45f * durPace).coerceIn(0f, 1f)
        }

        smoothedPace = baselinePace
        hasInitializedSmooth = true
        lastSnapshot = LyricPaceSnapshot(
            paceFactor = smoothedPace,
            baselinePace = baselinePace,
            rollingPace = baselinePace,
            wordPace = null,
            rawTargetPace = baselinePace,
            baselineMedianDurationMs = baselineMedianDurationMs,
            baselineMedianCps = baselineMedianCps,
            validLineCount = validLineCount
        )
    }

    fun step(positionMs: Long, dtMs: Long): LyricPaceSnapshot {
        if (lines.isEmpty()) return lastSnapshot

        val activeIdx = findActiveLineIndex(positionMs)
        var wordPace: Float? = null

        if (activeIdx >= 0) {
            if (activeIdx != lastAnalyzedIndex) {
                // Feed any newly crossed lines (if playback jumped slightly, still keep window clean)
                val line = lines[activeIdx]
                val durMs = resolveLineDurationMs(activeIdx)
                val normChars = scriptNormalizedCharCount(line.originalText)
                if (durMs != null && durMs in MIN_LINE_DURATION_MS..MAX_LYRIC_GAP_MS && normChars >= MIN_ADLIB_NORM_CHARS) {
                    val cps = normChars / (durMs / 1000f)
                    val linePace = (0.60f * cpsToPace(cps) + 0.40f * durationToPace(durMs)).coerceIn(0f, 1f)
                    if (recentLinePaces.size >= ROLLING_WINDOW_SIZE) {
                        recentLinePaces.removeFirst()
                    }
                    recentLinePaces.addLast(linePace)
                }
                lastAnalyzedIndex = activeIdx
            }

            val activeLine = lines[activeIdx]
            if (activeLine.endMs > activeLine.startMs) {
                val wordDurMs = (activeLine.endMs - activeLine.startMs).coerceAtLeast(MIN_LINE_DURATION_MS)
                if (wordDurMs <= MAX_LYRIC_GAP_MS) {
                    val normChars = scriptNormalizedCharCount(activeLine.originalText)
                    if (normChars >= MIN_ADLIB_NORM_CHARS) {
                        val wCps = normChars / (wordDurMs / 1000f)
                        wordPace = (0.65f * cpsToPace(wCps) + 0.35f * durationToPace(wordDurMs)).coerceIn(0f, 1f)
                    }
                }
            }
        }

        val rollingPace = if (recentLinePaces.isEmpty()) {
            baselinePace
        } else {
            recentLinePaces.average().toFloat().coerceIn(0f, 1f)
        }

        // Blend signals and renormalize weights when wordPace is absent
        val rawTarget = if (wordPace != null) {
            (0.35f * baselinePace + 0.35f * rollingPace + 0.30f * wordPace).coerceIn(0f, 1f)
        } else {
            (0.45f * baselinePace + 0.55f * rollingPace).coerceIn(0f, 1f)
        }

        val dtSec = (dtMs.coerceIn(1L, 500L)) / 1000f
        if (!hasInitializedSmooth) {
            smoothedPace = rawTarget
            hasInitializedSmooth = true
        } else {
            val alpha = 1f - exp(-dtSec / smoothingTauSec.coerceAtLeast(0.5f))
            val expNext = smoothedPace + (rawTarget - smoothedPace) * alpha
            val maxDelta = maxRatePerSec * dtSec
            val delta = (expNext - smoothedPace).coerceIn(-maxDelta, maxDelta)
            smoothedPace = (smoothedPace + delta).coerceIn(0f, 1f)
        }

        lastSnapshot = LyricPaceSnapshot(
            paceFactor = smoothedPace,
            baselinePace = baselinePace,
            rollingPace = rollingPace,
            wordPace = wordPace,
            rawTargetPace = rawTarget,
            baselineMedianDurationMs = baselineMedianDurationMs,
            baselineMedianCps = baselineMedianCps,
            validLineCount = validLineCount
        )
        return lastSnapshot
    }

    fun currentSnapshot(): LyricPaceSnapshot = lastSnapshot

    private fun findActiveLineIndex(positionMs: Long): Int {
        var lo = 0
        var hi = lines.size - 1
        var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].startMs <= positionMs) {
                ans = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return ans
    }

    private fun resolveLineDurationMs(index: Int): Long? {
        val line = lines[index]
        if (line.endMs > line.startMs) {
            return line.endMs - line.startMs
        }
        val next = lines.getOrNull(index + 1) ?: return null
        val diff = next.startMs - line.startMs
        return if (diff > 0L) diff else null
    }

    companion object {
        const val MAX_LYRIC_GAP_MS = 10_000L
        const val MIN_LINE_DURATION_MS = 350L
        const val MIN_ADLIB_NORM_CHARS = 5.0f
        const val ROLLING_WINDOW_SIZE = 4

        /**
         * Normalizes character count by script so CJK/Japanese/Korean lines
         * reflect comparable vocal density to Latin-script lines.
         */
        fun scriptNormalizedCharCount(text: String): Float {
            var total = 0f
            for (ch in text) {
                if (ch.isWhitespace()) continue
                if (isPunctuation(ch)) continue
                val block = Character.UnicodeBlock.of(ch)
                total += when (block) {
                    Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS,
                    Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A,
                    Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_B,
                    Character.UnicodeBlock.HIRAGANA,
                    Character.UnicodeBlock.KATAKANA -> 2.2f
                    Character.UnicodeBlock.HANGUL_SYLLABLES,
                    Character.UnicodeBlock.HANGUL_JAMO -> 1.8f
                    else -> 1.0f
                }
            }
            return total
        }

        private fun isPunctuation(ch: Char): Boolean {
            val type = Character.getType(ch)
            return type == Character.CONNECTOR_PUNCTUATION.toInt() ||
                type == Character.DASH_PUNCTUATION.toInt() ||
                type == Character.START_PUNCTUATION.toInt() ||
                type == Character.END_PUNCTUATION.toInt() ||
                type == Character.OTHER_PUNCTUATION.toInt()
        }

        /**
         * Maps line duration (ms) to pace:
         * >= 5000ms -> ~0.0 (slow), 2200ms -> ~0.5 (mid), <= 1000ms -> ~1.0 (fast).
         */
        fun durationToPace(durationMs: Long): Float {
            val sec = (durationMs / 1000f).coerceIn(0.8f, 6.0f)
            return ((5.2f - sec) / (5.2f - 1.0f)).coerceIn(0f, 1f)
        }

        /**
         * Maps script-normalized characters/sec to pace:
         * <= 4 cps -> ~0.0 (slow), 10 cps -> ~0.5 (mid), >= 20 cps -> ~1.0 (fast).
         */
        fun cpsToPace(cps: Float): Float {
            return ((cps - 4f) / (20f - 4f)).coerceIn(0f, 1f)
        }

        /**
         * Maps paceFactor [0..1] to target transition duration (ms) and distance scale,
         * clamping the multiplier against the user's baseline preset to [0.5x, 1.4x].
         */
        fun computeMotionScaling(
            paceFactor: Float,
            adaptiveEnabled: Boolean,
            strength: Float,
            reducedMotionActive: Boolean
        ): Pair<Float, Float> {
            if (reducedMotionActive) return 0f to 0f
            if (!adaptiveEnabled || strength <= 0f) return 1f to 1f

            val p = paceFactor.coerceIn(0f, 1f)
            // Slow (0) -> 1.4x (~252ms on 180ms base), Mid (0.5) -> 1.0x (180ms), Fast (1) -> 0.5x (90ms)
            val rawDurationScale = if (p <= 0.5f) {
                1.4f - (p / 0.5f) * 0.4f
            } else {
                1.0f - ((p - 0.5f) / 0.5f) * 0.5f
            }
            val rawDistanceScale = if (p <= 0.5f) {
                1.35f - (p / 0.5f) * 0.35f
            } else {
                1.0f - ((p - 0.5f) / 0.5f) * 0.5f
            }
            val s = strength.coerceIn(0f, 1f)
            val durScale = (1f + (rawDurationScale - 1f) * s).coerceIn(0.5f, 1.4f)
            val distScale = (1f + (rawDistanceScale - 1f) * s).coerceIn(0.5f, 1.4f)
            return durScale to distScale
        }

        fun parseLrcToPaceLines(lrcText: String): List<LyricPaceLine> {
            val tagRegex = Regex("\\[(\\d{1,2}):(\\d{2})(?:[.:](\\d{1,3}))?]")
            val result = mutableListOf<LyricPaceLine>()
            for (rawLine in lrcText.lines()) {
                val matches = tagRegex.findAll(rawLine).toList()
                if (matches.isEmpty()) continue
                for ((idx, m) in matches.withIndex()) {
                    val segEnd = matches.getOrNull(idx + 1)?.range?.first ?: rawLine.length
                    val text = rawLine.substring(m.range.last + 1, segEnd).trim()
                    if (text.isBlank()) continue
                    val min = m.groupValues[1].toLongOrNull() ?: continue
                    val sec = m.groupValues[2].toLongOrNull() ?: continue
                    val fracStr = m.groupValues[3]
                    val msPart = when (fracStr.length) {
                        0 -> 0L
                        1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
                        2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
                        else -> fracStr.take(3).toLongOrNull() ?: 0L
                    }
                    val timeMs = min * 60_000L + sec * 1000L + msPart
                    result += LyricPaceLine(startMs = timeMs, originalText = text)
                }
            }
            return result.sortedBy { it.startMs }
        }

        private fun medianLong(values: List<Long>): Long {
            val sorted = values.sorted()
            val mid = sorted.size / 2
            return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2L
        }

        private fun medianFloat(values: List<Float>): Float {
            val sorted = values.sorted()
            val mid = sorted.size / 2
            return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2f
        }
    }
}

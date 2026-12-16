package com.andsi.airlyrics.lyrics.matching

import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.max

internal enum class MatchVerdict {
    ACCEPT,
    SUGGESTED,
    REJECT
}

internal data class MatchScore(
    val total: Int,
    val titleScore: Int,
    val artistScore: Int,
    val durationScore: Int,
    val albumScore: Int,
    val versionScore: Int,
    val durationDiffMs: Long?,
    val verdict: MatchVerdict
) {
    val autoAccept: Boolean get() = verdict == MatchVerdict.ACCEPT
}

internal object TrackMatcher {
    private val BRACKET_REGEX = Regex("\\s*[\\[(（【]([^\\])）】]+)[\\])）】]")
    private val FEAT_REGEX = Regex("\\s+(?:feat\\.?|ft\\.?|featuring|with)\\s+.*$", RegexOption.IGNORE_CASE)
    private val PUNCT_REGEX = Regex("[^\\p{L}\\p{N}\\s]")
    private val SPACE_REGEX = Regex("\\s+")
    private val VERSION_KEYWORDS = setOf(
        "live", "acoustic", "remix", "instrumental", "remaster", "remastered",
        "demo", "radio", "edit", "deluxe", "mono", "stereo", "karaoke",
        "unplugged", "orchestral", "slowed", "sped", "nightcore", "cover"
    )

    fun score(
        queryTitle: String,
        queryArtist: String,
        queryAlbum: String,
        queryDurationMs: Long,
        candTitle: String,
        candArtist: String,
        candAlbum: String,
        candDurationMs: Long
    ): MatchScore {
        val (qBaseTitle, qTags) = splitTitleAndTags(queryTitle)
        val (cBaseTitle, cTags) = splitTitleAndTags(candTitle)

        val titleSim = similarity(normalizeText(qBaseTitle), normalizeText(cBaseTitle))
        val titleScore = (titleSim * 35.0).toInt().coerceIn(0, 35)

        val qArtists = normalizeArtist(queryArtist)
        val cArtists = normalizeArtist(candArtist)
        val artistSim = if (qArtists.isEmpty() || cArtists.isEmpty()) 0.5 else similarity(qArtists, cArtists)
        val artistScore = (artistSim * 25.0).toInt().coerceIn(0, 25)

        val durationDiffMs = if (queryDurationMs > 0L && candDurationMs > 0L) {
            abs(queryDurationMs - candDurationMs)
        } else null

        val durationScore = when {
            durationDiffMs == null -> 12
            durationDiffMs <= 2_000L -> 25
            durationDiffMs <= 5_000L -> (25 - ((durationDiffMs - 2_000L) * 15 / 3_000L)).toInt().coerceIn(10, 25)
            durationDiffMs <= 10_000L -> (10 - ((durationDiffMs - 5_000L) * 8 / 5_000L)).toInt().coerceIn(2, 10)
            else -> 0
        }

        val qAlb = normalizeText(queryAlbum)
        val cAlb = normalizeText(candAlbum)
        val albumScore = when {
            qAlb.isEmpty() || cAlb.isEmpty() -> 2
            else -> (similarity(qAlb, cAlb) * 5.0).toInt().coerceIn(0, 5)
        }

        val versionScore = when {
            qTags.isEmpty() && cTags.isEmpty() -> 10
            qTags == cTags -> 10
            qTags.isEmpty() || cTags.isEmpty() -> 3
            qTags.intersect(cTags).isNotEmpty() -> 7
            else -> 0
        }

        val total = (titleScore + artistScore + durationScore + albumScore + versionScore).coerceIn(0, 100)
        val durationBlocked = durationDiffMs != null && durationDiffMs > 10_000L
        val verdict = when {
            total >= 80 && !durationBlocked -> MatchVerdict.ACCEPT
            total >= 55 -> MatchVerdict.SUGGESTED
            else -> MatchVerdict.REJECT
        }

        return MatchScore(
            total = total,
            titleScore = titleScore,
            artistScore = artistScore,
            durationScore = durationScore,
            albumScore = albumScore,
            versionScore = versionScore,
            durationDiffMs = durationDiffMs,
            verdict = verdict
        )
    }

    fun normalizeText(raw: String): String {
        val decomposed = Normalizer.normalize(raw, Normalizer.Form.NFKD)
        val noDiacritics = decomposed.replace(Regex("\\p{M}"), "")
        return noDiacritics
            .lowercase()
            .replace(FEAT_REGEX, "")
            .replace(PUNCT_REGEX, " ")
            .replace(SPACE_REGEX, " ")
            .trim()
    }

    fun normalizeArtist(raw: String): String {
        val cleaned = normalizeText(raw)
        return cleaned.split(Regex("\\s*(?:,|/|&|and|feat|ft|with|×|x)\\s*"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .sorted()
            .joinToString(" ")
    }

    fun splitTitleAndTags(raw: String): Pair<String, Set<String>> {
        val tags = mutableSetOf<String>()
        val base = BRACKET_REGEX.replace(raw) { match ->
            val inner = match.groupValues[1].lowercase()
            VERSION_KEYWORDS.forEach { kw ->
                if (inner.contains(kw)) tags += kw
            }
            ""
        }.trim()
        return (if (base.isNotEmpty()) base else raw) to tags
    }

    private fun similarity(a: String, b: String): Double {
        if (a == b) return 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a.contains(b) || b.contains(a)) {
            val minLen = minOf(a.length, b.length).toDouble()
            val maxLen = max(a.length, b.length).toDouble()
            return 0.75 + 0.25 * (minLen / maxLen)
        }
        val dist = levenshtein(a, b)
        return (1.0 - dist.toDouble() / max(a.length, b.length)).coerceIn(0.0, 1.0)
    }

    private fun levenshtein(a: String, b: String): Int {
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..b.length) {
                val temp = dp[j]
                dp[j] = if (a[i - 1] == b[j - 1]) prev
                else 1 + minOf(prev, dp[j], dp[j - 1])
                prev = temp
            }
        }
        return dp[b.length]
    }
}

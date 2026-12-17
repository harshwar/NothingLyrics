package com.andsi.airlyrics.lyrics.providers

import android.util.Base64
import com.andsi.airlyrics.lyrics.LyricsLookupRequest
import com.andsi.airlyrics.lyrics.LyricsProvider
import com.andsi.airlyrics.lyrics.LyricsProviderResult
import com.andsi.airlyrics.lyrics.WordByWordLine
import com.andsi.airlyrics.lyrics.WordByWordSegment
import com.andsi.airlyrics.lyrics.matching.TrackMatcher
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.zip.Inflater

object KugouLyricsProvider : LyricsProvider {
    override val id: String = "kugou"
    override val name: String = "Kugou"
    override val supportsWordTiming: Boolean = true

    private val KRC_KEY = byteArrayOf(
        0x40, 0x47, 0x61, 0x77, 0x5E, 0x32, 0x74, 0x47,
        0x51, 0x36, 0x31, 0x2D, 0xCE.toByte(), 0xD2.toByte(), 0x6E, 0x69
    )
    private val LINE_REGEX = Regex("^\\[(\\d+),(\\d+)](.*)$")
    private val WORD_REGEX = Regex("<(\\d+),(\\d+),\\d+>([^<]*)")

    override fun fetch(request: LyricsLookupRequest): Result<LyricsProviderResult?> = runCatching {
        val keyword = listOf(request.title.trim(), request.artist.trim())
            .filter { it.isNotEmpty() }
            .joinToString(" ")
        if (keyword.isBlank()) return@runCatching null

        val searchUrl = buildString {
            append("https://lyrics.kugou.com/search?ver=1&man=yes&client=pc")
            append("&keyword=").append(ProviderHttp.encode(keyword))
            if (request.durationMs > 0L) {
                append("&duration=").append(request.durationMs)
            }
        }
        val searchResp = ProviderHttp.get(
            providerId = id,
            providerName = name,
            url = searchUrl,
            cancellationToken = request.cancellationToken
        )
        if (searchResp.code !in 200..299 || searchResp.body.isBlank()) return@runCatching null
        val root = runCatching { JSONObject(searchResp.body) }.getOrNull() ?: return@runCatching null
        val candidates = root.optJSONArray("candidates") ?: return@runCatching null

        var bestScore = 0
        var bestId = ""
        var bestKey = ""
        var bestTitle = request.title
        var bestArtist = request.artist
        var bestDurationMs = request.durationMs

        for (i in 0 until candidates.length()) {
            val c = candidates.optJSONObject(i) ?: continue
            val cid = c.optString("id")
            val ckey = c.optString("accesskey")
            if (cid.isBlank() || ckey.isBlank()) continue
            val cTitle = c.optString("song", request.title)
            val cArtist = c.optString("singer", request.artist)
            val cDur = c.optLong("duration", 0L)
            val score = TrackMatcher.score(
                request.title, request.artist, request.album, request.durationMs,
                cTitle, cArtist, "", cDur
            )
            if (!score.autoAccept) continue
            if (score.total > bestScore) {
                bestScore = score.total
                bestId = cid
                bestKey = ckey
                bestTitle = cTitle
                bestArtist = cArtist
                bestDurationMs = if (cDur > 0L) cDur else request.durationMs
            }
        }
        if (bestId.isBlank()) return@runCatching null

        val dlUrl = "https://lyrics.kugou.com/download?ver=1&client=pc" +
            "&id=${ProviderHttp.encode(bestId)}&accesskey=${ProviderHttp.encode(bestKey)}&fmt=krc&charset=utf8"
        val dlResp = ProviderHttp.get(
            providerId = id,
            providerName = name,
            url = dlUrl,
            cancellationToken = request.cancellationToken
        )
        if (dlResp.code !in 200..299 || dlResp.body.isBlank()) return@runCatching null
        val dlJson = runCatching { JSONObject(dlResp.body) }.getOrNull() ?: return@runCatching null
        val content = dlJson.optString("content")
        if (content.isBlank()) return@runCatching null

        val krcText = if (dlJson.optInt("contenttype", 0) == 2) {
            String(Base64.decode(content, Base64.DEFAULT), Charsets.UTF_8)
        } else {
            decodeKrc(content) ?: return@runCatching null
        }

        val parsed = parseKrc(krcText) ?: return@runCatching null
        LyricsProviderResult(
            providerId = id,
            providerName = name,
            lineLrc = parsed.first,
            wordByWordLines = if (request.wantWords) parsed.second else emptyList(),
            matchedTitle = bestTitle,
            matchedArtist = bestArtist,
            matchedDurationMs = bestDurationMs
        )
    }

    internal fun decodeKrc(base64Content: String): String? {
        val raw = runCatching { Base64.decode(base64Content, Base64.DEFAULT) }.getOrNull() ?: return null
        if (raw.size <= 4 || raw[0] != 'k'.code.toByte() || raw[1] != 'r'.code.toByte() ||
            raw[2] != 'c'.code.toByte() || raw[3] != '1'.code.toByte()
        ) return null
        val xored = ByteArray(raw.size - 4) { i ->
            (raw[i + 4].toInt() xor KRC_KEY[i % KRC_KEY.size].toInt()).toByte()
        }
        val inflater = Inflater()
        return try {
            inflater.setInput(xored)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            val maxBytes = 2 * 1024 * 1024
            while (!inflater.finished()) {
                if (inflater.needsDictionary()) return null
                val count = inflater.inflate(buf)
                if (count == 0 && inflater.needsInput()) break
                if (out.size() + count > maxBytes) return null
                if (count > 0) out.write(buf, 0, count)
            }
            out.toString(Charsets.UTF_8.name()).removePrefix("\uFEFF")
        } catch (_: Exception) {
            null
        } finally {
            inflater.end()
        }
    }

    internal fun parseKrc(krcText: String): Pair<String, List<WordByWordLine>>? {
        val lrcLines = mutableListOf<String>()
        val wordLines = mutableListOf<WordByWordLine>()
        for (rawLine in krcText.lineSequence()) {
            val line = rawLine.trim()
            val match = LINE_REGEX.matchEntire(line) ?: continue
            val lineStart = match.groupValues[1].toLongOrNull() ?: continue
            val lineDur = match.groupValues[2].toLongOrNull() ?: 0L
            val body = match.groupValues[3]
            val segments = mutableListOf<WordByWordSegment>()
            val plainBuilder = StringBuilder()

            for (wm in WORD_REGEX.findAll(body)) {
                val relStart = wm.groupValues[1].toLongOrNull() ?: continue
                val dur = wm.groupValues[2].toLongOrNull() ?: 0L
                val text = wm.groupValues[3]
                if (text.isEmpty()) continue
                plainBuilder.append(text)
                val absStart = lineStart + relStart
                val absEnd = absStart + dur.coerceAtLeast(1L)
                segments += WordByWordSegment(text = text, startMs = absStart, endMs = absEnd)
            }

            val lineText = if (segments.isNotEmpty()) plainBuilder.toString() else body.replace(Regex("<[^>]*>"), "")
            if (lineText.isBlank()) continue
            lrcLines += "${formatLrcTimestamp(lineStart)}$lineText"
            if (segments.isNotEmpty()) {
                wordLines += WordByWordLine(
                    startMs = lineStart,
                    endMs = (lineStart + lineDur).coerceAtLeast(segments.last().endMs),
                    text = lineText,
                    segments = segments
                )
            }
        }
        if (lrcLines.isEmpty()) return null
        return lrcLines.joinToString("\n") to wordLines
    }

    private fun formatLrcTimestamp(ms: Long): String {
        val totalMs = ms.coerceAtLeast(0L)
        val minutes = totalMs / 60_000L
        val seconds = (totalMs % 60_000L) / 1000L
        val millis = totalMs % 1000L
        return String.format(java.util.Locale.ROOT, "[%02d:%02d.%03d]", minutes, seconds, millis)
    }
}

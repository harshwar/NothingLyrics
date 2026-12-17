package com.andsi.airlyrics.lyrics.providers

import android.util.Base64
import com.andsi.airlyrics.lyrics.LyricsLookupRequest
import com.andsi.airlyrics.lyrics.LyricsProvider
import com.andsi.airlyrics.lyrics.LyricsProviderResult
import com.andsi.airlyrics.lyrics.WordByWordLine
import com.andsi.airlyrics.lyrics.WordByWordSegment
import com.andsi.airlyrics.lyrics.matching.TrackMatcher
import org.json.JSONObject

object QqLyricsProvider : LyricsProvider {
    override val id: String = "qq"
    override val name: String = "QQ Music"
    override val supportsWordTiming: Boolean = true

    private const val MUSICU_URL = "https://u.y.qq.com/cgi-bin/musicu.fcg"
    private val QRC_LINE_REGEX = Regex("^\\[(\\d+),(\\d+)](.*)$")
    private val QRC_WORD_REGEX = Regex("([^()]+)\\((\\d+),(\\d+)\\)")
    private val CONTENT_ATTR_REGEX = Regex("LyricContent=\"([^\"]*)\"")

    override fun fetch(request: LyricsLookupRequest): Result<LyricsProviderResult?> = runCatching {
        val keyword = listOf(request.title.trim(), request.artist.trim())
            .filter { it.isNotEmpty() }
            .joinToString(" ")
        if (keyword.isBlank()) return@runCatching null

        val searchBody = JSONObject()
            .put("comm", anonymousComm())
            .put("request", JSONObject()
                .put("method", "DoSearchForQQMusicDesktop")
                .put("module", "music.search.SearchCgiService")
                .put("param", JSONObject()
                    .put("query", keyword)
                    .put("page_num", 1)
                    .put("num_per_page", 10)
                    .put("search_type", 0)
                )
            ).toString()

        val qqHeaders = mapOf(
            "User-Agent" to "okhttp/3.14.9",
            "Cookie" to "tmeLoginType=-1;",
            "Referer" to "https://y.qq.com/"
        )
        val searchResp = ProviderHttp.postJson(
            providerId = id,
            providerName = name,
            url = MUSICU_URL,
            jsonBody = searchBody,
            headers = qqHeaders,
            cancellationToken = request.cancellationToken
        )
        if (searchResp.code !in 200..299 || searchResp.body.isBlank()) return@runCatching null
        val songs = runCatching { JSONObject(searchResp.body) }.getOrNull()
            ?.optJSONObject("request")
            ?.optJSONObject("data")
            ?.optJSONObject("body")
            ?.optJSONObject("song")
            ?.optJSONArray("list") ?: return@runCatching null

        var bestScore = 0
        var bestId = 0L
        var bestTitle = request.title
        var bestArtist = request.artist
        var bestAlbum = request.album
        var bestDurationMs = request.durationMs

        for (i in 0 until songs.length()) {
            val s = songs.optJSONObject(i) ?: continue
            val sid = s.optLong("id", 0L)
            if (sid <= 0L) continue
            val sTitle = s.optString("name", request.title)
            val singers = s.optJSONArray("singer")
            val sArtist = buildString {
                if (singers != null) {
                    for (j in 0 until singers.length()) {
                        val n = singers.optJSONObject(j)?.optString("name").orEmpty()
                        if (n.isNotBlank()) {
                            if (isNotEmpty()) append(", ")
                            append(n)
                        }
                    }
                }
            }
            val sAlbum = s.optJSONObject("album")?.optString("name").orEmpty()
            val sDur = s.optLong("interval", 0L) * 1000L
            val score = TrackMatcher.score(
                request.title, request.artist, request.album, request.durationMs,
                sTitle, sArtist, sAlbum, sDur
            )
            if (!score.autoAccept) continue
            if (score.total > bestScore) {
                bestScore = score.total
                bestId = sid
                bestTitle = sTitle
                bestArtist = sArtist
                bestAlbum = sAlbum
                bestDurationMs = if (sDur > 0L) sDur else request.durationMs
            }
        }
        if (bestId <= 0L) return@runCatching null

        val lyricBody = JSONObject()
            .put("comm", anonymousComm())
            .put("request", JSONObject()
                .put("method", "GetPlayLyricInfo")
                .put("module", "music.musichallSong.PlayLyricInfo")
                .put("param", JSONObject()
                    .put("songID", bestId)
                    .put("songName", Base64.encodeToString(bestTitle.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
                    .put("singerName", Base64.encodeToString(bestArtist.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
                    .put("albumName", Base64.encodeToString(bestAlbum.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
                    .put("interval", bestDurationMs / 1000L)
                    .put("crypt", 1)
                    .put("ct", 19)
                    .put("cv", 2111)
                    .put("lrc_t", 0)
                    .put("qrc_t", 0)
                    .put("trans_t", 0)
                    .put("roma_t", 0)
                    .put("qrc", 1)
                    .put("trans", 1)
                    .put("roma", 0)
                    .put("type", 0)
                )
            ).toString()

        val lyricResp = ProviderHttp.postJson(
            providerId = id,
            providerName = name,
            url = MUSICU_URL,
            jsonBody = lyricBody,
            headers = qqHeaders,
            cancellationToken = request.cancellationToken
        )
        if (lyricResp.code !in 200..299 || lyricResp.body.isBlank()) return@runCatching null
        val data = JSONObject(lyricResp.body)
            .optJSONObject("request")
            ?.optJSONObject("data") ?: return@runCatching null

        val encLyric = data.optString("lyric")
        if (encLyric.isBlank()) return@runCatching null
        val decrypted = QrcCrypto.decrypt(encLyric) ?: return@runCatching null
        val content = extractQrcContent(decrypted)

        val encTrans = data.optString("trans")
        val transLrc = if (encTrans.isNotBlank() && data.optInt("trans_t", 0) != 0) {
            QrcCrypto.decrypt(encTrans)?.let(::extractQrcContent)?.takeIf { it.isNotBlank() }
        } else null

        val (lrc, words) = parseQrcOrLrc(content)
        if (lrc.isBlank()) return@runCatching null

        LyricsProviderResult(
            providerId = id,
            providerName = name,
            lineLrc = lrc,
            translatedLrc = transLrc,
            wordByWordLines = if (request.wantWords) words else emptyList(),
            matchedTitle = bestTitle,
            matchedArtist = bestArtist,
            matchedAlbum = bestAlbum,
            matchedDurationMs = bestDurationMs
        )
    }

    private fun anonymousComm(): JSONObject = JSONObject()
        .put("ct", 11)
        .put("cv", "1003006")
        .put("v", "1003006")
        .put("os_ver", "15")
        .put("tmeAppID", "qqmusiclight")
        .put("nettype", "NETWORK_WIFI")
        .put("udid", "0")
        .put("uid", "0")

    private fun extractQrcContent(raw: String): String {
        val attrMatch = CONTENT_ATTR_REGEX.find(raw)
        if (attrMatch != null) {
            return attrMatch.groupValues[1]
                .replace("&quot;", "\"")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&apos;", "'")
        }
        return raw
    }

    private fun parseQrcOrLrc(content: String): Pair<String, List<WordByWordLine>> {
        val lrcLines = mutableListOf<String>()
        val wordLines = mutableListOf<WordByWordLine>()
        for (rawLine in content.lineSequence()) {
            val line = rawLine.trim()
            val match = QRC_LINE_REGEX.matchEntire(line)
            if (match == null) {
                if (line.startsWith("[") && line.contains("]")) {
                    lrcLines += line
                }
                continue
            }
            val startMs = match.groupValues[1].toLongOrNull() ?: continue
            val durMs = match.groupValues[2].toLongOrNull() ?: 0L
            val body = match.groupValues[3]
            val segments = mutableListOf<WordByWordSegment>()
            val plain = StringBuilder()
            for (wm in QRC_WORD_REGEX.findAll(body)) {
                val text = wm.groupValues[1]
                val wStart = wm.groupValues[2].toLongOrNull() ?: continue
                val wDur = wm.groupValues[3].toLongOrNull() ?: 0L
                plain.append(text)
                if (text.isNotEmpty()) {
                    segments += WordByWordSegment(text, wStart, wStart + wDur.coerceAtLeast(1L))
                }
            }
            val lineText = if (segments.isNotEmpty()) plain.toString() else body.replace(Regex("\\(\\d+,\\d+\\)"), "")
            if (lineText.isBlank()) continue
            val mm = startMs / 60_000L
            val ss = (startMs % 60_000L) / 1000L
            val ms = startMs % 1000L
            lrcLines += String.format(java.util.Locale.ROOT, "[%02d:%02d.%03d]%s", mm, ss, ms, lineText)
            if (segments.isNotEmpty()) {
                wordLines += WordByWordLine(
                    startMs = startMs,
                    endMs = (startMs + durMs).coerceAtLeast(segments.last().endMs),
                    text = lineText,
                    segments = segments
                )
            }
        }
        return lrcLines.joinToString("\n") to wordLines
    }
}

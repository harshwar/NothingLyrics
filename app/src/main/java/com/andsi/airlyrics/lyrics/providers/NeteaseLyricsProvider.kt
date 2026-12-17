package com.andsi.airlyrics.lyrics.providers

import android.util.Log
import com.andsi.airlyrics.BuildConfig
import com.andsi.airlyrics.lyrics.LyricsLookupCancellationToken
import com.andsi.airlyrics.lyrics.LyricsLookupErrorType
import com.andsi.airlyrics.lyrics.LyricsProviderResult
import com.andsi.airlyrics.lyrics.LyricsProvider
import com.andsi.airlyrics.lyrics.LyricsLookupRequest

data class NeteaseLyricsResult(
    val providerId: String,
    val songId: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val lrc: String,
    val translatedLrc: String?
)

object NeteaseLyricsProvider : LyricsProvider {
    override val id: String = "netease"
    override val name: String = "NetEase Lyrics"

    override fun fetch(request: LyricsLookupRequest): Result<LyricsProviderResult?> {
        return fetchBestLyrics(
            title = request.title,
            artist = request.artist,
            album = request.album,
            durationMs = request.durationMs,
            cancellationToken = request.cancellationToken
        ).map { result ->
            toProviderResult(result)
        }
    }

    fun fetchBestLyrics(
        title: String,
        artist: String,
        album: String = "",
        durationMs: Long,
        cancellationToken: LyricsLookupCancellationToken? = null
    ): Result<NeteaseLyricsResult?> {
        return runCatching {
            cancellationToken?.throwIfCancellationRequested()
            if (BuildConfig.DEBUG) {
                Log.d(
                    "AirLyricsLyrics",
                    "source=netease stage=lookup_input title=${title.debugLogValue()} " +
                        "artist=${artist.debugLogValue()} album=${album.debugLogValue()} " +
                        "durationMs=$durationMs",
                )
            }
            fetchFromNeteaseApi(
                title = title,
                artist = artist,
                album = album,
                durationMs = durationMs,
                cancellationToken = cancellationToken,
            )
        }
    }

    private fun eapiParams(path: String, dataJson: String): String {
        val md5 = java.security.MessageDigest.getInstance("MD5")
        val digest = md5.digest("nobody${path}use${dataJson}md5forencrypt".toByteArray(Charsets.UTF_8))
        val digestHex = digest.joinToString("") { "%02x".format(it) }
        val payload = "$path-36cd479b6b5-$dataJson-36cd479b6b5-$digestHex"
        val cipher = javax.crypto.Cipher.getInstance("AES/ECB/PKCS5Padding")
        val keySpec = javax.crypto.spec.SecretKeySpec("e82ckenh8dichen8".toByteArray(Charsets.UTF_8), "AES")
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, keySpec)
        val encrypted = cipher.doFinal(payload.toByteArray(Charsets.UTF_8))
        return encrypted.joinToString("") { "%02X".format(it) }
    }

    private fun fetchFromNeteaseApi(
        title: String,
        artist: String,
        album: String,
        durationMs: Long,
        cancellationToken: LyricsLookupCancellationToken?,
    ): NeteaseLyricsResult? {
        val keyword = listOf(title.trim(), artist.trim()).filter { it.isNotEmpty() }.joinToString(" ")
        if (keyword.isBlank()) return null

        val searchPayload = org.json.JSONObject()
            .put("s", keyword)
            .put("type", 1)
            .put("offset", 0)
            .put("limit", 10)
            .put("total", true)
            .toString()
        val searchHeaders = mapOf(
            "Referer" to "https://music.163.com/",
            "Cookie" to "os=android; appver=8.0.0"
        )
        val searchResp = ProviderHttp.postForm(
            providerId = id,
            providerName = name,
            url = "https://interface3.music.163.com/eapi/cloudsearch/pc",
            form = mapOf("params" to eapiParams("/api/cloudsearch/pc", searchPayload)),
            headers = searchHeaders,
            cancellationToken = cancellationToken
        )
        if (searchResp.code !in 200..299 || searchResp.body.isBlank()) return null
        val songs = org.json.JSONObject(searchResp.body)
            .optJSONObject("result")
            ?.optJSONArray("songs") ?: return null

        var bestScore = 0
        var bestId = 0L
        var bestTitle = title
        var bestArtist = artist
        var bestAlbum = album
        var bestDurationMs = durationMs

        for (i in 0 until songs.length()) {
            val s = songs.optJSONObject(i) ?: continue
            val sid = s.optLong("id", 0L)
            if (sid <= 0L) continue
            val sTitle = ProviderHttp.optStringNonNull(s, "name", title)
            val arArr = s.optJSONArray("ar") ?: s.optJSONArray("artists")
            val sArtist = buildString {
                if (arArr != null) {
                    for (j in 0 until arArr.length()) {
                        val aName = ProviderHttp.optStringNonNull(arArr.optJSONObject(j), "name")
                        if (aName.isNotBlank()) {
                            if (isNotEmpty()) append(", ")
                            append(aName)
                        }
                    }
                }
            }
            val sAlbum = ProviderHttp.optStringNonNull(s.optJSONObject("al") ?: s.optJSONObject("album"), "name")
            val sDur = s.optLong("dt", s.optLong("duration", 0L))
            val score = com.andsi.airlyrics.lyrics.matching.TrackMatcher.score(
                title, artist, album, durationMs,
                sTitle, sArtist, sAlbum, sDur
            )
            if (!score.autoAccept) continue
            if (score.total > bestScore) {
                bestScore = score.total
                bestId = sid
                bestTitle = sTitle
                bestArtist = sArtist
                bestAlbum = sAlbum
                bestDurationMs = if (sDur > 0L) sDur else durationMs
            }
        }
        if (bestId <= 0L) return null

        val lyricPayload = org.json.JSONObject()
            .put("id", bestId)
            .put("cp", "false")
            .put("lv", "-1")
            .put("kv", "-1")
            .put("tv", "-1")
            .put("rv", "-1")
            .put("yv", "-1")
            .put("ytv", "-1")
            .put("yrv", "-1")
            .put("csrf_token", "")
            .put("header", org.json.JSONObject().put("os", "android").put("appver", "8.0.0").put("versioncode", "140").toString())
            .toString()
        val lyricResp = ProviderHttp.postForm(
            providerId = id,
            providerName = name,
            url = "https://interface3.music.163.com/eapi/song/lyric/v1",
            form = mapOf("params" to eapiParams("/api/song/lyric/v1", lyricPayload)),
            headers = searchHeaders,
            cancellationToken = cancellationToken
        )
        if (lyricResp.code !in 200..299 || lyricResp.body.isBlank()) return null
        val lJson = org.json.JSONObject(lyricResp.body)
        val lrc = ProviderHttp.optStringNonNull(lJson.optJSONObject("lrc"), "lyric")
        val tlyric = ProviderHttp.optStringNonNull(lJson.optJSONObject("tlyric"), "lyric").takeIf { it.isNotBlank() }
        if (lrc.isBlank() && tlyric.isNullOrBlank()) return null

        return NeteaseLyricsResult(
            providerId = id,
            songId = bestId.toString(),
            title = bestTitle,
            artist = bestArtist,
            album = bestAlbum,
            durationMs = bestDurationMs,
            lrc = lrc,
            translatedLrc = tlyric
        )
    }

    internal fun mapNativeLyricsResultJson(
        jsonText: String,
        fallbackTitle: String,
        fallbackArtist: String,
        fallbackDurationMs: Long,
    ): NeteaseLyricsResult? {
        val nativeResult = NativeLyricsResultParser.parse(
            jsonText = jsonText,
            defaultProviderId = "netease-rust",
            fallbackTitle = fallbackTitle,
            fallbackArtist = fallbackArtist,
            fallbackAlbum = "",
            fallbackDurationMs = fallbackDurationMs,
        )
        if (!nativeResult.ok) {
            if (nativeResult.errorType == LyricsLookupErrorType.NotFound) {
                return null
            }

            throw nativeResult.toNativeLyricsLookupException(
                providerId = id,
                providerName = name,
                defaultMessage = "NetEase lookup failed",
            )
        }

        val translatedLrc = nativeResult.translatedLrc
        val originalLrc = nativeResult.lrc.ifBlank {
            // A legacy native payload may expose only merged_lrc. When translated_lrc is present,
            // however, merged_lrc can itself be the translation-only fallback and must not be
            // relabeled as original lyrics.
            nativeResult.mergedLrc.takeIf { translatedLrc.isNullOrBlank() }.orEmpty()
        }
        if (originalLrc.isBlank() && translatedLrc.isNullOrBlank()) return null

        return NeteaseLyricsResult(
            providerId = nativeResult.providerId,
            songId = nativeResult.id,
            title = nativeResult.title,
            artist = nativeResult.artist,
            album = nativeResult.album,
            durationMs = nativeResult.durationMs,
            lrc = originalLrc,
            translatedLrc = translatedLrc,
        )
    }

    internal fun toProviderResult(result: NeteaseLyricsResult?): LyricsProviderResult? {
        return result?.let {
            LyricsProviderResult(
                providerId = id,
                providerName = name,
                lineLrc = it.lrc,
                translatedLrc = it.translatedLrc,
                matchedTitle = it.title,
                matchedArtist = it.artist,
                matchedAlbum = it.album,
                matchedDurationMs = it.durationMs,
            )
        }
    }
}

private fun String.debugLogValue(): String =
    replace(Regex("[\\r\\n\\t]+"), " ").trim().take(200)

package com.andsi.airlyrics.lyrics.providers

import android.util.Log
import com.andsi.airlyrics.BuildConfig
import com.andsi.airlyrics.lyrics.LyricsLookupCancellationToken
import com.andsi.airlyrics.lyrics.LyricsLookupErrorType
import com.andsi.airlyrics.lyrics.LyricsProviderResult
import com.andsi.airlyrics.lyrics.LyricsProvider
import com.andsi.airlyrics.lyrics.LyricsLookupRequest
import com.andsi.airlyrics.lyrics.WordByWordLine

data class LrclibLyricsResult(
    val providerId: String,
    val trackId: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val lrc: String,
    val translatedLrc: String?,
    val untimedText: String? = null,
    val wordByWordLines: List<WordByWordLine> = emptyList(),
)

object LrclibLyricsProvider : LyricsProvider {
    override val id: String = "lrclib"
    override val name: String = "LRCLIB"
    override val supportsWordTiming = true

    override fun fetch(request: LyricsLookupRequest): Result<LyricsProviderResult?> {
        return fetchBestLyrics(
            title = request.title,
            artist = request.artist,
            album = request.album,
            durationMs = request.durationMs,
            cancellationToken = request.cancellationToken,
            wantWords = request.wantWords,
        ).map(::toProviderResult)
    }

    fun fetchBestLyrics(
        title: String,
        artist: String,
        album: String = "",
        durationMs: Long,
        cancellationToken: LyricsLookupCancellationToken? = null,
        wantWords: Boolean = false,
    ): Result<LrclibLyricsResult?> {
        return runCatching {
            cancellationToken?.throwIfCancellationRequested()
            if (BuildConfig.DEBUG) {
                Log.d(
                    "AirLyricsLyrics",
                    "source=lrclib stage=lookup_input title=${title.debugLogValue()} " +
                        "artist=${artist.debugLogValue()} album=${album.debugLogValue()} " +
                        "durationMs=$durationMs",
                )
            }
            fetchFromLrclibApi(
                title = title,
                artist = artist,
                album = album,
                durationMs = durationMs,
                cancellationToken = cancellationToken,
            )
        }
    }

    private fun fetchFromLrclibApi(
        title: String,
        artist: String,
        album: String,
        durationMs: Long,
        cancellationToken: LyricsLookupCancellationToken?,
    ): LrclibLyricsResult? {
        val params = mutableListOf(
            "track_name=${ProviderHttp.encode(title)}",
            "artist_name=${ProviderHttp.encode(artist)}"
        )
        if (album.isNotBlank()) params += "album_name=${ProviderHttp.encode(album)}"
        if (durationMs > 0L) params += "duration=${durationMs / 1000L}"

        val getResp = ProviderHttp.get(
            providerId = id,
            providerName = name,
            url = "https://lrclib.net/api/get?${params.joinToString("&")}",
            cancellationToken = cancellationToken
        )
        if (getResp.code in 200..299 && getResp.body.isNotBlank()) {
            runCatching {
                parseLrclibItem(org.json.JSONObject(getResp.body), title, artist, album, durationMs)
            }.getOrNull()?.let { return it }
        }

        val searchParams = mutableListOf("track_name=${ProviderHttp.encode(title)}")
        if (artist.isNotBlank()) searchParams += "artist_name=${ProviderHttp.encode(artist)}"
        val searchResp = ProviderHttp.get(
            providerId = id,
            providerName = name,
            url = "https://lrclib.net/api/search?${searchParams.joinToString("&")}",
            cancellationToken = cancellationToken
        )
        if (searchResp.code !in 200..299 || searchResp.body.isBlank()) return null
        val arr = runCatching { org.json.JSONArray(searchResp.body) }.getOrNull() ?: return null
        var bestScore = 0
        var bestResult: LrclibLyricsResult? = null
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val candTitle = item.optString("trackName")
            val candArtist = item.optString("artistName")
            val candAlbum = item.optString("albumName")
            val candDurationMs = (item.optDouble("duration", -1.0) * 1000).toLong().coerceAtLeast(0L)
            val score = com.andsi.airlyrics.lyrics.matching.TrackMatcher.score(
                title, artist, album, durationMs,
                candTitle, candArtist, candAlbum, candDurationMs
            )
            if (!score.autoAccept) continue
            val parsed = parseLrclibItem(item, title, artist, album, durationMs) ?: continue
            if (score.total > bestScore) {
                bestScore = score.total
                bestResult = parsed
            }
        }
        return bestResult
    }

    private fun parseLrclibItem(
        item: org.json.JSONObject,
        fallbackTitle: String,
        fallbackArtist: String,
        fallbackAlbum: String,
        fallbackDurationMs: Long,
    ): LrclibLyricsResult? {
        if (item.optBoolean("instrumental", false)) {
            return LrclibLyricsResult(
                providerId = id,
                trackId = item.optLong("id", 0L).toString(),
                title = item.optString("trackName", fallbackTitle).ifBlank { fallbackTitle },
                artist = item.optString("artistName", fallbackArtist).ifBlank { fallbackArtist },
                album = item.optString("albumName", fallbackAlbum),
                durationMs = (item.optDouble("duration", -1.0) * 1000).toLong().takeIf { it > 0L } ?: fallbackDurationMs,
                lrc = "",
                translatedLrc = null,
                untimedText = null,
            )
        }
        val synced = ProviderHttp.optStringNonNull(item, "syncedLyrics")
        val plain = ProviderHttp.optStringNonNull(item, "plainLyrics")
        if (synced.isBlank() && plain.isBlank()) return null
        val split = if (synced.isNotBlank()) splitLrclibEmbeddedTranslations(synced) else null
        return LrclibLyricsResult(
            providerId = id,
            trackId = item.optLong("id", 0L).toString(),
            title = ProviderHttp.optStringNonNull(item, "trackName", fallbackTitle).ifBlank { fallbackTitle },
            artist = ProviderHttp.optStringNonNull(item, "artistName", fallbackArtist).ifBlank { fallbackArtist },
            album = ProviderHttp.optStringNonNull(item, "albumName", fallbackAlbum),
            durationMs = (item.optDouble("duration", -1.0) * 1000).toLong().takeIf { it > 0L } ?: fallbackDurationMs,
            lrc = split?.originalLrc?.ifBlank { synced } ?: synced,
            translatedLrc = split?.translatedLrc,
            untimedText = if (synced.isBlank()) plain else null,
        )
    }

    internal fun mapNativeLyricsResultJson(
        jsonText: String,
        fallbackTitle: String,
        fallbackArtist: String,
        fallbackAlbum: String,
        fallbackDurationMs: Long,
    ): LrclibLyricsResult? {
        val nativeResult = NativeLyricsResultParser.parse(
            jsonText = jsonText,
            defaultProviderId = "lrclib-rust",
            fallbackTitle = fallbackTitle,
            fallbackArtist = fallbackArtist,
            fallbackAlbum = fallbackAlbum,
            fallbackDurationMs = fallbackDurationMs,
        )
        if (!nativeResult.ok) {
            if (nativeResult.errorType == LyricsLookupErrorType.NotFound) {
                return null
            }

            throw nativeResult.toNativeLyricsLookupException(
                providerId = id,
                providerName = name,
                defaultMessage = "LRCLIB lookup failed",
            )
        }

        val lrc = nativeResult.primaryLineLrc()
        if (lrc.isBlank() && nativeResult.untimedText == null) return null
        return LrclibLyricsResult(
            providerId = nativeResult.providerId,
            trackId = nativeResult.id,
            title = nativeResult.title,
            artist = nativeResult.artist,
            album = nativeResult.album,
            durationMs = nativeResult.durationMs,
            lrc = lrc,
            translatedLrc = nativeResult.translatedLrc,
            wordByWordLines = nativeResult.wordByWordLines,
            untimedText = nativeResult.untimedText,
        )
    }

    internal fun toProviderResult(result: LrclibLyricsResult?): LyricsProviderResult? {
        return result?.let {
            LyricsProviderResult(
                providerId = id,
                providerName = name,
                lineLrc = it.lrc,
                translatedLrc = it.translatedLrc,
                wordByWordLines = it.wordByWordLines,
                matchedTitle = it.title,
                matchedArtist = it.artist,
                matchedAlbum = it.album,
                matchedDurationMs = it.durationMs,
                untimedLyrics = it.untimedText?.let { text -> com.andsi.airlyrics.lyrics.UntimedLyrics(text) },
            )
        }
    }
}

private fun String.debugLogValue(): String =
    replace(Regex("[\\r\\n\\t]+"), " ").trim().take(200)

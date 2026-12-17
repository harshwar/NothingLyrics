package com.andsi.airlyrics.lyrics.providers

import com.andsi.airlyrics.lyrics.LyricsLookupRequest
import com.andsi.airlyrics.lyrics.LyricsProvider
import com.andsi.airlyrics.lyrics.LyricsProviderResult
import com.andsi.airlyrics.lyrics.UntimedLyrics
import com.andsi.airlyrics.lyrics.matching.MatchVerdict
import com.andsi.airlyrics.lyrics.matching.TrackMatcher
import org.json.JSONObject
import java.util.UUID

object LiriquLyricsProvider : LyricsProvider {
    override val id: String = "liriqu"
    override val name: String = "Liriqu"
    override val supportsWordTiming: Boolean = true

    private const val BASE_URL = "https://api.liriqo-alfarrizi.my.id/v1"
    private val clientId: String by lazy {
        UUID.nameUUIDFromBytes("nothinglyrics-liriqu-client".toByteArray()).toString()
    }

    override fun fetch(request: LyricsLookupRequest): Result<LyricsProviderResult?> = runCatching {
        val params = mutableListOf(
            "title=${ProviderHttp.encode(request.title)}",
            "artist=${ProviderHttp.encode(request.artist)}"
        )
        if (request.album.isNotBlank()) {
            params += "album=${ProviderHttp.encode(request.album)}"
        }
        if (request.durationMs > 0L) {
            params += "duration=${request.durationMs / 1000L}"
        }
        val url = "$BASE_URL/lyrics?${params.joinToString("&")}"
        val resp = ProviderHttp.get(
            providerId = id,
            providerName = name,
            url = url,
            headers = mapOf("X-Client-ID" to clientId),
            cancellationToken = request.cancellationToken
        )
        if (resp.code == 404 || resp.body.isBlank()) return@runCatching null
        if (resp.code !in 200..299) return@runCatching null

        val root = JSONObject(resp.body)
        val data = root.optJSONObject("data") ?: root
        val lrc = ProviderHttp.optStringNonNull(data, "syncedLyrics").ifBlank { ProviderHttp.optStringNonNull(data, "lrc") }
        val plain = ProviderHttp.optStringNonNull(data, "plainLyrics").ifBlank { ProviderHttp.optStringNonNull(data, "plain") }
        val matchedTitle = ProviderHttp.optStringNonNull(data, "title", request.title).ifBlank { request.title }
        val matchedArtist = ProviderHttp.optStringNonNull(data, "artist", request.artist).ifBlank { request.artist }
        val matchedAlbum = ProviderHttp.optStringNonNull(data, "album", request.album)
        val durationSec = data.optDouble("duration", -1.0)
        val matchedDurationMs = if (durationSec > 0) (durationSec * 1000).toLong() else request.durationMs

        val score = TrackMatcher.score(
            request.title, request.artist, request.album, request.durationMs,
            matchedTitle, matchedArtist, matchedAlbum, matchedDurationMs
        )
        if (score.verdict == MatchVerdict.REJECT) return@runCatching null
        if (score.verdict == MatchVerdict.SUGGESTED && !score.autoAccept) {
            // Do not auto-accept low-confidence matches during playback
            return@runCatching null
        }

        if (lrc.isNotBlank()) {
            val split = splitLrclibEmbeddedTranslations(lrc)
            LyricsProviderResult(
                providerId = id,
                providerName = name,
                lineLrc = split.originalLrc.ifBlank { lrc },
                translatedLrc = split.translatedLrc,
                matchedTitle = matchedTitle,
                matchedArtist = matchedArtist,
                matchedAlbum = matchedAlbum,
                matchedDurationMs = matchedDurationMs
            )
        } else if (plain.isNotBlank()) {
            LyricsProviderResult(
                providerId = id,
                providerName = name,
                lineLrc = "",
                untimedLyrics = UntimedLyrics(plain),
                matchedTitle = matchedTitle,
                matchedArtist = matchedArtist,
                matchedAlbum = matchedAlbum,
                matchedDurationMs = matchedDurationMs
            )
        } else null
    }
}

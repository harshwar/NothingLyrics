package com.andsi.airlyrics.lyrics.providers

import com.andsi.airlyrics.lyrics.storage.ManualLyricsSelectionStore
import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.lyrics.LyricsProviderResult
import com.andsi.airlyrics.lyrics.LyricsProvider
import com.andsi.airlyrics.lyrics.LyricsLookupRequest
import com.andsi.airlyrics.lyrics.storage.LyricsStorage

object LocalLyricsProvider : LyricsProvider {
    override val id: String = "local"
    override val name: String = "Local lyrics"

    override fun fetch(request: LyricsLookupRequest): Result<LyricsProviderResult?> = runCatching {
        LyricsStorage.withStorageLock {
            request.cancellationToken?.throwIfCancellationRequested()
            val song = SongIdentity(request.title, request.artist, request.album, request.durationMs)
            ManualLyricsSelectionStore.read(request.context, song)?.let { return@withStorageLock it.result }
            val info = LyricsStorage.readLyricsTextInfo(request.context, request.title, request.artist, request.durationMs)
            val exactText = LyricsStorage.readLyricsText(
                context = request.context,
                title = request.title,
                artist = request.artist,
                durationMs = request.durationMs,
            )
            val fallbackEntry = if (exactText == null && request.durationMs > 0L) {
                com.andsi.airlyrics.lyrics.storage.LyricsIndexStore.read(request.context).firstOrNull {
                    it.title.equals(request.title, ignoreCase = true) &&
                        it.artist.equals(request.artist, ignoreCase = true) &&
                        it.lyricsTextFile.isNotBlank()
                }
            } else null
            val lyricsText = exactText ?: fallbackEntry?.let {
                com.andsi.airlyrics.lyrics.storage.LyricsFileStore.readManagedLyrics(request.context, it.lyricsTextFile)
            } ?: return@withStorageLock null
            request.cancellationToken?.throwIfCancellationRequested()

            val untimed = info?.isUntimed ?: fallbackEntry?.isUntimed ?: false
            val untimedTrans = info?.untimedTranslation ?: fallbackEntry?.untimedTranslation
            val provenance = info?.provenance ?: fallbackEntry?.provenance ?: LyricsStorage.PROVENANCE_DOWNLOADED
            val unison = info?.unisonOrigin ?: fallbackEntry?.unisonOrigin
            LyricsProviderResult(
                providerId = id,
                providerName = name,
                lineLrc = if (untimed) "" else lyricsText,
                untimedLyrics = if (untimed) com.andsi.airlyrics.lyrics.UntimedLyrics(lyricsText, untimedTrans) else null,
                matchedTitle = info?.matchedTitle?.takeIf { it.isNotBlank() } ?: fallbackEntry?.matchedTitle?.takeIf { it.isNotBlank() } ?: request.title,
                matchedArtist = info?.matchedArtist?.takeIf { it.isNotBlank() } ?: fallbackEntry?.matchedArtist?.takeIf { it.isNotBlank() } ?: request.artist,
                matchedAlbum = request.album,
                matchedDurationMs = request.durationMs,
                manualLocal = provenance != LyricsStorage.PROVENANCE_DOWNLOADED,
                unisonOrigin = unison,
            )
        }
    }
}

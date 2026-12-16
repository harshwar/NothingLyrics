package com.andsi.airlyrics.lyrics.search

import android.content.Context
import com.andsi.airlyrics.core.model.LyricsSearchSource
import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.lyrics.*
import com.andsi.airlyrics.lyrics.matching.TrackMatcher
import com.andsi.airlyrics.lyrics.providers.*
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap

internal data class LyricsCandidate(
    val source: LyricsSearchSource,
    val id: String,
    val song: SongIdentity,
    val score: Double,
    val storefront: String? = null,
    val spotifyIdMatch: Boolean = false,
    val wordVersion: ManualWordVersion? = null,
    val recording: ManualWordRecording? = null,
    val wordOption: ManualWordOption? = null
) {
    val providerKey: String
        get() = wordVersion?.source?.key
            ?: recording?.source?.key
            ?: wordOption?.recording?.source?.key
            ?: source.key
}

internal data class SpotifyIdLyricsResult(val candidate: LyricsCandidate, val lyrics: LyricsProviderResult)

internal class ManualLyricsSearch(
    private val context: Context
) {
    private val committer = LyricsResultCommitter(context)
    private val cachedResults = ConcurrentHashMap<String, LyricsProviderResult>()

    fun searchCandidates(
        source: LyricsSearchSource,
        query: SongIdentity,
        token: LyricsLookupCancellationToken
    ): List<LyricsCandidate> {
        token.throwIfCancellationRequested()
        val provider = providerFor(source) ?: return emptyList()
        val result = fetchFromProvider(provider, query, token, wantWords = true) ?: return emptyList()

        val matchedTitle = result.matchedTitle.ifBlank { query.title }
        val matchedArtist = result.matchedArtist.ifBlank { query.artist }
        val matchedAlbum = result.matchedAlbum.ifBlank { query.album }
        val matchedDurationMs = if (result.matchedDurationMs > 0L) result.matchedDurationMs else query.durationMs

        val candidateId = buildCandidateId(source.key, matchedTitle, matchedArtist, matchedDurationMs)
        cachedResults[cacheKey(source.key, candidateId)] = result

        val matchScore = TrackMatcher.score(
            query.title, query.artist, query.album, query.durationMs,
            matchedTitle, matchedArtist, matchedAlbum, matchedDurationMs
        )
        val matchedSong = SongIdentity(matchedTitle, matchedArtist, matchedAlbum, matchedDurationMs)
        return listOf(
            LyricsCandidate(
                source = source,
                id = candidateId,
                song = matchedSong,
                score = matchScore.total.toDouble()
            )
        )
    }

    fun fetchLyricsBySpotifyTrackId(
        id: String,
        mediaSong: SongIdentity?,
        target: SongIdentity,
        token: LyricsLookupCancellationToken
    ): SpotifyIdLyricsResult? = null

    fun resolveInternationalTitle(query: SongIdentity, token: LyricsLookupCancellationToken): SongIdentity? {
        val resolved = InternationalTitleResolver.resolve(
            LyricsLookupRequest(
                context, query.title, query.artist, query.album, query.durationMs, token
            )
        )
        if (SongIdentity.normalizeText(resolved.title) == SongIdentity.normalizeText(query.title)) return null
        return query.copy(title = resolved.title, artist = resolved.artist, album = resolved.album)
    }

    fun fetchCandidateLyrics(
        candidate: LyricsCandidate,
        target: SongIdentity,
        token: LyricsLookupCancellationToken
    ): ManualLyricsFetchResult {
        token.throwIfCancellationRequested()
        val cached = cachedResults[cacheKey(candidate.source.key, candidate.id)]
        val result = cached ?: run {
            val provider = providerFor(candidate.source)
                ?: return ManualLyricsFetchResult.Unavailable(LyricsUnavailableReason.SOURCE_EMPTY)
            fetchFromProvider(provider, candidate.song, token, wantWords = true)
                ?: return ManualLyricsFetchResult.Unavailable(LyricsUnavailableReason.SOURCE_EMPTY)
        }
        val reason = result.manualUnavailableReason()
        return if (reason == null) {
            ManualLyricsFetchResult.Available(result)
        } else {
            ManualLyricsFetchResult.Unavailable(reason)
        }
    }

    fun searchWordRecordings(
        source: ManualWordSource,
        query: SongIdentity,
        page: Int,
        keyword: String,
        token: LyricsLookupCancellationToken
    ): ManualWordPage {
        token.throwIfCancellationRequested()
        if (page > 1) {
            return ManualWordPage(emptyList(), page = page, hasMore = false, keyword = keyword)
        }
        val provider = wordProviderFor(source)
        val effectiveQuery = if (keyword.isNotBlank()) {
            query.copy(title = keyword.trim(), artist = "")
        } else {
            query
        }
        val result = fetchFromProvider(provider, effectiveQuery, token, wantWords = true)
            ?: return ManualWordPage(emptyList(), page = page, hasMore = false, keyword = keyword)

        val matchedTitle = result.matchedTitle.ifBlank { effectiveQuery.title }
        val matchedArtist = result.matchedArtist.ifBlank { effectiveQuery.artist }
        val matchedAlbum = result.matchedAlbum.ifBlank { effectiveQuery.album }
        val matchedDurationMs = if (result.matchedDurationMs > 0L) result.matchedDurationMs else effectiveQuery.durationMs
        val recId = buildCandidateId(source.key, matchedTitle, matchedArtist, matchedDurationMs)
        cachedResults[cacheKey(source.key, recId)] = result

        val score = TrackMatcher.score(
            query.title, query.artist, query.album, query.durationMs,
            matchedTitle, matchedArtist, matchedAlbum, matchedDurationMs
        ).total.toDouble()

        val recording = ManualWordRecording(
            source = source,
            id = recId,
            song = SongIdentity(matchedTitle, matchedArtist, matchedAlbum, matchedDurationMs),
            score = score,
            related = true
        )
        return ManualWordPage(listOf(recording), page = 1, hasMore = false, keyword = keyword)
    }

    fun loadWordRecordingDetails(
        recording: ManualWordRecording,
        token: LyricsLookupCancellationToken
    ): ManualWordDetails {
        token.throwIfCancellationRequested()
        val result = cachedResults[cacheKey(recording.source.key, recording.id)]
            ?: fetchFromProvider(wordProviderFor(recording.source), recording.song, token, wantWords = true)
            ?: return ManualWordDetails()
        if (result.manualUnavailableReason() != null) {
            return ManualWordDetails(plainTextOnly = result.isUntimed)
        }
        val version = ManualWordVersion(
            id = recording.id,
            source = recording.source,
            song = recording.song,
            lyrics = result
        )
        return ManualWordDetails(versions = listOf(version))
    }

    fun loadWordOption(
        option: ManualWordOption,
        token: LyricsLookupCancellationToken
    ): ManualWordDetails = loadWordRecordingDetails(option.recording, token)

    fun apply(
        target: SongIdentity,
        result: LyricsProviderResult,
        token: LyricsLookupCancellationToken,
        approvedRevision: String?
    ): Boolean {
        require(result.manualUnavailableReason() == null) { "Invalid lyrics cannot be applied" }
        require(result.access?.isExpired() != true) { "Preview expired" }
        return committer.applySelection(target, result, token, approvedRevision)
    }

    fun protectedRevision(target: SongIdentity): String? = committer.protectedRevision(target)

    private fun providerFor(source: LyricsSearchSource): LyricsProvider? = when (source) {
        LyricsSearchSource.LRCLIB -> LrclibLyricsProvider
        LyricsSearchSource.LIRIQU -> LiriquLyricsProvider
        LyricsSearchSource.NETEASE -> NeteaseLyricsProvider
        LyricsSearchSource.QQ -> QqLyricsProvider
        LyricsSearchSource.KUGOU -> KugouLyricsProvider
        LyricsSearchSource.LOCAL_ONLY -> null
    }

    private fun wordProviderFor(source: ManualWordSource): LyricsProvider = when (source) {
        ManualWordSource.NETEASE -> NeteaseLyricsProvider
        ManualWordSource.QQ -> QqLyricsProvider
        ManualWordSource.KUGOU -> KugouLyricsProvider
    }

    private fun fetchFromProvider(
        provider: LyricsProvider,
        query: SongIdentity,
        token: LyricsLookupCancellationToken,
        wantWords: Boolean
    ): LyricsProviderResult? {
        val request = LyricsLookupRequest(
            context = context,
            title = query.title,
            artist = query.artist,
            album = query.album,
            durationMs = query.durationMs,
            cancellationToken = token,
            wantWords = wantWords
        )
        val result = provider.fetch(request)
        return result.getOrElse { error ->
            if (error is CancellationException) throw error
            if (error is LyricsLookupException) throw error
            throw LyricsLookupException(
                providerId = provider.id,
                providerName = provider.name,
                errorType = LyricsLookupErrorType.NetworkError,
                detailMessage = error.message ?: "Lyrics request failed",
                cause = error
            )
        }
    }

    private fun cacheKey(sourceKey: String, id: String): String = "$sourceKey:$id"

    private fun buildCandidateId(
        sourceKey: String,
        title: String,
        artist: String,
        durationMs: Long
    ): String = "$sourceKey:${title.trim().lowercase()}|${artist.trim().lowercase()}|$durationMs".hashCode().toUInt().toString(16)
}

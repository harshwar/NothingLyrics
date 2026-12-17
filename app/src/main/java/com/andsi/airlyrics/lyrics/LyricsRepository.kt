package com.andsi.airlyrics.lyrics

import com.andsi.airlyrics.core.model.LyricsSearchMode
import android.content.Context
import android.util.Log
import com.andsi.airlyrics.BuildConfig
import com.andsi.airlyrics.core.prefs.prefs
import com.andsi.airlyrics.lyrics.matching.MatchVerdict
import com.andsi.airlyrics.lyrics.matching.TrackMatcher
import com.andsi.airlyrics.lyrics.providers.KugouLyricsProvider
import com.andsi.airlyrics.lyrics.providers.LiriquLyricsProvider
import com.andsi.airlyrics.lyrics.providers.LocalLyricsProvider
import com.andsi.airlyrics.lyrics.providers.LrclibLyricsProvider
import com.andsi.airlyrics.lyrics.providers.NeteaseLyricsProvider
import com.andsi.airlyrics.lyrics.providers.QqLyricsProvider
import com.andsi.airlyrics.lyrics.storage.LyricsStorage
import com.andsi.airlyrics.lyrics.storage.SongAliasStore
import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.core.model.LyricsSearchSource
import com.andsi.airlyrics.core.model.LyricsSettings
import java.util.concurrent.CancellationException
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

object LyricsRepository {
    private val onlineLyricsProviders = mapOf(
        LyricsSearchSource.LRCLIB to LrclibLyricsProvider,
        LyricsSearchSource.LIRIQU to LiriquLyricsProvider,
        LyricsSearchSource.NETEASE to NeteaseLyricsProvider,
        LyricsSearchSource.QQ to QqLyricsProvider,
        LyricsSearchSource.KUGOU to KugouLyricsProvider,
    )

    fun lookupLyricsForPlayback(
        context: Context,
        settings: LyricsSettings,
        title: String,
        artist: String,
        album: String = "",
        durationMs: Long,
        cancellationToken: LyricsLookupCancellationToken? = null,
        spotifyTrackId: String? = null,
        onOnlineLookup: (() -> Unit)? = null,
        bypassNegativeCache: Boolean = false,
    ): Result<LyricsProviderResult?> = lookupLyricsWithProviders(
        context, onlineLyricsProviders, settings, title, artist, album, durationMs,
        cancellationToken, spotifyTrackId, onOnlineLookup, bypassNegativeCache,
    )

    internal fun lookupLyricsWithProviders(
        context: Context,
        onlineLyricsProviders: Map<LyricsSearchSource, LyricsProvider>,
        settings: LyricsSettings,
        title: String,
        artist: String,
        album: String = "",
        durationMs: Long,
        cancellationToken: LyricsLookupCancellationToken? = null,
        spotifyTrackId: String? = null,
        onOnlineLookup: (() -> Unit)? = null,
        bypassNegativeCache: Boolean = false,
    ): Result<LyricsProviderResult?> {
        val song = SongIdentity(title, artist, album, durationMs)
        registerConfirmedAliases(context.applicationContext, song)
        val token = cancellationToken ?: LyricsLookupCancellationToken(song.storageKey(), 0L)
        return runCatching {
            LyricsSearchCoordinator.begin(song, token, LyricsSearchOrigin.Automatic, LyricsSearchMode.Original).use { lease ->
                val committer = LyricsResultCommitter(context)
                LyricsRepositoryEngine(
                    localLyricsProvider = LocalLyricsProvider,
                    onlineLyricsProviders = onlineLyricsProviders,
                    settingsReader = { settings },
                    wordByWordLyricsReader = AndroidWordByWordLyricsReader,
                    commitOnlineResult = { request, result ->
                        committer.commitLookup(
                            lease = lease,
                            target = song,
                            request = request,
                            result = result,
                            saveLyricsText = settings.autoSaveLocal,
                            wordByWordEnabled = settings.wordByWordLyricsEnabled,
                        )
                    },
                    lookupLogger = AndroidLyricsLookupLogger,
                ).lookupLyricsForPlayback(
                    context = context,
                    title = title,
                    artist = artist,
                    album = album,
                    durationMs = durationMs,
                    cancellationToken = token,
                    spotifyTrackId = spotifyTrackId,
                    onOnlineLookup = onOnlineLookup,
                    bypassNegativeCache = bypassNegativeCache,
                ).getOrThrow().let { result ->
                    token.throwIfCancellationRequested()
                    if (!settings.wordByWordLyricsEnabled) result?.copy(wordByWordLines = emptyList()) else result
                }
            }
        }
    }

    fun clearNegativeCache(context: Context) {
        LyricsNegativeCache.clearAll(context)
    }

    fun clearNegativeCacheEntry(context: Context, title: String, artist: String, durationMs: Long) {
        LyricsNegativeCache.clearEntry(context, title, artist, durationMs)
    }

    private fun registerConfirmedAliases(context: Context, song: SongIdentity) = Unit
}

private const val NON_MUSIC_DURATION_MS = 12L * 60L * 1000L

internal object LyricsNegativeCache {
    private const val PREFS_NAME = "lyrics_negative_cache"
    private const val TTL_MS = 30L * 60L * 1000L

    private fun key(title: String, artist: String, durationMs: Long): String {
        val normTitle = TrackMatcher.normalizeText(title)
        val normArtist = TrackMatcher.normalizeArtist(artist)
        val durationSec = (durationMs / 1000L).coerceAtLeast(0L)
        return "$normTitle|$normArtist|$durationSec"
    }

    fun isCachedNotFound(
        context: Context,
        title: String,
        artist: String,
        durationMs: Long,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val store = prefs(context, PREFS_NAME)
        val k = key(title, artist, durationMs)
        val recordedAt = store.getLong(k, -1L)
        if (recordedAt <= 0L) return false
        if (nowMs - recordedAt >= TTL_MS) {
            store.edit { remove(k) }
            return false
        }
        return true
    }

    fun markNotFound(
        context: Context,
        title: String,
        artist: String,
        durationMs: Long,
        nowMs: Long = System.currentTimeMillis()
    ) {
        prefs(context, PREFS_NAME).setLong(key(title, artist, durationMs), nowMs)
    }

    fun clearEntry(context: Context, title: String, artist: String, durationMs: Long) {
        prefs(context, PREFS_NAME).edit { remove(key(title, artist, durationMs)) }
    }

    fun clearAll(context: Context) {
        prefs(context, PREFS_NAME).edit { clear() }
    }
}

internal object LyricsMetadataGuard {
    private val AD_TITLE_REGEX = Regex(
        "^(?:ad|ads|advertisement|commercial|sponsored(?:\\s+message)?|spotify\\s+ad|audio\\s+ad|promo)$",
        RegexOption.IGNORE_CASE
    )
    private val AD_CONTAINS_REGEX = Regex(
        "\\b(?:advertisement|sponsored\\s+by|paid\\s+promotion)\\b",
        RegexOption.IGNORE_CASE
    )

    fun isAdvertisement(title: String, artist: String): Boolean {
        val t = title.trim()
        val a = artist.trim()
        if (t.isEmpty()) return true
        return AD_TITLE_REGEX.matches(t) ||
            AD_TITLE_REGEX.matches(a) ||
            AD_CONTAINS_REGEX.containsMatchIn(t) ||
            AD_CONTAINS_REGEX.containsMatchIn(a)
    }

    fun isConfidentMatch(
        title: String,
        artist: String,
        album: String,
        durationMs: Long,
        result: LyricsProviderResult
    ): Boolean {
        val score = TrackMatcher.score(
            queryTitle = title,
            queryArtist = artist,
            queryAlbum = album,
            queryDurationMs = durationMs,
            candTitle = result.matchedTitle.ifBlank { title },
            candArtist = result.matchedArtist.ifBlank { artist },
            candAlbum = result.matchedAlbum,
            candDurationMs = result.matchedDurationMs
        )
        return score.verdict == MatchVerdict.ACCEPT
    }
}

private val wordLookupStartBudget = 4.seconds

internal class LyricsRepositoryEngine(
    private val localLyricsProvider: LyricsProvider,
    private val onlineLyricsProviders: Map<LyricsSearchSource, LyricsProvider>,
    private val settingsReader: (Context) -> LyricsSettings,
    private val wordByWordLyricsReader: WordByWordLyricsReader,
    private val commitOnlineResult: (LyricsLookupRequest, LyricsProviderResult) -> LyricsProviderResult,
    private val cachedOnlineLyricsReader: (LyricsProvider, LyricsLookupRequest) -> LyricsProviderResult? = { provider, request -> provider.cached(request) },
    private val lookupLogger: LyricsLookupLogger = LyricsLookupLogger { _, _, _, _, _, _, _ -> },
    private val timeSource: TimeSource = TimeSource.Monotonic,
) {
    fun lookupLyricsForPlayback(
        context: Context,
        title: String,
        artist: String,
        album: String = "",
        durationMs: Long,
        cancellationToken: LyricsLookupCancellationToken? = null,
        spotifyTrackId: String? = null,
        onOnlineLookup: (() -> Unit)? = null,
        bypassNegativeCache: Boolean = false,
    ): Result<LyricsProviderResult?> {
        val appContext = context.applicationContext
        return runCatching {
            cancellationToken?.throwIfCancellationRequested()
            val settings = settingsReader(context)
            val request = LyricsLookupRequest(
                context = appContext,
                title = title,
                artist = artist,
                album = album,
                durationMs = durationMs,
                cancellationToken = cancellationToken,
                spotifyTrackId = spotifyTrackId,
                wantWords = settings.wordByWordLyricsEnabled,
            )
            fun commit(result: LyricsProviderResult): LyricsProviderResult {
                cancellationToken?.throwIfCancellationRequested()
                return commitOnlineResult(request, result)
            }

            localLyricsProvider.fetch(request).getOrThrow()?.let { local ->
                com.andsi.airlyrics.core.logging.AppLogStore.log("Lyrics", "Local hit for '${title}' (${durationMs}ms)")
                return@runCatching attachLocalWordByWordLyricsIfAvailable(
                    appContext, local, title, artist, durationMs, request.wantWords,
                )
            }

            val wordSources = if (request.wantWords) settings.lyricsSearchSources.distinct().filter {
                onlineLyricsProviders[it]?.supportsWordTiming == true
            } else emptyList()
            for (source in wordSources) {
                val cached = cachedOnlineLyricsReader(onlineLyricsProviders.getValue(source), request)
                cancellationToken?.throwIfCancellationRequested()
                if (cached?.precision == LyricsPrecision.WORD) return@runCatching cached
            }
            if (!settings.autoSearchOnline) {
                com.andsi.airlyrics.core.logging.AppLogStore.log("Lyrics", "Auto online search disabled for '${title}'")
                return@runCatching null
            }
            if (LyricsMetadataGuard.isAdvertisement(title, artist)) return@runCatching null
            if (!bypassNegativeCache && LyricsNegativeCache.isCachedNotFound(appContext, title, artist, durationMs)) {
                com.andsi.airlyrics.core.logging.AppLogStore.log("Lyrics", "Skipped '${title}' (${durationMs}ms): negative cache hit")
                return@runCatching null
            }
            cancellationToken?.throwIfCancellationRequested()
            onOnlineLookup?.invoke()

            val prefetched = mutableMapOf<LyricsSearchSource, PrefetchedLyrics>()
            val searchStart = timeSource.markNow()
            var mixed: LyricsProviderResult? = null
            var lineFallback: LyricsProviderResult? = null
            for (source in wordSources) {
                cancellationToken?.throwIfCancellationRequested()
                if ((lineFallback != null) && (searchStart.elapsedNow() >= wordLookupStartBudget)) break
                val started = timeSource.markNow()
                val result = try {
                    onlineLyricsProviders.getValue(source).fetch(request).getOrThrow()
                } catch (e: Exception) {
                    cancellationToken?.throwIfCancellationRequested()
                    if (e is CancellationException) throw e
                    prefetched[source] = PrefetchedLyrics(Result.failure(e), started.elapsedNow().inWholeMilliseconds)
                    continue
                }
                cancellationToken?.throwIfCancellationRequested()
                prefetched[source] = PrefetchedLyrics(Result.success(result), started.elapsedNow().inWholeMilliseconds)
                if (result == null || !result.hasUsableLyrics() || result.isUntimed) continue
                if (lineFallback == null) lineFallback = result
                if (result.precision != LyricsPrecision.WORD) continue
                if (result.wordByWordLines.none { it.isLineOnly && !it.isBackground }) {
                    return@runCatching commit(result)
                }
                if (mixed == null) mixed = result
            }
            mixed?.let { return@runCatching commit(it) }
            val onlineLyricsResult = try {
                lookupOnlineLyrics(settings.lyricsSearchSources, request, prefetched)
            } catch (error: Exception) {
                cancellationToken?.throwIfCancellationRequested()
                if (error is CancellationException) throw error
                lineFallback ?: prefetched.values.firstNotNullOfOrNull { attempt ->
                    attempt.result.getOrNull()?.takeIf { it.isUntimed }
                } ?: throw error
            }
            cancellationToken?.throwIfCancellationRequested()
            val guardedOnline = onlineLyricsResult?.takeIf { result ->
                durationMs <= NON_MUSIC_DURATION_MS ||
                    LyricsMetadataGuard.isConfidentMatch(title, artist, album, durationMs, result)
            }
            if (guardedOnline == null) {
                com.andsi.airlyrics.core.logging.AppLogStore.log(
                    "Lyrics",
                    "Not found for '${title}' (${durationMs}ms) [raw=${onlineLyricsResult != null}]"
                )
                LyricsNegativeCache.markNotFound(appContext, title, artist, durationMs)
                return@runCatching null
            }
            LyricsNegativeCache.clearEntry(appContext, title, artist, durationMs)
            val committed = commit(guardedOnline)
            attachLocalWordByWordLyricsIfAvailable(appContext, committed, title, artist, durationMs, request.wantWords)
        }
    }

    private data class PrefetchedLyrics(
        val result: Result<LyricsProviderResult?>,
        val elapsedMs: Long
    )

    private fun lookupOnlineLyrics(
        sources: List<LyricsSearchSource>,
        request: LyricsLookupRequest,
        preloaded: Map<LyricsSearchSource, PrefetchedLyrics> = emptyMap()
    ): LyricsProviderResult? {
        val orderedSources = sources.distinct()
        var lookupError: Throwable? = null
        var textFallback: LyricsProviderResult? = null
        for ((index, source) in orderedSources.withIndex()) {
            request.cancellationToken?.throwIfCancellationRequested()
            val provider = checkNotNull(onlineLyricsProviders[source]) {
                "No online lyrics provider registered for source: ${source.key}"
            }
            lookupLogger.logProviderProgress(
                provider = provider,
                priority = index + 1,
                total = orderedSources.size,
                stage = LyricsLookupProviderStage.ATTEMPT,
                debug = BuildConfig.DEBUG
            )

            val prefetch = preloaded[source]
            val started = timeSource.markNow()
            val result = try {
                if (prefetch != null) {
                    prefetch.result.getOrThrow()
                } else {
                    fetchWithRetry(provider, request)
                }
            } catch (error: Throwable) {
                request.cancellationToken?.throwIfCancellationRequested()
                if (error is CancellationException) {
                    throw error
                }
                lookupLogger.logProviderFailure(
                    provider = provider,
                    title = request.title,
                    artist = request.artist,
                    durationMs = request.durationMs,
                    error = error,
                    elapsedMs = prefetch?.elapsedMs ?: started.elapsedNow().inWholeMilliseconds,
                    debug = BuildConfig.DEBUG
                )
                if (provider.continueOnFailure) {
                    lookupError = error
                    continue
                }
                if (textFallback != null) { lookupError = error; continue }
                throw error
            }

            request.cancellationToken?.throwIfCancellationRequested()
            if (result == null || !result.hasUsableLyrics()) {
                lookupLogger.logProviderProgress(
                    provider = provider,
                    priority = index + 1,
                    total = orderedSources.size,
                    stage = LyricsLookupProviderStage.MISS,
                    debug = BuildConfig.DEBUG
                )
                continue
            }

            lookupLogger.logProviderProgress(
                provider = provider,
                priority = index + 1,
                total = orderedSources.size,
                stage = LyricsLookupProviderStage.MATCH,
                debug = BuildConfig.DEBUG
            )
            if (result.isUntimed) {
                if (textFallback == null) textFallback = result
                continue
            }
            return result
        }
        textFallback?.let { return it }
        lookupError?.let { throw it }
        return null
    }

    private fun fetchWithRetry(
        provider: LyricsProvider,
        request: LyricsLookupRequest
    ): LyricsProviderResult? {
        val backoffMs = longArrayOf(250L, 600L)
        var lastError: Throwable? = null
        for (attempt in 1..3) {
            request.cancellationToken?.throwIfCancellationRequested()
            val outcome = provider.fetch(request)
            if (outcome.isSuccess) return outcome.getOrNull()
            val err = outcome.exceptionOrNull() ?: break
            request.cancellationToken?.throwIfCancellationRequested()
            if (err is CancellationException) throw err
            lastError = err
            val transient = err is java.io.IOException ||
                (err is LyricsLookupException && (
                    err.errorType == LyricsLookupErrorType.NetworkError ||
                        err.errorType == LyricsLookupErrorType.RateLimited ||
                        err.errorType == LyricsLookupErrorType.HttpError
                    ))
            if (!transient || attempt >= 3) break
            try {
                Thread.sleep(backoffMs[(attempt - 1).coerceAtMost(backoffMs.lastIndex)])
            } catch (ie: InterruptedException) {
                Thread.currentThread().interrupt()
                throw CancellationException("Interrupted during retry backoff").initCause(ie)
            }
        }
        throw (lastError ?: IllegalStateException("Lyrics fetch failed"))
    }

    private fun attachLocalWordByWordLyricsIfAvailable(
        context: Context,
        result: LyricsProviderResult,
        title: String,
        artist: String,
        durationMs: Long,
        enabled: Boolean
    ): LyricsProviderResult {
        if (result.isUntimed) return result
        if (!enabled) return if (result.wordByWordLines.isEmpty()) result else result.copy(wordByWordLines = emptyList())
        if (result.access != null || result.selectedManually) return result

        val cachedWordByWordLines = wordByWordLyricsReader.read(
            context = context,
            title = title,
            artist = artist,
            durationMs = durationMs,
            unisonOrigin = result.unisonOrigin,
        )
        if (cachedWordByWordLines.isEmpty()) return result

        return result.copy(wordByWordLines = cachedWordByWordLines)
    }
}

internal fun interface WordByWordLyricsReader {
    fun read(
        context: Context,
        title: String,
        artist: String,
        durationMs: Long,
        unisonOrigin: UnisonLyricsOrigin?,
    ): List<WordByWordLine>
}

internal fun interface LyricsLookupLogger {
    fun logProviderFailure(
        provider: LyricsProvider,
        title: String,
        artist: String,
        durationMs: Long,
        error: Throwable,
        elapsedMs: Long,
        debug: Boolean
    )

    fun logProviderProgress(
        provider: LyricsProvider,
        priority: Int,
        total: Int,
        stage: LyricsLookupProviderStage,
        debug: Boolean
    ) = Unit
}

internal enum class LyricsLookupProviderStage(val logValue: String) {
    ATTEMPT("provider_attempt"),
    MISS("provider_miss"),
    MATCH("provider_match")
}

private object AndroidWordByWordLyricsReader : WordByWordLyricsReader {
    override fun read(
        context: Context,
        title: String,
        artist: String,
        durationMs: Long,
        unisonOrigin: UnisonLyricsOrigin?,
    ): List<WordByWordLine> = LyricsStorage.readPlaybackWords(context, title, artist, durationMs, unisonOrigin)
}

internal object AndroidLyricsLookupLogger : LyricsLookupLogger {
    override fun logProviderFailure(
        provider: LyricsProvider,
        title: String,
        artist: String,
        durationMs: Long,
        error: Throwable,
        elapsedMs: Long,
        debug: Boolean
    ) {
        val type = (error as? LyricsLookupException)?.errorType ?: LyricsLookupErrorType.Unknown
        val message = "source=${provider.id} lookup failed type=$type elapsedMs=$elapsedMs"
        if (debug) {
            Log.w("AirLyricsLyrics", "$message title=$title artist=$artist durationMs=$durationMs", error)
        } else {
            Log.w("AirLyricsLyrics", message)
        }
    }

    override fun logProviderProgress(
        provider: LyricsProvider,
        priority: Int,
        total: Int,
        stage: LyricsLookupProviderStage,
        debug: Boolean
    ) {
        if (!debug) return
        Log.d(
            "AirLyricsLyrics",
            "stage=${stage.logValue} source=${provider.id} priority=$priority/$total"
        )
    }
}

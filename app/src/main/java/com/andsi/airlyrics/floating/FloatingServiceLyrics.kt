package com.andsi.airlyrics.floating

import com.andsi.airlyrics.core.model.LyricsSearchMode
import com.andsi.airlyrics.lyrics.LyricsSearchCoordinator
import com.andsi.airlyrics.core.model.SongIdentity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.ImageSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import com.andsi.airlyrics.R
import com.andsi.airlyrics.design.theme.ThemeStateHolder
import com.andsi.airlyrics.ui.blackscreen.BlackScreenLyricsBus
import com.andsi.airlyrics.i18n.lyrics.localizedUnisonAttributionTitle
import com.andsi.airlyrics.i18n.lyrics.localizedLyricsLookupMessage
import com.andsi.airlyrics.lyrics.LyricsChange
import com.andsi.airlyrics.lyrics.LyricsChangeKind
import com.andsi.airlyrics.lyrics.LyricsLookupException
import com.andsi.airlyrics.lyrics.LyricsProviderResult
import com.andsi.airlyrics.lyrics.lyricsAttribution
import com.andsi.airlyrics.media.displayText
import com.andsi.airlyrics.media.model.CurrentMediaInfo
import com.andsi.airlyrics.media.toSongIdentity
import com.andsi.airlyrics.settings.store.LyricsOffsetStore
import com.andsi.airlyrics.settings.store.LyricsSettingsStore

internal fun FloatingLyricsService.shouldSyncLyrics(): Boolean {
    if (!currentMedia.isPlaying) return false
    return (isWindowControllerReady() && windowController.isVisible) || isBlackScreenLyricsActive
}

internal fun FloatingLyricsService.startLyricsSync() {
    syncHandler.removeCallbacks(syncRunnable)
    if (!shouldSyncLyrics()) return

    renderer.refresh()
    scheduleNextLyricsSync()
}

internal fun FloatingLyricsService.scheduleNextLyricsSync() {
    syncHandler.removeCallbacks(syncRunnable)
    if (shouldSyncLyrics()) syncHandler.postDelayed(syncRunnable, lyricsSyncIntervalMs())
}

internal fun FloatingLyricsService.stopLyricsSync() {
    syncHandler.removeCallbacks(syncRunnable)
}

internal fun FloatingLyricsService.lyricsSyncIntervalMs(): Long {
    return renderer.nextSyncDelayMs(if (renderer.isWordByWordActive()) 40L else 300L)
}

internal fun FloatingLyricsService.applyLyricsOffset(offsetMs: Long) {
    if (renderer.setLyricsOffset(offsetMs)) {
        renderer.refresh()
        scheduleNextLyricsSync()
    }
}

internal fun FloatingLyricsService.reloadCurrentLyrics() {
    if (currentMedia.isEmpty) {
        clearLyricsState { getString(R.string.ui_waiting_for_media_message) }
        return
    }

    val playbackLyricsKey = currentMedia.playbackLyricsKey()
    val lookupRequestKey = currentMedia.lyricsLookupRequestKey(
        nonce = "reload|${SystemClock.uptimeMillis()}"
    )
    lastPlaybackLyricsKey = playbackLyricsKey
    lastLookupSpotifyTrackId = currentMedia.spotifyTrackId
    activeLyricsLookupRequestKey = lookupRequestKey
    loadLyricsForSong(
        media = currentMedia,
        lookupRequestKey = lookupRequestKey
    )
}

internal fun FloatingLyricsService.handleLyricsChanged(change: LyricsChange) {
    com.andsi.airlyrics.core.logging.AppLogStore.log(
        "LyricsSync",
        "Broadcast change=${change.kind} target=${change.target?.title ?: "library"}"
    )
    if (currentMedia.isEmpty) return
    if (change.target?.let { !currentMedia.toSongIdentity().matchesTitleAndArtist(it) } == true) return

    val currentSong = currentMedia.toSongIdentity()
    automaticOnlineLookupSuppressedSong = when (change.kind) {
        LyricsChangeKind.LIBRARY_CHANGED -> return
        LyricsChangeKind.DELETED -> currentSong
        LyricsChangeKind.UPDATED -> automaticOnlineLookupSuppressedSong
            ?.takeUnless(currentSong::matchesTitleAndArtist)
    }
    reloadCurrentLyrics()
}

internal fun FloatingLyricsService.clearLyricsState(message: () -> String) {
    lastPlaybackLyricsKey = null
    lastLookupSpotifyTrackId = null
    automaticOnlineLookupSuppressedSong = null
    activeLyricsLookupRequestKey = null
    lyricsLookupRunner.cancelActive()
    renderer.clear()
    val statusMsg = message()
    renderer.show { statusMsg }
    BlackScreenLyricsBus.update(currentLine = statusMsg, isPlaying = false)
    resetLyricsAvailability()
}

internal fun FloatingLyricsService.loadLyricsForSong(
    media: CurrentMediaInfo,
    lookupRequestKey: LyricsLookupRequestKey,
) {
    val suppressAutomaticOnlineLookup = isAutomaticOnlineLookupSuppressed(media)
    val lookupSettings = LyricsSettingsStore.getSettings(this).let { settings ->
        if (suppressAutomaticOnlineLookup) {
            settings.copy(autoSearchOnline = false)
        } else {
            settings
        }
    }
    if (LyricsSearchCoordinator.manualMode(media.toSongIdentity()) != null) {
        showManualLyricsSearch(media.toSongIdentity())
        return
    }
    showTrackLoadingCard(media)
    markLyricsLoading(media.playbackLyricsKey())

    lyricsLookupRunner.submit(
        requestKey = lookupRequestKey.value,
        lookup = { token -> lookupLyricsForMedia(media, lookupSettings, token) },
        callback = { completedLookupRequestKey, result ->
            if (activeLyricsLookupRequestKey == LyricsLookupRequestKey(completedLookupRequestKey)) {
                activeLyricsLookupRequestKey = null
                applyLyricsResult(result = result, media = media)
            }
        }
    )
}

internal fun FloatingLyricsService.applyLyricsResult(
    result: Result<LyricsProviderResult?>,
    media: CurrentMediaInfo
) {
    val lyricsResult = result.getOrNull()
    if (lyricsResult?.isUntimed == true) {
        showUntimedLyricsStatus(media, lyricsResult.access)
        return
    }
    val lineLrc = lyricsResult?.lineLrc
    val attribution = lyricsAttribution(lyricsResult?.unisonOrigin, lyricsResult?.access) { localizedUnisonAttributionTitle() }
    renderer.setLyricsAccess(lyricsResult?.access, attribution)

    if (lineLrc != null) {
        renderer.setLyricsOffset(LyricsOffsetStore.getOffsetMs(this, media.toSongIdentity()))
        val resolvedWordLines = if (lyricsResult.wordByWordLines.isNotEmpty()) {
            lyricsResult.wordByWordLines
        } else if (com.andsi.airlyrics.features.settings.WordSyncSettingsStore.load(this).highlightEnabled) {
            val wsKey = com.andsi.airlyrics.features.word_sync.WordSyncRepository.normalizeTrackKey(media.title, media.artist)
            com.andsi.airlyrics.features.word_sync.WordSyncRepository.loadSaved(this, wsKey)
                ?.let { com.andsi.airlyrics.features.word_sync.WordSyncRepository.toWordByWordLines(it) }
                .orEmpty()
        } else {
            emptyList()
        }
        val availability = renderer.parseAndShow(
            lineLrc = lineLrc,
            translatedLrc = lyricsResult.translatedLrc,
            wordByWordLines = resolvedWordLines,
            emptyText = { getString(R.string.ui_parsed_lyrics_are_empty) + "\n" + media.displayText }
        )
        if (availability == ParsedLyricsAvailability.AVAILABLE) {
            markLyricsAvailable(media.playbackLyricsKey())
            val appCtx = applicationContext
            val songTitle = media.title
            val songArtist = media.artist
            kotlin.concurrent.thread(name = "romanized-cache-warm", isDaemon = true) {
                runCatching {
                    com.andsi.airlyrics.lyrics.romanization.RomanizedLyricsCacheStore.getOrGenerate(
                        context = appCtx,
                        title = songTitle,
                        artist = songArtist,
                        originalLrc = lineLrc
                    )
                }
            }
        } else {
            markLyricsUnavailable(media.playbackLyricsKey())
        }
        scheduleNextLyricsSync()
        return
    }

    renderer.clear()
    val failureText = lookupFailureText(result.exceptionOrNull(), media)
    com.andsi.airlyrics.core.logging.AppLogStore.log(
        "LyricsSync",
        "Showing fallback/not-found for '${media.title}': ${result.exceptionOrNull()?.message ?: "null result"}"
    )
    renderer.show { failureText }
    BlackScreenLyricsBus.update(currentLine = failureText, meta = media.displayText, isPlaying = playbackClock.isPlaying)
    markLyricsUnavailable(media.playbackLyricsKey())
}

internal fun FloatingLyricsService.showTrackLoadingCard(media: CurrentMediaInfo, holdMinMs: Long = 0L) {
    val song = media.toSongIdentity()
    val cardBuilder: () -> CharSequence = {
        val art = BlackScreenLyricsBus.state.value.albumArt
        val theme = ThemeStateHolder.current()
        val density = resources.displayMetrics.density
        val titleText = media.title.ifBlank { media.displayText }
        val artistText = media.artist.trim()
        SpannableStringBuilder().apply {
            if (art != null && !art.isRecycled) {
                val sizePx = (40 * density).toInt().coerceAtLeast(32)
                val drawable = cachedTrackArtDrawable(resources, art, sizePx, 8f * density)
                append(" ")
                setSpan(ImageSpan(drawable, ImageSpan.ALIGN_CENTER), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                append("  ")
            }
            val titleStart = length
            append(titleText)
            setSpan(StyleSpan(Typeface.BOLD), titleStart, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (artistText.isNotBlank()) {
                append('\n')
                val artistStart = length
                append(artistText)
                setSpan(RelativeSizeSpan(0.78f), artistStart, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(
                    ForegroundColorSpan(theme.overlaySecondaryLine),
                    artistStart,
                    length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }
    }
    if (holdMinMs > 0L) {
        renderer.startTrackIntroHold(
            durationMs = holdMinMs,
            title = media.title,
            artist = media.artist,
            song = song,
            cardBuilder = cardBuilder
        )
    } else {
        BlackScreenLyricsBus.setLoading(
            loading = true,
            title = media.title,
            artist = media.artist,
            song = song
        )
        renderer.showStyled(cardBuilder)
    }
}

private var cachedArtSourceRef: java.lang.ref.WeakReference<Bitmap>? = null
private var cachedArtSizePx: Int = 0
private var cachedArtDrawable: BitmapDrawable? = null

private fun cachedTrackArtDrawable(
    resources: android.content.res.Resources,
    source: Bitmap,
    sizePx: Int,
    radiusPx: Float
): BitmapDrawable {
    val existing = cachedArtDrawable
    if (existing != null && !existing.bitmap.isRecycled && cachedArtSizePx == sizePx && cachedArtSourceRef?.get() === source) {
        return existing
    }
    val rounded = roundedArtBitmap(source, sizePx, radiusPx)
    return BitmapDrawable(resources, rounded).apply {
        setBounds(0, 0, sizePx, sizePx)
    }.also {
        cachedArtSourceRef = java.lang.ref.WeakReference(source)
        cachedArtSizePx = sizePx
        cachedArtDrawable = it
    }
}

internal fun clearCachedTrackArtDrawable() {
    cachedArtSourceRef = null
    cachedArtSizePx = 0
    cachedArtDrawable = null
}

private fun roundedArtBitmap(source: Bitmap, sizePx: Int, radiusPx: Float): Bitmap {
    val safeSource = if (source.config == Bitmap.Config.HARDWARE) {
        source.copy(Bitmap.Config.ARGB_8888, false) ?: source
    } else {
        source
    }
    val scaled = Bitmap.createScaledBitmap(safeSource, sizePx, sizePx, true)
    if (safeSource !== source && safeSource !== scaled) {
        safeSource.recycle()
    }
    val output = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(output)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val rect = RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat())
    canvas.drawRoundRect(rect, radiusPx, radiusPx, paint)
    paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
    canvas.drawBitmap(scaled, 0f, 0f, paint)
    if (scaled !== source) {
        scaled.recycle()
    }
    return output
}

private fun FloatingLyricsService.showUntimedLyricsStatus(
    media: CurrentMediaInfo,
    access: com.andsi.airlyrics.lyrics.LyricsAccess? = null
) {
    stopLyricsSync()
    renderer.clear()
    renderer.setLyricsAccess(access)
    renderer.show { "${media.displayText}\n${getString(R.string.ui_untimed_lyrics_unavailable)}" }
    markLyricsUnavailable(media.playbackLyricsKey())
}

internal fun FloatingLyricsService.lookupFailureText(error: Throwable?, media: CurrentMediaInfo): String {
    val lookupError = error as? LyricsLookupException
    return if (lookupError != null) {
        "${media.displayText}\n${localizedLyricsLookupMessage(lookupError)}"
    } else {
        notFoundText(media)
    }
}

internal fun FloatingLyricsService.notFoundText(media: CurrentMediaInfo): String {
    return if (isAutomaticOnlineLookupSuppressed(media)) {
        "${media.displayText}\n${getString(R.string.ui_lyrics_removed_auto_search_paused)}"
    } else if (!LyricsSettingsStore.isAutoSearchOnlineEnabled(this)) {
        "${getString(R.string.ui_using_local_lyrics_only)}\n${media.displayText}\n${getString(R.string.ui_local_file_not_found)}"
    } else {
        "${media.displayText}\n${getString(R.string.ui_lyrics_not_found)}"
    }
}

internal fun FloatingLyricsService.isAutomaticOnlineLookupSuppressed(
    media: CurrentMediaInfo
): Boolean {
    return automaticOnlineLookupSuppressedSong
        ?.matchesTitleAndArtist(media.toSongIdentity()) == true
}

internal fun FloatingLyricsService.showManualLyricsSearch(song: SongIdentity) {
    val mode = LyricsSearchCoordinator.manualMode(song) ?: return
    lyricsLookupRunner.cancelActive()
    activeLyricsLookupRequestKey = null
    renderer.show {
        getString(if (mode == LyricsSearchMode.International)
            R.string.ui_searching_international_title else R.string.ui_searching_online_again) + "\n" + currentMedia.displayText
    }
    markLyricsLoading(currentMedia.playbackLyricsKey())
}

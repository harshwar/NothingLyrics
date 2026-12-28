package com.andsi.airlyrics.floating

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.session.MediaSessionManager
import android.net.Uri
import android.service.notification.NotificationListenerService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.net.URL
import com.andsi.airlyrics.R
import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.media.AlbumArtCacheStore
import com.andsi.airlyrics.media.CurrentMediaReader
import com.andsi.airlyrics.media.MediaNotificationListenerService
import com.andsi.airlyrics.media.MediaSourceStore
import com.andsi.airlyrics.media.model.CurrentMediaInfo
import com.andsi.airlyrics.media.toSongIdentity
import com.andsi.airlyrics.settings.store.LyricsOffsetStore
import com.andsi.airlyrics.settings.store.QuickFloatingStore
import com.andsi.airlyrics.settings.store.ThemeSettingsStore
import com.andsi.airlyrics.ui.theme.ColourEngineController

internal fun FloatingLyricsService.shouldObserveSelectedMedia(): Boolean {
    return isWindowControllerReady() &&
        QuickFloatingStore.isDesiredVisible(this) &&
        (windowController.isVisible || autoHideState.shouldHide || autoHiddenForDisplayScope) &&
        !selectedSourcePackage.isNullOrBlank()
}

internal fun FloatingLyricsService.startSelectedMediaObservation() {
    if (!shouldObserveSelectedMedia()) {
        stopSelectedMediaObservation()
        return
    }

    refreshSelectedCurrentMediaInfo()
    scheduleSelectedCurrentMediaInfoRefresh()
}

internal fun FloatingLyricsService.stopSelectedMediaObservation() {
    syncHandler.removeCallbacks(currentMediaRefreshRunnable)
}

internal fun FloatingLyricsService.scheduleSelectedCurrentMediaInfoRefresh() {
    syncHandler.removeCallbacks(currentMediaRefreshRunnable)
    if (shouldObserveSelectedMedia()) {
        val intervalMs = if (currentMedia.isPlaying && shouldSyncLyrics()) {
            maxOf(FloatingLyricsService.CURRENT_MEDIA_REFRESH_INTERVAL_MS, 3000L)
        } else {
            5000L
        }
        syncHandler.postDelayed(currentMediaRefreshRunnable, intervalMs)
    }
}

internal fun FloatingLyricsService.refreshSelectedCurrentMediaInfo() {
    if (!shouldObserveSelectedMedia()) return

    val media = readSelectedCurrentMediaInfo()
    if (media != null) {
        val prev = currentMedia
        val sameTrack = !prev.isEmpty &&
            prev.sourcePackage == media.sourcePackage &&
            prev.title == media.title &&
            prev.artist == media.artist &&
            prev.album == media.album &&
            prev.durationMs == media.durationMs &&
            prev.isPlaying == media.isPlaying &&
            prev.spotifyTrackId == media.spotifyTrackId
        val driftMs = kotlin.math.abs(media.positionMs - playbackClock.estimatedPositionMs())
        if (sameTrack && driftMs < 900L) return
        applyCurrentMediaInfo(media)
    } else {
        selectedSourcePackage?.let(::handleMediaSourceLost)
    }
}

internal fun FloatingLyricsService.applyCurrentMediaInfo(media: CurrentMediaInfo): Boolean {
    if (media.title.isBlank()) return false
    if (!shouldAcceptMediaUpdate(media.sourcePackage)) return false
    if (!mediaSnapshotGate.markAcceptedIfFresh(media)) {
        return false
    }

    val song = media.toSongIdentity()
    val wasSameSong = !currentMedia.isEmpty && currentMedia.toSongIdentity().matchesTitleAndArtist(song)
    val prevEstimatedPos = maxOf(currentMedia.positionMs, playbackClock.estimatedPositionMs())
    val restartedSameSong = wasSameSong &&
        (media.positionMs + 2500L < prevEstimatedPos || (prevEstimatedPos > 2500L && media.positionMs < 2500L))
    val manualRestart = com.andsi.airlyrics.ui.blackscreen.BlackScreenLyricsBus.consumeManualRestartPending()
    currentMedia = media
    playbackClock.update(media.positionMs, media.isPlaying)
    com.andsi.airlyrics.ui.blackscreen.BlackScreenLyricsBus.updatePlaying(media.isPlaying)
    updateColourEngineForMedia(media)
    if (!wasSameSong || restartedSameSong || manualRestart) {
        if (!restartedSameSong && !manualRestart) {
            playbackClock.reset()
        }
        showTrackLoadingCard(media, holdMinMs = 2000L)
        syncHandler.removeCallbacksAndMessages(INTRO_HOLD_TOKEN)
        syncHandler.postAtTime({
            renderer.tick()
            scheduleNextLyricsSync()
        }, INTRO_HOLD_TOKEN, android.os.SystemClock.uptimeMillis() + 2050L)
    }

    syncHandler.removeCallbacks(mediaRestoreRunnable)
    mediaRestoreAttempt = 0

    renderer.setLyricsOffset(LyricsOffsetStore.getOffsetMs(this, song))
    renderer.updateSpicyPlayback()
    reevaluateAutoHide()

    val playbackLyricsKey = media.playbackLyricsKey()
    if (automaticOnlineLookupSuppressedSong != null &&
        !isAutomaticOnlineLookupSuppressed(media)
    ) {
        automaticOnlineLookupSuppressedSong = null
    }
    val samePlayback = playbackLyricsKey == lastPlaybackLyricsKey ||
        (wasSameSong && autoHideState.lyricsAvailability == LyricsAvailability.AVAILABLE)
    val idArrived = media.spotifyTrackId != null && media.spotifyTrackId != lastLookupSpotifyTrackId
    val retryWithId = samePlayback && idArrived &&
        autoHideState.lyricsAvailability != LyricsAvailability.AVAILABLE &&
        !isAutomaticOnlineLookupSuppressed(media) &&
        com.andsi.airlyrics.settings.store.LyricsSettingsStore.isAutoSearchOnlineEnabled(this)
    if (samePlayback && !retryWithId) {
        if (renderer.isTrackIntroHoldActive()) {
            renderer.tick()
        } else {
            renderer.tick()
        }
        scheduleNextLyricsSync()
        return true
    }
    lastLookupSpotifyTrackId = media.spotifyTrackId

    val lookupRequestKey = media.lyricsLookupRequestKey()
    lastPlaybackLyricsKey = playbackLyricsKey
    activeLyricsLookupRequestKey = lookupRequestKey
    loadLyricsForSong(media = media, lookupRequestKey = lookupRequestKey)

    return true
}

internal fun CurrentMediaInfo.playbackLyricsKey(): PlaybackLyricsKey {
    val songKey = toSongIdentity().storageKey()
    val normalizedAlbum = SongIdentity.normalizeText(album)
    return PlaybackLyricsKey("$sourcePackage|$songKey|$normalizedAlbum")
}

internal fun CurrentMediaInfo.lyricsLookupRequestKey(nonce: String? = null): LyricsLookupRequestKey {
    val playbackKey = playbackLyricsKey()
    return LyricsLookupRequestKey(
        listOfNotNull(playbackKey.value, spotifyTrackId?.let { "spotify:$it" }, nonce).joinToString("|")
    )
}

internal fun FloatingLyricsService.scheduleCurrentMediaRestore() {
    syncHandler.removeCallbacks(mediaRestoreRunnable)
    mediaRestoreAttempt = 0
    syncHandler.post(mediaRestoreRunnable)
}

internal fun FloatingLyricsService.restoreCurrentMediaOrRetry() {
    if (!currentMedia.isEmpty) return
    if (!QuickFloatingStore.isDesiredVisible(this)) return
    if (!isWindowControllerReady() || !windowController.isVisible) return
    if (selectedSourcePackage.isNullOrBlank()) return

    val restored = readSelectedCurrentMediaInfo()
        ?.let(::applyCurrentMediaInfo)
        ?: false

    if (restored) return

    if (mediaRestoreAttempt == 0) {
        requestNotificationListenerRebind()
    }

    val delay = FloatingLyricsService.MEDIA_RESTORE_RETRY_DELAYS_MS
        .getOrNull(mediaRestoreAttempt++)
        ?: return

    syncHandler.postDelayed(mediaRestoreRunnable, delay)
}

internal fun FloatingLyricsService.readSelectedCurrentMediaInfo(): CurrentMediaInfo? {
    return CurrentMediaReader.readSelectedCurrentMedia(
        context = this,
        selectedPackage = selectedSourcePackage
    )
}

internal fun FloatingLyricsService.requestNotificationListenerRebind() {
    val component = ComponentName(
        this,
        MediaNotificationListenerService::class.java
    )

    runCatching {
        NotificationListenerService.requestRebind(component)
    }
}

internal fun FloatingLyricsService.handleMediaSourceLost(sourcePackage: String) {
    if (sourcePackage.isBlank()) return
    if (sourcePackage != selectedSourcePackage) return
    if (currentMedia.isEmpty || currentMedia.sourcePackage != sourcePackage) return

    currentMedia = currentMedia.copy(
        isPlaying = false,
        positionMs = playbackClock.pause()
    )
    com.andsi.airlyrics.ui.blackscreen.BlackScreenLyricsBus.updatePlaying(false)
    com.andsi.airlyrics.ui.blackscreen.BlackScreenLyricsBus.updateArtwork(null)
    ColourEngineController.onMediaUpdated(
        context = this,
        trackKey = null,
        bitmap = null,
        uri = null,
        isDark = ThemeSettingsStore.isDark(this)
    )
    renderer.refresh()
    reevaluateAutoHide()
}

internal fun FloatingLyricsService.syncSelectedMediaSource() {
    val packageName = MediaSourceStore.getSelectedPackage(this)
    if (selectedSourcePackage == packageName) return

    selectedSourcePackage = packageName
    syncHandler.removeCallbacks(mediaRestoreRunnable)
    mediaRestoreAttempt = 0
    currentMedia = CurrentMediaInfo.Empty
    playbackClock.reset()
    renderer.setLyricsOffset(0L)
    ColourEngineController.onMediaUpdated(
        context = this,
        trackKey = null,
        bitmap = null,
        uri = null,
        isDark = ThemeSettingsStore.isDark(this)
    )

    clearLyricsState {
        getString(
            if (packageName == null) {
                R.string.ui_no_media_source_status
            } else {
                R.string.ui_media_source_waiting_status
            }
        )
    }

    startSelectedMediaObservation()
    if (packageName != null && isWindowControllerReady() &&
        windowController.isVisible && currentMedia.isEmpty
    ) {
        scheduleCurrentMediaRestore()
    }
}

private fun FloatingLyricsService.updateColourEngineForMedia(media: CurrentMediaInfo) {
    val (rawBitmap, uri) = readMediaArtwork(media.sourcePackage)
    val bitmap = rawBitmap ?: AlbumArtCacheStore.get(this, media.album, media.title, media.artist)
    if (rawBitmap != null) {
        AlbumArtCacheStore.putAsync(this, media.album, media.title, media.artist, rawBitmap, serviceScope)
    }
    com.andsi.airlyrics.ui.blackscreen.BlackScreenLyricsBus.updateTrack(
        title = media.title,
        artist = media.artist,
        albumArt = bitmap,
        song = media.toSongIdentity()
    )
    val trackKey = "${media.sourcePackage}\u0000${media.title}\u0000${media.artist}"
    if (rawBitmap == null && !media.isEmpty) {
        if (uri != null) {
            serviceScope.launch(Dispatchers.IO) {
                val decoded = runCatching {
                    val scheme = uri.scheme?.lowercase()
                    if (scheme == "http" || scheme == "https") {
                        URL(uri.toString()).openStream().use(BitmapFactory::decodeStream)
                    } else {
                        contentResolver.openInputStream(uri)?.use(BitmapFactory::decodeStream)
                    }
                }.getOrNull()
                if (decoded != null) {
                    AlbumArtCacheStore.putAsync(
                        this@updateColourEngineForMedia,
                        media.album,
                        media.title,
                        media.artist,
                        decoded,
                        serviceScope
                    )
                    syncHandler.post {
                        deliverArtworkUpdate(trackKey, decoded, uri)
                    }
                }
            }
        }
        for (delayMs in longArrayOf(120L, 350L, 700L)) {
            syncHandler.postDelayed({
                if (currentMedia.isEmpty) return@postDelayed
                val nowKey = "${currentMedia.sourcePackage}\u0000${currentMedia.title}\u0000${currentMedia.artist}"
                if (nowKey != trackKey) return@postDelayed
                if (com.andsi.airlyrics.ui.blackscreen.BlackScreenLyricsBus.state.value.albumArt != null) return@postDelayed
                val (retryBmp, retryUri) = readMediaArtwork(currentMedia.sourcePackage)
                if (retryBmp != null) {
                    AlbumArtCacheStore.putAsync(
                        this,
                        currentMedia.album,
                        currentMedia.title,
                        currentMedia.artist,
                        retryBmp,
                        serviceScope
                    )
                }
                if (retryBmp != null || retryUri != null) {
                    deliverArtworkUpdate(trackKey, retryBmp, retryUri)
                }
            }, delayMs)
        }
    }
    ColourEngineController.onMediaUpdated(
        context = this,
        trackKey = trackKey,
        bitmap = bitmap,
        uri = uri,
        isDark = ThemeSettingsStore.isDark(this)
    )
}

private fun FloatingLyricsService.deliverArtworkUpdate(
    expectedKey: String,
    bitmap: Bitmap?,
    uri: Uri?
) {
    if (currentMedia.isEmpty) return
    val nowKey = "${currentMedia.sourcePackage}\u0000${currentMedia.title}\u0000${currentMedia.artist}"
    if (nowKey != expectedKey) return
    com.andsi.airlyrics.ui.blackscreen.BlackScreenLyricsBus.updateArtwork(bitmap)
    ColourEngineController.onMediaUpdated(
        context = this,
        trackKey = expectedKey,
        bitmap = bitmap,
        uri = uri,
        isDark = ThemeSettingsStore.isDark(this)
    )
    if (renderer.isTrackIntroHoldActive()) {
        renderer.tick()
    }
}

private fun FloatingLyricsService.readMediaArtwork(packageName: String): Pair<Bitmap?, Uri?> {
    val manager = getSystemService(MediaSessionManager::class.java) ?: return null to null
    val component = ComponentName(this, MediaNotificationListenerService::class.java)
    val controllers = runCatching { manager.getActiveSessions(component) }.getOrNull().orEmpty()
    val controller = CurrentMediaReader.selectedController(controllers, packageName)
        ?: controllers.firstOrNull { it.packageName == packageName }
        ?: return null to null
    val metadata = controller.metadata ?: return null to null
    val bitmap = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
        ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_ART)
        ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
    val uriString = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
        ?: metadata.getString(MediaMetadata.METADATA_KEY_ART_URI)
        ?: metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)
    val uri = uriString?.takeIf { it.isNotBlank() }?.let { runCatching { Uri.parse(it) }.getOrNull() }
    return bitmap to uri
}

private const val INTRO_HOLD_TOKEN = "intro_hold_token"

private fun FloatingLyricsService.shouldAcceptMediaUpdate(sourcePackage: String): Boolean {
    if (sourcePackage.isBlank()) return false

    val selectedPackage = selectedSourcePackage ?: return false
    return sourcePackage == selectedPackage
}

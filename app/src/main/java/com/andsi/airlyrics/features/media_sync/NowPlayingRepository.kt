package com.andsi.airlyrics.features.media_sync

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import com.andsi.airlyrics.settings.store.ThemeSettingsStore
import com.andsi.airlyrics.ui.pages.media.decodeMediaArtwork
import com.andsi.airlyrics.ui.theme.ColourEngineController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class NowPlayingSnapshot(
    val trackKey: String,
    val packageName: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val artworkBitmap: Bitmap?,
    val artworkUri: Uri?,
    val spotifyTrackId: String? = null,
    val updatedAtMs: Long = System.currentTimeMillis()
)

/**
 * Single source of truth for currently playing track metadata and preloaded artwork.
 * Clears stale artwork immediately on track change and triggers precomputed colour extraction
 * even when the main Activity UI is not open.
 */
internal object NowPlayingRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val artworkCache = LruCache<String, Bitmap>(8)
    private var preloadJob: Job? = null

    private val _snapshot = MutableStateFlow<NowPlayingSnapshot?>(null)
    val snapshot: StateFlow<NowPlayingSnapshot?> = _snapshot.asStateFlow()

    fun buildTrackKey(packageName: String?, title: String?, artist: String?, album: String? = null): String {
        val pkg = packageName.orEmpty().trim()
        val t = title.orEmpty().trim().lowercase()
        val a = artist.orEmpty().trim().lowercase()
        val al = album.orEmpty().trim().lowercase()
        return "$pkg\u0000$t\u0000$a\u0000$al"
    }

    fun update(
        context: Context,
        packageName: String?,
        title: String?,
        artist: String?,
        album: String?,
        durationMs: Long,
        bitmap: Bitmap?,
        uri: Uri?,
        spotifyTrackId: String? = null
    ) {
        val cleanTitle = title.orEmpty().trim()
        val cleanArtist = artist.orEmpty().trim()
        if (cleanTitle.isEmpty() && cleanArtist.isEmpty() && packageName.isNullOrBlank()) {
            preloadJob?.cancel()
            _snapshot.value = null
            ColourEngineController.onMediaUpdated(
                context = context.applicationContext,
                trackKey = null,
                bitmap = null,
                uri = null,
                isDark = ThemeSettingsStore.isDark(context)
            )
            return
        }

        val trackKey = buildTrackKey(packageName, cleanTitle, cleanArtist, album)
        val previous = _snapshot.value
        val trackChanged = previous?.trackKey != trackKey
        val validBitmap = bitmap?.takeUnless { it.isRecycled }
            ?: artworkCache.get(trackKey)?.takeUnless { it.isRecycled }

        if (validBitmap != null) {
            artworkCache.put(trackKey, validBitmap)
        }

        val next = NowPlayingSnapshot(
            trackKey = trackKey,
            packageName = packageName.orEmpty(),
            title = cleanTitle,
            artist = cleanArtist,
            album = album.orEmpty().trim(),
            durationMs = durationMs.coerceAtLeast(0L),
            artworkBitmap = if (trackChanged) validBitmap else (validBitmap ?: previous?.artworkBitmap),
            artworkUri = if (trackChanged) uri else (uri ?: previous?.artworkUri),
            spotifyTrackId = spotifyTrackId
        )
        _snapshot.value = next

        val isDark = ThemeSettingsStore.isDark(context)
        ColourEngineController.onMediaUpdated(
            context = context.applicationContext,
            trackKey = trackKey,
            bitmap = next.artworkBitmap,
            uri = next.artworkUri,
            isDark = isDark
        )

        if (next.artworkBitmap == null && next.artworkUri != null) {
            preloadJob?.cancel()
            val targetUri = next.artworkUri
            val appCtx = context.applicationContext
            preloadJob = scope.launch {
                val decoded = withContext(Dispatchers.IO) {
                    decodeMediaArtwork(appCtx, targetUri, 256)
                }?.takeUnless { it.isRecycled }
                if (decoded != null && _snapshot.value?.trackKey == trackKey) {
                    artworkCache.put(trackKey, decoded)
                    _snapshot.value = _snapshot.value?.copy(artworkBitmap = decoded)
                    ColourEngineController.onMediaUpdated(
                        context = appCtx,
                        trackKey = trackKey,
                        bitmap = decoded,
                        uri = targetUri,
                        isDark = ThemeSettingsStore.isDark(appCtx)
                    )
                }
            }
        }
    }
}

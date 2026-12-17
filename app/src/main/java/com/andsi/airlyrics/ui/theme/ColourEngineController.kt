package com.andsi.airlyrics.ui.theme

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.andsi.airlyrics.design.colour.AlbumColourEngine
import com.andsi.airlyrics.design.colour.ColourEngineConfig
import com.andsi.airlyrics.design.theme.NothingPalette
import com.andsi.airlyrics.design.theme.ThemeStateHolder
import com.andsi.airlyrics.media.mediaArtworkRefreshKey
import com.andsi.airlyrics.ui.pages.media.decodeMediaArtwork
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Coordinates AlbumColourEngine with media playback artwork updates,
 * enforcing the 1.5s stale-art guard and off-main-thread extraction.
 */
internal object ColourEngineController {
    private const val STALE_ART_GUARD_MS = 500L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())

    private var lastTrackKey: String? = null
    private var lastArtworkKey: String? = null
    private var lastBitmap: Bitmap? = null
    private var computeJob: Job? = null
    private var staleArtRunnable: Runnable? = null

    fun onMediaUpdated(
        context: Context,
        trackKey: String?,
        bitmap: Bitmap?,
        uri: Uri?,
        isDark: Boolean
    ) {
        val config = ColourEnginePreferences.load(context, isDark)

        val artworkKey = when {
            bitmap != null -> bitmap.mediaArtworkRefreshKey()
            uri != null -> "uri:$uri"
            else -> null
        }

        if (trackKey == null) {
            cancelStaleGuard()
            lastTrackKey = null
            lastArtworkKey = null
            lastBitmap = null
            if (!config.locked) {
                applyTheme(context, null, config)
            }
            return
        }

        val trackChanged = trackKey != lastTrackKey
        val artworkChanged = artworkKey != lastArtworkKey
        lastTrackKey = trackKey

        if (trackChanged && bitmap == null && uri == null) {
            // Stale-art guard: wait briefly for new artwork to arrive if none is present yet,
            // even when the previous track had artwork.
            cancelStaleGuard()
            val pendingRunnable = Runnable {
                staleArtRunnable = null
                lastArtworkKey = null
                resolveAndApply(context.applicationContext, null, null, null, config)
            }
            staleArtRunnable = pendingRunnable
            handler.postDelayed(pendingRunnable, STALE_ART_GUARD_MS)
            return
        }

        if (trackChanged && !artworkChanged) {
            cancelStaleGuard()
            resolveAndApply(context.applicationContext, bitmap, uri, artworkKey, config)
            return
        }

        if (artworkChanged) {
            cancelStaleGuard()
            lastArtworkKey = artworkKey
            resolveAndApply(context.applicationContext, bitmap, uri, artworkKey, config)
        }
    }

    fun reapplyConfig(context: Context, isDark: Boolean, immediate: Boolean = false) {
        val config = ColourEnginePreferences.load(context, isDark)
        val duration = if (immediate) 0L else ColourEnginePreferences.getTransitionDurationMs(context)
        val safeBitmap = lastBitmap?.takeUnless { it.isRecycled }
        applyTheme(context.applicationContext, safeBitmap, config, duration)
    }

    private fun resolveAndApply(
        context: Context,
        bitmap: Bitmap?,
        uri: Uri?,
        artworkKey: String?,
        config: ColourEngineConfig
    ) {
        computeJob?.cancel()
        computeJob = scope.launch {
            val resolvedBitmap = when {
                bitmap != null && !bitmap.isRecycled -> bitmap
                uri != null -> withContext(Dispatchers.IO) {
                    decodeMediaArtwork(context, uri, 256)
                }
                else -> null
            }
            val resolvedKey = resolvedBitmap?.mediaArtworkRefreshKey() ?: artworkKey
            lastBitmap = resolvedBitmap
            lastArtworkKey = resolvedKey
            com.andsi.airlyrics.ui.blackscreen.BlackScreenLyricsBus.updateArtwork(resolvedBitmap)
            if (config.locked) return@launch
            val duration = ColourEnginePreferences.getTransitionDurationMs(context)
            val theme = withContext(Dispatchers.Default) {
                val safe = resolvedBitmap?.takeUnless { it.isRecycled }
                AlbumColourEngine.computeTheme(safe, config)
            }
            ThemeStateHolder.transitionTo(theme, duration)
        }
    }

    private fun applyTheme(
        context: Context,
        bitmap: Bitmap?,
        config: ColourEngineConfig,
        durationMs: Long = ColourEnginePreferences.getTransitionDurationMs(context)
    ) {
        computeJob?.cancel()
        if (bitmap == null || (!config.appColoursEnabled && !config.overlayColoursEnabled)) {
            val fixed = NothingPalette.fixed(config.isDark, config.accentSource)
            if (durationMs <= 0L) ThemeStateHolder.applyImmediate(fixed)
            else ThemeStateHolder.transitionTo(fixed, durationMs)
            return
        }
        val safeBitmap = bitmap.takeUnless { it.isRecycled }
        computeJob = scope.launch {
            val theme = withContext(Dispatchers.Default) {
                AlbumColourEngine.computeTheme(safeBitmap?.takeUnless { it.isRecycled }, config)
            }
            if (durationMs <= 0L) ThemeStateHolder.applyImmediate(theme)
            else ThemeStateHolder.transitionTo(theme, durationMs)
        }
    }

    private fun cancelStaleGuard() {
        staleArtRunnable?.let { handler.removeCallbacks(it) }
        staleArtRunnable = null
    }
}

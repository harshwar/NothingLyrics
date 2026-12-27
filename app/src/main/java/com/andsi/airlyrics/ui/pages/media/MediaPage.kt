package com.andsi.airlyrics.ui.pages.media

import com.andsi.airlyrics.R

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.session.PlaybackState
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.ui.blackscreen.BlackScreenLyricsActivity
import com.andsi.airlyrics.ui.layout.ResponsivePage
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.model.MediaPageState
import com.andsi.airlyrics.ui.model.MediaSourceCardBinding
import com.andsi.airlyrics.ui.components.*
import com.andsi.airlyrics.ui.theme.*

internal class MediaPageBinding(
    val view: View,
    private val packages: Set<String>,
    private val currentMedia: CurrentMediaBinding?,
    private val players: List<MediaSourceCardBinding>
) {
    fun update(state: MediaPageState): Boolean {
        if (state.controllers.mapTo(mutableSetOf()) { it.packageName } != packages ||
            (state.selectedController != null) != (currentMedia != null)) return false
        currentMedia?.update(state)
        val controllers = state.controllers.associateBy { it.packageName }
        players.forEach { card ->
            val controller = controllers.getValue(card.packageName)
            card.update(controller, controller.packageName == state.selectedPackage)
        }
        return true
    }

    fun finish() {
        currentMedia?.finish()
        players.forEach(MediaSourceCardBinding::finish)
    }
}

internal class CurrentMediaBinding(
    private val host: MainUiHost,
    private val title: MediaRollingTextSlot,
    private val artist: MediaRollingTextSlot,
    private val artwork: MediaArtworkSwap,
    private val seekBar: DottedSliderView,
    private val elapsedView: TextView,
    private val durationView: TextView,
    private val playPauseBtn: TextView,
    private val isSeeking: () -> Boolean,
    private val onControllerChanged: (android.media.session.MediaController) -> Unit,
    private val onTickerStateChanged: (Boolean) -> Unit
) {
    fun update(state: MediaPageState) = with(host) {
        val controller = state.selectedController ?: return@with
        onControllerChanged(controller)
        title.show(state.selectedTitle.orEmpty().ifBlank { getString(R.string.ui_unknown_song) })
        val artistText = state.selectedArtist ?: getString(R.string.ui_unknown_artist)
        val appName = getAppName(controller.packageName)
        artist.show("$artistText · $appName", delayMs = 45L, stableSuffix = " · $appName")
        val trackKey = "${controller.packageName}\u0000${state.selectedTitle}\u0000${state.selectedArtist}"
        artwork.show(state.selectedArtworkBitmap, state.selectedArtworkUri, trackKey)
        val durMs = controller.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0L) ?: 0L
        com.andsi.airlyrics.features.media_sync.NowPlayingRepository.update(
            context = this,
            packageName = controller.packageName,
            title = state.selectedTitle,
            artist = state.selectedArtist,
            album = controller.metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM),
            durationMs = durMs,
            bitmap = state.selectedArtworkBitmap,
            uri = state.selectedArtworkUri
        )
        val isPlaying = controller.playbackState?.state == PlaybackState.STATE_PLAYING
        playPauseBtn.text = if (isPlaying) "PAUSE" else "PLAY"
        onTickerStateChanged(isPlaying)
        if (!isSeeking()) {
            updatePlaybackProgress(controller, seekBar, elapsedView, durationView)
        }
    }

    fun finish() {
        onTickerStateChanged(false)
        title.finish()
        artist.finish()
        artwork.finish()
    }
}

private fun formatMediaTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    return "%02d:%02d".format(java.util.Locale.ROOT, totalSec / 60L, totalSec % 60L)
}

private fun estimatePlaybackPositionMs(playbackState: PlaybackState?): Long {
    playbackState ?: return 0L
    val basePos = playbackState.position.coerceAtLeast(0L)
    if (playbackState.state != PlaybackState.STATE_PLAYING) return basePos
    val lastUpdate = playbackState.lastPositionUpdateTime
    if (lastUpdate <= 0L) return basePos
    val elapsed = (android.os.SystemClock.elapsedRealtime() - lastUpdate).coerceAtLeast(0L)
    val speed = playbackState.playbackSpeed.takeIf { it > 0f } ?: 1f
    return (basePos + (elapsed * speed).toLong()).coerceAtLeast(0L)
}

private fun updatePlaybackProgress(
    controller: android.media.session.MediaController,
    seekBar: DottedSliderView,
    elapsedView: TextView,
    durationView: TextView
) {
    val durMs = controller.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0L) ?: 0L
    val posMs = estimatePlaybackPositionMs(controller.playbackState).let {
        if (durMs > 0L) it.coerceAtMost(durMs) else it
    }
    seekBar.isEnabled = durMs > 0L
    seekBar.value = if (durMs > 0L) (posMs.toFloat() / durMs.toFloat()).coerceIn(0f, 1f) else 0f
    elapsedView.text = formatMediaTime(posMs)
    durationView.text = if (durMs > 0L) formatMediaTime(durMs) else "--:--"
}

internal fun createMediaPage(
    activity: MainUiHost,
    animateContent: Boolean = true,
    pageState: MediaPageState = activity.mediaPageState(),
    playerEntrance: MediaPlayerEntranceMotion? = null,
    artworkMotion: MediaArtworkMotionState = MediaArtworkMotionState(),
    onBound: ((MediaPageBinding) -> Unit)? = null
): View = with(activity) createMediaPage@ {
    val container = pageContainer(activity, animateChanges = animateContent)
    val controllers = pageState.controllers
    val selectedPackage = pageState.selectedPackage
    val selectedController = pageState.selectedController
    val notificationAccessGranted = hasNotificationListenerAccess()
    var currentMedia: CurrentMediaBinding? = null
    val players = mutableListOf<MediaSourceCardBinding>()

    container.addView(sectionTitle(activity, getString(R.string.ui_media)).apply {
        setTag(R.id.interaction_anchor, "media.heading")
    })

    val current = card(activity) {
        if (selectedController != null) {
            val isPlaying = selectedController.playbackState?.state == PlaybackState.STATE_PLAYING
            addView(nothingSectionHeader(activity, if (isPlaying) "NOW PLAYING" else "PAUSED").apply {
                setPadding(0, 0, 0, dp(8))
            })
            val title = pageState.selectedTitle
                .orEmpty()
                .ifBlank { getString(R.string.ui_unknown_song) }
            val artist = pageState.selectedArtist
                ?: getString(R.string.ui_unknown_artist)
            val appName = getAppName(selectedController.packageName)
            val artworkBitmap = pageState.selectedArtworkBitmap
            val artworkUri = pageState.selectedArtworkUri
            val trackKey = "${selectedController.packageName}\u0000${pageState.selectedTitle}\u0000${pageState.selectedArtist}"
            val titleView = MediaRollingTextSlot(activity, bigText(activity, title), MediaRollingRole.TITLE)
            val artistView = MediaRollingTextSlot(activity, normalText(activity, "$artist · $appName"))
            val artworkView = MediaArtworkSwap(activity, artworkMotion)
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
                addView(LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    )
                    addView(titleView)
                    addView(artistView)
                })
                addView(artworkView)
            })
            val elapsedView = TextView(activity).apply {
                applyDisplayStyle(activity, sizeSp = 28f)
                bindAppearance(this) { it.setTextColor(colorTextStrong) }
            }
            val durationView = TextView(activity).apply {
                applyCaptionStyle(activity, sizeSp = 13f, uppercase = true)
                bindAppearance(this) { it.setTextColor(colorTextMuted) }
            }
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.BOTTOM
                setPadding(0, dp(12), 0, dp(4))
                addView(elapsedView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(durationView)
            })
            var activeController: android.media.session.MediaController = selectedController
            var userSeeking = false
            lateinit var seekBar: DottedSliderView
            val progressHandler = android.os.Handler(android.os.Looper.getMainLooper())
            var progressTicking = false
            val progressTickRunnable = object : Runnable {
                override fun run() {
                    if (!progressTicking || !seekBar.isAttachedToWindow) return
                    if (!userSeeking) {
                        updatePlaybackProgress(activeController, seekBar, elapsedView, durationView)
                    }
                    if (activeController.playbackState?.state == PlaybackState.STATE_PLAYING) {
                        progressHandler.postDelayed(this, 250L)
                    } else {
                        progressTicking = false
                    }
                }
            }
            fun syncProgressTicker(playing: Boolean) {
                if (playing && seekBar.isAttachedToWindow) {
                    if (!progressTicking) {
                        progressTicking = true
                        progressHandler.removeCallbacks(progressTickRunnable)
                        progressHandler.postDelayed(progressTickRunnable, 250L)
                    }
                } else {
                    progressTicking = false
                    progressHandler.removeCallbacks(progressTickRunnable)
                }
            }
            seekBar = DottedSliderView(activity).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(36)
                )
                bindAppearance(this) { it.invalidate() }
                addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) {
                        val playingNow = activeController.playbackState?.state == PlaybackState.STATE_PLAYING
                        syncProgressTicker(playingNow)
                    }
                    override fun onViewDetachedFromWindow(v: View) {
                        syncProgressTicker(false)
                    }
                })
                onDragStart = { userSeeking = true }
                onValueChanged = { frac ->
                    if (userSeeking) {
                        val durMs = activeController.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0L) ?: 0L
                        if (durMs > 0L) elapsedView.text = formatMediaTime((frac * durMs).toLong())
                    }
                }
                onDragEnd = {
                    val durMs = activeController.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0L) ?: 0L
                    if (durMs > 0L) {
                        runCatching { activeController.transportControls.seekTo((value * durMs).toLong()) }
                    }
                    userSeeking = false
                }
                onDragCancel = { userSeeking = false }
            }
            updatePlaybackProgress(activeController, seekBar, elapsedView, durationView)
            addView(seekBar)

            val prevBtn = secondaryActionButton(activity, "PREV") {
                com.andsi.airlyrics.core.logging.AppLogStore.log("Media", "Previous pressed")
                runCatching { activeController.transportControls.skipToPrevious() }
            }
            lateinit var playPauseBtn: TextView
            playPauseBtn = secondaryActionButton(activity, if (isPlaying) "PAUSE" else "PLAY") {
                val playingNow = activeController.playbackState?.state == PlaybackState.STATE_PLAYING
                com.andsi.airlyrics.core.logging.AppLogStore.log("Media", if (playingNow) "Pause pressed" else "Play pressed")
                runCatching {
                    if (playingNow) activeController.transportControls.pause()
                    else activeController.transportControls.play()
                }
                playPauseBtn.text = if (playingNow) "PLAY" else "PAUSE"
                syncProgressTicker(!playingNow)
            }
            val nextBtn = secondaryActionButton(activity, "NEXT") {
                com.andsi.airlyrics.core.logging.AppLogStore.log("Media", "Next pressed")
                runCatching { activeController.transportControls.skipToNext() }
            }
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(8), 0, 0)
                addView(prevBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(6)
                })
                addView(playPauseBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.25f).apply {
                    marginEnd = dp(6)
                })
                addView(nextBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            })

            artworkView.show(artworkBitmap, artworkUri, trackKey)
            ColourEngineController.onMediaUpdated(
                context = activity,
                trackKey = trackKey,
                bitmap = artworkBitmap,
                uri = artworkUri,
                isDark = isDarkTheme()
            )
            currentMedia = CurrentMediaBinding(
                activity, titleView, artistView, artworkView,
                seekBar, elapsedView, durationView, playPauseBtn,
                isSeeking = { userSeeking },
                onControllerChanged = { activeController = it },
                onTickerStateChanged = { syncProgressTicker(it) }
            )
        } else {
            ColourEngineController.onMediaUpdated(
                context = activity,
                trackKey = null,
                bitmap = null,
                uri = null,
                isDark = isDarkTheme()
            )
            addView(label(activity, getString(R.string.ui_current_media), colorTextMuted))
            addView(TextView(activity).apply {
                text = getString(
                    if (notificationAccessGranted) R.string.ui_media_no_music
                    else R.string.ui_media_no_player
                )
                applyDisplayStyle(activity, sizeSp = 32f)
                bindAppearance(this) { it.setTextColor(colorTextStrong) }
            })
        }
    }.apply { setTag(R.id.interaction_anchor, "media.current") }
    container.addView(current)

    if (selectedController != null) {
        container.addView(spacer(activity, 12))
        container.addView(nothingSectionHeader(activity, getString(R.string.ui_active_players)).apply {
            setTag(R.id.interaction_anchor, "media.players.heading")
        })
        controllers.forEach { controller ->
            val source = mediaSourceCard(controller, controller.packageName == selectedPackage)
            players += source
            val sourceCard = source.view.apply {
                setTag(R.id.interaction_anchor, "media.player.${controller.packageName}")
            }
            val cardHolder = FrameLayout(activity).apply {
                layoutParams = sourceCard.layoutParams
                clipChildren = false
                clipToPadding = false
                addView(sourceCard, FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ))
            }
            playerEntrance?.bind(controller.packageName, cardHolder, dp(AirUiTokens.Motion.MediaPlayerEnterRiseDp).toFloat())
            container.addView(cardHolder)
        }
    }

    val action = if (selectedController == null && !notificationAccessGranted) {
        actionButton(activity, getString(R.string.ui_media_enable_notif_access)) {
            uiActions.openNotificationListenerSettings()
        }.apply {
            setTag(R.id.interaction_anchor, "media.notification_access")
        }
    } else {
        refreshMediaButton().apply {
            setTag(R.id.interaction_anchor, "media.refresh")
        }
    }
    container.addView(action)
    container.addView(secondaryActionButton(activity, "BLACK-SCREEN MODE") {
        val currentTitle = pageState.selectedTitle.orEmpty()
        val currentArtist = pageState.selectedArtist.orEmpty()
        val meta = listOf(currentTitle, currentArtist).filter { it.isNotBlank() }.joinToString(" · ")
        val intent = BlackScreenLyricsActivity.createIntent(
            context = activity.activity,
            currentLine = currentLyricsState().plainLyricsTitle?.ifBlank { null } ?: currentTitle.ifBlank { "No active lyrics" },
            nextLine = "",
            meta = meta
        )
        activity.startActivity(intent)
    })
    container.addView(secondaryActionButton(activity, "WORD SYNC EDITOR") {
        val currentTitle = pageState.selectedTitle.orEmpty()
        val currentArtist = pageState.selectedArtist.orEmpty()
        val durMs = pageState.selectedController?.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        activity.startActivity(
            com.andsi.airlyrics.features.word_sync.WordSyncEditorActivity.createIntent(
                context = activity.activity,
                title = currentTitle,
                artist = currentArtist,
                durationMs = durMs
            )
        )
    })
    val page = ResponsivePage(activity, container, "scroll.MEDIA.root")
    onBound?.invoke(MediaPageBinding(page, controllers.mapTo(mutableSetOf()) { it.packageName }, currentMedia, players))
    return page
}

internal fun decodeMediaArtwork(context: Context, uri: Uri, targetSize: Int): Bitmap? {
    return try {
        val scheme = uri.scheme?.lowercase()
        if (scheme == "http" || scheme == "https") {
            val conn = (java.net.URL(uri.toString()).openConnection() as java.net.HttpURLConnection).apply {
                connectTimeout = 4000
                readTimeout = 4000
            }
            val bytes = try {
                conn.inputStream.use { it.readBytes() }
            } finally {
                conn.disconnect()
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sampleSize = 1
            while (bounds.outWidth / (sampleSize * 2) >= targetSize &&
                bounds.outHeight / (sampleSize * 2) >= targetSize) {
                sampleSize *= 2
            }
            val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val resolver = context.contentResolver
        val boundsInput = resolver.openInputStream(uri) ?: return null
        boundsInput.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while (bounds.outWidth / (sampleSize * 2) >= targetSize &&
            bounds.outHeight / (sampleSize * 2) >= targetSize) {
            sampleSize *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    } catch (_: Exception) {
        null
    }
}

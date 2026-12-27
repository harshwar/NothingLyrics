package com.andsi.airlyrics.features.word_sync

import android.content.Context
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.net.Uri
import android.os.SystemClock

/**
 * Bridges external Android MediaSession players (Spotify, YT Music, local players)
 * and an optional in-app MediaPlayer for local audio files with 0.5x-1.0x speed control.
 * Always reports playback position in original 1.0x song timeline milliseconds (#47).
 */
internal class UnifiedPlaybackController(private val context: Context) {
    enum class SourceMode { EXTERNAL_MEDIA_SESSION, LOCAL_FILE }

    var sourceMode: SourceMode = SourceMode.EXTERNAL_MEDIA_SESSION
        private set

    private var mediaController: MediaController? = null
    private var localPlayer: MediaPlayer? = null
    private var localSpeed: Float = 1.0f
    private var localPrepared = false

    fun attachExternalController(controller: MediaController?) {
        mediaController = controller
    }

    fun loadLocalAudio(uri: Uri, initialSpeed: Float = 0.75f, onPrepared: () -> Unit, onError: (String) -> Unit) {
        releaseLocalPlayer()
        runCatching {
            val player = MediaPlayer().apply {
                setDataSource(context, uri)
                setOnPreparedListener { mp ->
                    localPrepared = true
                    sourceMode = SourceMode.LOCAL_FILE
                    setSpeed(initialSpeed)
                    onPrepared()
                }
                setOnErrorListener { _, what, extra ->
                    onError("Audio error ($what/$extra)")
                    true
                }
                prepareAsync()
            }
            localPlayer = player
        }.onFailure {
            onError(it.message ?: "Failed to open audio file")
        }
    }

    fun switchToExternal() {
        releaseLocalPlayer()
        sourceMode = SourceMode.EXTERNAL_MEDIA_SESSION
    }

    fun supportsSpeedControl(): Boolean = sourceMode == SourceMode.LOCAL_FILE && localPrepared

    fun getSpeed(): Float = if (sourceMode == SourceMode.LOCAL_FILE) localSpeed else 1.0f

    fun setSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 1.0f)
        localSpeed = clamped
        val player = localPlayer
        if (sourceMode == SourceMode.LOCAL_FILE && localPrepared && player != null) {
            runCatching {
                val wasPlaying = player.isPlaying
                player.playbackParams = PlaybackParams().setSpeed(clamped)
                if (!wasPlaying && player.isPlaying) {
                    player.pause()
                }
            }
        }
    }

    fun isPlaying(): Boolean {
        return if (sourceMode == SourceMode.LOCAL_FILE) {
            localPrepared && (localPlayer?.isPlaying == true)
        } else {
            mediaController?.playbackState?.state == PlaybackState.STATE_PLAYING
        }
    }

    fun currentPositionMs(): Long {
        if (sourceMode == SourceMode.LOCAL_FILE) {
            return if (localPrepared) (localPlayer?.currentPosition?.toLong() ?: 0L).coerceAtLeast(0L) else 0L
        }
        val state = mediaController?.playbackState ?: return 0L
        val base = state.position.coerceAtLeast(0L)
        if (state.state != PlaybackState.STATE_PLAYING || state.lastPositionUpdateTime <= 0L) return base
        val elapsed = (SystemClock.elapsedRealtime() - state.lastPositionUpdateTime).coerceAtLeast(0L)
        val spd = state.playbackSpeed.takeIf { it > 0f } ?: 1f
        return (base + (elapsed * spd).toLong()).coerceAtLeast(0L)
    }

    fun play() {
        if (sourceMode == SourceMode.LOCAL_FILE) {
            if (localPrepared) localPlayer?.start()
        } else {
            runCatching { mediaController?.transportControls?.play() }
        }
    }

    fun pause() {
        if (sourceMode == SourceMode.LOCAL_FILE) {
            if (localPrepared && localPlayer?.isPlaying == true) localPlayer?.pause()
        } else {
            runCatching { mediaController?.transportControls?.pause() }
        }
    }

    fun togglePlayPause() {
        if (isPlaying()) pause() else play()
    }

    fun seekTo(ms: Long) {
        val target = ms.coerceAtLeast(0L)
        if (sourceMode == SourceMode.LOCAL_FILE) {
            if (localPrepared) localPlayer?.seekTo(target.toInt())
        } else {
            runCatching { mediaController?.transportControls?.seekTo(target) }
        }
    }

    fun release() {
        releaseLocalPlayer()
        mediaController = null
    }

    private fun releaseLocalPlayer() {
        localPrepared = false
        runCatching { localPlayer?.release() }
        localPlayer = null
    }
}

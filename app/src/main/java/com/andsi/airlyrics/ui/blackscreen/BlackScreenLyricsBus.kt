package com.andsi.airlyrics.ui.blackscreen

import android.graphics.Bitmap
import com.andsi.airlyrics.core.model.SongIdentity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class BlackScreenLyricsState(
    val currentLine: String = "",
    val nextLine: String = "",
    val meta: String = "",
    val title: String = "",
    val artist: String = "",
    val albumArt: Bitmap? = null,
    val isLoadingLyrics: Boolean = false,
    val isBeforeFirstLine: Boolean = false,
    val isPlaying: Boolean = true,
    val paceFactor: Float = 0.5f,
    val song: SongIdentity? = null
)

object BlackScreenLyricsBus {
    private val _state = MutableStateFlow(BlackScreenLyricsState())
    val state: StateFlow<BlackScreenLyricsState> = _state.asStateFlow()

    fun update(
        currentLine: String,
        nextLine: String = "",
        meta: String = "",
        isPlaying: Boolean? = null,
        isBeforeFirstLine: Boolean = false,
        paceFactor: Float? = null
    ) {
        val prev = _state.value
        val next = prev.copy(
            currentLine = currentLine,
            nextLine = nextLine,
            meta = meta,
            isLoadingLyrics = false,
            isBeforeFirstLine = isBeforeFirstLine,
            isPlaying = isPlaying ?: prev.isPlaying,
            paceFactor = paceFactor ?: prev.paceFactor
        )
        if (prev != next) {
            _state.value = next
        }
    }

    fun updatePlaying(playing: Boolean) {
        val prev = _state.value
        if (prev.isPlaying != playing) {
            _state.value = prev.copy(isPlaying = playing)
        }
    }

    fun updateTrack(
        title: String,
        artist: String,
        albumArt: Bitmap?,
        song: SongIdentity?
    ) {
        val prev = _state.value
        _state.value = prev.copy(
            title = title,
            artist = artist,
            albumArt = albumArt ?: if (song != null && prev.song?.matchesTitleAndArtist(song) == true) prev.albumArt else null,
            song = song
        )
    }

    fun updateArtwork(albumArt: Bitmap?) {
        val prev = _state.value
        if (prev.albumArt !== albumArt) {
            _state.value = prev.copy(albumArt = albumArt)
        }
    }

    @Volatile
    private var manualRestartPendingAtMs: Long = 0L

    fun markManualRestartPending() {
        manualRestartPendingAtMs = android.os.SystemClock.uptimeMillis()
    }

    fun consumeManualRestartPending(windowMs: Long = 5000L): Boolean {
        val markedAt = manualRestartPendingAtMs
        if (markedAt <= 0L) return false
        manualRestartPendingAtMs = 0L
        return android.os.SystemClock.uptimeMillis() - markedAt <= windowMs
    }

    fun setLoading(loading: Boolean, title: String? = null, artist: String? = null, song: SongIdentity? = null) {
        val prev = _state.value
        _state.value = prev.copy(
            isLoadingLyrics = loading,
            isBeforeFirstLine = false,
            title = title ?: prev.title,
            artist = artist ?: prev.artist,
            song = song ?: prev.song
        )
    }
}

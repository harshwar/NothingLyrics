package com.andsi.airlyrics.ui.blackscreen

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class BlackScreenLyricsState(
    val currentLine: String = "",
    val nextLine: String = "",
    val meta: String = ""
)

object BlackScreenLyricsBus {
    private val _state = MutableStateFlow(BlackScreenLyricsState())
    val state: StateFlow<BlackScreenLyricsState> = _state.asStateFlow()

    fun update(currentLine: String, nextLine: String = "", meta: String = "") {
        val next = BlackScreenLyricsState(currentLine, nextLine, meta)
        if (_state.value != next) {
            _state.value = next
        }
    }
}

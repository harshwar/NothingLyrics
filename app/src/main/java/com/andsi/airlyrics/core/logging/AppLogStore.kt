package com.andsi.airlyrics.core.logging

import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * In-memory ring buffer of recent app events (button clicks, lyrics lookups,
 * manual applies, OTA checks, and playback/visualizer actions) surfaced in Settings -> Logs.
 */
object AppLogStore {
    private const val MAX_ENTRIES = 400
    private val lock = Any()
    private val entries = ArrayDeque<String>(MAX_ENTRIES)
    private val timeFormat = ThreadLocal.withInitial {
        SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT)
    }

    fun log(tag: String, message: String) {
        val ts = timeFormat.get()?.format(Date()).orEmpty()
        val line = "[$ts] [$tag] $message"
        synchronized(lock) {
            if (entries.size >= MAX_ENTRIES) {
                entries.removeFirst()
            }
            entries.addLast(line)
        }
        runCatching { Log.d("NothingLogs", line) }
    }

    fun snapshot(): String = synchronized(lock) {
        if (entries.isEmpty()) "No logs recorded yet." else entries.joinToString("\n")
    }

    fun count(): Int = synchronized(lock) { entries.size }

    fun clear() = synchronized(lock) {
        entries.clear()
    }
}

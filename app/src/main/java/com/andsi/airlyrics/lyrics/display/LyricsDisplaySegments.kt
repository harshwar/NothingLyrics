package com.andsi.airlyrics.lyrics.display

import com.andsi.airlyrics.lyrics.WordByWordLine
import com.andsi.airlyrics.lyrics.WordByWordSegment
import com.andsi.airlyrics.lyrics.parser.LrcLine
import com.andsi.airlyrics.lyrics.romanization.RomanizationEngine
import com.andsi.airlyrics.lyrics.romanization.RomanizationOptions
import com.andsi.airlyrics.lyrics.romanization.RomanizationScript
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class LyricsRomanizationDisplayMode {
    ORIGINAL,
    ROMANIZED,
    AUTOMATIC
}

internal fun romanizeLineText(
    text: String,
    mode: LyricsRomanizationDisplayMode,
    options: RomanizationOptions = RomanizationOptions()
): String {
    if (mode == LyricsRomanizationDisplayMode.ORIGINAL || text.isBlank()) return text
    val script = RomanizationEngine.detectScript(text, options.languageHint)
    val shouldRomanize = when (mode) {
        LyricsRomanizationDisplayMode.ORIGINAL -> false
        LyricsRomanizationDisplayMode.ROMANIZED ->
            script != RomanizationScript.LATIN && script != RomanizationScript.OTHER
        LyricsRomanizationDisplayMode.AUTOMATIC ->
            script != RomanizationScript.LATIN &&
                script != RomanizationScript.OTHER &&
                script != RomanizationScript.CHINESE
    }
    if (!shouldRomanize) return text
    return RomanizationEngine.romanize(text, options).text
}

internal fun romanizeSegments(
    segments: List<WordByWordSegment>,
    mode: LyricsRomanizationDisplayMode,
    options: RomanizationOptions = RomanizationOptions()
): List<WordByWordSegment> {
    if (mode == LyricsRomanizationDisplayMode.ORIGINAL || segments.isEmpty()) return segments
    return segments.map { segment ->
        val romanized = romanizeLineText(segment.text, mode, options)
        if (romanized == segment.text) segment else segment.copy(text = romanized)
    }
}

internal suspend fun romanizeDisplayLines(
    lines: List<LrcLine>,
    mode: LyricsRomanizationDisplayMode,
    options: RomanizationOptions = RomanizationOptions()
): List<LrcLine> {
    if (mode == LyricsRomanizationDisplayMode.ORIGINAL || lines.isEmpty()) return lines
    return withContext(Dispatchers.Default) {
        lines.map { line ->
            if (line.isMetadata || line.text.isBlank()) {
                line
            } else {
                val romanized = romanizeLineText(line.text, mode, options)
                if (romanized == line.text) line else line.copy(text = romanized)
            }
        }
    }
}

internal suspend fun romanizeWordByWordLines(
    lines: List<WordByWordLine>,
    mode: LyricsRomanizationDisplayMode,
    options: RomanizationOptions = RomanizationOptions()
): List<WordByWordLine> {
    if (mode == LyricsRomanizationDisplayMode.ORIGINAL || lines.isEmpty()) return lines
    return withContext(Dispatchers.Default) {
        lines.map { line ->
            val romanizedText = romanizeLineText(line.text, mode, options)
            val romanizedSegs = romanizeSegments(line.segments, mode, options)
            if (romanizedText == line.text && romanizedSegs === line.segments) {
                line
            } else {
                line.copy(text = romanizedText, segments = romanizedSegs)
            }
        }
    }
}

internal fun conversionSegments(
    translatedText: String,
    segments: List<WordByWordSegment>,
): List<WordByWordSegment>? {
    if (segments.isEmpty()) return null
    val source = segments.joinToString("") { it.text }
    if (source == translatedText) return segments
    return mapDisplaySegments(source, translatedText, segments)
}

internal fun mapDisplaySegments(
    source: String,
    display: String,
    segments: List<WordByWordSegment>,
): List<WordByWordSegment>? {
    if (segments.joinToString("") { it.text } != source) return null
    // Timed tokens can omit spaces at boundaries, including before a sung echo.
    if (source.filterNot { it.isWhitespace() } == display.filterNot { it.isWhitespace() }) {
        var cursor = 0
        val mapped = segments.map { segment ->
            val start = cursor
            for (character in segment.text.filterNot { it.isWhitespace() }) {
                while (cursor < display.length && display[cursor].isWhitespace()) cursor++
                if (cursor >= display.length || display[cursor] != character) return null
                cursor++
            }
            segment.copy(text = display.substring(start, cursor))
        }.toMutableList()
        if (mapped.isEmpty()) return null
        val last = mapped.last()
        mapped[mapped.lastIndex] = last.copy(text = last.text + display.substring(cursor))
        return mapped
    }
    return null
}

package com.andsi.airlyrics.floating

import android.graphics.Color
import android.provider.Settings
import android.text.NoCopySpan
import android.text.Spannable
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.AbsoluteSizeSpan
import com.andsi.airlyrics.core.model.LyricsAttribution
import com.andsi.airlyrics.core.model.displayText
import com.andsi.airlyrics.lyrics.LyricsAccess
import android.view.animation.DecelerateInterpolator
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.andsi.airlyrics.lyrics.WordByWordLine
import com.andsi.airlyrics.lyrics.WordByWordSegment
import com.andsi.airlyrics.lyrics.display.LineLyricsDisplayFormatter
import com.andsi.airlyrics.lyrics.display.conversionSegments
import com.andsi.airlyrics.lyrics.display.mapDisplaySegments
import com.andsi.airlyrics.lyrics.parser.LrcLine
import com.andsi.airlyrics.lyrics.pace.LyricPaceAnalyzer
import com.andsi.airlyrics.lyrics.pace.LyricPaceLine
import com.andsi.airlyrics.lyrics.romanization.RomanizationEngine
import com.andsi.airlyrics.lyrics.romanization.RomanizationOptions
import com.andsi.airlyrics.lyrics.romanization.RomanizationScript
import com.andsi.airlyrics.core.text.LyricsDisplayPolicy
import com.andsi.airlyrics.settings.store.RomanizationDisplayMode
import com.andsi.airlyrics.settings.store.RomanizationEngineMode
import com.andsi.airlyrics.settings.store.RomanizationSettings
import com.andsi.airlyrics.ui.blackscreen.BlackScreenLyricsBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import com.andsi.airlyrics.lyrics.parser.LrcParser
import com.andsi.airlyrics.core.model.LyricsContentDisplayMode
import com.andsi.airlyrics.core.model.LyricsScriptPreference
import com.andsi.airlyrics.core.model.LyricsLineDisplayMode
import com.andsi.airlyrics.core.model.LyricsInterludeSettings
import com.andsi.airlyrics.core.model.LyricsSwitchAnimationMode
import com.andsi.airlyrics.core.model.WordByWordAnimationMode
import com.andsi.airlyrics.core.model.LyricsGlowStyle
import com.andsi.airlyrics.design.theme.ThemeStateHolder
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.media.PlaybackClock
import kotlin.math.roundToInt

internal enum class ParsedLyricsAvailability {
    AVAILABLE,
    EMPTY
}

internal class FloatingLyricsRenderer(
    private val textViewProvider: () -> TextView?,
    private val verticalStripProvider: () -> VerticalStripView? = { null },
    private val playbackClock: PlaybackClock,
    private val contentModeProvider: () -> LyricsContentDisplayMode = { LyricsContentDisplayMode.default },
    private val scriptPreferenceProvider: () -> LyricsScriptPreference = { LyricsScriptPreference.default },
    private val lineModeProvider: () -> LyricsLineDisplayMode = { LyricsLineDisplayMode.default },
    private val switchAnimationModeProvider: () -> LyricsSwitchAnimationMode = { LyricsSwitchAnimationMode.default },
    private val wordByWordLyricsEnabledProvider: () -> Boolean = { false },
    private val wordByWordHighlightColorProvider: () -> Int = { ThemeStateHolder.current().overlaySungWords },
    private val noTranslationTextProvider: () -> String = { "No translation for this lyric" },
    private val wordByWordAnimationModeProvider: () -> WordByWordAnimationMode = { WordByWordAnimationMode.CLASSIC },
    private val durationMsProvider: () -> Long = { 0L },
    private val glowStyleProvider: () -> LyricsGlowStyle = { LyricsGlowStyle() },
    private val hideUnsungWordsProvider: () -> Boolean = { false },
    private val interludeSettingsProvider: () -> LyricsInterludeSettings = { LyricsInterludeSettings() },
    private val animationSpecProvider: () -> OverlayAnimationSpec = { OverlayAnimationSpec.fromPreset(OverlayPreset.SOFT) },
    private val romanizationSettingsProvider: () -> RomanizationSettings = { RomanizationSettings() },
    private val mediaMetaProvider: () -> String = { "" },
    private val onPreLyricArtworkChanged: (visible: Boolean, leadMs: Long) -> Unit = { _, _ -> },
) {
    private val romanizationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var access: LyricsAccess? = null
    private var attribution: LyricsAttribution? = null

    private val expiryHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val expiryCheck = Runnable { expireIfNeeded() }

    fun setLyricsAccess(value: LyricsAccess?, attribution: LyricsAttribution? = value?.attribution) {
        expiryHandler.removeCallbacks(expiryCheck)
        access = value
        if (this.attribution != attribution) lastRenderedText = null
        this.attribution = attribution
        value?.let { expiryHandler.postDelayed(expiryCheck, (it.expiresAtMs - System.currentTimeMillis()).coerceAtLeast(0)) }
    }

    private fun expireIfNeeded(): Boolean {
        if (access?.isExpired() != true) return false
        clear()
        show { textViewProvider()?.context?.getString(com.andsi.airlyrics.R.string.ui_lyrics_expired).orEmpty() }
        return true
    }

    private fun credited(text: CharSequence): CharSequence {
        val credit = attribution ?: return text
        val view = textViewProvider() ?: return text
        return SpannableStringBuilder(text).apply {
            append("\n")
            val start = length
            append(credit.displayText())
            val size = ((11 * view.resources.configuration.fontScale).toInt().coerceAtLeast(10) / 2f).roundToInt()
            setSpan(AbsoluteSizeSpan(size, true), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(ColorUtils.setAlphaComponent(view.currentTextColor, 90)), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private var currentPlainLines: List<LrcLine> = emptyList()
    private var backgroundLines: List<WordByWordLine> = emptyList()
    private var currentWordByWordLines: List<WordByWordLine> = emptyList()
    private val paceAnalyzer = LyricPaceAnalyzer()
    private var lastPaceStepUptimeMs: Long = 0L
    private var interludes: List<LyricsInterlude> = emptyList()
    private var displayedInterlude: LyricsInterlude? = null
    private var lyricsOffsetMs: Long = 0L
    private var currentMessage: (() -> CharSequence)? = null
    private var lastRenderedText: String? = null
    private var introHoldUntilMs: Long = 0L
    private var introHoldCard: (() -> CharSequence)? = null
    private var introTitle: String = ""
    private var introArtist: String = ""
    private var introSong: com.andsi.airlyrics.core.model.SongIdentity? = null

    private object RecolorableLyrics : NoCopySpan

    private data class WordAnimationCacheKey(
        val line: WordByWordLine,
        val text: String,
        val segments: List<WordByWordSegment>,
        val color: Int,
        val hideUnsungWords: Boolean,
        val mode: WordByWordAnimationMode,
    )
    private val wordAnimationTextCache = object : LinkedHashMap<WordAnimationCacheKey, CharSequence>(8, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<WordAnimationCacheKey, CharSequence>?) = size > 8
    }
    private val spicyClock: () -> Long = { getEstimatedPositionMs() }

    private fun wordAnimationModeForView(): WordByWordAnimationMode =
        if (textViewProvider() is FloatingLyricsTextView && isWordByWordActive()) wordByWordAnimationModeProvider()
        else WordByWordAnimationMode.CLASSIC

    private fun usesSpicyLines() = !isWordByWordActive() &&
        switchAnimationModeProvider() == LyricsSwitchAnimationMode.SPICY &&
        textViewProvider() is FloatingLyricsTextView

    private fun usesLineEffects() = !isWordByWordActive() && textViewProvider() is FloatingLyricsTextView &&
        (switchAnimationModeProvider() == LyricsSwitchAnimationMode.SPICY || glowStyleProvider().enabled)

    fun updateSpicyPlayback() {
        val view = textViewProvider() as? FloatingLyricsTextView ?: return
        view.updateLyricsGlow(glowStyleProvider())
        val text = view.text as? Spanned
        val active = text != null && (
            text.getSpans(0, text.length, SpicyLyricsSpan::class.java).isNotEmpty() ||
                text.getSpans(0, text.length, SpicyLineSpan::class.java).isNotEmpty()
            )
        view.updateSpicyPlayback(if (active) spicyClock else null, playbackClock.isPlaying)
    }

    private fun firstLyricStartMs(): Long? {
        val plainFirst = currentPlainLines.firstOrNull { it.hasTimedLyricText() }?.timeMs
        val wbwFirst = currentWordByWordLines
            .firstOrNull { it.startMs >= 0L && wordByWordOriginalText(it).isNotBlank() }
            ?.startMs
        return listOfNotNull(plainFirst, wbwFirst).minOrNull()
    }

    internal fun nextSyncDelayMs(maxDelayMs: Long): Long {
        if (!playbackClock.isPlaying) return maxDelayMs
        val position = getEstimatedPositionMs()
        val firstStart = firstLyricStartMs()
        if (firstStart != null && position < firstStart - 200L) {
            return ((firstStart - 200L) - position).coerceIn(1L, maxDelayMs)
        }
        val index = LrcParser.findCurrentIndex(currentPlainLines, position) ?: -1
        val nextLineDelay = currentPlainLines.getOrNull(index + 1)?.let { it.timeMs - position } ?: maxDelayMs
        val nextInterludeDelay = interludeAtPosition(position)?.let {
            it.nextBoundaryMs(position) - position
        } ?: maxDelayMs
        return minOf(nextLineDelay, nextInterludeDelay).coerceIn(1L, maxDelayMs)
    }

    fun clear() {
        romanizationScope.coroutineContext.cancelChildren()
        wordAnimationTextCache.clear()
        introHoldUntilMs = 0L
        introHoldCard = null
        onPreLyricArtworkChanged(false, 0L)
        (textViewProvider() as? FloatingLyricsTextView)?.updateSpicyPlayback(null, false)
        setLyricsAccess(null)
        clearTimeline()
        currentMessage = null
        lastRenderedText = null
        resetTextAnimationState()
    }

    private fun clearTimeline() {
        currentPlainLines = emptyList()
        currentWordByWordLines = emptyList()
        backgroundLines = emptyList()
        interludes = emptyList()
        displayedInterlude = null
    }

    fun show(text: String) = show { text }

    fun show(text: () -> String) = showStyled(text)

    fun showStyled(text: () -> CharSequence) {
        introHoldUntilMs = 0L
        introHoldCard = null
        onPreLyricArtworkChanged(false, 0L)
        setLyricsAccess(null)
        clearTimeline()
        currentMessage = text
        setTextImmediately(text())
    }

    fun startTrackIntroHold(
        durationMs: Long = 2000L,
        title: String,
        artist: String,
        song: com.andsi.airlyrics.core.model.SongIdentity,
        cardBuilder: () -> CharSequence
    ) {
        introHoldUntilMs = android.os.SystemClock.uptimeMillis() + durationMs
        introTitle = title
        introArtist = artist
        introSong = song
        introHoldCard = cardBuilder
        com.andsi.airlyrics.ui.blackscreen.BlackScreenLyricsBus.setLoading(
            loading = true,
            title = title,
            artist = artist,
            song = song
        )
        onPreLyricArtworkChanged(true, Long.MAX_VALUE)
        setTextImmediately(cardBuilder())
    }

    fun isTrackIntroHoldActive(): Boolean {
        val firstStart = firstLyricStartMs()
        if (firstStart != null) {
            val pos = getEstimatedPositionMs()
            if (pos < firstStart - 200L) {
                return true
            }
            introHoldUntilMs = 0L
            introHoldCard = null
            return false
        }
        if (introHoldCard == null) return false
        val now = android.os.SystemClock.uptimeMillis()
        if (now < introHoldUntilMs) return true
        introHoldUntilMs = 0L
        introHoldCard = null
        return false
    }

    fun setLyricsOffset(offsetMs: Long): Boolean {
        if (lyricsOffsetMs == offsetMs) return false
        lyricsOffsetMs = offsetMs
        return true
    }

    internal fun parseAndShow(
        lineLrc: String,
        translatedLrc: String? = null,
        wordByWordLines: List<WordByWordLine> = emptyList(),
        emptyText: String
    ): ParsedLyricsAvailability = parseAndShow(lineLrc, translatedLrc, wordByWordLines) { emptyText }

    internal fun parseAndShow(
        lineLrc: String,
        translatedLrc: String? = null,
        wordByWordLines: List<WordByWordLine> = emptyList(),
        emptyText: () -> String
    ): ParsedLyricsAvailability {
        if (expireIfNeeded()) return ParsedLyricsAvailability.EMPTY
        currentPlainLines = LrcParser.parseWithTranslation(lineLrc, translatedLrc)
        currentWordByWordLines = wordByWordLines.filterNot { it.isBackground }
        backgroundLines = wordByWordLines.filter { it.isBackground }
        currentMessage = emptyText
        if (!hasRenderableLyrics()) {
            clearTimeline()
            val empty = emptyText()
            setTextImmediately(empty)
            BlackScreenLyricsBus.update(empty, "", mediaMetaProvider(), playbackClock.isPlaying)
            return ParsedLyricsAvailability.EMPTY
        }

        rebuildInterludes()
        rebuildPaceAnalyzer()
        prewarmRomanization()
        if (isTrackIntroHoldActive()) {
            val leadMs = firstLyricStartMs()?.let { (it - getEstimatedPositionMs()).coerceAtLeast(1L) } ?: Long.MAX_VALUE
            onPreLyricArtworkChanged(true, leadMs)
            introHoldCard?.let { setTextImmediately(it()) }
        } else {
            onPreLyricArtworkChanged(false, 0L)
            publishBlackScreenLyrics()
            if (!renderInterlude(force = true)) setTextImmediately(renderAtCurrentPosition())
        }
        return ParsedLyricsAvailability.AVAILABLE
    }

    fun tick() {
        if (expireIfNeeded()) return
        if (isTrackIntroHoldActive()) {
            val leadMs = firstLyricStartMs()?.let { (it - getEstimatedPositionMs()).coerceAtLeast(1L) } ?: Long.MAX_VALUE
            onPreLyricArtworkChanged(true, leadMs)
            introHoldCard?.let {
                setTextImmediately(it())
                com.andsi.airlyrics.ui.blackscreen.BlackScreenLyricsBus.setLoading(
                    loading = true,
                    title = introTitle,
                    artist = introArtist,
                    song = introSong
                )
            }
            return
        }
        onPreLyricArtworkChanged(false, 0L)
        if (currentPlainLines.isEmpty() && currentWordByWordLines.isEmpty()) return

        publishBlackScreenLyrics()
        if (renderInterlude()) return
        setTextWithOptionalAnimation(renderAtCurrentPosition())
    }

    private fun prewarmRomanization() {
        val settings = romanizationSettingsProvider()
        if (settings.displayMode == RomanizationDisplayMode.ORIGINAL) return
        val lines = currentPlainLines.map { it.text } + currentWordByWordLines.map { wordByWordOriginalText(it) }
        if (lines.isEmpty()) return
        val options = RomanizationOptions(
            indicStyle = settings.indicStyle,
            useNeuralIndicXlit = settings.engineMode == RomanizationEngineMode.INDICXLIT,
            allowNeuralInference = true
        )
        romanizationScope.launch {
            for (line in lines) {
                if (line.isNotBlank()) RomanizationEngine.romanize(line, options)
            }
            com.andsi.airlyrics.lyrics.romanization.IndicXlitEngine.flushCache()
            textViewProvider()?.post {
                if (currentPlainLines.isNotEmpty() || currentWordByWordLines.isNotEmpty()) {
                    refresh(preserveTextAnimation = true)
                    publishBlackScreenLyrics()
                }
            }
        }
    }

    private fun rebuildPaceAnalyzer() {
        val paceLines = if (isWordByWordActive() && currentWordByWordLines.isNotEmpty()) {
            currentWordByWordLines.map { line ->
                LyricPaceLine(
                    startMs = line.startMs,
                    endMs = line.endMs,
                    originalText = wordByWordOriginalText(line)
                )
            }
        } else {
            currentPlainLines.map { line ->
                LyricPaceLine(
                    startMs = line.timeMs,
                    originalText = line.text
                )
            }
        }
        paceAnalyzer.setLyrics(paceLines)
        lastPaceStepUptimeMs = android.os.SystemClock.uptimeMillis()
    }

    private fun publishBlackScreenLyrics() {
        val positionMs = getEstimatedPositionMs()
        val nowMs = android.os.SystemClock.uptimeMillis()
        val dtMs = if (lastPaceStepUptimeMs > 0L) (nowMs - lastPaceStepUptimeMs).coerceIn(1L, 500L) else 50L
        lastPaceStepUptimeMs = nowMs
        val paceFactor = paceAnalyzer.step(positionMs, dtMs).paceFactor

        val firstLineStartMs = when {
            isWordByWordActive() && currentWordByWordLines.isNotEmpty() -> currentWordByWordLines.first().startMs
            currentPlainLines.isNotEmpty() -> currentPlainLines.first().timeMs
            else -> 0L
        }
        if (firstLineStartMs > 0L && positionMs < firstLineStartMs) {
            BlackScreenLyricsBus.update("", "", mediaMetaProvider(), playbackClock.isPlaying, isBeforeFirstLine = true, paceFactor = paceFactor)
            return
        }
        val interlude = interludeAtPosition(positionMs)
        if (interlude != null && positionMs >= interlude.countdownStartMs) {
            val next = interludeNeighborText(interlude.nextLine.index, interlude.wordOnly)
            BlackScreenLyricsBus.update(INTERLUDE_DOTS, next, mediaMetaProvider(), playbackClock.isPlaying, paceFactor = paceFactor)
            return
        }
        val idx = LrcParser.findCurrentIndex(currentPlainLines, positionMs)
        if (idx != null && idx in currentPlainLines.indices) {
            val raw = currentPlainLines[idx].text.trim()
            if (raw.isNotBlank()) {
                val current = applyRomanizationPlain(raw)
                val next = currentPlainLines.getOrNull(idx + 1)?.text?.trim()?.let(::applyRomanizationPlain).orEmpty()
                BlackScreenLyricsBus.update(current, next, mediaMetaProvider(), playbackClock.isPlaying, paceFactor = paceFactor)
            }
        } else if (isWordByWordActive()) {
            val wIdx = findCurrentWordByWordIndex(positionMs) ?: if (currentWordByWordLines.isNotEmpty()) 0 else null
            if (wIdx != null && wIdx in currentWordByWordLines.indices) {
                val raw = wordByWordOriginalText(currentWordByWordLines[wIdx]).trim()
                if (raw.isNotBlank()) {
                    val current = applyRomanizationPlain(raw)
                    val next = currentWordByWordLines.getOrNull(wIdx + 1)?.let { applyRomanizationPlain(wordByWordOriginalText(it)) }.orEmpty()
                    BlackScreenLyricsBus.update(current, next, mediaMetaProvider(), playbackClock.isPlaying, paceFactor = paceFactor)
                }
            }
        } else if (currentPlainLines.isNotEmpty()) {
            val raw = currentPlainLines[0].text.trim()
            if (raw.isNotBlank()) {
                val current = applyRomanizationPlain(raw)
                val next = currentPlainLines.getOrNull(1)?.text?.trim()?.let(::applyRomanizationPlain).orEmpty()
                BlackScreenLyricsBus.update(current, next, mediaMetaProvider(), playbackClock.isPlaying, paceFactor = paceFactor)
            }
        }
    }

    private fun applyRomanizationPlain(line: String): String {
        if (line.isBlank()) return line
        val settings = romanizationSettingsProvider()
        if (settings.displayMode == RomanizationDisplayMode.ORIGINAL) return line
        val script = RomanizationEngine.detectScript(line)
        if (script == RomanizationScript.LATIN || script == RomanizationScript.OTHER) return line
        val rom = RomanizationEngine.romanize(
            line,
            RomanizationOptions(
                indicStyle = settings.indicStyle,
                useNeuralIndicXlit = settings.engineMode == RomanizationEngineMode.INDICXLIT,
                allowNeuralInference = false
            )
        ).text
        if (rom.isBlank() || rom == line) return line
        return when (settings.displayMode) {
            RomanizationDisplayMode.ORIGINAL -> line
            RomanizationDisplayMode.ROMANIZED -> rom
            RomanizationDisplayMode.BOTH, RomanizationDisplayMode.AUTOMATIC -> "$rom\n$line"
        }
    }

    private fun applyRomanizationSpanned(text: CharSequence): CharSequence {
        val settings = romanizationSettingsProvider()
        if (settings.displayMode == RomanizationDisplayMode.ORIGINAL) return text
        val raw = text.toString()
        if (raw.isBlank()) return text
        val lines = raw.lines()
        val options = RomanizationOptions(
            indicStyle = settings.indicStyle,
            useNeuralIndicXlit = settings.engineMode == RomanizationEngineMode.INDICXLIT
        )
        val secondaryColor = ThemeStateHolder.current().overlaySecondaryLine
        val sb = SpannableStringBuilder()
        var anyChanged = false
        lines.forEachIndexed { index, line ->
            if (index > 0) sb.append('\n')
            val script = if (line.isNotBlank()) RomanizationEngine.detectScript(line) else RomanizationScript.LATIN
            if (script == RomanizationScript.LATIN || script == RomanizationScript.OTHER) {
                sb.append(line)
            } else {
                val rom = RomanizationEngine.romanize(line, options).text
                if (rom.isBlank() || rom == line) {
                    sb.append(line)
                } else {
                    anyChanged = true
                    when (settings.displayMode) {
                        RomanizationDisplayMode.ORIGINAL -> sb.append(line)
                        RomanizationDisplayMode.ROMANIZED -> sb.append(rom)
                        RomanizationDisplayMode.BOTH, RomanizationDisplayMode.AUTOMATIC -> {
                            sb.append(rom)
                            sb.append('\n')
                            val start = sb.length
                            sb.append(line)
                            sb.setSpan(RelativeSizeSpan(0.8f), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                            sb.setSpan(ForegroundColorSpan(secondaryColor), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        }
                    }
                }
            }
        }
        return if (anyChanged) sb else text
    }

    fun isWordByWordActive(): Boolean {
        return wordByWordLyricsEnabledProvider() && currentWordByWordLines.any { line ->
            line.segments.any { it.text.isNotBlank() && it.endMs > it.startMs }
        }
    }

    fun refresh(preserveTextAnimation: Boolean = false) {
        if (!preserveTextAnimation) wordAnimationTextCache.clear()
        if (isTrackIntroHoldActive()) {
            val leadMs = firstLyricStartMs()?.let { (it - getEstimatedPositionMs()).coerceAtLeast(1L) } ?: Long.MAX_VALUE
            onPreLyricArtworkChanged(true, leadMs)
            introHoldCard?.let { setTextImmediately(it(), preserveTextAnimation) }
            return
        }
        onPreLyricArtworkChanged(false, 0L)
        if (expireIfNeeded() || renderInterlude(force = true)) return
        val text = if (currentPlainLines.isEmpty() && currentWordByWordLines.isEmpty()) {
            currentMessage?.invoke() ?: return
        } else {
            renderAtCurrentPosition()
        }
        setTextImmediately(text, preserveTextAnimation)
    }

    private fun rebuildInterludes() {
        val plainLines = currentPlainLines.mapIndexedNotNull { index, line ->
            if (line.hasTimedLyricText()) InterludeLine(index, line.timeMs) else null
        }
        val wordOnly = currentPlainLines.isEmpty()
        val timedLines = if (wordOnly) {
            currentWordByWordLines.mapIndexedNotNull { index, line ->
                if (line.startMs >= 0L && wordByWordOriginalText(line).isNotBlank()) {
                    InterludeLine(index, line.startMs)
                } else null
            }
        } else plainLines

        val uniqueLines = timedLines.associateBy { it.timeMs }.values.sortedBy { it.timeMs }
        interludes = uniqueLines.mapIndexedNotNull { index, nextLine ->
            LyricsInterlude(uniqueLines.getOrNull(index - 1), nextLine, wordOnly).takeIf {
                it.intervalMs >= LyricsInterludeSettings.MIN_INTERVAL_SECONDS * 1_000L
            }
        }
    }

    private fun interludeAtPosition(positionMs: Long): LyricsInterlude? {
        if (interludes.isEmpty()) return null
        val settings = interludeSettingsProvider()
        if (!settings.enabled) return null

        val index = interludes.binarySearch { it.nextLine.timeMs.compareTo(positionMs) }
        val interlude = interludes.getOrNull(if (index < 0) -index - 1 else index + 1) ?: return null
        return interlude.takeIf {
            positionMs >= it.intervalStartMs &&
                it.intervalMs >= settings.minimumIntervalSeconds * 1_000L &&
                (!it.wordOnly || isWordByWordActive())
        }
    }

    private fun renderInterlude(force: Boolean = false): Boolean {
        val positionMs = getEstimatedPositionMs()
        val interlude = interludeAtPosition(positionMs) ?: return false
        if (positionMs < interlude.countdownStartMs) return false
        val view = textViewProvider() ?: return false

        if (!force && displayedInterlude == interlude) {
            view.invalidate()
            return true
        }

        val mode = lineModeProvider()
        val text = SpannableStringBuilder()
        val previousLine = interlude.previousLine
        if (previousLine != null &&
            (mode == LyricsLineDisplayMode.PREVIOUS_AND_CURRENT || mode == LyricsLineDisplayMode.PREVIOUS_CURRENT_NEXT)
        ) {
            val previous = interludeNeighborText(previousLine.index, interlude.wordOnly)
            if (previous.isNotBlank()) text.append(previous).append('\n')
        }
        val start = text.length
        text.append(INTERLUDE_DOTS)
        text.setSpan(
            InterludeDotsSpan(
                view = view,
                interlude = interlude,
                positionMs = ::getEstimatedPositionMs,
                isPlaying = { playbackClock.isPlaying },
                style = animationSpecProvider().interludeStyle
            ),
            start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        if (mode == LyricsLineDisplayMode.CURRENT_AND_NEXT ||
            mode == LyricsLineDisplayMode.PREVIOUS_CURRENT_NEXT
        ) {
            val next = interludeNeighborText(interlude.nextLine.index, interlude.wordOnly)
            if (next.isNotBlank()) text.append('\n').append(next)
        }
        if (force) {
            setTextImmediately(text)
        } else {
            val spec = animationSpecProvider()
            if (spec.lineStyle == LineChangeStyle.NONE) {
                setTextImmediately(text)
            } else {
                animateTextWithSpec(text, text.toString(), spec)
            }
        }
        displayedInterlude = interlude
        return true
    }

    private fun interludeNeighborText(index: Int, wordOnly: Boolean): String {
        val contentMode = contentModeProvider()
        val raw = if (wordOnly) {
            if (contentMode == LyricsContentDisplayMode.TRANSLATION_ONLY) ""
            else wordByWordOriginalText(currentWordByWordLines[index])
        } else {
            LineLyricsDisplayFormatter.format(
                plainLines = currentPlainLines,
                currentIndex = index,
                contentMode = contentMode,
                scriptPreference = scriptPreferenceProvider(),
                lineMode = LyricsLineDisplayMode.CURRENT_ONLY,
                noTranslationText = ""
            )
        }
        return applyRomanizationPlain(raw)
    }

    private fun hasRenderableLyrics(): Boolean {
        val hasLyricsText = currentPlainLines.any { it.hasTimedLyricText() }
        val hasWordByWordLyrics = currentWordByWordLines.any { line ->
            line.text.isNotBlank() || line.segments.any { it.text.isNotBlank() }
        }
        return hasLyricsText || hasWordByWordLyrics
    }

    private fun renderAtCurrentPosition(): CharSequence {
        val primary = renderPrimaryAtCurrentPosition()
        if (!wordByWordLyricsEnabledProvider() || contentModeProvider() == LyricsContentDisplayMode.TRANSLATION_ONLY) return primary
        val position = getEstimatedPositionMs()
        val activeBackground = backgroundLines.filter { position in it.startMs until it.endMs }
        if (activeBackground.isEmpty()) return primary
        return SpannableStringBuilder(primary).apply {
            activeBackground.forEach { line ->
                if (isNotEmpty()) append("\n")
                append(wordByWordLineSpan(line, line.text, position))
            }
        }
    }

    private fun LrcLine.hasTimedLyricText(): Boolean =
        !isMetadata && (text.isNotBlank() || hasTranslation())

    private fun findCurrentPlainIndex(positionMs: Long): Int? {
        val index = LrcParser.findCurrentIndex(currentPlainLines, positionMs) ?: return null
        val line = currentPlainLines[index]
        if (line.isMetadata || line.hasTimedLyricText()) return index
        for (previous in (index - 1) downTo 0) {
            val candidate = currentPlainLines[previous]
            if (candidate.timeMs != line.timeMs) break
            if (candidate.hasTimedLyricText()) return previous
        }
        return index
    }

    private fun renderPrimaryAtCurrentPosition(): CharSequence {
        val positionMs = getEstimatedPositionMs()
        val currentIndex = findCurrentPlainIndex(positionMs)

        if (currentIndex != null) {
            if (isWordByWordActive()) {
                renderTextAtIndexWithWordByWord(currentIndex, positionMs)
                    .takeIf { it.isNotBlankText() }
                    ?.let { return it }
            }
            return renderPlainTextAtIndex(currentIndex)
        }

        if (isWordByWordActive()) {
            val wordByWordIndex = findCurrentWordByWordIndex(positionMs)
            if (wordByWordIndex != null) {
                renderWordByWordOnlyAtIndex(wordByWordIndex, positionMs)
                    .takeIf { it.isNotBlankText() }
                    ?.let { return it }
            } else if (hideUnsungWordsProvider()) {
                return if (currentPlainLines.isEmpty()) renderWordByWordOnlyAtIndex(0, positionMs)
                else renderTextAtIndexWithWordByWord(0, positionMs)
            }
        }

        return if (currentPlainLines.isNotEmpty()) renderPlainTextAtIndex(0)
        else currentMessage?.invoke() ?: ""
    }

    private fun romanizedPlainLines(): List<LrcLine> {
        val settings = romanizationSettingsProvider()
        if (settings.displayMode == RomanizationDisplayMode.ORIGINAL) return currentPlainLines
        return currentPlainLines.map { line ->
            if (line.isMetadata || line.text.isBlank()) line
            else line.copy(text = applyRomanizationPlain(line.text.trim()))
        }
    }

    private fun romanizedForLine(line: String): String? {
        if (line.isBlank()) return null
        val settings = romanizationSettingsProvider()
        if (settings.displayMode == RomanizationDisplayMode.ORIGINAL) return null
        val script = RomanizationEngine.detectScript(line)
        if (script == RomanizationScript.LATIN || script == RomanizationScript.OTHER) return null
        val rom = RomanizationEngine.romanize(
            line,
            RomanizationOptions(
                indicStyle = settings.indicStyle,
                useNeuralIndicXlit = settings.engineMode == RomanizationEngineMode.INDICXLIT,
                allowNeuralInference = false
            )
        ).text
        return rom.takeIf { it.isNotBlank() && it != line }
    }

    private fun wrapWithRomanization(original: String, renderedOriginal: CharSequence): CharSequence {
        val rom = romanizedForLine(original) ?: return renderedOriginal
        val settings = romanizationSettingsProvider()
        return when (settings.displayMode) {
            RomanizationDisplayMode.ORIGINAL -> renderedOriginal
            RomanizationDisplayMode.ROMANIZED -> rom
            RomanizationDisplayMode.BOTH, RomanizationDisplayMode.AUTOMATIC -> {
                SpannableStringBuilder().apply {
                    append(rom)
                    append('\n')
                    val start = length
                    append(renderedOriginal)
                    setSpan(RelativeSizeSpan(0.8f), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
        }
    }

    private fun renderPlainTextAtIndex(index: Int): CharSequence {
        if (usesLineEffects()) {
            return spicyLineText(LineLyricsDisplayFormatter.formatWithTiming(
                plainLines = romanizedPlainLines(),
                currentIndex = index,
                contentMode = contentModeProvider(),
                scriptPreference = scriptPreferenceProvider(),
                lineMode = lineModeProvider(),
                noTranslationText = noTranslationTextProvider(),
                durationMs = durationMsProvider()
            ), wordByWordHighlightColorProvider(), animated = usesSpicyLines())
        }
        val formatted = LineLyricsDisplayFormatter.format(
            plainLines = currentPlainLines,
            currentIndex = index,
            contentMode = contentModeProvider(),
            scriptPreference = scriptPreferenceProvider(),
            lineMode = lineModeProvider(),
            noTranslationText = noTranslationTextProvider()
        )
        return applyRomanizationSpanned(formatted)
    }

    private fun renderTextAtIndexWithWordByWord(currentIndex: Int, positionMs: Long): CharSequence {
        if (currentPlainLines.isEmpty() || currentIndex !in currentPlainLines.indices) return ""

        val indexes = visiblePlainLineIndexes(currentIndex)
        if (indexes.isEmpty()) return ""

        val renderedLines = mutableListOf<CharSequence>()
        val contentMode = contentModeProvider()

        indexes.forEach { index ->
            val line = currentPlainLines[index]
            val original = line.text.trim()
            val translation = line.translation.orEmpty().trim()
            if (line.isMetadata) {
                if (original.isNotBlank()) renderedLines += original
                return@forEach
            }

            val isCurrent = index == currentIndex
            val wordByWordLine = if (isCurrent) findWordByWordLineForPlainLine(line, positionMs) else null

            val rendered = LyricsDisplayPolicy.render(
                contentMode, original, translation, scriptPreferenceProvider()
            )
            val showsTranslationOnly = contentMode == LyricsContentDisplayMode.TRANSLATION_ONLY ||
                (rendered.secondary == null && rendered.primary != original)
            rendered.forEachDisplayPart { partIndex, part ->
                val isTranslation = partIndex == 1 || showsTranslationOnly
                val baseRendered: CharSequence = when {
                    wordByWordLine == null -> part
                    !isTranslation -> wordByWordLineSpan(wordByWordLine, part, positionMs)
                    wordByWordLine.translatedSegments.isEmpty() -> part
                    else -> wordByWordLineSpan(wordByWordLine, part, positionMs, wordByWordLine.translatedSegments)
                }
                renderedLines += if (!isTranslation) wrapWithRomanization(part, baseRendered) else baseRendered
            }
        }

        if (renderedLines.isEmpty()) {
            return if (contentMode == LyricsContentDisplayMode.TRANSLATION_ONLY) {
                noTranslationTextProvider()
            } else {
                ""
            }
        }

        return SpannableStringBuilder().apply {
            renderedLines.forEachIndexed { renderedIndex, renderedLine ->
                if (renderedIndex > 0) append('\n')
                append(renderedLine)
            }
        }
    }

    private fun visiblePlainLineIndexes(currentIndex: Int): List<Int> {
        val indexes = when (lineModeProvider()) {
            LyricsLineDisplayMode.CURRENT_ONLY -> listOf(currentIndex)
            LyricsLineDisplayMode.PREVIOUS_AND_CURRENT -> listOf(currentIndex - 1, currentIndex)
            LyricsLineDisplayMode.CURRENT_AND_NEXT -> listOf(currentIndex, currentIndex + 1)
            LyricsLineDisplayMode.PREVIOUS_CURRENT_NEXT -> listOf(currentIndex - 1, currentIndex, currentIndex + 1)
        }
        return indexes.filter { it in currentPlainLines.indices }
    }

    private fun findWordByWordLineForPlainLine(plainLine: LrcLine, positionMs: Long): WordByWordLine? {
        if (plainLine.isMetadata) return null
        if (currentWordByWordLines.isEmpty()) return null

        fun List<WordByWordLine>.bestCompatible(maxDistanceMs: Long): WordByWordLine? {
            return sortedBy { kotlin.math.abs(it.startMs - plainLine.timeMs) }
                .firstOrNull { candidate ->
                    kotlin.math.abs(candidate.startMs - plainLine.timeMs) <= maxDistanceMs &&
                        isTextCompatible(plainLine.text, wordByWordOriginalText(candidate))
                }
        }

        // Apple/other providers can normalize punctuation or split whitespace differently between
        // the line LRC and the word-timed payload. When both payloads carry the same line start,
        // the timestamp is the stronger identity than a long-text comparison. Keep a narrow
        // timestamp fallback so long lines do not lose karaoke rendering while still avoiding a
        // neighboring line accidentally matching.
        currentWordByWordLines
            .filter { kotlin.math.abs(it.startMs - plainLine.timeMs) <= 120L }
            .minByOrNull { kotlin.math.abs(it.startMs - plainLine.timeMs) }
            ?.takeIf { candidate ->
                isTextCompatible(plainLine.text, wordByWordOriginalText(candidate))
            }
            ?.let { return it }

        val aroundPosition = currentWordByWordLines
            .filter { positionMs in (it.startMs - 350L)..(it.endMs + 700L) }
            .bestCompatible(maxDistanceMs = 2_500L)
        if (aroundPosition != null) return aroundPosition

        return currentWordByWordLines.bestCompatible(maxDistanceMs = 1_500L)
    }

    private fun renderWordByWordOnlyAtIndex(index: Int, positionMs: Long): CharSequence {
        if (contentModeProvider() == LyricsContentDisplayMode.TRANSLATION_ONLY) {
            return noTranslationTextProvider()
        }

        val renderedLines = visibleWordByWordIndexes(index).mapNotNull { visibleIndex ->
            val wordByWordLine = currentWordByWordLines.getOrNull(visibleIndex) ?: return@mapNotNull null
            val original = wordByWordOriginalText(wordByWordLine)
            if (original.isBlank()) {
                null
            } else if (visibleIndex == index) {
                wrapWithRomanization(original, wordByWordLineSpan(wordByWordLine, original, positionMs))
            } else {
                applyRomanizationPlain(original)
            }
        }

        if (renderedLines.isEmpty()) return ""

        return SpannableStringBuilder().apply {
            renderedLines.forEachIndexed { renderedIndex, renderedLine ->
                if (renderedIndex > 0) append('\n')
                append(renderedLine)
            }
        }
    }

    private fun visibleWordByWordIndexes(currentIndex: Int): List<Int> {
        val indexes = when (lineModeProvider()) {
            LyricsLineDisplayMode.CURRENT_ONLY -> listOf(currentIndex)
            LyricsLineDisplayMode.PREVIOUS_AND_CURRENT -> listOf(currentIndex - 1, currentIndex)
            LyricsLineDisplayMode.CURRENT_AND_NEXT -> listOf(currentIndex, currentIndex + 1)
            LyricsLineDisplayMode.PREVIOUS_CURRENT_NEXT -> listOf(currentIndex - 1, currentIndex, currentIndex + 1)
        }
        return indexes.filter { it in currentWordByWordLines.indices }
    }

    private fun wordByWordLineSpan(
        wordByWordLine: WordByWordLine,
        displayText: String,
        positionMs: Long,
        displaySegments: List<WordByWordSegment> = wordByWordLine.segments
    ): CharSequence {
        val text = displayText.trim()
        if (text.isBlank() || wordByWordLine.isLineOnly) return text

        val sourceText = displaySegments.joinToString("") { it.text }.trim()
        val segments = if (sourceText != text &&
            sourceText.filterNot { it.isWhitespace() } == text.filterNot { it.isWhitespace() }) {
            mapDisplaySegments(sourceText, text, displaySegments) ?: return text
        } else {
            displaySegments
        }

        val hideUnsungWords = hideUnsungWordsProvider()
        val mode = wordAnimationModeForView()
        if (mode != WordByWordAnimationMode.CLASSIC) {
            val color = wordByWordHighlightColorProvider()
            val key = WordAnimationCacheKey(wordByWordLine, text, segments, color, hideUnsungWords, mode)
            wordAnimationTextCache[key]?.let { return it }
            val animated = SpannableString(text)
            if (animated.addWordAnimationSpans(wordByWordLine, text, color, mode, hideUnsungWords, segments)) {
                wordAnimationTextCache[key] = animated
                return animated
            }
        }
        val progress = wordByWordHighlightProgress(
            wordByWordLine, text, positionMs, segments, clearAtLineEnd = segments !== displaySegments
        )
        val span = SpannableString(text)
        if (progress.completedEnd > 0 || progress.hasActiveCharacter) {
            val highlightColor = wordByWordHighlightColorProvider()
            if (progress.completedEnd > 0) {
                span.setSpan(
                    ForegroundColorSpan(highlightColor),
                    0,
                    progress.completedEnd.coerceIn(0, text.length),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }

            if (progress.hasActiveCharacter) {
                val baseColor = ThemeStateHolder.current().overlayUpcomingWords
                val transitioningColor = ColorUtils.blendARGB(
                    baseColor,
                    highlightColor,
                    progress.activeFraction
                )
                span.setSpan(
                    ForegroundColorSpan(transitioningColor),
                    progress.activeStart.coerceIn(0, text.length),
                    progress.activeEnd.coerceIn(0, text.length),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }
        if ((hideUnsungWords || glowStyleProvider().enabled) && textViewProvider() is FloatingLyricsTextView) {
            span.addWordAnimationSpans(
                wordByWordLine,
                text,
                wordByWordHighlightColorProvider(),
                WordByWordAnimationMode.CLASSIC,
                hideUnsungWords,
                segments,
            )
        }
        return span
    }

    private fun wordByWordOriginalText(wordByWordLine: WordByWordLine): String {
        return wordByWordLine.text
            .replace(" / ", "\n")
            .replace("／", "\n")
            .lines()
            .firstOrNull { it.isNotBlank() }
            ?.trim()
            .orEmpty()
    }

    private fun normalizeWordByWordMatchText(text: String): String {
        return text.lowercase()
            .replace(Regex("""[^\p{L}\p{N}]"""), "")
            .trim()
    }

    private fun isTextCompatible(lrcText: String, wordByWordText: String): Boolean {
        val lrc = normalizeWordByWordMatchText(lrcText)
        val wordByWordLyrics = normalizeWordByWordMatchText(wordByWordText)
        if (lrc.isBlank() || wordByWordLyrics.isBlank()) return false
        if (lrc == wordByWordLyrics) return true
        if (lrc.length >= 2 && wordByWordLyrics.length >= 2 && (lrc.contains(wordByWordLyrics) || wordByWordLyrics.contains(lrc))) {
            return true
        }

        val shorter = if (lrc.length <= wordByWordLyrics.length) lrc else wordByWordLyrics
        val longer = if (lrc.length <= wordByWordLyrics.length) wordByWordLyrics else lrc
        val minCommonLength = when {
            shorter.length >= 12 -> 8
            shorter.length >= 6 -> 4
            else -> return false
        }

        return (0..(shorter.length - minCommonLength)).any { start ->
            longer.contains(shorter.substring(start, start + minCommonLength))
        }
    }

    private fun findCurrentWordByWordIndex(positionMs: Long): Int? {
        if (currentWordByWordLines.isEmpty()) return null

        var left = 0
        var right = currentWordByWordLines.lastIndex
        var result: Int? = null

        while (left <= right) {
            val mid = (left + right) / 2
            val line = currentWordByWordLines[mid]

            if (line.startMs <= positionMs) {
                result = mid
                left = mid + 1
            } else {
                right = mid - 1
            }
        }

        return result
    }

    private fun setTextImmediately(text: CharSequence, preserveTextAnimation: Boolean = false) {
        val view = textViewProvider() ?: return
        val textKey = text.toString()
        if (!preserveTextAnimation || lastRenderedText != textKey || displayedInterlude != null) {
            resetTextAnimationState(view)
        }
        val renderedText = credited(text)
        val recolorable = text is Spanned && text.isNotEmpty() && isWordByWordActive() && text.hasRecolorableStyles()
        // Only the lyric prefix changes color. Keep the attribution and its links outside that range.
        val bufferType = if (recolorable) TextView.BufferType.SPANNABLE else TextView.BufferType.NORMAL
        view.setText(renderedText, bufferType)
        if (recolorable) {
            (view.text as? Spannable)?.setSpan(RecolorableLyrics, 0, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        lastRenderedText = textKey
        displayedInterlude = null
        updateVerticalStrip(text)
        updateSpicyPlayback()
    }

    private fun updateVerticalStrip(text: CharSequence) {
        val strip = verticalStripProvider() ?: return
        val stripLines = text.toString().lines().filter { it.isNotBlank() }
        strip.lines = stripLines
        strip.activeIndex = when (lineModeProvider()) {
            LyricsLineDisplayMode.PREVIOUS_AND_CURRENT -> (stripLines.size - 1).coerceAtLeast(0)
            LyricsLineDisplayMode.PREVIOUS_CURRENT_NEXT -> if (stripLines.size >= 3) 1 else 0
            else -> 0
        }
    }

    private fun setTextWithOptionalAnimation(text: CharSequence) {
        val textKey = text.toString()
        val isWordByWordTick = isWordByWordActive()
        val sameLyrics = displayedInterlude == null && textKey == lastRenderedText
        if (sameLyrics && text.isEmpty()) return
        if (usesSpicyLines() && sameLyrics) {
            val view = textViewProvider() ?: return
            if (!sameSpicyLineSpans(view.text, text)) setTextImmediately(text)
            else updateSpicyPlayback()
            return
        }
        if (!isWordByWordTick && sameLyrics &&
            sameSpicyLineSpans(textViewProvider()?.text ?: "", text)) return

        if (sameLyrics && wordAnimationModeForView() != WordByWordAnimationMode.CLASSIC) {
            val view = textViewProvider() ?: return
            val old = view.text as? Spanned
            val next = text as? Spanned
            val oldSpans = old?.getSpans(0, old.length, SpicyLyricsSpan::class.java).orEmpty()
            val nextSpans = next?.getSpans(0, next.length, SpicyLyricsSpan::class.java).orEmpty()
            if (old != null && next != null && oldSpans.isNotEmpty() &&
                sameSpans(old, oldSpans, next, nextSpans, ::sameWordAnimationSpan)
            ) {
                updateSpicyPlayback()
                return
            }
        }
        if (isWordByWordTick && sameLyrics && updateHighlightColors(text)) {
            updateSpicyPlayback()
            return
        }

        if (lastRenderedText == null) {
            setTextImmediately(text)
            return
        }

        val rawSpec = animationSpecProvider()
        val view = textViewProvider()
        val reducedMotion = rawSpec.respectReducedMotion && view != null &&
            runCatching {
                Settings.Global.getFloat(view.context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
            }.getOrDefault(false)
        val spec = if (reducedMotion) OverlayAnimationSpec.fromPreset(OverlayPreset.MINIMAL) else rawSpec

        if (spec.lineStyle == LineChangeStyle.NONE) {
            setTextImmediately(text)
        } else {
            animateTextWithSpec(text, textKey, spec)
        }
    }

    private fun updateHighlightColors(text: CharSequence): Boolean {
        val next = text as? Spanned ?: return false
        val current = textViewProvider()?.text as? Spannable ?: return false
        if (current.getSpanEnd(RecolorableLyrics) != next.length ||
            !TextUtils.regionMatches(current, 0, next, 0, next.length) || !next.hasRecolorableStyles()
        ) return false

        val currentHalos = current.getSpans(0, current.length, SpicyLyricsSpan::class.java)
        val nextHalos = next.getSpans(0, next.length, SpicyLyricsSpan::class.java)
        if (!sameSpans(current, currentHalos, next, nextHalos, ::sameWordAnimationSpan)) return false

        val currentColors = current.getSpans(0, next.length, ForegroundColorSpan::class.java)
        val nextColors = next.getSpans(0, next.length, ForegroundColorSpan::class.java)
        if (!sameSpans(current, currentColors, next, nextColors) { a, b -> a.foregroundColor == b.foregroundColor }) {
            currentColors.forEach(current::removeSpan)
            for (span in nextColors) {
                current.setSpan(span, next.getSpanStart(span), next.getSpanEnd(span), next.getSpanFlags(span))
            }
        }
        return true
    }

    private fun Spanned.hasRecolorableStyles(): Boolean =
        getSpans(0, length, Any::class.java).all {
            it is ForegroundColorSpan || it is RelativeSizeSpan || (it is SpicyLyricsSpan && it.haloOnly)
        }

    private fun sameWordAnimationSpan(a: SpicyLyricsSpan, b: SpicyLyricsSpan): Boolean =
        a.timing == b.timing && a.highlight == b.highlight &&
            a.mode == b.mode && a.hideUnsungWords == b.hideUnsungWords

    private inline fun <T : Any> sameSpans(
        current: Spanned,
        currentSpans: Array<out T>,
        next: Spanned,
        nextSpans: Array<out T>,
        sameStyle: (T, T) -> Boolean,
    ): Boolean = currentSpans.size == nextSpans.size && currentSpans.indices.all { index ->
        val old = currentSpans[index]
        val new = nextSpans[index]
        sameStyle(old, new) &&
            current.getSpanStart(old) == next.getSpanStart(new) &&
            current.getSpanEnd(old) == next.getSpanEnd(new) &&
            current.getSpanFlags(old) == next.getSpanFlags(new)
    }

    private fun sameSpicyLineSpans(oldText: CharSequence, nextText: CharSequence): Boolean {
        val old = oldText as? Spanned
        val next = nextText as? Spanned
        val oldSpans = old?.getSpans(0, old.length, SpicyLineSpan::class.java).orEmpty()
        val nextSpans = next?.getSpans(0, next.length, SpicyLineSpan::class.java).orEmpty()
        return oldSpans.size == nextSpans.size && oldSpans.indices.all {
            oldSpans[it].timing == nextSpans[it].timing &&
                oldSpans[it].animated == nextSpans[it].animated &&
                oldSpans[it].highlight == nextSpans[it].highlight &&
                old?.getSpanStart(oldSpans[it]) == next?.getSpanStart(nextSpans[it]) &&
                old?.getSpanEnd(oldSpans[it]) == next?.getSpanEnd(nextSpans[it])
        }
    }

    private fun animateTextWithSpec(text: CharSequence, textKey: String, spec: OverlayAnimationSpec) {
        val view = textViewProvider() ?: return
        cancelTextAnimation(view)
        view.setText(credited(text), TextView.BufferType.NORMAL)
        lastRenderedText = textKey
        displayedInterlude = null
        updateVerticalStrip(text)
        updateSpicyPlayback()

        val position = getEstimatedPositionMs()
        val currentIdx = LrcParser.findCurrentIndex(currentPlainLines, position) ?: -1
        val gapMs = currentPlainLines.getOrNull(currentIdx + 1)?.let { it.timeMs - position } ?: 0L
        val durationMs = spec.effectiveLineDurationMs(gapMs).toLong().coerceAtLeast(0L)
        if (durationMs == 0L) {
            setTextAnimationAlpha(view, AirUiTokens.Motion.RestAlpha)
            return
        }

        val density = view.resources.displayMetrics.density
        val effectiveTravelDp = when {
            spec.travelDp > 0f -> spec.travelDp
            spec.lineStyle == LineChangeStyle.TYPEWRITER -> 8f
            else -> 0f
        }
        val travelPx = effectiveTravelDp * density * spec.motionIntensity
        val interpolator = spec.interpolator()
        val strip = verticalStripProvider()
        if (strip != null && strip.visibility == android.view.View.VISIBLE) {
            strip.animate().cancel()
            strip.alpha = if (spec.lineStyle == LineChangeStyle.STEPPED_LED) 0.25f else 0f
            when (spec.lineStyle) {
                LineChangeStyle.SCALE_FOCUS, LineChangeStyle.SPRING_POP -> {
                    val startScale = spec.neighbourScale.coerceIn(0.7f, 1f)
                    strip.scaleX = startScale
                    strip.scaleY = startScale
                    strip.animate().scaleX(1f).scaleY(1f).setDuration(durationMs).setInterpolator(interpolator).start()
                }
                LineChangeStyle.SLIDE, LineChangeStyle.SLIDE_AND_FADE, LineChangeStyle.SCROLL_STACK,
                LineChangeStyle.PER_WORD_RISE, LineChangeStyle.PER_CHARACTER_RISE, LineChangeStyle.TYPEWRITER -> {
                    if (travelPx > 0f) {
                        val dir = if (strip.edge == StripEdge.RIGHT) 1f else -1f
                        strip.translationX = travelPx * dir
                        strip.animate().translationX(0f).setDuration(durationMs).setInterpolator(interpolator).start()
                    }
                }
                else -> Unit
            }
            strip.animate().alpha(1f).setDuration(durationMs).setInterpolator(interpolator).start()
            return
        }

        val textTarget = view as? LyricsTextAnimationTarget
        if (textTarget != null) {
            view.alpha = AirUiTokens.Motion.RestAlpha
            val startAlpha = if (spec.lineStyle == LineChangeStyle.STEPPED_LED) 0.25f else 0f
            val startOffsetY = when (spec.lineStyle) {
                LineChangeStyle.SLIDE, LineChangeStyle.SLIDE_AND_FADE, LineChangeStyle.SCROLL_STACK,
                LineChangeStyle.PER_WORD_RISE, LineChangeStyle.PER_CHARACTER_RISE,
                LineChangeStyle.SPRING_POP, LineChangeStyle.SCALE_FOCUS -> travelPx
                else -> 0f
            }
            val startScale = if (spec.neighbourScale < 0.999f) {
                spec.neighbourScale.coerceIn(0.7f, 1f)
            } else {
                1f
            }
            val startReveal = if (spec.lineStyle == LineChangeStyle.TYPEWRITER) 0.05f else 1f
            val stepped = spec.lineStyle == LineChangeStyle.STEPPED_LED
            textTarget.setLyricsMotion(startAlpha, startOffsetY, startScale, startReveal, stepped)
            textTarget.animateLyricsTextToRest(durationMs, interpolator)
        } else {
            setTextAnimationAlpha(view, 0f)
            when (spec.lineStyle) {
                LineChangeStyle.SCALE_FOCUS, LineChangeStyle.SPRING_POP -> {
                    val startScale = spec.neighbourScale.coerceIn(0.7f, 1f)
                    view.scaleX = startScale
                    view.scaleY = startScale
                    view.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(durationMs)
                        .setInterpolator(interpolator)
                        .start()
                }
                LineChangeStyle.SLIDE, LineChangeStyle.SLIDE_AND_FADE, LineChangeStyle.SCROLL_STACK,
                LineChangeStyle.PER_WORD_RISE, LineChangeStyle.PER_CHARACTER_RISE, LineChangeStyle.TYPEWRITER -> {
                    if (travelPx > 0f) {
                        view.translationY = travelPx
                        view.animate()
                            .translationY(0f)
                            .setDuration(durationMs)
                            .setInterpolator(interpolator)
                            .start()
                    }
                }
                LineChangeStyle.STEPPED_LED -> setTextAnimationAlpha(view, 0.25f)
                LineChangeStyle.NONE, LineChangeStyle.FADE -> Unit
            }
            view.animate()
                .alpha(AirUiTokens.Motion.RestAlpha)
                .setDuration(durationMs)
                .setInterpolator(interpolator)
                .start()
        }
    }

    private fun fadeInText(text: CharSequence, textKey: String) {
        animateTextWithSpec(text, textKey, OverlayAnimationSpec.fromPreset(OverlayPreset.MINIMAL))
    }

    private fun resetTextAnimationState() {
        textViewProvider()?.let(::resetTextAnimationState)
    }

    private fun resetTextAnimationState(view: TextView) {
        cancelTextAnimation(view)
        setTextAnimationAlpha(view, AirUiTokens.Motion.RestAlpha)
    }

    private fun cancelTextAnimation(view: TextView) {
        view.animate().cancel()
        view.translationX = 0f
        view.translationY = 0f
        view.scaleX = 1f
        view.scaleY = 1f
        (view as? LyricsTextAnimationTarget)?.cancelLyricsTextAnimation()
        verticalStripProvider()?.let { strip ->
            strip.animate().cancel()
            strip.alpha = 1f
            strip.translationX = 0f
            strip.scaleX = 1f
            strip.scaleY = 1f
        }
    }

    private fun setTextAnimationAlpha(view: TextView, alpha: Float) {
        val textTarget = view as? LyricsTextAnimationTarget
        if (textTarget != null) {
            // The TextView is also the WindowManager root. Keep its background and hit area fixed.
            view.alpha = AirUiTokens.Motion.RestAlpha
            textTarget.setLyricsTextAlpha(alpha)
        } else {
            view.alpha = alpha
        }
    }

    private fun animateTextToRest(view: TextView) {
        val interpolator = DecelerateInterpolator()
        val textTarget = view as? LyricsTextAnimationTarget
        if (textTarget != null) {
            textTarget.animateLyricsTextToRest(AirUiTokens.Layout.LyricsFadeMs, interpolator)
        } else {
            view.animate()
                .alpha(AirUiTokens.Motion.RestAlpha)
                .setDuration(AirUiTokens.Layout.LyricsFadeMs)
                .setInterpolator(interpolator)
                .start()
        }
    }

    private fun CharSequence.isNotBlankText(): Boolean = toString().isNotBlank()

    fun getEstimatedPositionMs(): Long {
        val positionMs = playbackClock.estimatedPositionMs()
        return if (lyricsOffsetMs > 0L) {
            positionMs.coerceAtMost(Long.MAX_VALUE - lyricsOffsetMs) + lyricsOffsetMs
        } else {
            (positionMs + lyricsOffsetMs).coerceAtLeast(0L)
        }
    }
}

package com.andsi.airlyrics.features.word_sync

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.design.theme.ThemeStateHolder
import com.andsi.airlyrics.features.media_sync.NowPlayingRepository
import com.andsi.airlyrics.features.settings.WordSyncSettingsStore
import com.andsi.airlyrics.lyrics.LyricsRepository
import com.andsi.airlyrics.lyrics.parser.LrcParser
import com.andsi.airlyrics.media.CurrentMediaReader
import com.andsi.airlyrics.settings.store.LyricsSettingsStore
import com.andsi.airlyrics.ui.theme.NothingTypography
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class WordSyncEditorActivity : Activity() {

    private data class UndoAction(
        val lineIndex: Int,
        val wordIndex: Int,
        val previousStartMs: Long?,
        val previousSelection: Int
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var playback: UnifiedPlaybackController

    private var document: WordSyncDocument? = null
    private var currentLineIndex = 0
    private var selectedWordIndex = 0
    private val undoStack = ArrayDeque<UndoAction>()
    private var tempAudioFile: java.io.File? = null
    private lateinit var deleteAudioBtn: TextView

    private lateinit var headerTitle: TextView
    private lateinit var progressText: TextView
    private lateinit var playbackStatusText: TextView
    private lateinit var speedBtn: TextView
    private lateinit var autoLoopBtn: TextView
    private lateinit var playPauseBtn: TextView
    private lateinit var lineChipsRow: LinearLayout
    private lateinit var lineTimeLabel: TextView
    private lateinit var wordsContainer: LinearLayout
    private lateinit var fineTuneBar: LinearLayout
    private lateinit var fineTuneLabel: TextView
    private lateinit var tapSyncBtn: TextView

    private val tickRunnable = object : Runnable {
        override fun run() {
            val doc = document
            if (doc != null) {
                val posMs = playback.currentPositionMs()
                val speed = playback.getSpeed()
                val modeStr = if (playback.sourceMode == UnifiedPlaybackController.SourceMode.LOCAL_FILE) "LOCAL" else "PLAYER"
                playbackStatusText.text = "$modeStr · ${formatTime(posMs)} · ${String.format(Locale.ROOT, "%.2fx", speed)}"
                playPauseBtn.text = if (playback.isPlaying()) "PAUSE" else "PLAY"

                val cfg = WordSyncSettingsStore.load(this@WordSyncEditorActivity)
                val line = doc.lines.getOrNull(currentLineIndex)
                if (line != null && cfg.autoLoopLine && playback.isPlaying() && line.status != LineSyncStatus.COMPLETED) {
                    val loopEnd = line.lineEndMs.takeIf { it > line.lineStartMs } ?: (line.lineStartMs + 5000L)
                    if (posMs >= loopEnd) {
                        playback.seekTo(line.lineStartMs)
                    }
                }
            }
            handler.postDelayed(this, 80L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        playback = UnifiedPlaybackController(this)
        playback.attachExternalController(CurrentMediaReader.getActiveControllers(this).firstOrNull())

        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()
        val theme = ThemeStateHolder.current()
        val bg = Color.BLACK
        val surface = 0xFF141414.toInt()
        val accent = theme.accent

        fun makeBtn(label: String, filled: Boolean = false, onClick: () -> Unit): TextView {
            return TextView(this).apply {
                text = label
                textSize = 12f
                typeface = NothingTypography.spaceMono(this@WordSyncEditorActivity)
                gravity = Gravity.CENTER
                setTextColor(if (filled) Color.BLACK else Color.WHITE)
                setPadding(dp(14), dp(10), dp(14), dp(10))
                minimumHeight = dp(44)
                background = GradientDrawable().apply {
                    cornerRadius = dp(22).toFloat()
                    setColor(if (filled) accent else surface)
                    setStroke(dp(1), if (filled) accent else 0x33FFFFFF)
                }
                setOnClickListener { onClick() }
            }
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            setPadding(dp(16), dp(20), dp(16), dp(16))
        }

        // Top Bar
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val closeBtn = makeBtn("CLOSE") { handleExitWithAudioCleanup() }
        headerTitle = TextView(this).apply {
            text = "WORD SYNC EDITOR"
            textSize = 15f
            typeface = NothingTypography.geistSans(this@WordSyncEditorActivity)
            setTextColor(Color.WHITE)
            setPadding(dp(12), 0, dp(8), 0)
        }
        topRow.addView(closeBtn)
        topRow.addView(headerTitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(topRow)

        progressText = TextView(this).apply {
            text = "Loading lyrics..."
            textSize = 12f
            typeface = NothingTypography.spaceMono(this@WordSyncEditorActivity)
            setTextColor(0xAAFFFFFF.toInt())
            setPadding(0, dp(10), 0, dp(4))
        }
        root.addView(progressText)

        playbackStatusText = TextView(this).apply {
            text = "00:00.00"
            textSize = 13f
            typeface = NothingTypography.spaceMono(this@WordSyncEditorActivity)
            setTextColor(accent)
            setPadding(0, 0, 0, dp(10))
        }
        root.addView(playbackStatusText)

        // Line Status Strip (#42)
        lineChipsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(lineChipsRow)
        })

        // Line Timestamp & Word Canvas (#24)
        lineTimeLabel = TextView(this).apply {
            textSize = 11f
            typeface = NothingTypography.spaceMono(this@WordSyncEditorActivity)
            setTextColor(0x88FFFFFF.toInt())
            setPadding(0, dp(12), 0, dp(6))
        }
        root.addView(lineTimeLabel)

        wordsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(14), dp(12), dp(14))
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(surface)
                setStroke(dp(1), 0x22FFFFFF)
            }
        }
        val wordsScroll = ScrollView(this).apply {
            addView(wordsContainer)
        }
        root.addView(wordsScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // Fine-Tune Bar (#34)
        fineTuneBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
            visibility = View.GONE
        }
        fineTuneLabel = TextView(this).apply {
            textSize = 11f
            typeface = NothingTypography.spaceMono(this@WordSyncEditorActivity)
            setTextColor(Color.WHITE)
        }
        fineTuneBar.addView(fineTuneLabel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        fineTuneBar.addView(makeBtn("-50") { nudgeSelectedWord(-50L) }.apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(4) } })
        fineTuneBar.addView(makeBtn("-NUDGE") { nudgeSelectedWord(-WordSyncSettingsStore.load(this).nudgePrecisionMs) }.apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(4) } })
        fineTuneBar.addView(makeBtn("+NUDGE") { nudgeSelectedWord(WordSyncSettingsStore.load(this).nudgePrecisionMs) }.apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(4) } })
        fineTuneBar.addView(makeBtn("+50") { nudgeSelectedWord(50L) })
        root.addView(fineTuneBar)

        // Tap-To-Sync Main Action (#30)
        tapSyncBtn = makeBtn("TAP TO SYNC WORD", filled = true) {
            tapSyncCurrentWord()
        }.apply {
            textSize = 15f
            minimumHeight = dp(58)
        }
        root.addView(tapSyncBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
            bottomMargin = dp(8)
        })

        // Navigation & Redo/Undo Row (#26, #27, #28, #33)
        val navRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        navRow.addView(makeBtn("PREV") { moveLine(-1) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4) })
        navRow.addView(makeBtn("REPLAY") { replayCurrentLine() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4) })
        navRow.addView(makeBtn("UNDO") { undoLastSync() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4) })
        navRow.addView(makeBtn("REDO") { redoCurrentLine() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4) })
        navRow.addView(makeBtn("NEXT") { moveLine(1) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(navRow)

        // Playback & Tools Row (#25, #29, #35, #40, #45)
        val toolsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        playPauseBtn = makeBtn("PLAY") { playback.togglePlayPause() }
        autoLoopBtn = makeBtn(if (WordSyncSettingsStore.load(this).autoLoopLine) "LOOP: ON" else "LOOP: OFF") {
            val next = WordSyncSettingsStore.update(this) { it.copy(autoLoopLine = !it.autoLoopLine) }
            autoLoopBtn.text = if (next.autoLoopLine) "LOOP: ON" else "LOOP: OFF"
        }
        speedBtn = makeBtn("1.00x") { cycleSpeed() }
        val audioBtn = makeBtn("AUDIO FILE") { pickLocalAudio() }
        val downloadAudioBtn = makeBtn("AUDIO URL") { showDownloadAudioDialog() }
        deleteAudioBtn = makeBtn("DEL AUDIO") { deleteTempAudio(showToast = true) }.apply {
            visibility = View.GONE
        }
        val resetLineBtn = makeBtn("RESET LINE") { resetCurrentLine() }
        val resetAllBtn = makeBtn("RESET ALL") { confirmResetAll() }
        val offsetBtn = makeBtn("OFFSET") { showGlobalOffsetDialog() }
        val shareBtn = makeBtn("EXPORT/IMPORT") { showShareDialog() }

        listOf(playPauseBtn, autoLoopBtn, speedBtn, audioBtn, downloadAudioBtn, deleteAudioBtn, resetLineBtn, resetAllBtn, offsetBtn, shareBtn).forEachIndexed { idx, btn ->
            toolsRow.addView(btn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (idx > 0) marginStart = dp(6)
            })
        }
        root.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(toolsRow)
        })

        setContentView(root)
        loadActiveSongLyrics()
    }

    private fun loadActiveSongLyrics() {
        val snap = NowPlayingRepository.snapshot.value
        val title = intent.getStringExtra(EXTRA_TITLE) ?: snap?.title.orEmpty()
        val artist = intent.getStringExtra(EXTRA_ARTIST) ?: snap?.artist.orEmpty()
        val album = snap?.album.orEmpty()
        val durationMs = intent.getLongExtra(EXTRA_DURATION_MS, snap?.durationMs ?: 0L)

        if (title.isBlank()) {
            progressText.text = "No active song playing"
            return
        }
        headerTitle.text = title.uppercase(Locale.getDefault())
        scope.launch {
            val lines = withContext(Dispatchers.IO) {
                val settings = LyricsSettingsStore.getSettings(this@WordSyncEditorActivity)
                val res = LyricsRepository.lookupLyricsForPlayback(
                    context = this@WordSyncEditorActivity,
                    settings = settings,
                    title = title,
                    artist = artist,
                    album = album,
                    durationMs = durationMs
                ).getOrNull()
                val lrc = res?.lineLrc
                if (lrc.isNullOrBlank()) emptyList()
                else {
                    val parsed = LrcParser.parse(lrc)
                    parsed.mapIndexed { idx, item ->
                        val nextStart = parsed.getOrNull(idx + 1)?.timeMs ?: (item.timeMs + 5000L)
                        Triple(item.timeMs, nextStart, item.text)
                    }
                }
            }
            if (lines.isEmpty()) {
                progressText.text = "Line-synced lyrics not found for $title"
                return@launch
            }
            val key = WordSyncRepository.normalizeTrackKey(title, artist)
            val doc = WordSyncRepository.loadOrCreate(this@WordSyncEditorActivity, key, title, artist, lines)
            document = doc
            currentLineIndex = doc.lastEditedLineIndex.coerceIn(0, doc.lines.lastIndex)
            selectFirstUnsyncedWord()
            renderEditor()
        }
    }

    private fun selectFirstUnsyncedWord() {
        val line = document?.lines?.getOrNull(currentLineIndex) ?: return
        val firstUnsynced = line.words.indexOfFirst { it.startMs == null }
        selectedWordIndex = if (firstUnsynced >= 0) firstUnsynced else 0
    }

    private fun tapSyncCurrentWord() {
        val doc = document ?: return
        val line = doc.lines.getOrNull(currentLineIndex) ?: return
        val word = line.words.getOrNull(selectedWordIndex) ?: return
        val cfg = WordSyncSettingsStore.load(this)
        val posMs = (playback.currentPositionMs() - cfg.reactionOffsetMs).coerceAtLeast(0L)

        undoStack.addLast(UndoAction(currentLineIndex, selectedWordIndex, word.startMs, selectedWordIndex))
        val updatedWords = line.words.mapIndexed { idx, w ->
            if (idx == selectedWordIndex) w.copy(startMs = posMs) else w
        }
        val updatedLine = line.copy(words = updatedWords)
        val updatedLines = doc.lines.mapIndexed { idx, l -> if (idx == currentLineIndex) updatedLine else l }
        var nextDoc = doc.copy(lines = updatedLines, lastEditedLineIndex = currentLineIndex)

        tapSyncBtn.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)

        val nextUnsynced = updatedWords.indexOfFirst { it.startMs == null }
        if (nextUnsynced >= 0) {
            selectedWordIndex = nextUnsynced
        } else if (WordSyncSettingsStore.load(this).autoAdvanceLine && currentLineIndex < updatedLines.lastIndex) {
            currentLineIndex += 1
            nextDoc = nextDoc.copy(lastEditedLineIndex = currentLineIndex)
            selectFirstUnsyncedWord()
        }

        document = nextDoc
        if (WordSyncSettingsStore.load(this).autoSaveOnTap) {
            WordSyncRepository.saveImmediate(this, nextDoc)
        }
        renderEditor()
    }

    private fun undoLastSync() {
        val action = undoStack.removeLastOrNull() ?: return
        val doc = document ?: return
        val line = doc.lines.getOrNull(action.lineIndex) ?: return
        val updatedWords = line.words.mapIndexed { idx, w ->
            if (idx == action.wordIndex) w.copy(startMs = action.previousStartMs) else w
        }
        val updatedLines = doc.lines.mapIndexed { idx, l ->
            if (idx == action.lineIndex) l.copy(words = updatedWords) else l
        }
        currentLineIndex = action.lineIndex
        selectedWordIndex = action.previousSelection
        val nextDoc = doc.copy(lines = updatedLines, lastEditedLineIndex = currentLineIndex)
        document = nextDoc
        WordSyncRepository.saveImmediate(this, nextDoc)
        renderEditor()
    }

    private fun redoCurrentLine() {
        val doc = document ?: return
        val line = doc.lines.getOrNull(currentLineIndex) ?: return
        val cleared = line.copy(words = line.words.map { it.copy(startMs = null, endMs = null) })
        val updatedLines = doc.lines.mapIndexed { idx, l -> if (idx == currentLineIndex) cleared else l }
        val nextDoc = doc.copy(lines = updatedLines, lastEditedLineIndex = currentLineIndex)
        document = nextDoc
        selectedWordIndex = 0
        WordSyncRepository.saveImmediate(this, nextDoc)
        replayCurrentLine()
        renderEditor()
    }

    private fun resetCurrentLine() {
        val doc = document ?: return
        val line = doc.lines.getOrNull(currentLineIndex) ?: return
        val cleared = line.copy(words = line.words.map { it.copy(startMs = null, endMs = null) })
        val updatedLines = doc.lines.mapIndexed { idx, l -> if (idx == currentLineIndex) cleared else l }
        val nextDoc = doc.copy(lines = updatedLines, lastEditedLineIndex = currentLineIndex)
        document = nextDoc
        selectedWordIndex = 0
        undoStack.clear()
        WordSyncRepository.saveImmediate(this, nextDoc)
        renderEditor()
        Toast.makeText(this, "Line ${currentLineIndex + 1} reset", Toast.LENGTH_SHORT).show()
    }

    private fun confirmResetAll() {
        val doc = document ?: return
        AlertDialog.Builder(this)
            .setTitle("Reset All Word Timestamps?")
            .setMessage("This clears all word timings for \"${doc.title}\" while keeping the original line timestamps intact.")
            .setPositiveButton("Reset All") { _, _ ->
                val clearedLines = doc.lines.map { line ->
                    line.copy(words = line.words.map { it.copy(startMs = null, endMs = null) })
                }
                val nextDoc = doc.copy(lines = clearedLines, lastEditedLineIndex = 0)
                document = nextDoc
                currentLineIndex = 0
                selectedWordIndex = 0
                undoStack.clear()
                WordSyncRepository.saveImmediate(this, nextDoc)
                renderEditor()
                Toast.makeText(this, "All word timestamps cleared", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showDownloadAudioDialog() {
        val input = EditText(this).apply {
            hint = "https://... (.mp3 / .m4a / .wav)"
            inputType = android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        AlertDialog.Builder(this)
            .setTitle("Download Temp Audio for Sync")
            .setMessage("Downloads audio into temporary cache for 0.5x–1.0x speed syncing. You can delete it right after syncing.")
            .setView(input)
            .setPositiveButton("Download") { _, _ ->
                val rawUrl = input.text.toString().trim()
                if (!rawUrl.startsWith("http://") && !rawUrl.startsWith("https://")) {
                    Toast.makeText(this, "Enter a valid http/https audio URL", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                Toast.makeText(this, "Downloading temporary audio...", Toast.LENGTH_SHORT).show()
                scope.launch {
                    val fileResult = withContext(Dispatchers.IO) {
                        runCatching {
                            val dir = java.io.File(cacheDir, "word_sync_audio").apply { mkdirs() }
                            val out = java.io.File(dir, "sync_${System.currentTimeMillis()}.audio")
                            val conn = (java.net.URL(rawUrl).openConnection() as java.net.HttpURLConnection).apply {
                                connectTimeout = 10_000
                                readTimeout = 20_000
                            }
                            conn.inputStream.use { inputStream ->
                                out.outputStream().use { outputStream -> inputStream.copyTo(outputStream) }
                            }
                            out
                        }
                    }
                    fileResult.onSuccess { file ->
                        tempAudioFile?.delete()
                        tempAudioFile = file
                        deleteAudioBtn.visibility = View.VISIBLE
                        val defaultSpeed = WordSyncSettingsStore.load(this@WordSyncEditorActivity).defaultLocalSpeed
                        playback.loadLocalAudio(
                            uri = android.net.Uri.fromFile(file),
                            initialSpeed = defaultSpeed,
                            onPrepared = {
                                speedBtn.text = String.format(Locale.ROOT, "%.2fx", playback.getSpeed())
                                Toast.makeText(this@WordSyncEditorActivity, "Temp audio ready (${speedBtn.text})", Toast.LENGTH_SHORT).show()
                            },
                            onError = { err -> Toast.makeText(this@WordSyncEditorActivity, err, Toast.LENGTH_SHORT).show() }
                        )
                    }.onFailure { err ->
                        Toast.makeText(this@WordSyncEditorActivity, "Download failed: ${err.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun deleteTempAudio(showToast: Boolean) {
        playback.switchToExternal()
        speedBtn.text = "1.00x"
        val deleted = tempAudioFile?.delete() ?: false
        tempAudioFile = null
        deleteAudioBtn.visibility = View.GONE
        if (showToast) {
            Toast.makeText(this, if (deleted) "Temporary audio deleted" else "Switched to external player", Toast.LENGTH_SHORT).show()
        }
    }

    private fun handleExitWithAudioCleanup() {
        val file = tempAudioFile
        if (file != null && file.exists()) {
            AlertDialog.Builder(this)
                .setTitle("Delete Temporary Audio?")
                .setMessage("Remove the downloaded audio file from cache before closing?")
                .setPositiveButton("Delete & Close") { _, _ ->
                    deleteTempAudio(showToast = false)
                    finish()
                }
                .setNegativeButton("Keep & Close") { _, _ -> finish() }
                .show()
        } else {
            finish()
        }
    }

    private fun moveLine(delta: Int) {
        val doc = document ?: return
        val nextIdx = (currentLineIndex + delta).coerceIn(0, doc.lines.lastIndex)
        if (nextIdx == currentLineIndex) return
        currentLineIndex = nextIdx
        selectFirstUnsyncedWord()
        val nextDoc = doc.copy(lastEditedLineIndex = currentLineIndex)
        document = nextDoc
        WordSyncRepository.saveImmediate(this, nextDoc)
        renderEditor()
    }

    private fun replayCurrentLine() {
        val line = document?.lines?.getOrNull(currentLineIndex) ?: return
        playback.seekTo(line.lineStartMs)
        if (!playback.isPlaying()) playback.play()
    }

    private fun nudgeSelectedWord(deltaMs: Long) {
        val doc = document ?: return
        val line = doc.lines.getOrNull(currentLineIndex) ?: return
        val word = line.words.getOrNull(selectedWordIndex) ?: return
        val currentTs = word.startMs ?: return
        val updatedWords = line.words.mapIndexed { idx, w ->
            if (idx == selectedWordIndex) w.copy(startMs = (currentTs + deltaMs).coerceAtLeast(0L)) else w
        }
        val updatedLines = doc.lines.mapIndexed { idx, l ->
            if (idx == currentLineIndex) l.copy(words = updatedWords) else l
        }
        val nextDoc = doc.copy(lines = updatedLines)
        document = nextDoc
        WordSyncRepository.saveImmediate(this, nextDoc)
        renderEditor()
    }

    private fun cycleSpeed() {
        if (!playback.supportsSpeedControl()) {
            Toast.makeText(this, "Load a local AUDIO FILE to adjust speed (external players run at 1.0x)", Toast.LENGTH_SHORT).show()
            return
        }
        val speeds = listOf(0.5f, 0.75f, 0.85f, 1.0f)
        val cur = playback.getSpeed()
        val idx = speeds.indexOfFirst { kotlin.math.abs(it - cur) < 0.05f }.let { if (it < 0) 3 else it }
        val next = speeds[(idx + 1) % speeds.size]
        playback.setSpeed(next)
        speedBtn.text = String.format(Locale.ROOT, "%.2fx", next)
    }

    private fun pickLocalAudio() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
        }
        startActivityForResult(intent, REQ_AUDIO_FILE)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_AUDIO_FILE && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            val defaultSpeed = WordSyncSettingsStore.load(this).defaultLocalSpeed
            playback.loadLocalAudio(
                uri = uri,
                initialSpeed = defaultSpeed,
                onPrepared = {
                    speedBtn.text = String.format(Locale.ROOT, "%.2fx", playback.getSpeed())
                    Toast.makeText(this, "Local audio loaded (${speedBtn.text})", Toast.LENGTH_SHORT).show()
                },
                onError = { err -> Toast.makeText(this, err, Toast.LENGTH_SHORT).show() }
            )
        }
    }

    private fun showGlobalOffsetDialog() {
        val doc = document ?: return
        val input = EditText(this).apply {
            hint = "Offset in ms (e.g. -150 or 150)"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_SIGNED
        }
        AlertDialog.Builder(this)
            .setTitle("Global Word Offset (ms)")
            .setView(input)
            .setPositiveButton("Apply") { _, _ ->
                val delta = input.text.toString().trim().toLongOrNull() ?: 0L
                val shifted = WordSyncRepository.shiftAllTimestamps(doc, delta)
                document = shifted
                WordSyncRepository.saveImmediate(this, shifted)
                renderEditor()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showShareDialog() {
        val doc = document ?: return
        val exported = WordSyncRepository.exportEnhancedLrc(doc)
        AlertDialog.Builder(this)
            .setTitle("Export / Import Word Sync")
            .setItems(arrayOf("Copy Enhanced LRC to Clipboard", "Import Enhanced LRC (Merge)")) { _, which ->
                if (which == 0) {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Enhanced LRC", exported))
                    Toast.makeText(this, "Enhanced LRC copied", Toast.LENGTH_SHORT).show()
                } else {
                    val input = EditText(this).apply {
                        hint = "Paste Enhanced LRC (<mm:ss.xx>word)..."
                        minLines = 5
                    }
                    AlertDialog.Builder(this)
                        .setTitle("Import Enhanced LRC")
                        .setView(input)
                        .setPositiveButton("Merge") { _, _ ->
                            val merged = WordSyncRepository.importEnhancedLrc(input.text.toString(), doc, overwriteExisting = true)
                            document = merged
                            WordSyncRepository.saveImmediate(this, merged)
                            renderEditor()
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            }
            .show()
    }

    private fun renderEditor() {
        val doc = document ?: return
        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()
        val accent = ThemeStateHolder.current().accent

        progressText.text = "LINE ${currentLineIndex + 1}/${doc.lines.size} · ${doc.completedLineCount}/${doc.lines.size} COMPLETED"

        lineChipsRow.removeAllViews()
        doc.lines.forEachIndexed { idx, line ->
            val chip = TextView(this).apply {
                text = "${idx + 1}"
                textSize = 11f
                typeface = NothingTypography.spaceMono(this@WordSyncEditorActivity)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                val bgCol = when {
                    idx == currentLineIndex -> Color.WHITE
                    line.status == LineSyncStatus.COMPLETED -> accent
                    line.status == LineSyncStatus.PARTIAL -> 0x55FF3B30
                    else -> 0xFF1F1F1F.toInt()
                }
                setTextColor(if (idx == currentLineIndex) Color.BLACK else Color.WHITE)
                background = GradientDrawable().apply {
                    cornerRadius = dp(12).toFloat()
                    setColor(bgCol)
                }
                setOnClickListener {
                    currentLineIndex = idx
                    selectFirstUnsyncedWord()
                    renderEditor()
                }
            }
            lineChipsRow.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (idx > 0) marginStart = dp(6)
            })
        }

        val line = doc.lines.getOrNull(currentLineIndex) ?: return
        lineTimeLabel.text = "LINE WINDOW: ${formatTime(line.lineStartMs)} → ${formatTime(line.lineEndMs)} · ${line.status.name}"

        wordsContainer.removeAllViews()
        var currentRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        wordsContainer.addView(currentRow)
        var rowCount = 0

        line.words.forEachIndexed { wIdx, w ->
            val isSelected = wIdx == selectedWordIndex
            val isSynced = w.startMs != null
            val pill = TextView(this).apply {
                text = if (isSynced) "${w.word}\n${formatTime(w.startMs!!)}" else w.word
                textSize = 14f
                gravity = Gravity.CENTER
                typeface = NothingTypography.geistSans(this@WordSyncEditorActivity)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                setTextColor(if (isSelected && !isSynced) Color.BLACK else Color.WHITE)
                background = GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(
                        when {
                            isSynced -> accent
                            isSelected -> Color.WHITE
                            else -> 0xFF222222.toInt()
                        }
                    )
                    if (isSelected) setStroke(dp(2), Color.WHITE)
                }
                setOnClickListener {
                    selectedWordIndex = wIdx
                    renderEditor()
                }
            }
            if (rowCount >= 4) {
                currentRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(8), 0, 0)
                }
                wordsContainer.addView(currentRow)
                rowCount = 0
            }
            currentRow.addView(pill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(8)
            })
            rowCount++
        }

        val selectedWord = line.words.getOrNull(selectedWordIndex)
        if (selectedWord?.startMs != null) {
            fineTuneBar.visibility = View.VISIBLE
            fineTuneLabel.text = "${selectedWord.word}: ${formatTime(selectedWord.startMs)}"
        } else {
            fineTuneBar.visibility = View.GONE
        }
    }

    private fun formatTime(ms: Long): String {
        val c = ms.coerceAtLeast(0L)
        val min = c / 60_000L
        val sec = (c % 60_000L) / 1000L
        val cs = (c % 1000L) / 10L
        return String.format(Locale.ROOT, "%02d:%02d.%02d", min, sec, cs)
    }

    override fun onResume() {
        super.onResume()
        handler.post(tickRunnable)
    }

    override fun onPause() {
        handler.removeCallbacks(tickRunnable)
        super.onPause()
    }

    override fun onDestroy() {
        playback.release()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_ARTIST = "extra_artist"
        private const val EXTRA_DURATION_MS = "extra_duration_ms"
        private const val REQ_AUDIO_FILE = 4102

        fun createIntent(context: Context, title: String = "", artist: String = "", durationMs: Long = 0L): Intent =
            Intent(context, WordSyncEditorActivity::class.java).apply {
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_ARTIST, artist)
                putExtra(EXTRA_DURATION_MS, durationMs)
            }
    }
}

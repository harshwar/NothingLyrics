package com.andsi.airlyrics.features.word_sync

import android.content.Context
import android.util.AtomicFile
import com.andsi.airlyrics.lyrics.storage.PersistentLyricsStorage
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

internal object WordSyncRepository : WordSyncShareProvider {
    private const val DIR_NAME = "word_sync"
    private val cache = ConcurrentHashMap<String, WordSyncDocument>()

    private fun dir(context: Context): File {
        val privateDir = File(context.applicationContext.filesDir, DIR_NAME).apply { mkdirs() }
        return PersistentLyricsStorage.resolveDir(context, privateDir, "word_sync")
    }

    private fun fileFor(context: Context, trackKey: String): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(trackKey.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(dir(context), "$digest.json")
    }

    fun normalizeTrackKey(title: String, artist: String): String =
        "${title.trim().lowercase(Locale.ROOT)}|${artist.trim().lowercase(Locale.ROOT)}"

    fun splitWords(lineText: String): List<String> =
        lineText.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }

    fun loadSaved(context: Context, trackKey: String): WordSyncDocument? {
        cache[trackKey]?.let { return it }
        val file = fileFor(context, trackKey)
        if (!file.exists()) return null
        return runCatching {
            val text = AtomicFile(file).openRead().bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONObject(text)
            val linesArr = json.optJSONArray("lines") ?: JSONArray()
            val lines = buildList {
                for (i in 0 until linesArr.length()) {
                    val obj = linesArr.optJSONObject(i) ?: continue
                    val wordsArr = obj.optJSONArray("words") ?: JSONArray()
                    val words = buildList {
                        for (j in 0 until wordsArr.length()) {
                            val w = wordsArr.optJSONObject(j) ?: continue
                            add(
                                WordTiming(
                                    index = w.optInt("index", j),
                                    word = w.optString("word"),
                                    startMs = if (w.has("startMs") && !w.isNull("startMs")) w.getLong("startMs") else null,
                                    endMs = if (w.has("endMs") && !w.isNull("endMs")) w.getLong("endMs") else null
                                )
                            )
                        }
                    }
                    add(
                        WordSyncedLine(
                            lineIndex = obj.optInt("lineIndex", i),
                            lineStartMs = obj.optLong("lineStartMs", 0L),
                            lineEndMs = obj.optLong("lineEndMs", 0L),
                            lineText = obj.optString("lineText"),
                            words = words
                        )
                    )
                }
            }
            WordSyncDocument(
                trackKey = json.optString("trackKey", trackKey),
                title = json.optString("title"),
                artist = json.optString("artist"),
                lines = lines,
                lastEditedLineIndex = json.optInt("lastEditedLineIndex", 0),
                updatedAtMs = json.optLong("updatedAtMs", System.currentTimeMillis())
            ).also { cache[trackKey] = it }
        }.getOrNull()
    }

    fun loadOrCreate(
        context: Context,
        trackKey: String,
        title: String,
        artist: String,
        baseLines: List<Triple<Long, Long, String>>
    ): WordSyncDocument {
        val existing = loadSaved(context, trackKey)
        val mergedLines = baseLines.mapIndexed { idx, (startMs, endMs, text) ->
            val prev = existing?.lines?.getOrNull(idx)?.takeIf { it.lineText.trim() == text.trim() }
            if (prev != null) {
                prev.copy(lineStartMs = startMs, lineEndMs = endMs)
            } else {
                val words = splitWords(text).mapIndexed { wIdx, word -> WordTiming(wIdx, word, null, null) }
                WordSyncedLine(idx, startMs, endMs, text, words)
            }
        }
        val doc = WordSyncDocument(
            trackKey = trackKey,
            title = title,
            artist = artist,
            lines = mergedLines,
            lastEditedLineIndex = (existing?.lastEditedLineIndex ?: 0).coerceIn(0, (mergedLines.size - 1).coerceAtLeast(0))
        )
        cache[trackKey] = doc
        return doc
    }

    fun saveImmediate(context: Context, document: WordSyncDocument) {
        val updated = document.copy(updatedAtMs = System.currentTimeMillis())
        cache[updated.trackKey] = updated
        val file = fileFor(context, updated.trackKey)
        val json = JSONObject().apply {
            put("trackKey", updated.trackKey)
            put("title", updated.title)
            put("artist", updated.artist)
            put("lastEditedLineIndex", updated.lastEditedLineIndex)
            put("updatedAtMs", updated.updatedAtMs)
            put("lines", JSONArray().apply {
                updated.lines.forEach { line ->
                    put(JSONObject().apply {
                        put("lineIndex", line.lineIndex)
                        put("lineStartMs", line.lineStartMs)
                        put("lineEndMs", line.lineEndMs)
                        put("lineText", line.lineText)
                        put("words", JSONArray().apply {
                            line.words.forEach { w ->
                                put(JSONObject().apply {
                                    put("index", w.index)
                                    put("word", w.word)
                                    put("startMs", w.startMs)
                                    put("endMs", w.endMs)
                                })
                            }
                        })
                    })
                }
            })
        }
        val atomic = AtomicFile(file)
        runCatching {
            val stream = atomic.startWrite()
            try {
                stream.write(json.toString().toByteArray(Charsets.UTF_8))
                atomic.finishWrite(stream)
            } catch (t: Throwable) {
                atomic.failWrite(stream)
                throw t
            }
        }
    }

    fun shiftAllTimestamps(document: WordSyncDocument, deltaMs: Long): WordSyncDocument {
        val shifted = document.lines.map { line ->
            line.copy(words = line.words.map { w ->
                w.copy(
                    startMs = w.startMs?.let { (it + deltaMs).coerceAtLeast(0L) },
                    endMs = w.endMs?.let { (it + deltaMs).coerceAtLeast(0L) }
                )
            })
        }
        return document.copy(lines = shifted)
    }

    override fun exportEnhancedLrc(document: WordSyncDocument): String = buildString {
        appendLine("[ti:${document.title}]")
        appendLine("[ar:${document.artist}]")
        document.lines.forEach { line ->
            append(formatLrcTag(line.lineStartMs, square = true))
            append(' ')
            line.words.forEachIndexed { idx, w ->
                val ts = w.startMs ?: line.lineStartMs
                append(formatLrcTag(ts, square = false))
                append(w.word)
                if (idx < line.words.lastIndex) append(' ')
            }
            appendLine()
        }
    }

    override fun importEnhancedLrc(
        rawLrc: String,
        target: WordSyncDocument,
        overwriteExisting: Boolean
    ): WordSyncDocument {
        val wordPattern = Regex("<(\\d{2}):(\\d{2})\\.(\\d{2,3})>([^<\\r\\n]+)")
        val linePattern = Regex("^\\[(\\d{2}):(\\d{2})\\.(\\d{2,3})](.*)$")
        val parsedLines = rawLrc.lines().mapNotNull { raw ->
            val m = linePattern.matchEntire(raw.trim()) ?: return@mapNotNull null
            val min = m.groupValues[1].toLong()
            val sec = m.groupValues[2].toLong()
            val frac = m.groupValues[3]
            val ms = min * 60_000L + sec * 1000L + if (frac.length == 2) frac.toLong() * 10L else frac.toLong()
            val body = m.groupValues[4].trim()
            val words = wordPattern.findAll(body).mapIndexed { idx, wm ->
                val wMin = wm.groupValues[1].toLong()
                val wSec = wm.groupValues[2].toLong()
                val wFrac = wm.groupValues[3]
                val wMs = wMin * 60_000L + wSec * 1000L + if (wFrac.length == 2) wFrac.toLong() * 10L else wFrac.toLong()
                WordTiming(idx, wm.groupValues[4].trim(), wMs)
            }.toList()
            ms to words
        }
        val updatedLines = target.lines.mapIndexed { idx, line ->
            val match = parsedLines.getOrNull(idx)
            if (match == null || match.second.isEmpty()) line
            else if (!overwriteExisting && line.status == LineSyncStatus.COMPLETED) line
            else {
                val mergedWords = line.words.mapIndexed { wIdx, w ->
                    val imported = match.second.getOrNull(wIdx)
                    if (imported != null && (overwriteExisting || w.startMs == null)) {
                        w.copy(startMs = imported.startMs)
                    } else w
                }
                line.copy(words = mergedWords)
            }
        }
        return target.copy(lines = updatedLines)
    }

    private fun formatLrcTag(ms: Long, square: Boolean): String {
        val clamped = ms.coerceAtLeast(0L)
        val min = clamped / 60_000L
        val sec = (clamped % 60_000L) / 1000L
        val cs = (clamped % 1000L) / 10L
        return if (square) "[%02d:%02d.%02d]".format(Locale.ROOT, min, sec, cs)
        else "<%02d:%02d.%02d>".format(Locale.ROOT, min, sec, cs)
    }

    fun toWordByWordLines(document: WordSyncDocument): List<com.andsi.airlyrics.lyrics.WordByWordLine> {
        return document.lines.mapNotNull { line ->
            val syncedWords = line.words.filter { it.startMs != null }
            if (syncedWords.isEmpty()) return@mapNotNull null
            val segments = line.words.mapIndexed { idx, w ->
                val start = w.startMs ?: line.lineStartMs
                val nextStart = line.words.getOrNull(idx + 1)?.startMs ?: line.lineEndMs
                val end = (w.endMs ?: nextStart).coerceAtLeast(start + 120L)
                com.andsi.airlyrics.lyrics.WordByWordSegment(
                    text = if (idx < line.words.lastIndex) "${w.word} " else w.word,
                    startMs = start,
                    endMs = end
                )
            }
            com.andsi.airlyrics.lyrics.WordByWordLine(
                startMs = line.lineStartMs,
                endMs = line.lineEndMs.coerceAtLeast(line.lineStartMs + 250L),
                text = line.lineText,
                segments = segments
            )
        }
    }
}

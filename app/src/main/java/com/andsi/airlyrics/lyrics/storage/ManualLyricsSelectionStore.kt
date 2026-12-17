package com.andsi.airlyrics.lyrics.storage

import android.content.Context
import android.util.AtomicFile
import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.lyrics.LyricsProviderResult
import com.andsi.airlyrics.core.model.LyricsSearchMode
import com.andsi.airlyrics.lyrics.parser.LrcParser
import java.io.File
import org.json.JSONObject

internal object ManualLyricsSelectionStore {
    internal var beforeCommitStep: ((String) -> Unit)? = null

    private fun digest(text: String): String = java.security.MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    data class Selection(val result: LyricsProviderResult, val info: LyricsStorage.StoredLyricsTextInfo)

    data class CommitResult(val lyrics: LyricsProviderResult, val saved: Boolean)

    private fun file(context: Context, song: SongIdentity) = AtomicFile(
        File(File(context.noBackupFilesDir, "lyrics-selections"), song.copy(durationMs = 0L).storageKey() + ".json")
    )

    private fun snapshot(file: AtomicFile): ByteArray? =
        if (file.baseFile.exists() || File(file.baseFile.path + ".bak").exists()) file.readFully() else null

    private fun write(file: AtomicFile, bytes: ByteArray?) {
        if (bytes == null) {
            file.delete()
            check(!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) { "Selection delete failed" }
            return
        }
        check(file.baseFile.parentFile!!.let { it.isDirectory || it.mkdirs() })
        val stream = file.startWrite()
        try { stream.write(bytes); file.finishWrite(stream) }
        catch (error: Exception) { file.failWrite(stream); throw error }
        check(file.readFully().contentEquals(bytes)) { "Selection write failed" }
    }

    fun read(context: Context, song: SongIdentity): Selection? = LyricsStorage.withStorageLock {
        val selectionFile = file(context, song)
        val bytes = runCatching { snapshot(selectionFile) }.getOrNull() ?: return@withStorageLock null
        val selected = runCatching {
            val doc = JSONObject(String(bytes, Charsets.UTF_8))
            if (doc.getString("directory") != LyricsStoragePaths.selectionScope(context)) return@runCatching null
            val docKey = doc.optString("key")
            val docProvider = doc.optString("provider")
            val exactLocal = LyricsTextStorageOps.readLyricsTextInfo(context, song.title, song.artist, song.durationMs)
            val fallbackEntry = if (exactLocal == null || exactLocal.indexKey != docKey) {
                LyricsIndexStore.read(context).firstOrNull { it.key == docKey }
                    ?: LyricsIndexStore.read(context).firstOrNull {
                        it.title.equals(song.title, ignoreCase = true) &&
                            it.artist.equals(song.artist, ignoreCase = true)
                    }
            } else null

            val resolvedKey = exactLocal?.indexKey ?: fallbackEntry?.key ?: return@runCatching null
            val resolvedProvider = exactLocal?.providerId ?: fallbackEntry?.providerId ?: return@runCatching null
            val resolvedUpdatedAt = exactLocal?.updatedAt ?: fallbackEntry?.updatedAt ?: 0L
            val resolvedProvenance = exactLocal?.provenance ?: fallbackEntry?.provenance ?: LyricsStorage.PROVENANCE_DOWNLOADED
            val resolvedIsUntimed = exactLocal?.isUntimed ?: fallbackEntry?.isUntimed ?: false
            val resolvedUntimedTranslation = exactLocal?.untimedTranslation ?: fallbackEntry?.untimedTranslation
            val resolvedUnisonOrigin = exactLocal?.unisonOrigin ?: fallbackEntry?.unisonOrigin

            if (resolvedProvenance in setOf(LyricsStorage.PROVENANCE_MANUAL_IMPORT, LyricsStorage.PROVENANCE_MANUAL_EDIT, LyricsStorage.PROVENANCE_WORD_BY_WORD_FALLBACK)
                && resolvedUpdatedAt > doc.getLong("selectedAt")) return@runCatching null
            if (doc.getString("kind") == "spicy") {
                return@runCatching null
            } else {
                if (resolvedKey != docKey || resolvedProvider != docProvider) return@runCatching null
                val lyricsText = if (exactLocal != null && exactLocal.indexKey == docKey) {
                    LyricsTextStorageOps.readLyricsText(context, song.title, song.artist, song.durationMs)
                } else {
                    fallbackEntry?.lyricsTextFile?.takeIf { it.isNotBlank() }?.let {
                        LyricsFileStore.readManagedLyrics(context, it)
                    }
                } ?: return@runCatching null
                val entry = if (fallbackEntry != null) fallbackEntry else LyricsIndexStore.find(context, song.title, song.artist, song.durationMs)
                // Legacy selections lack a binding between their text and word file. Provider
                // and song identity alone cannot prove ownership, so keep their lyricsText lyrics.
                val ref = if (resolvedIsUntimed) null else doc.optJSONObject("words")
                val json = if (ref != null && entry != null &&
                    entry.key == ref.optString("key") && entry.wordByWordFile == ref.optString("path") &&
                    entry.wordByWordProviderId == ref.optString("provider") &&
                    entry.wordByWordUnisonOrigin == resolvedUnisonOrigin &&
                    digest(lyricsText) == ref.optString("plainDigest")) {
                    LyricsFileStore.readManagedLyrics(context, entry.wordByWordFile)
                        ?.takeIf { digest(it) == ref.optString("digest") }
                } else null
                val payload = json?.let { JSONObject(it) }
                val origLrc = payload?.takeUnless { it.isNull("originalLrc") }?.optString("originalLrc")
                val transLrc = payload?.takeUnless { it.isNull("translatedLrc") }?.optString("translatedLrc")?.takeIf { it.isNotEmpty() }
                val resolvedInfo = exactLocal ?: LyricsStorage.StoredLyricsTextInfo(
                    indexKey = resolvedKey,
                    title = fallbackEntry?.title ?: song.title,
                    artist = fallbackEntry?.artist ?: song.artist,
                    durationMs = fallbackEntry?.durationMs ?: song.durationMs,
                    lyricsTextFileName = fallbackEntry?.lyricsTextFile?.substringAfterLast('/').orEmpty(),
                    provenance = resolvedProvenance,
                    providerId = resolvedProvider,
                    updatedAt = resolvedUpdatedAt,
                    matchedTitle = fallbackEntry?.matchedTitle.orEmpty(),
                    matchedArtist = fallbackEntry?.matchedArtist.orEmpty(),
                    matchedDurationMs = fallbackEntry?.matchedDurationMs ?: song.durationMs,
                    isUntimed = resolvedIsUntimed,
                    untimedTranslation = resolvedUntimedTranslation,
                    unisonOrigin = resolvedUnisonOrigin
                )
                Selection(LyricsProviderResult("local", "Local lyrics", if (resolvedIsUntimed) "" else origLrc ?: lyricsText,
                    translatedLrc = transLrc,
                    wordByWordLines = json?.let { WordByWordLyricsJsonCodec.parseWordByWordLinesJson(it) }.orEmpty(),
                    matchedTitle = song.title, matchedArtist = song.artist, matchedAlbum = song.album,
                    matchedDurationMs = song.durationMs, manualLocal = true, selectedManually = true,
                    untimedLyrics = if (resolvedIsUntimed) com.andsi.airlyrics.lyrics.UntimedLyrics(lyricsText, resolvedUntimedTranslation) else null,
                    unisonOrigin = resolvedUnisonOrigin), resolvedInfo)
            }
        }.getOrNull()
        if (selected == null) selectionFile.delete()
        selected
    }

    fun forget(context: Context, song: SongIdentity, itemKey: String? = null) = LyricsStorage.withStorageLock {
        val selectionFile = file(context, song)
        if (itemKey != null) {
            val doc = runCatching { JSONObject(String(selectionFile.readFully(), Charsets.UTF_8)) }.getOrNull()
                ?: return@withStorageLock
            val selectedKey = doc.optString("key")
            if (selectedKey != itemKey) return@withStorageLock
        }
        selectionFile.delete()
    }

    /** Called only while the coordinator holds the winning request's commit lease. */
    fun commit(
        context: Context,
        song: SongIdentity,
        mode: LyricsSearchMode,
        result: LyricsProviderResult,
        manual: Boolean,
        saveLyricsText: Boolean
    ): CommitResult = LyricsStorage.withStorageLock {
        val cacheKey = result.access?.cacheKey
        if (!manual && cacheKey == null && (!saveLyricsText ||
                LyricsStorage.hasWordByWordLyrics(context, song.title, song.artist, song.durationMs))) {
            return@withStorageLock CommitResult(result, saved = false)
        }
        val selectionFile = file(context, song)
        val previousSelection = if (manual) snapshot(selectionFile) else null
        val doc = JSONObject().put("directory", LyricsStoragePaths.selectionScope(context))
            .put("mode", mode.name).put("selectedAt", System.currentTimeMillis())
        val fileName = LyricsFileNaming.managedLyricsTextFileName(song, result.isUntimed)
        val relativeFile = LyricsFileNaming.managedRelativePath(fileName)
        val index = LyricsIndexStore.captureRaw(context)
        check(index !is LyricsIndexStore.RawSnapshot.Unreadable) { "Cannot snapshot lyrics index" }
        val oldPlain = LyricsFileStore.readManagedLyrics(context, relativeFile)
        check(oldPlain != null || !LyricsFileStore.managedLyricsExists(context, relativeFile)) { "Cannot snapshot lyrics file" }
        val oldPath = LyricsIndexStore.find(context, song.title, song.artist, song.durationMs)
            ?.lyricsTextFile?.takeIf { it.isNotBlank() && it != relativeFile }
        val oldOther = oldPath?.let { LyricsFileStore.readManagedLyrics(context, it) }
        check(oldPath == null || oldOther != null || !LyricsFileStore.managedLyricsExists(context, oldPath)) { "Cannot snapshot previous lyrics" }
        val wordFileName = LyricsFileNaming.managedWordByWordFileName(song)
        val wordPath = LyricsFileNaming.managedRelativePath(wordFileName)
        val oldWords = LyricsFileStore.readManagedLyrics(context, wordPath)
        check(oldWords != null || !LyricsFileStore.managedLyricsExists(context, wordPath)) { "Cannot snapshot word lyrics" }
        try {
            check(LyricsTextStorageOps.saveLyricsText(context, song.title, song.artist, song.durationMs,
                result.storageText,
                song.album, LyricsStorage.PROVENANCE_DOWNLOADED, result.providerId, overwrite = true,
                isUntimed = result.isUntimed, untimedTranslation = result.untimedLyrics?.translatedText,
                unisonOrigin = result.unisonOrigin)) { "Lyrics save failed" }
            if (result.wordByWordLines.isNotEmpty()) {
                val json = JSONObject().put("lines", org.json.JSONArray(WordByWordLyricsJsonCodec.wordByWordLinesToJson(result.wordByWordLines)))
                    .put("originalLrc", result.lineLrc).put("translatedLrc", result.translatedLrc.orEmpty()).toString()
                beforeCommitStep?.invoke("wordFile")
                check(LyricsFileStore.writeManagedLyrics(context, wordFileName, json)) { "Word lyrics save failed" }
                val entries = LyricsIndexStore.read(context).map { entry ->
                    if (entry.key == song.storageKey()) entry.copy(wordByWordFile = wordPath,
                        wordByWordProviderId = result.providerId,
                        wordByWordUnisonOrigin = result.unisonOrigin) else entry
                }
                beforeCommitStep?.invoke("wordIndex")
                check(LyricsIndexStore.write(context, entries)) { "Word lyrics index save failed" }
                doc.put("words", JSONObject().put("key", song.storageKey()).put("path", wordPath)
                    .put("provider", result.providerId).put("digest", digest(json))
                    .put("plainDigest", digest(LrcParser.mergeOriginalAndTranslationForStorage(result.lineLrc, result.translatedLrc))))
            }
            val info = checkNotNull(LyricsTextStorageOps.readLyricsTextInfo(context, song.title, song.artist, song.durationMs))
            doc.put("kind", "plain").put("key", info.indexKey).put("provider", info.providerId)
            val saved = result
            if (manual) {
                beforeCommitStep?.invoke("selection")
                write(selectionFile, doc.toString().toByteArray(Charsets.UTF_8))
            }
            LyricsStorage.markContentChanged()
            CommitResult(
                saved.copy(manualLocal = manual || saved.manualLocal, selectedManually = manual),
                saved = true
            )
        } catch (error: Exception) {
            fun restore(block: () -> Unit) {
                runCatching(block).exceptionOrNull()?.let(error::addSuppressed)
            }
            restore {
                if (oldPlain == null) {
                    if (LyricsFileStore.managedLyricsExists(context, relativeFile))
                        check(LyricsFileStore.deleteManagedLyrics(context, relativeFile))
                } else check(LyricsFileStore.writeManagedLyrics(context, fileName, oldPlain))
            }
            restore {
                if (oldWords == null) {
                    if (LyricsFileStore.managedLyricsExists(context, wordPath))
                        check(LyricsFileStore.deleteManagedLyrics(context, wordPath))
                } else check(LyricsFileStore.writeManagedLyrics(context, wordFileName, oldWords))
            }
            if (oldPath != null && oldOther != null) restore {
                check(LyricsFileStore.writeManagedLyrics(context, oldPath.substringAfterLast('/'), oldOther))
            }
            restore { check(LyricsIndexStore.restoreRaw(context, index)) }
            if (manual) restore { write(selectionFile, previousSelection) }
            if (error.suppressed.isNotEmpty()) LyricsStorage.markContentChanged()
            throw error
        }
    }
}

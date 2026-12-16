package com.andsi.airlyrics.lyrics.search

import com.andsi.airlyrics.testutil.seedPlainLyrics
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.text.Spanned
import android.text.style.URLSpan
import androidx.core.content.ContextCompat
import com.andsi.airlyrics.core.model.*
import com.andsi.airlyrics.lyrics.*
import com.andsi.airlyrics.lyrics.providers.LocalLyricsProvider
import com.andsi.airlyrics.lyrics.storage.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
class ManualLyricsSearchTest: LyricsStorageTestBase() {
    private val target=SongIdentity("Original","Artist","Album",200000)
    private val candidate=LyricsCandidate(LyricsSearchSource.NETEASE,"123",target.copy(title="Alias"),0.9)
    private fun token()=LyricsLookupCancellationToken(target.storageKey(),1)
    private fun lyrics()=LyricsProviderResult("netease","NetEase","[00:01.00]Chosen lyrics",matchedTitle="Alias")
    private fun saveLocal(source:String=LyricsStorage.PROVENANCE_MANUAL_IMPORT) {
        assertTrue(seedPlainLyrics(context,target.title,target.artist,target.durationMs,
            "[00:01.00]Existing lyrics",target.album,source,"local"))
    }
    @Test fun previewFetchUsesExactIdAndNeverWritesLyrics() {
        val requests=mutableListOf<JSONObject>()
        val service=ManualLyricsSearch(context) { request,_ ->
            requests+=JSONObject(request)
            """{"ok":true,"id":"123","lrc":"[00:01.00]Chosen lyrics"}"""
        }
        saveLocal()
        val preview=service.fetchCandidateLyrics(candidate,target,token())
        assertEquals("Chosen lyrics",(preview as ManualLyricsFetchResult.Available).lyrics.lineLrc.substringAfter(']'))
        assertEquals(1,requests.size)
        assertEquals("fetch",requests.single().getString("operation"))
        assertEquals("123",requests.single().getJSONObject("track").getString("id"))
        assertTrue(LyricsStorage.readLyricsText(context,target.title,target.artist,target.durationMs)!!.contains("Existing lyrics"))
    }
    @Test fun wrongIdIsRejectedWithoutReplacingSavedLyrics() {
        saveLocal()
        val service=ManualLyricsSearch(context) { _,_-> """{"ok":true,"id":"other","lrc":"[00:01.00]Wrong"}""" }
        assertTrue(runCatching { service.fetchCandidateLyrics(candidate,target,token()) }.isFailure)
        assertTrue(LyricsStorage.readLyricsText(context,target.title,target.artist,target.durationMs)!!.contains("Existing lyrics"))
    }

    @Test fun protectedFileRequiresApprovalAndSelectionSurvivesNewReader() = observeCommits { changes ->
        saveLocal()
        val service=ManualLyricsSearch(context)
        assertFalse(service.apply(target,lyrics(),token(),null))
        ShadowLooper.idleMainLooper()
        assertTrue(changes.isEmpty())

        val revision=service.protectedRevision(target)
        assertNotNull(revision)
        assertTrue(service.apply(target,lyrics(),token(),revision))
        ShadowLooper.idleMainLooper()
        assertEquals(listOf(LyricsChange.updated(target) to lyrics().lineLrc), changes)
        val selected=ManualLyricsSelectionStore.read(context,target)
        assertNotNull(selected)
        assertTrue(selected!!.result.selectedManually)
        assertEquals(target.title,selected.result.matchedTitle)
        assertTrue(selected.result.lineLrc.contains("Chosen lyrics"))
        assertNull(ManualLyricsSelectionStore.read(context,candidate.song))
    }
    @Test fun selectingPlainLyricsPreservesWordFileAndAvoidsMixing() {
        val imported=LyricsStorage.importWordByWordLyricsFromUriWithResult(context,
            writeImportFile("words.lrc","[00:01.00]<00:01.00>Old <00:02.00>words"),target.title,target.artist,target.durationMs)
        assertTrue(imported is LyricsStorage.ImportLyricsResult.Saved)
        val service=ManualLyricsSearch(context)
        assertTrue(service.apply(target,lyrics(),token(),service.protectedRevision(target)))
        assertTrue(WordByWordLyricsStorageOps.hasWordByWordLyrics(context,target.title,target.artist,target.durationMs))
        assertFalse(LyricsStorage.hasWordByWordLyrics(context,target.title,target.artist,target.durationMs))
        val selected=ManualLyricsSelectionStore.read(context,target)!!.result
        assertTrue(selected.selectedManually)
        assertTrue(selected.wordByWordLines.isEmpty())
    }
    @Test fun cancelledApplyLeavesExistingFileAndSelectionUntouched() = observeCommits { changes ->
        saveLocal(LyricsStorage.PROVENANCE_DOWNLOADED)
        val service=ManualLyricsSearch(context)
        assertTrue(service.apply(target,lyrics(),token(),null))
        ShadowLooper.idleMainLooper()
        val previous=LyricsStorage.readLyricsText(context,target.title,target.artist,target.durationMs)
        val cancelled=token().apply { cancel() }
        assertTrue(runCatching { service.apply(target,lyrics().copy(lineLrc="[00:01.00]New"),cancelled,null) }.isFailure)
        ShadowLooper.idleMainLooper()
        assertEquals(listOf(LyricsChange.updated(target) to lyrics().lineLrc), changes)
        assertEquals(previous,LyricsStorage.readLyricsText(context,target.title,target.artist,target.durationMs))
        assertNotNull(ManualLyricsSelectionStore.read(context,target))
    }
    @Test fun failedSelectionCommitRollsBackPreviouslyWrittenLyrics() = observeCommits { changes ->
        saveLocal(LyricsStorage.PROVENANCE_DOWNLOADED)
        val service = ManualLyricsSearch(context)
        assertTrue(service.apply(target, lyrics(), token(), null))
        ShadowLooper.idleMainLooper()
        val previous = LyricsStorage.readLyricsText(context, target.title, target.artist, target.durationMs)
        val blocker = java.io.File(context.noBackupFilesDir,
            "lyrics-selections/" + target.copy(durationMs = 0).storageKey() + ".json.new")
        assertTrue(blocker.mkdirs())
        java.io.File(blocker, "block").writeText("force AtomicFile.startWrite failure")
        try {
            val result = runCatching {
                service.apply(target, lyrics().copy(lineLrc = "[00:01.00]Replacement"), token(), null)
            }
            assertTrue(result.isFailure)
            ShadowLooper.idleMainLooper()
            assertEquals(listOf(LyricsChange.updated(target) to lyrics().lineLrc), changes)
            assertEquals(previous, LyricsStorage.readLyricsText(context, target.title, target.artist, target.durationMs))
            assertTrue(ManualLyricsSelectionStore.read(context, target)!!.result.lineLrc.contains("Chosen lyrics"))
        } finally {
            blocker.deleteRecursively()
        }
    }


    @Test fun emptyAndUnavailableLyricsArePreviewableWithoutWrites() {
        saveLocal()
        for (response in listOf(
            """{"ok":true,"content_state":"empty"}""",
            """{"ok":false,"error_type":"NotFound"}"""
        )) {
            val service=ManualLyricsSearch(context) { _,_ -> response }
            assertTrue(service.fetchCandidateLyrics(candidate,target,token()) is ManualLyricsFetchResult.Unavailable)
        }
        assertTrue(LyricsStorage.readLyricsText(context,target.title,target.artist,target.durationMs)!!.contains("Existing lyrics"))
    }
    @Test fun mixedLyricsPreviewAndSelectionSurviveOfflinePlayback() {
        val json = requireNotNull(javaClass.classLoader?.getResourceAsStream("native-contract/native-results.json"))
            .bufferedReader().use { JSONObject(it.readText()).getJSONObject("word_success") }
        for (source in listOf(LyricsSearchSource.LRCLIB, LyricsSearchSource.NETEASE)) {
            val song = target.copy(title = source.key)
            val service = ManualLyricsSearch(context) { _, _ -> json.put("source", source.key + "-rust").toString() }
            val selected = candidate.copy(source = source)
            val preview = service.fetchCandidateLyrics(selected, song, token()) as ManualLyricsFetchResult.Available
            assertNull(ManualLyricsSelectionStore.read(context, song))
            assertEquals(LyricsPrecision.WORD, preview.lyrics.precision)
            assertTrue(service.apply(song, preview.lyrics, token(), service.protectedRevision(song)))
            val offline = requireNotNull(LyricsRepository.lookupLyricsForPlayback(
                context,
                LyricsSettings(emptyList(), autoSearchOnline = false, autoSaveLocal = false, wordByWordLyricsEnabled = true),
                song.title, song.artist, song.album, song.durationMs,
            ).getOrThrow())
            assertEquals(preview.lyrics.wordByWordLines, offline.wordByWordLines)
            assertEquals(listOf("Go now", "Wait"), offline.wordByWordLines.map { it.text })
            assertEquals("等一下", offline.wordByWordLines.last().translatedText)
            assertEquals("now", offline.wordByWordLines.first().segments.last().text)
        }
    }

    @Test fun requestErrorsDoNotBecomeEmptyLyrics() {
        for (type in listOf("NetworkError","NeedCredential","RateLimited","ParseError","RestrictedLyrics","HttpError")) {
            val service=ManualLyricsSearch(context) { _,_ ->
                """{"ok":false,"error_type":"$type"}"""
            }
            assertTrue(runCatching { service.fetchCandidateLyrics(candidate,target,token()) }.exceptionOrNull() is LyricsLookupException)
        }
    }
    @Test fun emptyChoiceReplacesExistingLyricsAndSurvivesReload() {
        saveLocal()
        val service=ManualLyricsSearch(context)
        val empty=lyrics().copy(lineLrc="")
        assertFalse(service.apply(target,empty,token(),null))
        assertTrue(service.apply(target,empty,token(),service.protectedRevision(target)))
        assertEquals("",LyricsStorage.readLyricsText(context,target.title,target.artist,target.durationMs))
        repeat(2) {
            val selected=ManualLyricsSelectionStore.read(context,target)!!.result
            assertEquals("",selected.lineLrc)
            assertTrue(selected.selectedManually)
            assertTrue(selected.manualLocal)
            assertTrue(selected.wordByWordLines.isEmpty())
        }
    }
    @Test fun successfulEmptyResponsesAreAvailableWithoutSavingDuringPreview() {
        saveLocal()
        for (response in listOf(
            """{"ok":true,"content_state":"empty","reason":"source_empty"}""",
            """{"ok":true,"id":"123","lrc":""}""",
            """{"ok":true,"id":"123","lrc":"   "}"""
        )) {
            val service=ManualLyricsSearch(context) { _,_ -> response }
            val fetched=service.fetchCandidateLyrics(candidate,target,token()) as ManualLyricsFetchResult.Available
            assertTrue(fetched.lyrics.lineLrc.isBlank())
            assertTrue(LyricsStorage.readLyricsText(context,target.title,target.artist,target.durationMs)!!.contains("Existing lyrics"))
        }
    }
    @Test fun nonEmptyUnusablePayloadCannotReplaceExistingLyrics() {
        saveLocal()
        for (content in listOf("[ti:Title]", "[00:01.00]", "untimed text")) {
            val service=ManualLyricsSearch(context) { _,_ ->
                JSONObject().put("ok",true).put("id","123").put("lrc",content).toString()
            }
            assertTrue(service.fetchCandidateLyrics(candidate,target,token()) is ManualLyricsFetchResult.Unavailable)
            assertTrue(runCatching {
                service.apply(target,lyrics().copy(lineLrc=content),token(),service.protectedRevision(target))
            }.isFailure)
            assertTrue(LyricsStorage.readLyricsText(context,target.title,target.artist,target.durationMs)!!.contains("Existing lyrics"))
            assertNull(ManualLyricsSelectionStore.read(context,target))
        }
    }
    @Test fun realLyricsAndTranslationOnlyContentRemainApplicable() {
        val service=ManualLyricsSearch(context)
        for (result in listOf(
            lyrics().copy(lineLrc="[00:01.00]暂无歌词\n[00:02.00]Actual lyric"),
            lyrics().copy(lineLrc="[00:01.00]纯音乐，请欣赏"),
            lyrics().copy(lineLrc="",translatedLrc="[00:01.00]Translated lyric")
        )) {
            assertTrue(service.apply(target,result,token(),null))
            assertNotNull(ManualLyricsSelectionStore.read(context,target))
        }
    }
    @Test fun emptyReasonCodesArePreservedAndUnknownCodesAreSafe() {
        for (reason in LyricsUnavailableReason.entries) {
            val service=ManualLyricsSearch(context) { _,_ ->
                """{"ok":true,"content_state":"empty","reason":"${reason.wireName}"}"""
            }
            val result=service.fetchCandidateLyrics(candidate,target,token())
            if (reason in setOf(LyricsUnavailableReason.SOURCE_EMPTY,LyricsUnavailableReason.INSTRUMENTAL)) {
                assertEquals("",(result as ManualLyricsFetchResult.Available).lyrics.lineLrc)
            } else assertEquals(ManualLyricsFetchResult.Unavailable(reason),result)
        }
        for (field in listOf("", ",\"reason\":\"future_reason\"")) {
            val service=ManualLyricsSearch(context) { _,_ -> """{"ok":true,"content_state":"empty"$field}""" }
            assertEquals(ManualLyricsFetchResult.Unavailable(LyricsUnavailableReason.UNKNOWN),service.fetchCandidateLyrics(candidate,target,token()))
        }
    }

    private fun observeCommits(block: (List<Pair<LyricsChange, String?>>) -> Unit) {
        val changes = mutableListOf<Pair<LyricsChange, String?>>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val change = LyricsChangedBroadcast.readChange(intent) ?: return
                val committedLyrics = ManualLyricsSelectionStore.read(context, target)?.result?.lineLrc
                changes += change to committedLyrics
            }
        }
        ContextCompat.registerReceiver(
            context, receiver, LyricsChangedBroadcast.lyricsChangedFilter(), ContextCompat.RECEIVER_NOT_EXPORTED
        )
        try {
            block(changes)
        } finally {
            context.unregisterReceiver(receiver)
        }
    }

}

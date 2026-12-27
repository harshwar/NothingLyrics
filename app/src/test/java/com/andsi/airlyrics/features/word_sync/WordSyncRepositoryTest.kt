package com.andsi.airlyrics.features.word_sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WordSyncRepositoryTest {

    @Test
    fun exportAndImportEnhancedLrc_preservesTimelineAndMerges() {
        val doc = WordSyncDocument(
            trackKey = "song|artist",
            title = "Test Song",
            artist = "Test Artist",
            lines = listOf(
                WordSyncedLine(
                    lineIndex = 0,
                    lineStartMs = 1000L,
                    lineEndMs = 3000L,
                    lineText = "Hello world",
                    words = listOf(
                        WordTiming(0, "Hello", 1050L),
                        WordTiming(1, "world", 1800L)
                    )
                )
            )
        )
        val lrc = WordSyncRepository.exportEnhancedLrc(doc)
        val cleared = doc.copy(
            lines = listOf(
                doc.lines[0].copy(
                    words = doc.lines[0].words.map { it.copy(startMs = null) }
                )
            )
        )
        assertNull(cleared.lines[0].words[0].startMs)

        val restored = WordSyncRepository.importEnhancedLrc(lrc, cleared, overwriteExisting = true)
        assertEquals(1050L, restored.lines[0].words[0].startMs)
        assertEquals(1800L, restored.lines[0].words[1].startMs)
        assertEquals(LineSyncStatus.COMPLETED, restored.lines[0].status)
    }

    @Test
    fun shiftAllTimestamps_clampsAtZero() {
        val doc = WordSyncDocument(
            trackKey = "k",
            title = "T",
            artist = "A",
            lines = listOf(
                WordSyncedLine(
                    0, 100L, 1000L, "Hi",
                    listOf(WordTiming(0, "Hi", 100L))
                )
            )
        )
        val shifted = WordSyncRepository.shiftAllTimestamps(doc, -250L)
        assertEquals(0L, shifted.lines[0].words[0].startMs)
    }
}

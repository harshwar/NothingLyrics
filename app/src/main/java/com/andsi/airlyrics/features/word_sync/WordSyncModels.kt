package com.andsi.airlyrics.features.word_sync

enum class LineSyncStatus {
    UNTOUCHED,
    PARTIAL,
    COMPLETED
}

data class WordTiming(
    val index: Int,
    val word: String,
    val startMs: Long? = null,
    val endMs: Long? = null
)

data class WordSyncedLine(
    val lineIndex: Int,
    val lineStartMs: Long,
    val lineEndMs: Long,
    val lineText: String,
    val words: List<WordTiming>
) {
    val status: LineSyncStatus
        get() {
            if (words.isEmpty()) return LineSyncStatus.UNTOUCHED
            val syncedCount = words.count { it.startMs != null }
            return when {
                syncedCount == 0 -> LineSyncStatus.UNTOUCHED
                syncedCount >= words.size -> LineSyncStatus.COMPLETED
                else -> LineSyncStatus.PARTIAL
            }
        }
}

data class WordSyncDocument(
    val trackKey: String,
    val title: String,
    val artist: String,
    val lines: List<WordSyncedLine>,
    val lastEditedLineIndex: Int = 0,
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    val completedLineCount: Int
        get() = lines.count { it.status == LineSyncStatus.COMPLETED }
}

interface WordSyncShareProvider {
    fun exportEnhancedLrc(document: WordSyncDocument): String
    fun importEnhancedLrc(
        rawLrc: String,
        target: WordSyncDocument,
        overwriteExisting: Boolean
    ): WordSyncDocument
}

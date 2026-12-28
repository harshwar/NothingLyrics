package com.andsi.airlyrics.lyrics.storage

import android.content.Context
import android.os.Environment
import java.io.File

/**
 * Resolves persistent public storage under `Documents/NothingLyrics/<subDir>` when
 * All Files Access (`MANAGE_EXTERNAL_STORAGE`) is granted, so cached, romanized, and
 * word-synced lyrics survive full app uninstalls and key-change reinstalls.
 *
 * When All Files Access is not granted, falls back seamlessly to the app-private [privateDir].
 * Any existing files in [privateDir] are lazily copied into the persistent directory once
 * access is available.
 */
internal object PersistentLyricsStorage {
    private const val ROOT_FOLDER = "NothingLyrics"

    fun isAvailable(): Boolean = runCatching {
        Environment.isExternalStorageManager()
    }.getOrDefault(false)

    fun publicRootDir(): File {
        val docs = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        return File(docs, ROOT_FOLDER)
    }

    fun resolveDir(context: Context, privateDir: File, publicSubDir: String): File {
        if (!privateDir.exists()) privateDir.mkdirs()
        if (!isAvailable()) return privateDir

        val persistentDir = File(publicRootDir(), publicSubDir)
        val created = runCatching {
            if (!persistentDir.exists()) persistentDir.mkdirs()
            persistentDir.isDirectory && persistentDir.canWrite()
        }.getOrDefault(false)
        if (!created) return privateDir

        migratePrivateFilesIfNeeded(privateDir, persistentDir)
        return persistentDir
    }

    private fun migratePrivateFilesIfNeeded(sourceDir: File, targetDir: File) {
        val children = sourceDir.listFiles() ?: return
        for (child in children) {
            val dest = File(targetDir, child.name)
            if (child.isDirectory) {
                if (!dest.exists()) dest.mkdirs()
                migratePrivateFilesIfNeeded(child, dest)
            } else if (child.isFile && !dest.exists()) {
                runCatching { child.copyTo(dest, overwrite = false) }
            }
        }
    }
}

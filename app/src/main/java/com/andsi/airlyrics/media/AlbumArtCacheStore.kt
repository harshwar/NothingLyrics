package com.andsi.airlyrics.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale

/**
 * Compressed (512px WebP @ 85%) disk + memory LRU cache for album artwork.
 * Keyed by `album|artist` when album is present (so tracks on the same album share one cover)
 * and falls back to `title|artist`, capped at 50 MB / 1,000 covers.
 */
internal object AlbumArtCacheStore {
    private const val DIR_NAME = "album_art_cache"
    private const val MAX_DIM_PX = 512
    private const val WEBP_QUALITY = 85
    private const val MAX_DISK_BYTES = 50L * 1024L * 1024L
    private const val MAX_DISK_FILES = 1000

    private val memoryCache = LruCache<String, Bitmap>(16)
    private val diskLock = Any()

    private fun dir(context: Context): File =
        File(context.applicationContext.cacheDir, DIR_NAME).apply { if (!exists()) mkdirs() }

    fun normalizeKey(album: String?, title: String, artist: String): String {
        val cleanArtist = artist.trim().lowercase(Locale.ROOT)
        val cleanAlbum = album?.trim()?.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)
        return if (cleanAlbum != null) {
            "album|$cleanAlbum|$cleanArtist"
        } else {
            "track|${title.trim().lowercase(Locale.ROOT)}|$cleanArtist"
        }
    }

    private fun hashKey(key: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(key.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    fun get(context: Context, album: String?, title: String, artist: String): Bitmap? {
        if (title.isBlank() && album.isNullOrBlank()) return null
        val key = normalizeKey(album, title, artist)
        memoryCache.get(key)?.takeUnless { it.isRecycled }?.let { return it }

        val file = File(dir(context), "${hashKey(key)}.webp")
        if (!file.isFile) return null
        val decoded = synchronized(diskLock) {
            if (!file.isFile) return@synchronized null
            runCatching {
                file.setLastModified(System.currentTimeMillis())
                BitmapFactory.decodeFile(file.absolutePath)
            }.getOrNull()
        } ?: return null
        memoryCache.put(key, decoded)
        return decoded
    }

    fun putAsync(
        context: Context,
        album: String?,
        title: String,
        artist: String,
        bitmap: Bitmap,
        scope: CoroutineScope
    ) {
        if (bitmap.isRecycled || (title.isBlank() && album.isNullOrBlank())) return
        val key = normalizeKey(album, title, artist)
        memoryCache.put(key, bitmap)
        val appCtx = context.applicationContext
        val copy = bitmap.config?.let { cfg ->
            runCatching { bitmap.copy(cfg, false) }.getOrNull()
        } ?: bitmap

        scope.launch(Dispatchers.IO) {
            val scaled = scaleDownIfNeeded(copy, MAX_DIM_PX)
            val cacheDir = dir(appCtx)
            val target = File(cacheDir, "${hashKey(key)}.webp")
            val tmp = File(cacheDir, "${hashKey(key)}.webp.tmp")
            synchronized(diskLock) {
                runCatching {
                    FileOutputStream(tmp).use { out ->
                        scaled.compress(Bitmap.CompressFormat.WEBP_LOSSY, WEBP_QUALITY, out)
                    }
                    if (target.exists()) target.delete()
                    tmp.renameTo(target)
                    evictIfNeeded(cacheDir)
                }.onFailure {
                    runCatching { tmp.delete() }
                }
            }
            if (scaled !== copy && scaled !== bitmap) scaled.recycle()
            if (copy !== bitmap && !copy.isRecycled) copy.recycle()
        }
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxDim: Int): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= maxDim && h <= maxDim) return bitmap
        val scale = maxDim.toFloat() / maxOf(w, h).toFloat()
        val newW = (w * scale).toInt().coerceAtLeast(1)
        val newH = (h * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, newW, newH, true)
    }

    private fun evictIfNeeded(cacheDir: File) {
        val files = cacheDir.listFiles { f -> f.isFile && f.name.endsWith(".webp") } ?: return
        var totalBytes = files.sumOf { it.length() }
        if (files.size <= MAX_DISK_FILES && totalBytes <= MAX_DISK_BYTES) return

        val sorted = files.sortedBy { it.lastModified() }
        var remainingCount = files.size
        for (file in sorted) {
            if (remainingCount <= MAX_DISK_FILES && totalBytes <= MAX_DISK_BYTES) break
            val len = file.length()
            if (file.delete()) {
                totalBytes -= len
                remainingCount--
            }
        }
    }
}

package com.andsi.airlyrics.lyrics.romanization

import android.content.Context
import android.util.AtomicFile
import com.andsi.airlyrics.lyrics.storage.PersistentLyricsStorage
import com.andsi.airlyrics.settings.store.RomanizationEngineMode
import com.andsi.airlyrics.settings.store.RomanizationSettingsStore
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

internal data class CachedRomanizedLyrics(
    val trackKey: String,
    val title: String,
    val artist: String,
    val originalLrc: String,
    val romanizedLrc: String,
    val originalHash: String,
    val manualOverrides: Map<String, String> = emptyMap(),
    val updatedAtMs: Long = System.currentTimeMillis()
)

/**
 * Persistent local cache for Original + Romanized lyrics, stored separately from
 * LyricsRepository provider cache so both systems never conflict.
 * Original lyrics are the source of truth; romanized lyrics are derived & cached on disk.
 */
internal object RomanizedLyricsCacheStore {
    private const val DIR_NAME = "romanized_lyrics_cache"
    private val memoryCache = ConcurrentHashMap<String, CachedRomanizedLyrics>()
    private val lrcTagRegex = Regex("^(\\[\\d{1,3}:\\d{2}(?:\\.\\d{1,3})?\\])(.*)$")

    private fun dir(context: Context): File {
        val privateDir = File(context.applicationContext.filesDir, DIR_NAME).apply { mkdirs() }
        return PersistentLyricsStorage.resolveDir(context, privateDir, "romanized_cache")
    }

    fun normalizeTrackKey(title: String, artist: String): String =
        "${title.trim().lowercase(Locale.ROOT)}|${artist.trim().lowercase(Locale.ROOT)}"

    private fun sha256(value: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun fileFor(context: Context, trackKey: String): File =
        File(dir(context), "${sha256(trackKey)}.json")

    fun load(context: Context, trackKey: String): CachedRomanizedLyrics? {
        memoryCache[trackKey]?.let { return it }
        val file = fileFor(context, trackKey)
        if (!file.exists()) return null
        return runCatching {
            val text = AtomicFile(file).openRead().bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONObject(text)
            val overridesJson = json.optJSONObject("manualOverrides")
            val overrides = buildMap {
                if (overridesJson != null) {
                    overridesJson.keys().forEach { k -> put(k, overridesJson.optString(k)) }
                }
            }
            CachedRomanizedLyrics(
                trackKey = json.optString("trackKey", trackKey),
                title = json.optString("title"),
                artist = json.optString("artist"),
                originalLrc = json.optString("originalLrc"),
                romanizedLrc = json.optString("romanizedLrc"),
                originalHash = json.optString("originalHash"),
                manualOverrides = overrides,
                updatedAtMs = json.optLong("updatedAtMs", System.currentTimeMillis())
            ).also { memoryCache[trackKey] = it }
        }.getOrNull()
    }

    fun getOrGenerate(
        context: Context,
        title: String,
        artist: String,
        originalLrc: String
    ): CachedRomanizedLyrics {
        val trackKey = normalizeTrackKey(title, artist)
        val settings = RomanizationSettingsStore.getSettings(context)
        val options = RomanizationOptions(
            indicStyle = settings.indicStyle,
            useNeuralIndicXlit = settings.engineMode == RomanizationEngineMode.INDICXLIT
        )
        val sourceHash = sha256("$originalLrc|${options.indicStyle.name}|${options.useNeuralIndicXlit}")
        val existing = load(context, trackKey)
        if (existing != null && existing.originalHash == sourceHash && existing.romanizedLrc.isNotBlank()) {
            return existing
        }

        val overrides = existing?.manualOverrides.orEmpty()
        val romanizedLrc = romanizeLrcPreservingTimestamps(originalLrc, options, overrides)
        val entry = CachedRomanizedLyrics(
            trackKey = trackKey,
            title = title.trim(),
            artist = artist.trim(),
            originalLrc = originalLrc,
            romanizedLrc = romanizedLrc,
            originalHash = sourceHash,
            manualOverrides = overrides
        )
        save(context, entry)
        return entry
    }

    fun save(context: Context, entry: CachedRomanizedLyrics) {
        val updated = entry.copy(updatedAtMs = System.currentTimeMillis())
        memoryCache[updated.trackKey] = updated
        val file = fileFor(context, updated.trackKey)
        val json = JSONObject().apply {
            put("trackKey", updated.trackKey)
            put("title", updated.title)
            put("artist", updated.artist)
            put("originalLrc", updated.originalLrc)
            put("romanizedLrc", updated.romanizedLrc)
            put("originalHash", updated.originalHash)
            put("updatedAtMs", updated.updatedAtMs)
            put("manualOverrides", JSONObject().apply {
                updated.manualOverrides.forEach { (k, v) -> put(k, v) }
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

    fun clearAll(context: Context): Int {
        memoryCache.clear()
        val files = dir(context).listFiles().orEmpty()
        var deleted = 0
        for (f in files) {
            if (f.delete()) deleted++
        }
        return deleted
    }

    private fun romanizeLrcPreservingTimestamps(
        lrcText: String,
        options: RomanizationOptions,
        manualOverrides: Map<String, String>
    ): String {
        return lrcText.lines().joinToString("\n") { line ->
            val match = lrcTagRegex.matchEntire(line.trimEnd())
            if (match != null) {
                val tag = match.groupValues[1]
                val body = match.groupValues[2]
                val override = manualOverrides[tag]
                val romBody = override ?: if (body.isBlank()) body else {
                    val leadingSpace = body.takeWhile { it == ' ' }
                    val trimmed = body.trimStart()
                    val res = RomanizationEngine.romanize(trimmed, options).text
                    "$leadingSpace$res"
                }
                "$tag$romBody"
            } else if (line.isBlank() || line.trimStart().startsWith("[")) {
                line
            } else {
                RomanizationEngine.romanize(line, options).text
            }
        }
    }
}

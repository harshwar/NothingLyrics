package com.andsi.airlyrics.settings.backup

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * JSON backup & validated import of user settings, overlay positions,
 * colour engine config, and source preferences (Section 17).
 * Excludes lyrics and artwork caches.
 */
object SettingsBackup {
    private const val FORMAT_VERSION = 1
    private const val MAX_BACKUP_BYTES = 2 * 1024 * 1024

    private val BACKUP_PREF_NAMES = listOf(
        "nothing_colour_engine",
        "overlay_layout_prefs",
        "floating_lyrics_style",
        "app_theme",
        "lyrics_settings",
        "romanization_settings",
        "media_source",
        "app_settings",
        "lyrics_offset_store",
        "visualizer_settings",
        "black_screen_prefs",
        "ota_settings",
        "display_scope"
    )

    fun exportToJson(context: Context): String {
        val root = JSONObject()
        root.put("app", "NothingLyrics")
        root.put("version", FORMAT_VERSION)
        root.put("exportedAtMs", System.currentTimeMillis())

        val prefsObj = JSONObject()
        val appCtx = context.applicationContext
        for (prefName in BACKUP_PREF_NAMES) {
            val all = appCtx.getSharedPreferences(prefName, Context.MODE_PRIVATE).all
            if (all.isEmpty()) continue
            val section = JSONObject()
            for ((key, value) in all) {
                if (value == null) continue
                val entry = JSONObject()
                when (value) {
                    is Boolean -> {
                        entry.put("type", "bool")
                        entry.put("value", value)
                    }
                    is Int -> {
                        entry.put("type", "int")
                        entry.put("value", value)
                    }
                    is Long -> {
                        entry.put("type", "long")
                        entry.put("value", value)
                    }
                    is Float -> {
                        entry.put("type", "float")
                        entry.put("value", value.toDouble())
                    }
                    is String -> {
                        entry.put("type", "string")
                        entry.put("value", value)
                    }
                    is Set<*> -> {
                        val arr = JSONArray()
                        value.filterIsInstance<String>().forEach { arr.put(it) }
                        entry.put("type", "string_set")
                        entry.put("value", arr)
                    }
                    else -> continue
                }
                section.put(key, entry)
            }
            if (section.length() > 0) {
                prefsObj.put(prefName, section)
            }
        }
        root.put("prefs", prefsObj)
        return root.toString(2)
    }

    fun exportToUri(context: Context, uri: Uri): Result<Unit> = runCatching {
        val json = exportToJson(context)
        context.contentResolver.openOutputStream(uri)?.use { out ->
            out.write(json.toByteArray(Charsets.UTF_8))
        } ?: error("Unable to open destination file")
    }

    fun importFromUri(context: Context, uri: Uri): Result<Int> = runCatching {
        val raw = context.contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
                require(total <= MAX_BACKUP_BYTES) { "Backup file exceeds 2 MB limit" }
                out.write(buf, 0, n)
            }
            out.toString(Charsets.UTF_8.name())
        } ?: error("Unable to open backup file")
        importFromJson(context, raw).getOrThrow()
    }

    fun importFromJson(context: Context, rawJson: String): Result<Int> = runCatching {
        val root = JSONObject(rawJson)
        require(root.optString("app") == "NothingLyrics") { "Invalid backup file header" }
        val version = root.optInt("version", -1)
        require(version in 1..FORMAT_VERSION) { "Unsupported backup version: $version" }
        val prefsObj = root.optJSONObject("prefs") ?: error("Missing prefs object")

        val appCtx = context.applicationContext
        val stagedEdits = mutableListOf<Pair<String, List<Pair<String, Any>>>>()
        var restoredKeys = 0

        // Validate and stage all entries across all pref sections before applying any write.
        for (prefName in BACKUP_PREF_NAMES) {
            val section = prefsObj.optJSONObject(prefName) ?: continue
            val existingAll = appCtx.getSharedPreferences(prefName, Context.MODE_PRIVATE).all
            val sectionEdits = mutableListOf<Pair<String, Any>>()
            val keys = section.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val entry = section.optJSONObject(key) ?: continue
                if (entry.isNull("value")) continue
                val existingVal = existingAll[key]
                val parsed: Any? = when (entry.optString("type")) {
                    "bool" -> {
                        if (existingVal != null && existingVal !is Boolean) null
                        else entry.opt("value") as? Boolean
                    }
                    "int" -> {
                        if (existingVal != null && existingVal !is Int) null
                        else (entry.opt("value") as? Number)?.toInt()
                    }
                    "long" -> {
                        if (existingVal != null && existingVal !is Long) null
                        else (entry.opt("value") as? Number)?.toLong()
                    }
                    "float" -> {
                        val f = (entry.opt("value") as? Number)?.toFloat()
                        if (f == null || !f.isFinite() || (existingVal != null && existingVal !is Float)) null
                        else f
                    }
                    "string" -> {
                        if (existingVal != null && existingVal !is String) null
                        else entry.opt("value") as? String
                    }
                    "string_set" -> {
                        val arr = entry.optJSONArray("value")
                        if (arr == null || (existingVal != null && existingVal !is Set<*>)) null
                        else buildSet {
                            for (i in 0 until arr.length()) {
                                val item = arr.opt(i) as? String
                                if (item != null) add(item)
                            }
                        }
                    }
                    else -> null
                }
                if (parsed != null) {
                    sectionEdits += key to parsed
                    restoredKeys++
                }
            }
            if (sectionEdits.isNotEmpty()) {
                stagedEdits += prefName to sectionEdits
            }
        }

        for ((prefName, entries) in stagedEdits) {
            val editor = appCtx.getSharedPreferences(prefName, Context.MODE_PRIVATE).edit()
            for ((key, value) in entries) {
                when (value) {
                    is Boolean -> editor.putBoolean(key, value)
                    is Int -> editor.putInt(key, value)
                    is Long -> editor.putLong(key, value)
                    is Float -> editor.putFloat(key, value)
                    is String -> editor.putString(key, value)
                    is Set<*> -> @Suppress("UNCHECKED_CAST") editor.putStringSet(key, value as Set<String>)
                }
            }
            editor.apply()
        }
        restoredKeys
    }
}

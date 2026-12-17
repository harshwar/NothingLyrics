package com.andsi.airlyrics.settings.backup

import android.content.Context
import android.net.Uri
import org.json.JSONObject

/**
 * JSON backup & validated import of user settings, overlay positions,
 * colour engine config, and source preferences (Section 17).
 * Excludes lyrics and artwork caches.
 */
object SettingsBackup {
    private const val FORMAT_VERSION = 1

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
        "ota_settings"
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
            input.bufferedReader(Charsets.UTF_8).readText()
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
        var restoredKeys = 0
        for (prefName in BACKUP_PREF_NAMES) {
            val section = prefsObj.optJSONObject(prefName) ?: continue
            val editor = appCtx.getSharedPreferences(prefName, Context.MODE_PRIVATE).edit()
            val keys = section.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val entry = section.optJSONObject(key) ?: continue
                when (entry.optString("type")) {
                    "bool" -> {
                        editor.putBoolean(key, entry.getBoolean("value"))
                        restoredKeys++
                    }
                    "int" -> {
                        editor.putInt(key, entry.getInt("value"))
                        restoredKeys++
                    }
                    "long" -> {
                        editor.putLong(key, entry.getLong("value"))
                        restoredKeys++
                    }
                    "float" -> {
                        editor.putFloat(key, entry.getDouble("value").toFloat())
                        restoredKeys++
                    }
                    "string" -> {
                        editor.putString(key, entry.getString("value"))
                        restoredKeys++
                    }
                }
            }
            editor.apply()
        }
        restoredKeys
    }
}

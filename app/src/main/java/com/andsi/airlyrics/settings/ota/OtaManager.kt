package com.andsi.airlyrics.settings.ota

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.andsi.airlyrics.BuildConfig
import com.andsi.airlyrics.core.prefs.prefs
import com.andsi.airlyrics.lyrics.romanization.IndicXlitEngine
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * OTA dictionary & short-word transliteration overrides (zero APK reinstall).
 * Expected JSON format: { "version": 1, "overrides": { "की": "ki", "कब": "kab" } }
 * or flat map { "की": "ki", ... }.
 */
object OtaDictionaryManager {
    private const val PREFS_NAME = "ota_settings"
    private const val KEY_DICT_URL = "ota_dict_url"
    private const val KEY_DICT_VERSION = "ota_dict_version"
    private const val DICT_FILE = "ota_romanization_overrides.json"
    const val DEFAULT_DICT_URL = "https://raw.githubusercontent.com/harshwar/NothingLyrics/nothing-lyrics/ota/overrides.json"

    fun getUrl(context: Context): String =
        prefs(context, PREFS_NAME).getString(KEY_DICT_URL)?.takeIf { it.isNotBlank() } ?: DEFAULT_DICT_URL

    fun setUrl(context: Context, url: String) {
        prefs(context, PREFS_NAME).edit { putString(KEY_DICT_URL, url.trim()) }
    }

    fun getVersion(context: Context): Int = prefs(context, PREFS_NAME).getInt(KEY_DICT_VERSION, 0)

    fun loadCachedOverrides(context: Context) {
        val file = File(context.applicationContext.filesDir, DICT_FILE)
        if (!file.isFile) return
        runCatching {
            val json = JSONObject(file.readText(Charsets.UTF_8))
            val map = parseOverridesMap(json)
            if (map.isNotEmpty()) IndicXlitEngine.setOtaOverrides(map)
        }
    }

    fun syncNow(context: Context): Result<Int> = runCatching {
        val url = getUrl(context)
        require(url.startsWith("https://")) {
            "Set a valid HTTPS OTA dictionary URL first"
        }
        val body = httpGetText(url)
        val json = JSONObject(body)
        val remoteVer = json.optInt("version", 1)
        val map = parseOverridesMap(json)
        val target = File(context.applicationContext.filesDir, DICT_FILE)
        val tmp = File(context.applicationContext.filesDir, "$DICT_FILE.tmp")
        tmp.writeText(body, Charsets.UTF_8)
        if (target.exists()) target.delete()
        check(tmp.renameTo(target))
        prefs(context, PREFS_NAME).edit { putInt(KEY_DICT_VERSION, remoteVer) }
        IndicXlitEngine.setOtaOverrides(map)
        map.size
    }

    private fun parseOverridesMap(json: JSONObject): Map<String, String> {
        val obj = json.optJSONObject("overrides") ?: json
        val map = HashMap<String, String>(obj.length())
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (k == "version") continue
            val v = obj.optString(k)
            if (k.isNotBlank() && v.isNotBlank()) map[k] = v
        }
        return map
    }
}

/**
 * In-app APK self-updater via manifest JSON:
 * { "versionCode": 24, "versionName": "1.2.13", "apkUrl": "https://...", "sha256": "..." }
 */
object AppUpdateChecker {
    private const val PREFS_NAME = "ota_settings"
    private const val KEY_UPDATE_URL = "ota_app_update_url"
    const val DEFAULT_UPDATE_URL = "https://raw.githubusercontent.com/harshwar/NothingLyrics/nothing-lyrics/ota/version.json"

    data class UpdateInfo(
        val versionCode: Int,
        val versionName: String,
        val apkUrl: String,
        val sha256: String
    )

    fun getUrl(context: Context): String =
        prefs(context, PREFS_NAME).getString(KEY_UPDATE_URL)?.takeIf { it.isNotBlank() } ?: DEFAULT_UPDATE_URL

    fun setUrl(context: Context, url: String) {
        prefs(context, PREFS_NAME).edit { putString(KEY_UPDATE_URL, url.trim()) }
    }

    fun checkForUpdate(context: Context): Result<UpdateInfo?> = runCatching {
        val url = getUrl(context)
        require(url.startsWith("https://")) {
            "Set a valid HTTPS update manifest URL first"
        }
        val sep = if ('?' in url) '&' else '?'
        val json = JSONObject(httpGetText("$url${sep}t=${System.currentTimeMillis()}"))
        val remoteCode = json.optInt("versionCode", 0)
        val remoteName = json.optString("versionName", remoteCode.toString())
        val apkUrl = json.optString("apkUrl")
        val sha256 = json.optString("sha256")
        if (remoteCode > BuildConfig.VERSION_CODE && apkUrl.isNotBlank()) {
            UpdateInfo(remoteCode, remoteName, apkUrl, sha256)
        } else {
            null
        }
    }

    fun downloadAndPromptInstall(
        context: Context,
        info: UpdateInfo,
        onProgress: (Int) -> Unit
    ): Result<Unit> = runCatching {
        require(info.apkUrl.startsWith("https://")) { "Update APK URL must use HTTPS" }
        val expectedSha = info.sha256.trim()
        require(expectedSha.length == 64 && expectedSha.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            "Missing or invalid APK SHA-256 checksum"
        }
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val tmp = File(updatesDir, "update.apk.tmp")
        val out = File(updatesDir, "update.apk")

        val conn = (URL(info.apkUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
        }
        try {
            if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
            val rawLen = conn.contentLengthLong
            val hasKnownLen = rawLen > 0L
            var readTotal = 0L
            var lastPct = -2
            var lastEmitMs = 0L
            if (!hasKnownLen) onProgress(-1)
            conn.inputStream.use { input ->
                tmp.outputStream().use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                        readTotal += n
                        if (hasKnownLen) {
                            val pct = ((readTotal * 100L) / rawLen).toInt().coerceIn(0, 99)
                            val now = android.os.SystemClock.uptimeMillis()
                            if (pct != lastPct && (now - lastEmitMs >= 80L || pct == 99)) {
                                lastPct = pct
                                lastEmitMs = now
                                onProgress(pct)
                            }
                        }
                    }
                }
            }
        } finally {
            conn.disconnect()
        }

        val actual = sha256(tmp)
        check(actual.equals(expectedSha, ignoreCase = true)) { "APK SHA-256 mismatch" }
        if (out.exists()) out.delete()
        check(tmp.renameTo(out))
        val archiveInfo = context.packageManager.getPackageArchiveInfo(out.absolutePath, 0)
            ?: run {
                out.delete()
                error("Downloaded file is not a valid APK")
            }
        if (archiveInfo.packageName != BuildConfig.APPLICATION_ID) {
            out.delete()
            error("APK package mismatch (${archiveInfo.packageName})")
        }
        if (archiveInfo.longVersionCode <= BuildConfig.VERSION_CODE.toLong()) {
            out.delete()
            error("Update blocked: APK v${archiveInfo.longVersionCode} is not newer than installed v${BuildConfig.VERSION_CODE}")
        }
        onProgress(100)

        val uri = FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.fileprovider", out)
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(installIntent)
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

private fun httpGetText(url: String): String {
    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000
        readTimeout = 15_000
        useCaches = false
        setRequestProperty("Cache-Control", "no-cache")
        instanceFollowRedirects = true
    }
    return try {
        if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
        conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    } finally {
        conn.disconnect()
    }
}

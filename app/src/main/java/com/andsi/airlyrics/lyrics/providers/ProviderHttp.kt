package com.andsi.airlyrics.lyrics.providers

import com.andsi.airlyrics.lyrics.LyricsLookupCancellationToken
import com.andsi.airlyrics.lyrics.LyricsLookupErrorType
import com.andsi.airlyrics.lyrics.LyricsLookupException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

internal object ProviderHttp {
    const val DEFAULT_TIMEOUT_MS = 4_000
    const val USER_AGENT = "NothingLyrics/1.0 (+https://github.com/AirLyrics/AirLyrics)"

    private data class CircuitState(val failures: Int, val openUntilMs: Long)
    private val circuits = ConcurrentHashMap<String, CircuitState>()
    private const val CIRCUIT_THRESHOLD = 3
    private const val CIRCUIT_COOLDOWN_MS = 60_000L

    fun checkCircuit(providerId: String, providerName: String) {
        val state = circuits[providerId] ?: return
        val now = System.currentTimeMillis()
        if (now < state.openUntilMs) {
            throw LyricsLookupException(
                providerId = providerId,
                providerName = providerName,
                errorType = LyricsLookupErrorType.NetworkError,
                detailMessage = "$providerName temporarily skipped (cooldown)"
            )
        }
    }

    fun recordSuccess(providerId: String) {
        circuits.remove(providerId)
    }

    fun recordFailure(providerId: String) {
        circuits.compute(providerId) { _, prev ->
            val count = (prev?.failures ?: 0) + 1
            val openUntil = if (count >= CIRCUIT_THRESHOLD) {
                System.currentTimeMillis() + CIRCUIT_COOLDOWN_MS
            } else 0L
            CircuitState(count, openUntil)
        }
    }

    fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    fun get(
        providerId: String,
        providerName: String,
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Int = DEFAULT_TIMEOUT_MS,
        cancellationToken: LyricsLookupCancellationToken? = null
    ): HttpResponse = execute("GET", providerId, providerName, url, headers, null, timeoutMs, cancellationToken)

    fun postForm(
        providerId: String,
        providerName: String,
        url: String,
        form: Map<String, String>,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Int = DEFAULT_TIMEOUT_MS,
        cancellationToken: LyricsLookupCancellationToken? = null
    ): HttpResponse {
        val body = form.entries.joinToString("&") { (k, v) -> "${encode(k)}=${encode(v)}" }
        val merged = headers + ("Content-Type" to "application/x-www-form-urlencoded; charset=utf-8")
        return execute("POST", providerId, providerName, url, merged, body.toByteArray(Charsets.UTF_8), timeoutMs, cancellationToken)
    }

    fun postJson(
        providerId: String,
        providerName: String,
        url: String,
        jsonBody: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Int = DEFAULT_TIMEOUT_MS,
        cancellationToken: LyricsLookupCancellationToken? = null
    ): HttpResponse {
        val merged = headers + ("Content-Type" to "application/json; charset=utf-8")
        return execute("POST", providerId, providerName, url, merged, jsonBody.toByteArray(Charsets.UTF_8), timeoutMs, cancellationToken)
    }

    data class HttpResponse(val code: Int, val body: String)

    private fun execute(
        method: String,
        providerId: String,
        providerName: String,
        url: String,
        headers: Map<String, String>,
        bodyBytes: ByteArray?,
        timeoutMs: Int,
        cancellationToken: LyricsLookupCancellationToken?
    ): HttpResponse {
        checkCircuit(providerId, providerName)
        cancellationToken?.throwIfCancellationRequested()
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", USER_AGENT)
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
                if (bodyBytes != null) {
                    doOutput = true
                    outputStream.use { it.write(bodyBytes) }
                }
            }
            val code = conn.responseCode
            cancellationToken?.throwIfCancellationRequested()
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code == 429) {
                recordFailure(providerId)
                throw LyricsLookupException(providerId, providerName, LyricsLookupErrorType.RateLimited, "HTTP 429")
            }
            if (code >= 500) {
                recordFailure(providerId)
                throw LyricsLookupException(providerId, providerName, LyricsLookupErrorType.HttpError, "HTTP $code")
            }
            recordSuccess(providerId)
            return HttpResponse(code, body)
        } catch (e: LyricsLookupException) {
            throw e
        } catch (e: SocketTimeoutException) {
            recordFailure(providerId)
            throw LyricsLookupException(providerId, providerName, LyricsLookupErrorType.NetworkError, "Timeout", e)
        } catch (e: IOException) {
            recordFailure(providerId)
            throw LyricsLookupException(providerId, providerName, LyricsLookupErrorType.NetworkError, e.message ?: "Network error", e)
        } finally {
            conn?.disconnect()
        }
    }
}

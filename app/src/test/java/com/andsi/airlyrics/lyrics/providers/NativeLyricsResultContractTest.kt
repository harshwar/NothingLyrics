package com.andsi.airlyrics.lyrics.providers

import com.andsi.airlyrics.lyrics.LyricsLookupErrorType
import com.andsi.airlyrics.lyrics.LyricsLookupException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NativeLyricsResultContractTest {
    @Test
    fun successFixture_mapsThroughNeteasePlainLyricsProductionProvider() {
        val nativeResult =
            requireNotNull(
                NeteaseLyricsProvider.mapNativeLyricsResultJson(
                    jsonText = fixtureCase("success"),
                    fallbackTitle = "Fallback Title",
                    fallbackArtist = "Fallback Artist",
                    fallbackDurationMs = 60_000L,
                ),
            )
        val domainResult =
            requireNotNull(NeteaseLyricsProvider.toProviderResult(nativeResult))

        assertEquals("netease-rust", nativeResult.providerId)
        assertEquals("contract-track-42", nativeResult.songId)
        assertEquals("netease", domainResult.providerId)
        assertEquals("NetEase Lyrics", domainResult.providerName)
        assertEquals("[00:01.00]Original line", domainResult.lineLrc)
        assertEquals("[00:01.00]Translated line", domainResult.translatedLrc)
        assertEquals("Contract Song", domainResult.matchedTitle)
        assertEquals("Contract Artist", domainResult.matchedArtist)
        assertEquals("Contract Album", domainResult.matchedAlbum)
        assertEquals(123_000L, domainResult.matchedDurationMs)
    }

    @Test
    fun translatedOnlyNeteaseResultKeepsTranslationSemantics() {
        val nativeResult = requireNotNull(
            NeteaseLyricsProvider.mapNativeLyricsResultJson(
                jsonText = JSONObject()
                    .put("ok", true)
                    .put("source", "netease-rust")
                    .put("id", "translation-only")
                    .put("lrc", "")
                    .put("translated_lrc", "[00:01.00]Translated line")
                    .put("merged_lrc", "[00:01.00]Translated line")
                    .toString(),
                fallbackTitle = "Fallback Title",
                fallbackArtist = "Fallback Artist",
                fallbackDurationMs = 60_000L,
            )
        )
        val domainResult = requireNotNull(NeteaseLyricsProvider.toProviderResult(nativeResult))

        assertEquals("", domainResult.lineLrc)
        assertEquals("[00:01.00]Translated line", domainResult.translatedLrc)
    }

    @Test
    fun translatedFixture_mapsThroughLrclibProductionProviderWithTranslation() {
        val nativeResult =
            requireNotNull(
                LrclibLyricsProvider.mapNativeLyricsResultJson(
                    jsonText = fixtureCase("translated_success").replace("musixmatch-rust", "lrclib-rust"),
                    fallbackTitle = "Fallback Title",
                    fallbackArtist = "Fallback Artist",
                    fallbackAlbum = "Fallback Album",
                    fallbackDurationMs = 60_000L,
                ),
            )
        val domainResult =
            requireNotNull(LrclibLyricsProvider.toProviderResult(nativeResult))

        assertEquals("lrclib-rust", nativeResult.providerId)
        assertEquals("lrclib", domainResult.providerId)
        assertEquals("LRCLIB", domainResult.providerName)
        assertEquals("[00:03.00]Original subtitle", domainResult.lineLrc)
        assertEquals("[00:03.00]Translated subtitle", domainResult.translatedLrc)
    }

    @Test
    fun providerErrorFixture_mapsThroughLrclibProductionProvider() {
        val exception =
            runCatching {
                LrclibLyricsProvider.mapNativeLyricsResultJson(
                    jsonText = fixtureCase("provider_error").replace("musixmatch-rust", "lrclib-rust"),
                    fallbackTitle = "Fallback Title",
                    fallbackArtist = "Fallback Artist",
                    fallbackAlbum = "Fallback Album",
                    fallbackDurationMs = 60_000L,
                )
            }.exceptionOrNull()

        assertTrue(exception is LyricsLookupException)
        exception as LyricsLookupException
        assertEquals("lrclib", exception.providerId)
        assertEquals("LRCLIB", exception.providerName)
        assertEquals(LyricsLookupErrorType.RateLimited, exception.errorType)
        assertEquals("musixmatch rate limit exceeded", exception.detailMessage)
    }

    @Test
    fun nullableFixture_mapsFallbacksThroughLrclibProductionProvider() {
        val nativeResult =
            requireNotNull(
                LrclibLyricsProvider.mapNativeLyricsResultJson(
                    jsonText = fixtureCase("nullable_success").replace("musixmatch-rust", "lrclib-rust"),
                    fallbackTitle = "Fallback Title",
                    fallbackArtist = "Fallback Artist",
                    fallbackAlbum = "Fallback Album",
                    fallbackDurationMs = 60_000L,
                ),
            )
        val domainResult =
            requireNotNull(LrclibLyricsProvider.toProviderResult(nativeResult))

        assertEquals("lrclib-rust", nativeResult.providerId)
        assertEquals("Fallback Album", nativeResult.album)
        assertEquals(60_000L, nativeResult.durationMs)
        assertNull(nativeResult.translatedLrc)
        assertEquals("lrclib", domainResult.providerId)
        assertEquals("LRCLIB", domainResult.providerName)
        assertEquals("[00:02.00]Original only", domainResult.lineLrc)
        assertNull(domainResult.translatedLrc)
    }

    @Test
    fun wordTimingsAndSparseTranslationsSurviveProviderBoundary() {
        val payload = fixtureCase("word_success")
        val lrclib = LrclibLyricsProvider.toProviderResult(
            LrclibLyricsProvider.mapNativeLyricsResultJson(payload.replace("musixmatch-rust", "lrclib-rust"), "Song", "Artist", "", 0)
        )
        val result = requireNotNull(lrclib)
        assertEquals(listOf("Go now", "Wait"), result.wordByWordLines.map { it.text })
        val (first, second) = result.wordByWordLines
        assertEquals(listOf("Go ", "now"), first.segments.map { it.text })
        assertEquals(1650L, first.segments.last().startMs)
        assertEquals("", first.translatedText)
        assertEquals("等一下", second.translatedText)
        assertTrue(second.segments.isEmpty())
    }

    @Test
    fun repeatedTextCannotStealAnExactWordMatchFromTheNextLine() {
        val json = JSONObject(fixtureCase("word_success"))
        json.put("source", "lrclib-rust")
        json.put("lrc", "[00:00.930]Go now\n[00:01.000]Go now\n[00:03.000]Wait")
        val native = LrclibLyricsProvider.mapNativeLyricsResultJson(json.toString(), "Song", "Artist", "", 0)
        val lines = requireNotNull(LrclibLyricsProvider.toProviderResult(native)).wordByWordLines
        assertEquals(listOf(930L, 1000L, 3000L), lines.map { it.startMs })
        assertTrue(lines.first().isLineOnly)
        assertEquals(listOf("Go ", "now"), lines[1].segments.map { it.text })
    }

    @Test
    fun inconsistentOrInvalidWordTimingsDoNotReplaceTheLineLyrics() {
        for (invalid in listOf("other version", "")) {
            val json = JSONObject(fixtureCase("word_success"))
            val row = json.getJSONArray("word_by_word").getJSONObject(0)
            if (invalid.isNotEmpty()) row.put("text", invalid)
            else row.getJSONArray("segments").getJSONObject(0).put("end_ms", 500)
            val native = LrclibLyricsProvider.mapNativeLyricsResultJson(json.toString().replace("musixmatch-rust", "lrclib-rust"), "Song", "Artist", "", 0)
            val lyrics = requireNotNull(LrclibLyricsProvider.toProviderResult(native))
            assertEquals(json.getString("lrc"), lyrics.lineLrc)
            assertTrue(lyrics.wordByWordLines.isEmpty())
        }
    }

    private fun fixtureCase(name: String): String = fixture.getJSONObject(name).toString()

    private val fixture: JSONObject by lazy {
        val stream =
            requireNotNull(
                javaClass.classLoader?.getResourceAsStream(FIXTURE_RESOURCE),
            ) {
                "Missing shared native result fixture: $FIXTURE_RESOURCE"
            }
        JSONObject(stream.bufferedReader().use { it.readText() })
    }

    private companion object {
        const val FIXTURE_RESOURCE = "native-contract/native-results.json"
    }
}

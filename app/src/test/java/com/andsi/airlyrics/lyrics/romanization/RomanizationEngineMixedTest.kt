package com.andsi.airlyrics.lyrics.romanization

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RomanizationEngineMixedTest {

    @Test
    fun mixedHindiEnglish_preservesEnglishWordsAndSpacing() {
        val input = "Studio में हूँ, girl, now don't be texting me"
        val out = RomanizationEngine.romanize(
            input,
            RomanizationOptions(
                indicStyle = IndicStyle.CASUAL,
                useNeuralIndicXlit = false,
                allowNeuralInference = false
            )
        ).text

        assertTrue("Expected Studio preserved: $out", out.startsWith("Studio "))
        assertTrue("Expected English tail preserved: $out", out.endsWith("girl, now don't be texting me"))
        assertTrue("Expected mein hoon/hun transliteration: $out", out.contains("mein", ignoreCase = true))
    }

    @Test
    fun cyrillicLookalikes_normalizedInMixedLatinText() {
        // Cyrillic 'о' (U+043E) and 'а' (U+0430) inside Latin words
        val input = "Hell\u043E w\u043Erld, c\u0430t"
        val out = RomanizationEngine.romanize(
            input,
            RomanizationOptions(allowNeuralInference = false)
        ).text

        assertEquals("Hello world, cat", out)
    }
}

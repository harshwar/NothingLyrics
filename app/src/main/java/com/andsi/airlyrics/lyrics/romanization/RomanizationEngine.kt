package com.andsi.airlyrics.lyrics.romanization

import java.security.MessageDigest
import java.text.Normalizer

enum class RomanizationScript {
    LATIN,
    JAPANESE,
    KOREAN,
    CHINESE,
    DEVANAGARI,
    GUJARATI,
    GURMUKHI,
    BENGALI,
    TAMIL,
    TELUGU,
    KANNADA,
    MALAYALAM,
    ODIA,
    URDU,
    CYRILLIC,
    OTHER
}

enum class IndicStyle { CASUAL, ACADEMIC }
enum class RussianStyle { SIMPLIFIED, ISO9 }
enum class CapitalizationMode { AS_SOURCE, SENTENCE, LOWER, UPPER, TITLE }

data class RomanizationOptions(
    val indicStyle: IndicStyle = IndicStyle.CASUAL,
    val russianStyle: RussianStyle = RussianStyle.SIMPLIFIED,
    val diacritics: Boolean = true,
    val capitalization: CapitalizationMode = CapitalizationMode.AS_SOURCE,
    val japaneseParticlesAsPronounced: Boolean = true,
    val languageHint: String? = null,
    val useNeuralIndicXlit: Boolean = false,
    val allowNeuralInference: Boolean = true
)

data class RomanizationResult(
    val text: String,
    val script: RomanizationScript,
    val approximate: Boolean = false
)

object RomanizationEngine {
    private val cache: MutableMap<String, RomanizationResult> =
        java.util.Collections.synchronizedMap(object : LinkedHashMap<String, RomanizationResult>(512, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, RomanizationResult>?): Boolean {
                return size > 512
            }
        })

    fun detectScript(text: String, languageHint: String? = null): RomanizationScript {
        var hasKana = false
        var hasHan = false
        var hasHangul = false
        var hasDevanagari = false
        var hasGujarati = false
        var hasGurmukhi = false
        var hasBengali = false
        var hasOdia = false
        var hasTamil = false
        var hasTelugu = false
        var hasKannada = false
        var hasMalayalam = false
        var hasUrdu = false
        var hasCyrillic = false

        for (ch in text) {
            when (ch.code) {
                in 0x3040..0x30FF -> hasKana = true
                in 0x4E00..0x9FFF, in 0x3400..0x4DBF -> hasHan = true
                in 0xAC00..0xD7AF, in 0x1100..0x11FF -> hasHangul = true
                in 0x0900..0x097F, in 0xA8E0..0xA8FF -> hasDevanagari = true
                in 0x0980..0x09FF -> hasBengali = true
                in 0x0A00..0x0A7F -> hasGurmukhi = true
                in 0x0A80..0x0AFF -> hasGujarati = true
                in 0x0B00..0x0B7F -> hasOdia = true
                in 0x0B80..0x0BFF -> hasTamil = true
                in 0x0C00..0x0C7F -> hasTelugu = true
                in 0x0C80..0x0CFF -> hasKannada = true
                in 0x0D00..0x0D7F -> hasMalayalam = true
                in 0x0600..0x06FF, in 0x0750..0x077F, in 0xFB50..0xFDFF, in 0xFE70..0xFEFF -> hasUrdu = true
                in 0x0400..0x04FF -> hasCyrillic = true
            }
        }
        return when {
            hasKana -> RomanizationScript.JAPANESE
            hasHangul -> RomanizationScript.KOREAN
            hasHan -> if (languageHint?.startsWith("ja") == true) RomanizationScript.JAPANESE else RomanizationScript.CHINESE
            hasDevanagari -> RomanizationScript.DEVANAGARI
            hasGurmukhi -> RomanizationScript.GURMUKHI
            hasGujarati -> RomanizationScript.GUJARATI
            hasBengali -> RomanizationScript.BENGALI
            hasTamil -> RomanizationScript.TAMIL
            hasTelugu -> RomanizationScript.TELUGU
            hasKannada -> RomanizationScript.KANNADA
            hasMalayalam -> RomanizationScript.MALAYALAM
            hasOdia -> RomanizationScript.ODIA
            hasUrdu -> RomanizationScript.URDU
            hasCyrillic -> RomanizationScript.CYRILLIC
            text.any { it.code > 127 && Character.isLetter(it) } -> RomanizationScript.OTHER
            else -> RomanizationScript.LATIN
        }
    }

    fun romanize(text: String, options: RomanizationOptions = RomanizationOptions()): RomanizationResult {
        if (text.isBlank()) return RomanizationResult(text, RomanizationScript.LATIN)
        val normalizedInput = normalizeMixedCyrillicLookalikes(text)
        val script = detectScript(normalizedInput, options.languageHint)
        if (script == RomanizationScript.LATIN || script == RomanizationScript.OTHER) {
            return RomanizationResult(normalizedInput, script)
        }
        val useNeural = options.useNeuralIndicXlit && IndicXlitEngine.isReady()
        val optHash = options.copy(allowNeuralInference = true).hashCode()
        val modeTag = if (useNeural) "neural_v2" else "rules_v2"
        val key = sha256("$normalizedInput|$optHash|$script|$modeTag")
        synchronized(cache) { cache[key] }?.let { return it }

        val raw = when (script) {
            RomanizationScript.KOREAN -> romanizeKorean(normalizedInput)
            RomanizationScript.JAPANESE -> romanizeJapanese(normalizedInput, options.japaneseParticlesAsPronounced)
            RomanizationScript.CYRILLIC -> romanizeCyrillic(normalizedInput, options.russianStyle)
            RomanizationScript.DEVANAGARI -> romanizeDevanagariMixedRuns(normalizedInput, options, useNeural)
            RomanizationScript.GURMUKHI -> neuralOrFallback(normalizedInput, script, options) {
                romanizeIndic(normalizedInput, GURMUKHI_SPEC, options.indicStyle)
            }
            RomanizationScript.GUJARATI -> neuralOrFallback(normalizedInput, script, options) {
                romanizeIndic(normalizedInput, GUJARATI_SPEC, options.indicStyle)
            }
            RomanizationScript.BENGALI -> neuralOrFallback(normalizedInput, script, options) {
                romanizeIndic(normalizedInput, BENGALI_SPEC, options.indicStyle)
            }
            RomanizationScript.TAMIL -> neuralOrFallback(normalizedInput, script, options) {
                romanizeIndic(normalizedInput, TAMIL_SPEC, options.indicStyle)
            }
            RomanizationScript.TELUGU -> neuralOrFallback(normalizedInput, script, options) {
                romanizeIndic(normalizedInput, TELUGU_SPEC, options.indicStyle)
            }
            RomanizationScript.KANNADA -> neuralOrFallback(normalizedInput, script, options) {
                romanizeIndic(normalizedInput, KANNADA_SPEC, options.indicStyle)
            }
            RomanizationScript.MALAYALAM -> neuralOrFallback(normalizedInput, script, options) {
                romanizeIndic(normalizedInput, MALAYALAM_SPEC, options.indicStyle)
            }
            RomanizationScript.ODIA -> neuralOrFallback(normalizedInput, script, options) {
                romanizeIndic(normalizedInput, ODIA_SPEC, options.indicStyle)
            }
            RomanizationScript.URDU -> neuralOrFallback(normalizedInput, script, options) {
                romanizeUrdu(normalizedInput, options.indicStyle)
            }
            RomanizationScript.CHINESE -> romanizeChineseFallback(normalizedInput)
            else -> normalizedInput
        }
        val withDiacritics = if (options.diacritics) raw else stripDiacritics(raw)
        val formatted = applyCapitalization(withDiacritics, options.capitalization)
        val approx = script == RomanizationScript.CHINESE ||
            script == RomanizationScript.URDU ||
            (script == RomanizationScript.JAPANESE && normalizedInput.any { it.code in 0x4E00..0x9FFF })
        return RomanizationResult(formatted, script, approximate = approx).also {
            synchronized(cache) { cache[key] = it }
        }
    }

    private fun isDevanagariChar(ch: Char): Boolean {
        val code = ch.code
        return code in 0x0900..0x097F || code in 0xA8E0..0xA8FF
    }

    private fun normalizeMixedCyrillicLookalikes(text: String): String {
        val hasLatinOrIndic = text.any { ch ->
            ch in 'A'..'Z' || ch in 'a'..'z' || isDevanagariChar(ch)
        }
        val hasCyrillic = text.any { it.code in 0x0400..0x04FF }
        if (!hasLatinOrIndic || !hasCyrillic) return text

        val sb = StringBuilder(text.length)
        for (ch in text) {
            sb.append(
                when (ch) {
                    '\u0430' -> 'a'; '\u0410' -> 'A'
                    '\u0435' -> 'e'; '\u0415' -> 'E'
                    '\u043E' -> 'o'; '\u041E' -> 'O'
                    '\u0440' -> 'p'; '\u0420' -> 'P'
                    '\u0441' -> 'c'; '\u0421' -> 'C'
                    '\u0445' -> 'x'; '\u0425' -> 'X'
                    '\u0456' -> 'i'; '\u0406' -> 'I'
                    '\u043A' -> 'k'; '\u041A' -> 'K'
                    '\u043C' -> 'm'; '\u041C' -> 'M'
                    '\u0442' -> 't'; '\u0422' -> 'T'
                    '\u0443' -> 'y'; '\u0423' -> 'Y'
                    '\u041D' -> 'H'; '\u0412' -> 'B'
                    '\u0405' -> 'S'; '\u0455' -> 's'
                    '\u0408' -> 'J'; '\u0458' -> 'j'
                    else -> ch
                }
            )
        }
        return sb.toString()
    }

    private val hindiCommonWords = mapOf(
        "मैं" to "mein",
        "में" to "mein",
        "हूँ" to "hoon",
        "हूं" to "hoon",
        "है" to "hai",
        "हैं" to "hain",
        "नहीं" to "nahi",
        "नही" to "nahi",
        "क्या" to "kya",
        "तू" to "tu",
        "तुम" to "tum",
        "हम" to "hum",
        "और" to "aur",
        "पर" to "par",
        "को" to "ko",
        "की" to "ki",
        "का" to "ka",
        "के" to "ke",
        "से" to "se",
        "भी" to "bhi",
        "तो" to "to",
        "ये" to "ye",
        "वो" to "wo"
    )

    private fun romanizeDevanagariMixedRuns(
        text: String,
        options: RomanizationOptions,
        useNeural: Boolean
    ): String {
        val sb = StringBuilder(text.length * 2)
        var i = 0
        while (i < text.length) {
            if (!isDevanagariChar(text[i])) {
                sb.append(text[i])
                i++
                continue
            }
            val start = i
            while (i < text.length && isDevanagariChar(text[i])) i++
            val token = text.substring(start, i)
            val common = if (options.indicStyle == IndicStyle.CASUAL) hindiCommonWords[token] else null
            if (common != null) {
                sb.append(common)
                continue
            }
            val neural = if (useNeural) {
                IndicXlitEngine.transliterateLine(
                    token,
                    RomanizationScript.DEVANAGARI,
                    options.languageHint,
                    options.allowNeuralInference
                )?.trim()?.takeIf { candidate ->
                    candidate.isNotEmpty() &&
                        candidate.length <= token.length * 4 + 4 &&
                        candidate.none { isDevanagariChar(it) } &&
                        !candidate.contains(' ')
                }
            } else null
            val transliterated = neural ?: runCatching {
                romanizeIndic(token, DEVANAGARI_SPEC, options.indicStyle)
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: token
            sb.append(transliterated)
        }
        return sb.toString()
    }

    private inline fun neuralOrFallback(
        text: String,
        script: RomanizationScript,
        options: RomanizationOptions,
        fallback: () -> String
    ): String {
        if (options.useNeuralIndicXlit && IndicXlitEngine.isReady()) {
            IndicXlitEngine.transliterateLine(text, script, options.languageHint)?.let { return it }
        }
        return fallback()
    }

    private fun romanizeKorean(text: String): String {
        val initials = arrayOf("g", "kk", "n", "d", "tt", "r", "m", "b", "pp", "s", "ss", "", "j", "jj", "ch", "k", "t", "p", "h")
        val medials = arrayOf("a", "ae", "ya", "yae", "eo", "e", "yeo", "ye", "o", "wa", "wae", "oe", "yo", "u", "wo", "we", "wi", "yu", "eu", "ui", "i")
        val finals = arrayOf("", "k", "k", "k", "n", "n", "n", "t", "l", "k", "m", "p", "l", "l", "p", "l", "m", "p", "p", "t", "t", "ng", "t", "t", "k", "t", "p", "t")
        val sb = StringBuilder(text.length * 2)
        for (ch in text) {
            val code = ch.code
            if (code in 0xAC00..0xD7A3) {
                val base = code - 0xAC00
                val i = base / (21 * 28)
                val m = (base % (21 * 28)) / 28
                val f = base % 28
                sb.append(initials[i]).append(medials[m]).append(finals[f])
            } else {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun romanizeJapanese(text: String, particlesAsPronounced: Boolean): String {
        val sb = StringBuilder(text.length * 2)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val next = text.getOrNull(i + 1)
            if (c == 'っ' || c == 'ッ') {
                val nextRomaji = next?.let { KANA_MAP[it] }
                if (!nextRomaji.isNullOrEmpty()) sb.append(nextRomaji[0])
                i++
                continue
            }
            if (c == 'ー' && sb.isNotEmpty()) {
                val last = sb.last()
                if (last in "aeiou") sb.append(last)
                i++
                continue
            }
            if (next != null) {
                val pair = "$c$next"
                val digraph = KANA_DIGRAPHS[pair]
                if (digraph != null) {
                    sb.append(digraph)
                    i += 2
                    continue
                }
            }
            if (particlesAsPronounced && c == 'は' && (i == 0 || text[i - 1] == ' ') && (next == null || next == ' ')) {
                sb.append("wa")
            } else if (particlesAsPronounced && c == 'へ' && (i == 0 || text[i - 1] == ' ') && (next == null || next == ' ')) {
                sb.append("e")
            } else if (particlesAsPronounced && c == 'を') {
                sb.append("o")
            } else {
                sb.append(KANA_MAP[c] ?: c)
            }
            i++
        }
        return sb.toString()
    }

    private fun romanizeCyrillic(text: String, style: RussianStyle): String {
        val map = if (style == RussianStyle.ISO9) CYRILLIC_ISO9 else CYRILLIC_BGN
        val sb = StringBuilder(text.length * 2)
        for (ch in text) {
            val lower = ch.lowercaseChar()
            val mapped = map[lower]
            if (mapped != null) {
                sb.append(if (ch.isUpperCase() && mapped.isNotEmpty()) mapped.replaceFirstChar { it.uppercase() } else mapped)
            } else sb.append(ch)
        }
        return sb.toString()
    }

    private data class IndicGlyph(val casual: String, val academic: String)

    private data class IndicScriptSpec(
        val blockStart: Int,
        val virama: Int,
        val nukta: Int?,
        val anusvara: Int,
        val chandrabindu: Int?,
        val visarga: Int,
        val addak: Int? = null,
        val tippi: Int? = null,
        val casualInherent: String = "a",
        val academicInherent: String = "a",
        val supportsSchwaDeletion: Boolean = true,
        val casualAnusvara: String = "n",
        val academicAnusvara: String = "ṁ",
        val consonants: Map<Int, IndicGlyph>,
        val vowels: Map<Int, IndicGlyph>,
        val matras: Map<Int, IndicGlyph>,
        val nuktaConsonants: Map<Int, IndicGlyph> = emptyMap(),
        val specialChars: Map<Int, IndicGlyph> = emptyMap(),
        val vowelBearers: Set<Int> = emptySet()
    )

    private fun romanizeIndic(text: String, spec: IndicScriptSpec, style: IndicStyle): String {
        val out = StringBuilder(text.length * 2)
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (isIndicScriptChar(ch.code, spec)) {
                var end = i + 1
                while (end < text.length && isIndicScriptChar(text[end].code, spec)) {
                    end++
                }
                appendIndicWord(text.substring(i, end), spec, style, out)
                i = end
            } else {
                out.append(ch)
                i++
            }
        }
        return out.toString()
    }

    private fun isIndicScriptChar(code: Int, spec: IndicScriptSpec): Boolean =
        code in spec.blockStart..(spec.blockStart + 0x7F) ||
            (spec.blockStart == 0x0900 && code in 0xA8E0..0xA8FF)

    private fun appendIndicWord(
        word: String,
        spec: IndicScriptSpec,
        style: IndicStyle,
        out: StringBuilder
    ) {
        data class Syllable(
            val text: String,
            val isConsonant: Boolean,
            val hasBareSchwa: Boolean,
            val precededByVirama: Boolean,
            val hasNasalMark: Boolean,
            val isMatraLongAa: Boolean = false,
            val isMatraLongEe: Boolean = false
        )

        val units = mutableListOf<Syllable>()
        var i = 0
        var geminateNext = false
        var prevHadVirama = false

        while (i < word.length) {
            val code = word[i].code

            if (spec.addak != null && code == spec.addak) {
                geminateNext = true
                i++
                continue
            }

            val special = spec.specialChars[code]
            if (special != null) {
                val glyph = if (style == IndicStyle.ACADEMIC) special.academic else special.casual
                units += Syllable(glyph, isConsonant = false, hasBareSchwa = false, precededByVirama = false, hasNasalMark = false)
                prevHadVirama = false
                geminateNext = false
                i++
                continue
            }

            // Gurmukhi vowel bearers (ੲ, ੳ) + matra
            if (code in spec.vowelBearers && i + 1 < word.length && spec.matras.containsKey(word[i + 1].code)) {
                val matra = spec.matras[word[i + 1].code]!!
                val glyph = if (style == IndicStyle.ACADEMIC) matra.academic else matra.casual
                units += Syllable(glyph, isConsonant = false, hasBareSchwa = false, precededByVirama = false, hasNasalMark = false)
                prevHadVirama = false
                geminateNext = false
                i += 2
                continue
            }

            val baseCons = spec.consonants[code]
            if (baseCons != null) {
                var j = i + 1
                var consGlyph = baseCons
                if (spec.nukta != null && word.getOrNull(j)?.code == spec.nukta) {
                    consGlyph = spec.nuktaConsonants[code] ?: baseCons
                    j++
                }
                var consStr = if (style == IndicStyle.ACADEMIC) consGlyph.academic else consGlyph.casual
                if (geminateNext && consStr.isNotEmpty()) {
                    consStr = consStr[0] + consStr
                    geminateNext = false
                }

                val nextCode = word.getOrNull(j)?.code
                when {
                    nextCode == spec.virama -> {
                        units += Syllable(consStr, isConsonant = true, hasBareSchwa = false, precededByVirama = prevHadVirama, hasNasalMark = false)
                        prevHadVirama = true
                        i = j + 1
                    }
                    nextCode != null && spec.matras.containsKey(nextCode) -> {
                        val matra = spec.matras[nextCode]!!
                        val matraStr = if (style == IndicStyle.ACADEMIC) matra.academic else matra.casual
                        val isAa = style == IndicStyle.CASUAL && nextCode == spec.blockStart + 0x3E
                        val isEe = style == IndicStyle.CASUAL && nextCode == spec.blockStart + 0x40
                        units += Syllable(
                            consStr + matraStr,
                            isConsonant = true,
                            hasBareSchwa = false,
                            precededByVirama = prevHadVirama,
                            hasNasalMark = false,
                            isMatraLongAa = isAa,
                            isMatraLongEe = isEe
                        )
                        prevHadVirama = false
                        i = j + 1
                    }
                    else -> {
                        units += Syllable(consStr, isConsonant = true, hasBareSchwa = true, precededByVirama = prevHadVirama, hasNasalMark = false)
                        prevHadVirama = false
                        i = j
                    }
                }
                continue
            }

            val vowel = spec.vowels[code]
            if (vowel != null) {
                val glyph = if (style == IndicStyle.ACADEMIC) vowel.academic else vowel.casual
                units += Syllable(glyph, isConsonant = false, hasBareSchwa = false, precededByVirama = false, hasNasalMark = false)
                prevHadVirama = false
                geminateNext = false
                i++
                continue
            }

            if (code == spec.anusvara || code == spec.chandrabindu || code == spec.tippi) {
                val nasal = if (style == IndicStyle.ACADEMIC) {
                    spec.academicAnusvara
                } else {
                    val nextUnitStart = findNextConsonantRoman(word, i + 1, spec)
                    if (nextUnitStart != null && nextUnitStart in LABIAL_INITIALS) "m" else spec.casualAnusvara
                }
                units += Syllable(nasal, isConsonant = false, hasBareSchwa = false, precededByVirama = false, hasNasalMark = true)
                prevHadVirama = false
                i++
                continue
            }

            if (code == spec.visarga) {
                val v = if (style == IndicStyle.ACADEMIC) "ḥ" else "h"
                units += Syllable(v, isConsonant = false, hasBareSchwa = false, precededByVirama = false, hasNasalMark = false)
                prevHadVirama = false
                i++
                continue
            }

            val matra = spec.matras[code]
            if (matra != null) {
                val m = if (style == IndicStyle.ACADEMIC) matra.academic else matra.casual
                units += Syllable(m, isConsonant = false, hasBareSchwa = false, precededByVirama = false, hasNasalMark = false)
            } else if (code != spec.nukta && code != spec.virama) {
                units += Syllable(word[i].toString(), isConsonant = false, hasBareSchwa = false, precededByVirama = false, hasNasalMark = false)
            }
            prevHadVirama = false
            i++
        }

        // Determine schwa retention right-to-left for Indo-Aryan scripts in Casual mode.
        val keepSchwa = BooleanArray(units.size) { idx -> units[idx].hasBareSchwa }
        if (style == IndicStyle.CASUAL && spec.supportsSchwaDeletion) {
            val consonantCount = units.count { it.isConsonant }
            var nextHasVowel = false
            for (idx in units.indices.reversed()) {
                val u = units[idx]
                if (!u.isConsonant) {
                    nextHasVowel = !u.hasNasalMark && u.text.any { it in "aeiou" }
                    continue
                }
                if (u.hasBareSchwa) {
                    val isWordFinal = idx == units.lastIndex ||
                        (idx == units.lastIndex - 1 && units[units.lastIndex].hasNasalMark)
                    val isFirstConsonant = units.take(idx).none { it.isConsonant }
                    val followedByConjunct = units.getOrNull(idx + 1)?.let { it.isConsonant && !it.hasBareSchwa && it.text.all { ch -> ch !in "aeiou" } } == true

                    val delete = when {
                        isFirstConsonant && consonantCount == 1 && !u.precededByVirama -> false
                        isWordFinal -> !u.precededByVirama && consonantCount > 1
                        isFirstConsonant -> false
                        u.precededByVirama -> false
                        followedByConjunct -> false
                        nextHasVowel -> true
                        else -> false
                    }
                    keepSchwa[idx] = !delete
                    nextHasVowel = keepSchwa[idx]
                } else {
                    nextHasVowel = u.text.any { it in "aeiou" }
                }
            }
        }

        val inherent = if (style == IndicStyle.ACADEMIC) spec.academicInherent else spec.casualInherent
        val unitCount = units.size
        for (idx in units.indices) {
            val u = units[idx]
            var rendered = u.text
            if (style == IndicStyle.CASUAL && unitCount > 1 && idx == units.lastIndex) {
                if (u.isMatraLongAa && rendered.endsWith("aa")) {
                    rendered = rendered.dropLast(1)
                } else if (u.isMatraLongEe && rendered.endsWith("ee")) {
                    rendered = rendered.dropLast(2) + "i"
                }
            }
            out.append(rendered)
            if (keepSchwa[idx]) {
                out.append(inherent)
            }
        }
    }

    private fun findNextConsonantRoman(word: String, startIndex: Int, spec: IndicScriptSpec): Char? {
        if (startIndex >= word.length) return null
        val code = word[startIndex].code
        val glyph = spec.consonants[code] ?: return null
        return glyph.casual.firstOrNull()
    }

    private fun romanizeUrdu(text: String, style: IndicStyle): String {
        val sb = StringBuilder(text.length * 2)
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            val code = ch.code
            if (code !in 0x0600..0x06FF && code !in 0x0750..0x077F && code !in 0xFB50..0xFDFF && code !in 0xFE70..0xFEFF) {
                sb.append(ch)
                i++
                continue
            }
            val next = text.getOrNull(i + 1)
            val prev = text.getOrNull(i - 1)
            // Do-chashmi he aspiration: بھ, پھ, تھ, ٹھ, جھ, چھ, دھ, ڈھ, کھ, گھ
            if (next == 'ھ' && ch in URDU_ASPIRABLE) {
                sb.append(URDU_CONSONANTS[ch]).append('h')
                i += 2
                continue
            }
            // Shadda gemination
            if (next?.code == 0x0651 && ch in URDU_CONSONANTS) {
                val base = URDU_CONSONANTS[ch]!!
                sb.append(base.firstOrNull() ?: "").append(base)
                i += 2
                continue
            }
            when (ch) {
                'آ' -> sb.append(if (style == IndicStyle.ACADEMIC) "ā" else "aa")
                'ا' -> {
                    val atWordStart = prev == null || prev.isWhitespace()
                    if (atWordStart) sb.append("a") else sb.append(if (style == IndicStyle.ACADEMIC) "ā" else "aa")
                }
                'و' -> {
                    val atWordStart = prev == null || prev.isWhitespace()
                    sb.append(if (atWordStart) "w" else "o")
                }
                'ی', 'ي' -> {
                    val atWordStart = prev == null || prev.isWhitespace()
                    val atWordEnd = next == null || next.isWhitespace()
                    sb.append(when {
                        atWordStart -> "y"
                        atWordEnd -> "i"
                        else -> "i"
                    })
                }
                'ے' -> sb.append("e")
                'ں' -> sb.append(if (style == IndicStyle.ACADEMIC) "ṁ" else "n")
                'ہ', 'ح', 'ھ' -> sb.append("h")
                'ع' -> sb.append(if (prev == null || prev.isWhitespace()) "a" else "'")
                'ء', 'ئ', 'ؤ' -> sb.append("'")
                '\u064E' -> sb.append("a")
                '\u0650' -> sb.append("i")
                '\u064F' -> sb.append("u")
                '\u0652', '\u0651' -> Unit
                else -> {
                    val mapped = if (style == IndicStyle.ACADEMIC) {
                        URDU_ACADEMIC[ch] ?: URDU_CONSONANTS[ch]
                    } else {
                        URDU_CONSONANTS[ch]
                    }
                    if (mapped != null) {
                        sb.append(mapped)
                        // Best-effort short vowel between bare consonants when no explicit vowel follows
                        if (next != null && next in URDU_CONSONANTS &&
                            text.getOrNull(i + 1)?.code !in listOf(0x064E, 0x064F, 0x0650, 0x0652, 0x0651)
                        ) {
                            sb.append('a')
                        }
                    } else {
                        sb.append(ch)
                    }
                }
            }
            i++
        }
        return sb.toString()
    }

    private fun romanizeChineseFallback(text: String): String = text

    private fun stripDiacritics(text: String): String {
        val decomposed = Normalizer.normalize(text, Normalizer.Form.NFKD)
        return decomposed.replace(DIACRITIC_REGEX, "")
    }

    private fun applyCapitalization(text: String, mode: CapitalizationMode): String = when (mode) {
        CapitalizationMode.AS_SOURCE -> text
        CapitalizationMode.LOWER -> text.lowercase()
        CapitalizationMode.UPPER -> text.uppercase()
        CapitalizationMode.SENTENCE -> text.replaceFirstChar { it.uppercase() }
        CapitalizationMode.TITLE -> text.split(" ").joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
    }

    private fun sha256(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)

    private val DIACRITIC_REGEX = Regex("\\p{M}")
    private val LABIAL_INITIALS = setOf('p', 'b', 'm')

    private val CYRILLIC_BGN = mapOf(
        'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e", 'ё' to "yo",
        'ж' to "zh", 'з' to "z", 'и' to "i", 'й' to "y", 'к' to "k", 'л' to "l", 'м' to "m",
        'н' to "n", 'о' to "o", 'п' to "p", 'р' to "r", 'с' to "s", 'т' to "t", 'у' to "u",
        'ф' to "f", 'х' to "kh", 'ц' to "ts", 'ч' to "ch", 'ш' to "sh", 'щ' to "shch",
        'ъ' to "", 'ы' to "y", 'ь' to "", 'э' to "e", 'ю' to "yu", 'я' to "ya"
    )
    private val CYRILLIC_ISO9 = CYRILLIC_BGN + mapOf('ж' to "ž", 'ч' to "č", 'ш' to "š", 'щ' to "ŝ", 'ю' to "û", 'я' to "â")

    private val KANA_DIGRAPHS = mapOf(
        "きゃ" to "kya", "きゅ" to "kyu", "きょ" to "kyo", "しゃ" to "sha", "しゅ" to "shu", "しょ" to "sho",
        "ちゃ" to "cha", "ちゅ" to "chu", "ちょ" to "cho", "にゃ" to "nya", "にゅ" to "nyu", "にょ" to "nyo",
        "ひゃ" to "hya", "ひゅ" to "hyu", "ひょ" to "hyo", "みゃ" to "mya", "みゅ" to "myu", "みょ" to "myo",
        "りゃ" to "rya", "りゅ" to "ryu", "りょ" to "ryo", "ぎゃ" to "gya", "ぎゅ" to "gyu", "ぎょ" to "gyo",
        "じゃ" to "ja", "じゅ" to "ju", "じょ" to "jo", "びゃ" to "bya", "びゅ" to "byu", "びょ" to "byo",
        "ぴゃ" to "pya", "ぴゅ" to "pyu", "ぴょ" to "pyo",
        "キャ" to "kya", "キュ" to "kyu", "キョ" to "kyo", "シャ" to "sha", "シュ" to "shu", "ショ" to "sho",
        "チャ" to "cha", "チュ" to "chu", "チョ" to "cho", "ニャ" to "nya", "ニュ" to "nyu", "ニョ" to "nyo",
        "ジャ" to "ja", "ジュ" to "ju", "ジョ" to "jo"
    )

    private val KANA_MAP = mapOf(
        'あ' to "a", 'い' to "i", 'う' to "u", 'え' to "e", 'お' to "o",
        'か' to "ka", 'き' to "ki", 'く' to "ku", 'け' to "ke", 'こ' to "ko",
        'さ' to "sa", 'し' to "shi", 'す' to "su", 'せ' to "se", 'そ' to "so",
        'た' to "ta", 'ち' to "chi", 'つ' to "tsu", 'て' to "te", 'と' to "to",
        'な' to "na", 'に' to "ni", 'ぬ' to "nu", 'ね' to "ne", 'の' to "no",
        'は' to "ha", 'ひ' to "hi", 'ふ' to "fu", 'へ' to "he", 'ほ' to "ho",
        'ま' to "ma", 'み' to "mi", 'む' to "mu", 'め' to "me", 'も' to "mo",
        'や' to "ya", 'ゆ' to "yu", 'よ' to "yo",
        'ら' to "ra", 'り' to "ri", 'る' to "ru", 'れ' to "re", 'ろ' to "ro",
        'わ' to "wa", 'を' to "o", 'ん' to "n",
        'が' to "ga", 'ぎ' to "gi", 'ぐ' to "gu", 'げ' to "ge", 'ご' to "go",
        'ざ' to "za", 'じ' to "ji", 'ず' to "zu", 'ぜ' to "ze", 'ぞ' to "zo",
        'だ' to "da", 'ぢ' to "ji", 'づ' to "zu", 'で' to "de", 'ど' to "do",
        'ば' to "ba", 'び' to "bi", 'ぶ' to "bu", 'べ' to "be", 'ぼ' to "bo",
        'ぱ' to "pa", 'ぴ' to "pi", 'ぷ' to "pu", 'ぺ' to "pe", 'ぽ' to "po",
        'ア' to "a", 'イ' to "i", 'ウ' to "u", 'エ' to "e", 'オ' to "o",
        'カ' to "ka", 'キ' to "ki", 'ク' to "ku", 'ケ' to "ke", 'コ' to "ko",
        'サ' to "sa", 'シ' to "shi", 'ス' to "su", 'セ' to "se", 'ソ' to "so",
        'タ' to "ta", 'チ' to "chi", 'ツ' to "tsu", 'テ' to "te", 'ト' to "to",
        'ナ' to "na", 'ニ' to "ni", 'ヌ' to "nu", 'ネ' to "ne", 'ノ' to "no",
        'ハ' to "ha", 'ヒ' to "hi", 'フ' to "fu", 'ヘ' to "he", 'ホ' to "ho",
        'マ' to "ma", 'ミ' to "mi", 'ム' to "mu", 'メ' to "me", 'モ' to "mo",
        'ヤ' to "ya", 'ユ' to "yu", 'ヨ' to "yo",
        'ラ' to "ra", 'リ' to "ri", 'ル' to "ru", 'レ' to "re", 'ロ' to "ro",
        'ワ' to "wa", 'ヲ' to "o", 'ン' to "n",
        'ガ' to "ga", 'ギ' to "gi", 'グ' to "gu", 'ゲ' to "ge", 'ゴ' to "go",
        'ザ' to "za", 'ジ' to "ji", 'ズ' to "zu", 'ゼ' to "ze", 'ゾ' to "zo",
        'ダ' to "da", 'バ' to "ba", 'ビ' to "bi", 'ブ' to "bu", 'ベ' to "be", 'ボ' to "bo",
        'パ' to "pa", 'ピ' to "pi", 'プ' to "pu", 'ペ' to "pe", 'ポ' to "po"
    )

    private fun g(casual: String, academic: String = casual) = IndicGlyph(casual, academic)

    private fun standardConsonants(base: Int, overrides: Map<Int, IndicGlyph> = emptyMap()): Map<Int, IndicGlyph> {
        val offsets = mapOf(
            0x15 to g("k"), 0x16 to g("kh"), 0x17 to g("g"), 0x18 to g("gh"), 0x19 to g("ng", "ṅ"),
            0x1A to g("ch", "c"), 0x1B to g("chh", "ch"), 0x1C to g("j"), 0x1D to g("jh"), 0x1E to g("ny", "ñ"),
            0x1F to g("t", "ṭ"), 0x20 to g("th", "ṭh"), 0x21 to g("d", "ḍ"), 0x22 to g("dh", "ḍh"), 0x23 to g("n", "ṇ"),
            0x24 to g("t"), 0x25 to g("th"), 0x26 to g("d"), 0x27 to g("dh"), 0x28 to g("n"),
            0x2A to g("p"), 0x2B to g("ph"), 0x2C to g("b"), 0x2D to g("bh"), 0x2E to g("m"),
            0x2F to g("y"), 0x30 to g("r"), 0x32 to g("l"), 0x35 to g("v"),
            0x36 to g("sh", "ś"), 0x37 to g("sh", "ṣ"), 0x38 to g("s"), 0x39 to g("h")
        )
        return offsets.mapKeys { base + it.key } + overrides
    }

    private fun standardVowels(base: Int, overrides: Map<Int, IndicGlyph> = emptyMap()): Map<Int, IndicGlyph> {
        val offsets = mapOf(
            0x05 to g("a"), 0x06 to g("aa", "ā"), 0x07 to g("i"), 0x08 to g("ee", "ī"),
            0x09 to g("u"), 0x0A to g("oo", "ū"), 0x0B to g("ri", "r̥"),
            0x0E to g("e"), 0x0F to g("e", "ē"), 0x10 to g("ai"),
            0x12 to g("o"), 0x13 to g("o", "ō"), 0x14 to g("au")
        )
        return offsets.mapKeys { base + it.key } + overrides
    }

    private fun standardMatras(base: Int, overrides: Map<Int, IndicGlyph> = emptyMap()): Map<Int, IndicGlyph> {
        val offsets = mapOf(
            0x3E to g("aa", "ā"), 0x3F to g("i"), 0x40 to g("ee", "ī"),
            0x41 to g("u"), 0x42 to g("oo", "ū"), 0x43 to g("ri", "r̥"),
            0x46 to g("e"), 0x47 to g("e", "ē"), 0x48 to g("ai"),
            0x4A to g("o"), 0x4B to g("o", "ō"), 0x4C to g("au")
        )
        return offsets.mapKeys { base + it.key } + overrides
    }

    private val DEVANAGARI_SPEC = IndicScriptSpec(
        blockStart = 0x0900,
        virama = 0x094D,
        nukta = 0x093C,
        anusvara = 0x0902,
        chandrabindu = 0x0901,
        visarga = 0x0903,
        consonants = standardConsonants(0x0900, mapOf(
            0x0929 to g("n", "ṉ"),
            0x0931 to g("r", "ṟ"),
            0x0933 to g("l", "ḷ"),
            0x0934 to g("zh", "ḻ"),
            // Precomposed nukta consonants (NFC)
            0x0958 to g("q"),
            0x0959 to g("kh", "ḵh"),
            0x095A to g("gh", "ġ"),
            0x095B to g("z"),
            0x095C to g("d", "ṛ"),
            0x095D to g("dh", "ṛh"),
            0x095E to g("f"),
            0x095F to g("y", "ẏ")
        )),
        nuktaConsonants = mapOf(
            0x0915 to g("q"),
            0x0916 to g("kh", "ḵh"),
            0x0917 to g("gh", "ġ"),
            0x091C to g("z"),
            0x0921 to g("d", "ṛ"),
            0x0922 to g("dh", "ṛh"),
            0x092B to g("f"),
            0x092F to g("y", "ẏ")
        ),
        vowels = standardVowels(0x0900, mapOf(
            0x0904 to g("a"),
            0x090D to g("e", "ê"),
            0x090F to g("e"),
            0x0911 to g("o", "ô"),
            0x0913 to g("o")
        )),
        matras = standardMatras(0x0900, mapOf(
            0x0945 to g("e", "ê"),
            0x0947 to g("e"),
            0x0949 to g("o", "ô"),
            0x094B to g("o")
        )),
        specialChars = mapOf(
            0x093D to g("", "'"),
            0x0950 to g("om", "ōṁ")
        )
    )

    private val GURMUKHI_SPEC = IndicScriptSpec(
        blockStart = 0x0A00,
        virama = 0x0A4D,
        nukta = 0x0A3C,
        anusvara = 0x0A02, // Bindi
        chandrabindu = 0x0A01, // Adak Bindi
        visarga = 0x0A03,
        addak = 0x0A71,
        tippi = 0x0A70,
        consonants = standardConsonants(0x0A00, mapOf(
            0x0A33 to g("l", "ḷ"),
            0x0A36 to g("sh", "ś"),
            0x0A59 to g("kh", "ḵh"),
            0x0A5A to g("gh", "ġ"),
            0x0A5B to g("z"),
            0x0A5C to g("d", "ṛ"),
            0x0A5E to g("f")
        )),
        nuktaConsonants = mapOf(
            0x0A16 to g("kh", "ḵh"),
            0x0A17 to g("gh", "ġ"),
            0x0A1C to g("z"),
            0x0A2B to g("f"),
            0x0A32 to g("l", "ḷ"),
            0x0A38 to g("sh", "ś")
        ),
        vowels = standardVowels(0x0A00, mapOf(
            0x0A0F to g("e"),
            0x0A13 to g("o")
        )),
        matras = standardMatras(0x0A00, mapOf(
            0x0A47 to g("e"),
            0x0A4B to g("o")
        )),
        specialChars = mapOf(
            0x0A74 to g("ik onkar", "ik ōṅkār")
        ),
        vowelBearers = setOf(0x0A72, 0x0A73)
    )

    private val GUJARATI_SPEC = IndicScriptSpec(
        blockStart = 0x0A80,
        virama = 0x0ACD,
        nukta = 0x0ABC,
        anusvara = 0x0A82,
        chandrabindu = 0x0A81,
        visarga = 0x0A83,
        consonants = standardConsonants(0x0A80, mapOf(
            0x0AB3 to g("l", "ḷ")
        )),
        vowels = standardVowels(0x0A80, mapOf(
            0x0A8D to g("e", "ê"),
            0x0A8F to g("e"),
            0x0A91 to g("o", "ô"),
            0x0A93 to g("o")
        )),
        matras = standardMatras(0x0A80, mapOf(
            0x0AC5 to g("e", "ê"),
            0x0AC7 to g("e"),
            0x0AC9 to g("o", "ô"),
            0x0ACB to g("o")
        )),
        specialChars = mapOf(
            0x0ABD to g("", "'"),
            0x0AD0 to g("om", "ōṁ")
        )
    )

    private val BENGALI_SPEC = IndicScriptSpec(
        blockStart = 0x0980,
        virama = 0x09CD,
        nukta = 0x09BC,
        anusvara = 0x0982,
        chandrabindu = 0x0981,
        visarga = 0x0983,
        casualInherent = "o",
        academicInherent = "a",
        casualAnusvara = "ng",
        consonants = standardConsonants(0x0980, mapOf(
            0x09AC to g("b"),
            0x09B7 to g("sh", "ṣ"),
            0x09DC to g("r", "ṛ"),
            0x09DD to g("rh", "ṛh"),
            0x09DF to g("y", "ẏ")
        )),
        nuktaConsonants = mapOf(
            0x09A1 to g("r", "ṛ"),
            0x09A2 to g("rh", "ṛh"),
            0x09AF to g("y", "ẏ")
        ),
        vowels = standardVowels(0x0980, mapOf(
            0x098F to g("e"),
            0x0993 to g("o")
        )),
        matras = standardMatras(0x0980, mapOf(
            0x09C7 to g("e"),
            0x09CB to g("o")
        )),
        specialChars = mapOf(
            0x09CE to g("t", "ṯ")
        )
    )

    private val ODIA_SPEC = IndicScriptSpec(
        blockStart = 0x0B00,
        virama = 0x0B4D,
        nukta = 0x0B3C,
        anusvara = 0x0B02,
        chandrabindu = 0x0B01,
        visarga = 0x0B03,
        casualInherent = "o",
        academicInherent = "a",
        consonants = standardConsonants(0x0B00, mapOf(
            0x0B33 to g("l", "ḷ"),
            0x0B5C to g("d", "ṛ"),
            0x0B5D to g("dh", "ṛh"),
            0x0B5F to g("y", "ẏ")
        )),
        nuktaConsonants = mapOf(
            0x0B21 to g("d", "ṛ"),
            0x0B22 to g("dh", "ṛh"),
            0x0B2F to g("y", "ẏ")
        ),
        vowels = standardVowels(0x0B00, mapOf(
            0x0B0F to g("e"),
            0x0B13 to g("o")
        )),
        matras = standardMatras(0x0B00, mapOf(
            0x0B47 to g("e"),
            0x0B4B to g("o")
        ))
    )

    private val TAMIL_SPEC = IndicScriptSpec(
        blockStart = 0x0B80,
        virama = 0x0BCD,
        nukta = null,
        anusvara = 0x0B82,
        chandrabindu = null,
        visarga = 0x0B83,
        supportsSchwaDeletion = false,
        consonants = standardConsonants(0x0B80, mapOf(
            0x0BA9 to g("n", "ṉ"),
            0x0BB1 to g("r", "ṟ"),
            0x0BB3 to g("l", "ḷ"),
            0x0BB4 to g("zh", "ḻ")
        )),
        vowels = standardVowels(0x0B80),
        matras = standardMatras(0x0B80),
        specialChars = mapOf(
            0x0B83 to g("k", "ḵ")
        )
    )

    private val TELUGU_SPEC = IndicScriptSpec(
        blockStart = 0x0C00,
        virama = 0x0C4D,
        nukta = null,
        anusvara = 0x0C02,
        chandrabindu = 0x0C01,
        visarga = 0x0C03,
        supportsSchwaDeletion = false,
        consonants = standardConsonants(0x0C00, mapOf(
            0x0C31 to g("r", "ṟ"),
            0x0C33 to g("l", "ḷ"),
            0x0C34 to g("zh", "ḻ")
        )),
        vowels = standardVowels(0x0C00),
        matras = standardMatras(0x0C00)
    )

    private val KANNADA_SPEC = IndicScriptSpec(
        blockStart = 0x0C80,
        virama = 0x0CCD,
        nukta = 0x0CBC,
        anusvara = 0x0C82,
        chandrabindu = 0x0C81,
        visarga = 0x0C83,
        supportsSchwaDeletion = false,
        consonants = standardConsonants(0x0C80, mapOf(
            0x0CB1 to g("r", "ṟ"),
            0x0CB3 to g("l", "ḷ"),
            0x0CDE to g("f")
        )),
        vowels = standardVowels(0x0C80),
        matras = standardMatras(0x0C80)
    )

    private val MALAYALAM_SPEC = IndicScriptSpec(
        blockStart = 0x0D00,
        virama = 0x0D4D,
        nukta = null,
        anusvara = 0x0D02,
        chandrabindu = 0x0D01,
        visarga = 0x0D03,
        supportsSchwaDeletion = false,
        consonants = standardConsonants(0x0D00, mapOf(
            0x0D29 to g("n", "ṉ"),
            0x0D31 to g("r", "ṟ"),
            0x0D33 to g("l", "ḷ"),
            0x0D34 to g("zh", "ḻ"),
            0x0D3A to g("t", "ṯ")
        )),
        vowels = standardVowels(0x0D00),
        matras = standardMatras(0x0D00),
        specialChars = mapOf(
            0x0D7A to g("n", "ṇ"),
            0x0D7B to g("n", "ṉ"),
            0x0D7C to g("r"),
            0x0D7D to g("l"),
            0x0D7E to g("l", "ḷ"),
            0x0D7F to g("k")
        )
    )

    private val URDU_ASPIRABLE = setOf('ب', 'پ', 'ت', 'ٹ', 'ج', 'چ', 'د', 'ڈ', 'ک', 'گ')
    private val URDU_CONSONANTS = mapOf(
        'ب' to "b", 'پ' to "p", 'ت' to "t", 'ٹ' to "t", 'ث' to "s",
        'ج' to "j", 'چ' to "ch", 'خ' to "kh", 'د' to "d", 'ڈ' to "d",
        'ذ' to "z", 'ر' to "r", 'ڑ' to "r", 'ز' to "z", 'ژ' to "zh",
        'س' to "s", 'ش' to "sh", 'ص' to "s", 'ض' to "z", 'ط' to "t",
        'ظ' to "z", 'غ' to "gh", 'ف' to "f", 'ق' to "q", 'ک' to "k",
        'گ' to "g", 'ل' to "l", 'م' to "m", 'ن' to "n", 'ت' to "t",
        'ة' to "t"
    )
    private val URDU_ACADEMIC = mapOf(
        'ٹ' to "ṭ", 'ث' to "s̱", 'خ' to "ḵh", 'ڈ' to "ḍ", 'ذ' to "ẕ",
        'ڑ' to "ṛ", 'ژ' to "zh", 'ص' to "ṣ", 'ض' to "ẓ", 'ط' to "t̤",
        'ظ' to "z̤", 'غ' to "ġ"
    )
}

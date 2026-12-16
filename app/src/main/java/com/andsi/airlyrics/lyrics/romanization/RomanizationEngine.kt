package com.andsi.airlyrics.lyrics.romanization

import android.util.LruCache
import java.security.MessageDigest

enum class RomanizationScript { LATIN, JAPANESE, KOREAN, CHINESE, DEVANAGARI, GUJARATI, CYRILLIC, OTHER }
enum class IndicStyle { CASUAL, ACADEMIC }
enum class RussianStyle { SIMPLIFIED, ISO9 }
enum class CapitalizationMode { AS_SOURCE, SENTENCE, LOWER, UPPER, TITLE }

data class RomanizationOptions(
    val indicStyle: IndicStyle = IndicStyle.CASUAL,
    val russianStyle: RussianStyle = RussianStyle.SIMPLIFIED,
    val diacritics: Boolean = true,
    val capitalization: CapitalizationMode = CapitalizationMode.AS_SOURCE,
    val japaneseParticlesAsPronounced: Boolean = true,
    val languageHint: String? = null
)

data class RomanizationResult(
    val text: String,
    val script: RomanizationScript,
    val approximate: Boolean = false
)

object RomanizationEngine {
    private val cache = LruCache<String, RomanizationResult>(512)

    fun detectScript(text: String, languageHint: String? = null): RomanizationScript {
        var hasKana = false
        var hasHan = false
        var hasHangul = false
        var hasDevanagari = false
        var hasGujarati = false
        var hasCyrillic = false

        for (ch in text) {
            when (ch.code) {
                in 0x3040..0x30FF -> hasKana = true
                in 0x4E00..0x9FFF, in 0x3400..0x4DBF -> hasHan = true
                in 0xAC00..0xD7AF, in 0x1100..0x11FF -> hasHangul = true
                in 0x0900..0x097F -> hasDevanagari = true
                in 0x0A80..0x0AFF -> hasGujarati = true
                in 0x0400..0x04FF -> hasCyrillic = true
            }
        }
        return when {
            hasKana -> RomanizationScript.JAPANESE
            hasHangul -> RomanizationScript.KOREAN
            hasHan -> if (languageHint?.startsWith("ja") == true) RomanizationScript.JAPANESE else RomanizationScript.CHINESE
            hasDevanagari -> RomanizationScript.DEVANAGARI
            hasGujarati -> RomanizationScript.GUJARATI
            hasCyrillic -> RomanizationScript.CYRILLIC
            text.any { it.code > 127 && Character.isLetter(it) } -> RomanizationScript.OTHER
            else -> RomanizationScript.LATIN
        }
    }

    fun romanize(text: String, options: RomanizationOptions = RomanizationOptions()): RomanizationResult {
        if (text.isBlank()) return RomanizationResult(text, RomanizationScript.LATIN)
        val script = detectScript(text, options.languageHint)
        if (script == RomanizationScript.LATIN || script == RomanizationScript.OTHER) {
            return RomanizationResult(text, script)
        }
        val key = sha256("$text|${options.hashCode()}|$script")
        cache.get(key)?.let { return it }

        val raw = when (script) {
            RomanizationScript.KOREAN -> romanizeKorean(text)
            RomanizationScript.JAPANESE -> romanizeJapanese(text, options.japaneseParticlesAsPronounced)
            RomanizationScript.CYRILLIC -> romanizeCyrillic(text, options.russianStyle)
            RomanizationScript.DEVANAGARI -> romanizeDevanagari(text, options.indicStyle)
            RomanizationScript.GUJARATI -> romanizeGujarati(text, options.indicStyle)
            RomanizationScript.CHINESE -> romanizeChineseFallback(text)
            else -> text
        }
        val formatted = applyCapitalization(raw, options.capitalization)
        val approx = script == RomanizationScript.CHINESE || script == RomanizationScript.JAPANESE && text.any { it.code in 0x4E00..0x9FFF }
        return RomanizationResult(formatted, script, approximate = approx).also { cache.put(key, it) }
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

    private fun romanizeDevanagari(text: String, style: IndicStyle): String =
        romanizeIndic(text, 0x0900, DEVANAGARI_CONSONANTS, DEVANAGARI_VOWELS, DEVANAGARI_MATRAS, style)

    private fun romanizeGujarati(text: String, style: IndicStyle): String =
        romanizeIndic(text, 0x0A80, GUJARATI_CONSONANTS, GUJARATI_VOWELS, GUJARATI_MATRAS, style)

    private fun romanizeIndic(
        text: String,
        blockStart: Int,
        consonants: Map<Int, String>,
        vowels: Map<Int, String>,
        matras: Map<Int, String>,
        style: IndicStyle
    ): String {
        val virama = blockStart + 0x4D
        val anusvara = blockStart + 0x02
        val chandrabindu = blockStart + 0x01
        val visarga = blockStart + 0x03
        val nukta = blockStart + 0x3C

        val sb = StringBuilder(text.length * 2)
        var i = 0
        while (i < text.length) {
            val code = text[i].code
            val cons = consonants[code]
            if (cons != null) {
                var c = cons
                var j = i + 1
                if (text.getOrNull(j)?.code == nukta) {
                    c = NUKTA_MAP[c] ?: c
                    j++
                }
                val nextCode = text.getOrNull(j)?.code
                when {
                    nextCode == virama -> {
                        sb.append(c)
                        i = j + 1
                    }
                    nextCode != null && matras.containsKey(nextCode) -> {
                        sb.append(c).append(matras[nextCode])
                        i = j + 1
                    }
                    else -> {
                        // Schwa deletion: omit inherent 'a' at word-final position
                        val isWordEnd = nextCode == null || !Character.isLetter(text[j])
                        sb.append(c)
                        if (!isWordEnd) sb.append('a')
                        i = j
                    }
                }
                continue
            }
            when (code) {
                in vowels -> sb.append(vowels[code])
                anusvara, chandrabindu -> sb.append(if (style == IndicStyle.ACADEMIC) "ṃ" else "n")
                visarga -> sb.append("h")
                else -> sb.append(text[i])
            }
            i++
        }
        return sb.toString()
    }

    private fun romanizeChineseFallback(text: String): String = text

    private fun applyCapitalization(text: String, mode: CapitalizationMode): String = when (mode) {
        CapitalizationMode.AS_SOURCE -> text
        CapitalizationMode.LOWER -> text.lowercase()
        CapitalizationMode.UPPER -> text.uppercase()
        CapitalizationMode.SENTENCE -> text.replaceFirstChar { it.uppercase() }
        CapitalizationMode.TITLE -> text.split(" ").joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
    }

    private fun sha256(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)

    private val NUKTA_MAP = mapOf("k" to "q", "kh" to "kh", "g" to "gh", "j" to "z", "ph" to "f", "d" to "r", "dh" to "rh")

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

    private val DEVANAGARI_VOWELS = mapOf(
        0x0905 to "a", 0x0906 to "aa", 0x0907 to "i", 0x0908 to "ee", 0x0909 to "u", 0x090A to "oo",
        0x090B to "ri", 0x090F to "e", 0x0910 to "ai", 0x0913 to "o", 0x0914 to "au"
    )
    private val DEVANAGARI_MATRAS = mapOf(
        0x093E to "aa", 0x093F to "i", 0x0940 to "ee", 0x0941 to "u", 0x0942 to "oo",
        0x0943 to "ri", 0x0947 to "e", 0x0948 to "ai", 0x094B to "o", 0x094C to "au"
    )
    private val DEVANAGARI_CONSONANTS = mapOf(
        0x0915 to "k", 0x0916 to "kh", 0x0917 to "g", 0x0918 to "gh", 0x0919 to "ng",
        0x091A to "ch", 0x091B to "chh", 0x091C to "j", 0x091D to "jh", 0x091E to "ny",
        0x091F to "t", 0x0920 to "th", 0x0921 to "d", 0x0922 to "dh", 0x0923 to "n",
        0x0924 to "t", 0x0925 to "th", 0x0926 to "d", 0x0927 to "dh", 0x0928 to "n",
        0x092A to "p", 0x092B to "ph", 0x092C to "b", 0x092D to "bh", 0x092E to "m",
        0x092F to "y", 0x0930 to "r", 0x0932 to "l", 0x0935 to "v",
        0x0936 to "sh", 0x0937 to "sh", 0x0938 to "s", 0x0939 to "h"
    )

    private val GUJARATI_VOWELS = mapOf(
        0x0A85 to "a", 0x0A86 to "aa", 0x0A87 to "i", 0x0A88 to "ee", 0x0A89 to "u", 0x0A8A to "oo",
        0x0A8B to "ri", 0x0A8F to "e", 0x0A90 to "ai", 0x0A93 to "o", 0x0A94 to "au"
    )
    private val GUJARATI_MATRAS = mapOf(
        0x0ABE to "aa", 0x0ABF to "i", 0x0AC0 to "ee", 0x0AC1 to "u", 0x0AC2 to "oo",
        0x0AC3 to "ri", 0x0AC7 to "e", 0x0AC8 to "ai", 0x0ACB to "o", 0x0ACC to "au"
    )
    private val GUJARATI_CONSONANTS = mapOf(
        0x0A95 to "k", 0x0A96 to "kh", 0x0A97 to "g", 0x0A98 to "gh", 0x0A99 to "ng",
        0x0A9A to "ch", 0x0A9B to "chh", 0x0A9C to "j", 0x0A9D to "jh", 0x0A9E to "ny",
        0x0A9F to "t", 0x0AA0 to "th", 0x0AA1 to "d", 0x0AA2 to "dh", 0x0AA3 to "n",
        0x0AA4 to "t", 0x0AA5 to "th", 0x0AA6 to "d", 0x0AA7 to "dh", 0x0AA8 to "n",
        0x0AAA to "p", 0x0AAB to "ph", 0x0AAC to "b", 0x0AAD to "bh", 0x0AAE to "m",
        0x0AAF to "y", 0x0AB0 to "r", 0x0AB2 to "l", 0x0AB5 to "v",
        0x0AB6 to "sh", 0x0AB7 to "sh", 0x0AB8 to "s", 0x0AB9 to "h"
    )
}

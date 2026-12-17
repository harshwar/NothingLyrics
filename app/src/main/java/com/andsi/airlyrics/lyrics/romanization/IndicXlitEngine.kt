package com.andsi.airlyrics.lyrics.romanization

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.content.SharedPreferences
import android.util.LruCache
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.text.Normalizer

/**
 * On-device AI4Bharat IndicXlit (Indic -> Latin) neural transliteration engine
 * powered by int8-quantized ONNX encoder/decoder bundled in assets/indicxlit/.
 */
object IndicXlitEngine {
    private const val ASSET_DIR = "indicxlit"
    private const val ENCODER_ASSET = "$ASSET_DIR/indicxlit-latin-encoder.int8.onnx"
    private const val DECODER_ASSET = "$ASSET_DIR/indicxlit-latin-decoder.int8.onnx"
    private const val VOCAB_ASSET = "$ASSET_DIR/indicxlit-latin-vocab.txt"
    private const val CACHE_PREFS = "indicxlit_word_cache"

    private const val BOS_ID = 0L
    private const val EOS_ID = 2L
    private const val UNK_ID = 3L
    private const val MAX_DECODE_STEPS = 48

    private val lock = Any()
    @Volatile private var initialized = false
    @Volatile private var initFailed = false

    private var ortEnv: OrtEnvironment? = null
    private var encoderSession: OrtSession? = null
    private var decoderSession: OrtSession? = null
    private var srcVocab: Map<String, Long> = emptyMap()
    private var tgtVocab: List<String> = emptyList()
    private var diskCache: SharedPreferences? = null
    private val memoryCache = LruCache<String, String>(2048)

    fun isReady(): Boolean = initialized && !initFailed

    fun init(context: Context) {
        if (initialized || initFailed) return
        synchronized(lock) {
            if (initialized || initFailed) return
            runCatching {
                val appCtx = context.applicationContext
                diskCache = appCtx.getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE)
                loadVocab(appCtx)

                val cacheDir = File(appCtx.filesDir, "indicxlit_models").apply { mkdirs() }
                val encFile = ensureAssetCopied(appCtx, ENCODER_ASSET, File(cacheDir, "encoder.int8.onnx"))
                val decFile = ensureAssetCopied(appCtx, DECODER_ASSET, File(cacheDir, "decoder.int8.onnx"))

                val env = OrtEnvironment.getEnvironment()
                val opts = OrtSession.SessionOptions().apply {
                    setIntraOpNumThreads(2)
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                }
                ortEnv = env
                encoderSession = env.createSession(encFile.absolutePath, opts)
                decoderSession = env.createSession(decFile.absolutePath, opts)
                initialized = true
            }.onFailure {
                initFailed = true
            }
        }
    }

    private fun ensureAssetCopied(context: Context, assetPath: String, dest: File): File {
        val assetLen = runCatching { context.assets.openFd(assetPath).length }.getOrDefault(-1L)
        if (dest.isFile && (assetLen <= 0L || dest.length() == assetLen)) {
            return dest
        }
        context.assets.open(assetPath).use { input ->
            dest.outputStream().use { output ->
                input.copyTo(output)
            }
        }
        return dest
    }

    private fun loadVocab(context: Context) {
        val src = HashMap<String, Long>(900)
        val tgt = ArrayList<String>(64)
        var srcIdx = 0L
        context.assets.open(VOCAB_ASSET).bufferedReader(Charsets.UTF_8).useLines { lines ->
            for (line in lines) {
                val tab = line.indexOf('\t')
                if (tab <= 0) continue
                val kind = line.substring(0, tab)
                val sym = line.substring(tab + 1)
                if (kind == "s") {
                    src[sym] = srcIdx++
                } else if (kind == "t") {
                    tgt.add(sym)
                }
            }
        }
        srcVocab = src
        tgtVocab = tgt
    }

    fun langTagFor(script: RomanizationScript, languageHint: String?): String? = when (script) {
        RomanizationScript.DEVANAGARI -> when (languageHint?.lowercase()) {
            "mr" -> "__mr__"
            "ne" -> "__ne__"
            "sa" -> "__sa__"
            else -> "__hi__"
        }
        RomanizationScript.GURMUKHI -> "__pa__"
        RomanizationScript.GUJARATI -> "__gu__"
        RomanizationScript.BENGALI -> "__bn__"
        RomanizationScript.TAMIL -> "__ta__"
        RomanizationScript.TELUGU -> "__te__"
        RomanizationScript.KANNADA -> "__kn__"
        RomanizationScript.MALAYALAM -> "__ml__"
        RomanizationScript.ODIA -> "__or__"
        RomanizationScript.URDU -> "__ur__"
        else -> null
    }

    fun transliterateLine(
        line: String,
        script: RomanizationScript,
        languageHint: String? = null
    ): String? {
        if (!isReady() || line.isBlank()) return null
        val tag = langTagFor(script, languageHint) ?: return null

        val out = StringBuilder(line.length * 2)
        val wordBuf = StringBuilder()

        fun flushWord() {
            if (wordBuf.isEmpty()) return
            val rawWord = wordBuf.toString()
            wordBuf.setLength(0)
            val cleanWord = Normalizer.normalize(rawWord, Normalizer.Form.NFC)
                .replace("\u200C", "")
                .replace("\u200D", "")
            val hasTargetScript = cleanWord.any { it.code > 127 && Character.isLetter(it) }
            if (!hasTargetScript) {
                out.append(rawWord)
                return
            }
            val transliterated = transliterateWord(cleanWord, tag)
            out.append(transliterated ?: rawWord)
        }

        for (ch in line) {
            if (ch.isWhitespace() || isPunctuation(ch)) {
                flushWord()
                out.append(ch)
            } else {
                wordBuf.append(ch)
            }
        }
        flushWord()
        return out.toString()
    }

    private fun isPunctuation(ch: Char): Boolean {
        val type = Character.getType(ch)
        return type == Character.CONNECTOR_PUNCTUATION.toInt() ||
            type == Character.DASH_PUNCTUATION.toInt() ||
            type == Character.START_PUNCTUATION.toInt() ||
            type == Character.END_PUNCTUATION.toInt() ||
            type == Character.INITIAL_QUOTE_PUNCTUATION.toInt() ||
            type == Character.FINAL_QUOTE_PUNCTUATION.toInt() ||
            type == Character.OTHER_PUNCTUATION.toInt() ||
            ch == '\'' || ch == '"' || ch == ',' || ch == '.' || ch == '!' || ch == '?' || ch == '।' || ch == '॥'
    }

    fun transliterateWord(word: String, langTag: String): String? {
        if (!isReady() || word.isBlank()) return null
        val cacheKey = "$langTag|$word"
        memoryCache.get(cacheKey)?.let { return it }
        diskCache?.getString(cacheKey, null)?.let { cached ->
            memoryCache.put(cacheKey, cached)
            return cached
        }

        val env = ortEnv ?: return null
        val enc = encoderSession ?: return null
        val dec = decoderSession ?: return null

        val result = runCatching {
            val tagId = srcVocab[langTag] ?: return@runCatching null
            val tokenIds = ArrayList<Long>(word.length + 2)
            tokenIds.add(tagId)
            for (ch in word) {
                tokenIds.add(srcVocab[ch.toString()] ?: UNK_ID)
            }
            tokenIds.add(EOS_ID)

            val srcLen = tokenIds.size.toLong()
            val srcArr = LongArray(tokenIds.size) { tokenIds[it] }
            val srcTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(srcArr), longArrayOf(1L, srcLen))

            val encOutputs = enc.run(mapOf("src" to srcTensor))
            srcTensor.close()

            val crossK = encOutputs.get("cross_k").get() as OnnxTensor
            val crossV = encOutputs.get("cross_v").get() as OnnxTensor

            var selfK = OnnxTensor.createTensor(env, FloatBuffer.allocate(0), longArrayOf(6L, 1L, 4L, 0L, 64L))
            var selfV = OnnxTensor.createTensor(env, FloatBuffer.allocate(0), longArrayOf(6L, 1L, 4L, 0L, 64L))
            var curToken = EOS_ID // Fairseq decoder starts with </s> (id=2)

            val maxSteps = (word.length * 2 + 6).coerceIn(8, MAX_DECODE_STEPS)
            val decoded = StringBuilder(word.length * 2)
            try {
                for (step in 0 until maxSteps) {
                    val tokenTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(curToken)), longArrayOf(1L, 1L))
                    val posTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(step.toLong())), longArrayOf(1L))

                    val decInputs = mapOf(
                        "token" to tokenTensor,
                        "pos" to posTensor,
                        "self_k" to selfK,
                        "self_v" to selfV,
                        "cross_k" to crossK,
                        "cross_v" to crossV
                    )
                    val decOut = dec.run(decInputs)
                    tokenTensor.close()
                    posTensor.close()

                    val logpTensor = decOut.get("logp").get() as OnnxTensor
                    val logp = logpTensor.floatBuffer
                    var bestId = 2
                    var bestScore = Float.NEGATIVE_INFINITY
                    val vocabSize = logp.remaining()
                    for (i in 0 until vocabSize) {
                        val score = logp.get()
                        if (i == EOS_ID.toInt() && step == 0) continue
                        val sym = tgtVocab.getOrNull(i)
                        val isAllowed = i == EOS_ID.toInt() || (sym != null && sym.length == 1 && sym[0] in 'a'..'z')
                        if (isAllowed && score > bestScore) {
                            bestScore = score
                            bestId = i
                        }
                    }

                    val nextK = decOut.get("new_k").get() as OnnxTensor
                    val nextV = decOut.get("new_v").get() as OnnxTensor
                    selfK.close()
                    selfV.close()
                    // Copy out new_k/new_v before closing decOut
                    val kBuf = nextK.floatBuffer
                    val kShape = nextK.info.shape
                    val kCopy = FloatArray(kBuf.remaining()).also { kBuf.get(it) }
                    val vBuf = nextV.floatBuffer
                    val vShape = nextV.info.shape
                    val vCopy = FloatArray(vBuf.remaining()).also { vBuf.get(it) }
                    decOut.close()

                    selfK = OnnxTensor.createTensor(env, FloatBuffer.wrap(kCopy), kShape)
                    selfV = OnnxTensor.createTensor(env, FloatBuffer.wrap(vCopy), vShape)

                    if (bestId.toLong() == EOS_ID || bestId.toLong() == BOS_ID) break
                    val sym = tgtVocab.getOrNull(bestId)
                    if (sym != null && sym != "<pad>" && sym != "<unk>" && sym != "<s>" && sym != "</s>") {
                        decoded.append(sym)
                    }
                    curToken = bestId.toLong()
                }
            } finally {
                selfK.close()
                selfV.close()
                encOutputs.close()
            }
            decoded.toString().takeIf { it.isNotBlank() }
        }.getOrNull()

        if (result != null) {
            memoryCache.put(cacheKey, result)
            diskCache?.edit()?.putString(cacheKey, result)?.apply()
        }
        return result
    }
}

package com.andsi.airlyrics.lyrics.romanization

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.content.SharedPreferences
import android.util.LruCache
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.security.MessageDigest
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap

/**
 * On-device AI4Bharat IndicXlit (Indic -> Latin) neural transliteration engine
 * with on-demand int8 ONNX model download (SHA-256 verified), OTA short-word overrides,
 * and zero-jank main-thread cache-only fast path.
 */
object IndicXlitEngine {
    private const val MODEL_DIR = "indicxlit_models"
    private const val ENCODER_FILE = "indicxlit-latin-encoder.int8.onnx"
    private const val DECODER_FILE = "indicxlit-latin-decoder.int8.onnx"
    private const val VOCAB_FILE = "indicxlit-latin-vocab.txt"
    private const val CACHE_PREFS = "indicxlit_word_cache"

    private const val BASE_HF_URL = "https://huggingface.co/wasi-master/indicxlit-onnx/resolve/main"
    private const val ENCODER_SHA256 = "a6f8a8642a3fe05c4619500e5f7aada2d691ba7b91be94d5d6c0902e95bd81c2"
    private const val DECODER_SHA256 = "2a4d5c65bb619397ed3e807d94afcdb7826ff0d42171d6ea1a694792a9cf7f57"
    private const val VOCAB_SHA256 = "23ff975af338afc2a6223a53f3e1261eefa4dd3438342aee00a5a76b41f2dea7"

    private const val BOS_ID = 0L
    private const val EOS_ID = 2L
    private const val UNK_ID = 3L
    private const val MAX_DECODE_STEPS = 40

    private val lock = Any()
    private val inferenceLock = Any()
    @Volatile private var initialized = false
    @Volatile private var initFailed = false

    private var ortEnv: OrtEnvironment? = null
    private var encoderSession: OrtSession? = null
    private var decoderSession: OrtSession? = null
    private var srcVocab: Map<String, Long> = emptyMap()
    private var tgtVocab: List<String> = emptyList()
    private var diskCache: SharedPreferences? = null
    private val memoryCache = LruCache<String, String>(2048)
    private val pendingDiskWrites = ConcurrentHashMap<String, String>()

    // Built-in + OTA short-word overrides where neural models often misspell common lyric words
    private val defaultOverrides = mapOf(
        "की" to "ki", "कब" to "kab", "मैं" to "main", "हैं" to "hain", "है" to "hai",
        "तू" to "tu", "तो" to "to", "को" to "ko", "से" to "se", "में" to "mein",
        "पर" to "par", "के" to "ke", "का" to "ka", "ने" to "ne", "ही" to "hi",
        "भी" to "bhi", "नहीं" to "nahi", "और" to "aur", "ये" to "ye", "वो" to "wo",
        "क्या" to "kya", "जो" to "jo", "जब" to "jab", "तब" to "tab", "अब" to "ab",
        "हम" to "hum", "तुम" to "tum", "दिल" to "dil", "प्यार" to "pyaar", "इश्क़" to "ishq"
    )
    @Volatile private var otaOverrides: Map<String, String> = emptyMap()

    fun isReady(): Boolean = initialized && !initFailed

    fun areModelsDownloaded(context: Context): Boolean {
        val dir = File(context.applicationContext.filesDir, MODEL_DIR)
        return File(dir, ENCODER_FILE).length() > 1_000_000L &&
            File(dir, DECODER_FILE).length() > 1_000_000L &&
            File(dir, VOCAB_FILE).length() > 1_000L
    }

    fun modelStatusLabel(context: Context): String {
        if (isReady()) return "READY (13 MB)"
        if (areModelsDownloaded(context)) return "DOWNLOADED"
        return "NOT DOWNLOADED"
    }

    fun setOtaOverrides(overrides: Map<String, String>) {
        otaOverrides = overrides
        memoryCache.evictAll()
    }

    fun init(context: Context) {
        if (initialized) return
        synchronized(lock) {
            if (initialized) return
            val appCtx = context.applicationContext
            diskCache = appCtx.getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE)
            if (!areModelsDownloaded(appCtx)) {
                initFailed = false
                return
            }
            runCatching {
                val dir = File(appCtx.filesDir, MODEL_DIR)
                loadVocab(File(dir, VOCAB_FILE))
                val env = OrtEnvironment.getEnvironment()
                ortEnv = env
                OrtSession.SessionOptions().apply {
                    setIntraOpNumThreads(2)
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                }.use { opts ->
                    encoderSession = env.createSession(File(dir, ENCODER_FILE).absolutePath, opts)
                    decoderSession = env.createSession(File(dir, DECODER_FILE).absolutePath, opts)
                }
                initFailed = false
                initialized = true
            }.onFailure {
                runCatching { encoderSession?.close() }
                runCatching { decoderSession?.close() }
                encoderSession = null
                decoderSession = null
                initFailed = true
            }
        }
    }

    fun downloadModels(context: Context, onProgress: (Int) -> Unit): Result<Unit> = runCatching {
        val appCtx = context.applicationContext
        val dir = File(appCtx.filesDir, MODEL_DIR).apply { mkdirs() }
        val files = listOf(
            Triple(VOCAB_FILE, "$BASE_HF_URL/$VOCAB_FILE", VOCAB_SHA256),
            Triple(ENCODER_FILE, "$BASE_HF_URL/$ENCODER_FILE", ENCODER_SHA256),
            Triple(DECODER_FILE, "$BASE_HF_URL/$DECODER_FILE", DECODER_SHA256)
        )
        val totalEstimatedBytes = 5243L + 6_842_820L + 6_107_507L
        var downloadedSoFar = 0L

        for ((name, url, expectedSha) in files) {
            val target = File(dir, name)
            if (target.isFile && sha256(target).equals(expectedSha, ignoreCase = true)) {
                downloadedSoFar += target.length()
                onProgress(((downloadedSoFar * 100L) / totalEstimatedBytes).toInt().coerceIn(0, 100))
                continue
            }
            val tmp = File(dir, "$name.tmp")
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
            }
            try {
                if (conn.responseCode !in 200..299) {
                    error("HTTP ${conn.responseCode} downloading $name")
                }
                conn.inputStream.use { input ->
                    tmp.outputStream().use { output ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                            downloadedSoFar += n
                            onProgress(((downloadedSoFar * 100L) / totalEstimatedBytes).toInt().coerceIn(0, 99))
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
            val actualSha = sha256(tmp)
            if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                tmp.delete()
                error("SHA-256 mismatch for $name")
            }
            if (target.exists()) target.delete()
            check(tmp.renameTo(target)) { "Failed to move $name" }
        }
        onProgress(100)
        synchronized(lock) {
            initialized = false
            initFailed = false
        }
        init(appCtx)
    }

    fun deleteModels(context: Context) {
        synchronized(lock) {
            runCatching { encoderSession?.close() }
            runCatching { decoderSession?.close() }
            encoderSession = null
            decoderSession = null
            initialized = false
            initFailed = false
            File(context.applicationContext.filesDir, MODEL_DIR).deleteRecursively()
        }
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

    private fun loadVocab(vocabFile: File) {
        val src = HashMap<String, Long>(900)
        val tgt = ArrayList<String>(64)
        var srcIdx = 0L
        vocabFile.bufferedReader(Charsets.UTF_8).useLines { lines ->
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
        languageHint: String? = null,
        allowInference: Boolean = true
    ): String? {
        if (!isReady() || line.isBlank()) return null
        val tag = langTagFor(script, languageHint) ?: return null

        val out = StringBuilder(line.length * 2)
        val wordBuf = StringBuilder()
        var missingCache = false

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
            val transliterated = transliterateWord(cleanWord, tag, allowInference)
            if (transliterated == null) {
                missingCache = true
                out.append(rawWord)
            } else {
                out.append(transliterated)
            }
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
        // If cache-only mode missed any word, return null so caller falls back cleanly to rule-based
        return if (!allowInference && missingCache) null else out.toString()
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

    fun transliterateWord(word: String, langTag: String, allowInference: Boolean = true): String? {
        if (word.isBlank()) return null
        otaOverrides[word]?.let { return it }
        defaultOverrides[word]?.let { return it }
        if (!isReady()) return null

        val cacheKey = "$langTag|$word"
        memoryCache.get(cacheKey)?.let { return it }
        diskCache?.getString(cacheKey, null)?.let { cached ->
            memoryCache.put(cacheKey, cached)
            return cached
        }
        if (!allowInference) return null

        val result = synchronized(lock) {
            val env = ortEnv ?: return@synchronized null
            val enc = encoderSession ?: return@synchronized null
            val dec = decoderSession ?: return@synchronized null
            runCatching {
                val tagId = srcVocab[langTag] ?: return@runCatching null
                val tokenIds = ArrayList<Long>(word.length + 2)
                tokenIds.add(tagId)
                for (ch in word) {
                    tokenIds.add(srcVocab[ch.toString()] ?: UNK_ID)
                }
                tokenIds.add(EOS_ID)

                val srcLen = tokenIds.size.toLong()
                val srcArr = LongArray(tokenIds.size) { tokenIds[it] }
                val encOutputs = OnnxTensor.createTensor(env, LongBuffer.wrap(srcArr), longArrayOf(1L, srcLen)).use { srcTensor ->
                    enc.run(mapOf("src" to srcTensor))
                }

                val crossK = encOutputs.get("cross_k").get() as OnnxTensor
                val crossV = encOutputs.get("cross_v").get() as OnnxTensor

                var selfK = OnnxTensor.createTensor(env, FloatBuffer.allocate(0), longArrayOf(6L, 1L, 4L, 0L, 64L))
                var selfV = OnnxTensor.createTensor(env, FloatBuffer.allocate(0), longArrayOf(6L, 1L, 4L, 0L, 64L))
                var curToken = EOS_ID

                val maxSteps = (word.length * 2 + 4).coerceIn(8, MAX_DECODE_STEPS)
                val decoded = StringBuilder(word.length * 2)
                try {
                    for (step in 0 until maxSteps) {
                        var tokenTensor: OnnxTensor? = null
                        var posTensor: OnnxTensor? = null
                        var decOut: OrtSession.Result? = null
                        var bestId = 2
                        try {
                            tokenTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(curToken)), longArrayOf(1L, 1L))
                            posTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(step.toLong())), longArrayOf(1L))

                            val decInputs = mapOf(
                                "token" to tokenTensor,
                                "pos" to posTensor,
                                "self_k" to selfK,
                                "self_v" to selfV,
                                "cross_k" to crossK,
                                "cross_v" to crossV
                            )
                            decOut = dec.run(decInputs)

                            val logpTensor = decOut.get("logp").get() as OnnxTensor
                            val logp = logpTensor.floatBuffer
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
                            val kBuf = nextK.floatBuffer
                            val kShape = nextK.info.shape
                            val kCopy = FloatArray(kBuf.remaining()).also { kBuf.get(it) }
                            val vBuf = nextV.floatBuffer
                            val vShape = nextV.info.shape
                            val vCopy = FloatArray(vBuf.remaining()).also { vBuf.get(it) }

                            selfK.close()
                            selfV.close()
                            selfK = OnnxTensor.createTensor(env, FloatBuffer.wrap(kCopy), kShape)
                            selfV = OnnxTensor.createTensor(env, FloatBuffer.wrap(vCopy), vShape)
                        } finally {
                            runCatching { tokenTensor?.close() }
                            runCatching { posTensor?.close() }
                            runCatching { decOut?.close() }
                        }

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
        }

        if (result != null) {
            memoryCache.put(cacheKey, result)
            pendingDiskWrites[cacheKey] = result
        }
        return result
    }

    fun flushCache() {
        val prefs = diskCache ?: return
        if (pendingDiskWrites.isEmpty()) return
        val snapshot = pendingDiskWrites.toMap()
        prefs.edit().apply {
            snapshot.forEach { (k, v) ->
                putString(k, v)
                pendingDiskWrites.remove(k, v)
            }
            apply()
        }
    }
}

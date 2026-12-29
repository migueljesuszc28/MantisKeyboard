package com.example.mantiskeyboard.logic.engine

import android.content.Context
import android.graphics.PointF
import android.util.LruCache
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.PriorityQueue
import kotlin.math.min

/**
 * Motor de predicción, autocorrección y decodificación de gestos de nivel profesional.
 * Orquesta los diccionarios binarios, el diccionario de usuario, el decodificador de gestos,
 * el modelo espacial BeamSearch y el autocorrector basado en confianza.
 */
class PredictionEngine(private val context: Context) {

    companion object {
        private const val CACHE_SIZE = 250
        private const val TOP_K_LIMIT = 60
        private const val LEXICAL_CANDIDATE_CAP = 80
        private const val FUZZY_MAX_CANDIDATES = 400
        private const val MIN_LEARN_COUNT = 2
        private const val PREFS_ENGINE_META = "mantis_engine_meta"
        private const val KEY_LAST_PURGED_LANGS = "last_purged_langs"

        private val fuzzyRowPool = ThreadLocal.withInitial { Array(32) { DoubleArray(32) } }
        private val distanceDpPool = ThreadLocal.withInitial { Array(32) { DoubleArray(32) } }

        // Pesos de scoring
        private const val USER_WORD_BOOST = 1.65
        private const val NON_EMAIL_FIELD_EMAIL_SCORE_FACTOR = 0.55
        private const val EXACT_PREFIX_BOOST = 1.0
        private const val EXACT_MATCH_BOOST = 10.0
        private const val ACCENT_MATCH_BOOST = 10.0
        private const val LEARNED_WORD_BOOST_STEP = 0.05
        private const val LEARNED_WORD_BOOST_CAP = 10

        internal fun shouldSuggestEmail(
            emailLower: String,
            targetLower: String,
            isEmailField: Boolean,
        ): Boolean {
            if (targetLower.isEmpty()) return false
            if (targetLower.contains('@')) return true
            val atIdx = emailLower.indexOf('@')
            if (atIdx < 2) return false
            if ((!isEmailField) && (atIdx < 3)) return false
            val minChars = if (isEmailField) {
                minOf(3, atIdx)
            } else {
                minOf(4, atIdx)
            }
            return targetLower.length >= minChars
        }

        fun normalizeCharFast(ch: Char): Char {
            return when (ch) {
                'á', 'à', 'ä', 'â', 'ã', 'å', 'Á', 'À', 'Ä', 'Â', 'Ã', 'Å', 'A' -> 'a'
                'é', 'è', 'ë', 'ê', 'É', 'È', 'Ë', 'Ê', 'E' -> 'e'
                'í', 'ì', 'ï', 'î', 'Í', 'Ì', 'Ï', 'Î', 'I' -> 'i'
                'ó', 'ò', 'ö', 'ô', 'õ', 'Ó', 'Ò', 'Ö', 'Ô', 'Õ', 'O' -> 'o'
                'ú', 'ù', 'ü', 'û', 'Ú', 'Ù', 'Ü', 'Û', 'U' -> 'u'
                'ç', 'Ç', 'C' -> 'c'
                'ñ', 'Ñ' -> 'ñ'
                in 'A'..'Z' -> (ch.code + 32).toChar()
                else -> if (ch.code < 128) ch else ch.lowercaseChar()
            }
        }

        private fun charToMatrixIndex(normLower: Char): Int {
            return when (normLower) {
                in 'a'..'z' -> normLower.code - 'a'.code
                'ñ' -> 26
                else -> -1
            }
        }

        fun stripAccents(str: String): String {
            if (str.isEmpty()) return str
            var hasNonAscii = false
            for (ch in str) {
                if (ch.code >= 128) {
                    hasNonAscii = true
                    break
                }
            }
            if (!hasNonAscii) return str

            val sb = java.lang.StringBuilder(str.length)
            for (ch in str) {
                val replacement = when (ch) {
                    'á', 'à', 'ä', 'â', 'ã', 'å' -> 'a'
                    'Á', 'À', 'Ä', 'Â', 'Ã', 'Å' -> 'A'
                    'é', 'è', 'ë', 'ê' -> 'e'
                    'É', 'È', 'Ë', 'Ê' -> 'E'
                    'í', 'ì', 'ï', 'î' -> 'i'
                    'Í', 'Ì', 'Ï', 'Î' -> 'I'
                    'ó', 'ò', 'ö', 'ô', 'õ' -> 'o'
                    'Ó', 'Ò', 'Ö', 'Ô', 'Õ' -> 'O'
                    'ú', 'ù', 'ü', 'û' -> 'u'
                    'Ú', 'Ù', 'Ü', 'Û' -> 'U'
                    'ç' -> 'c'
                    'Ç' -> 'C'
                    else -> ch
                }
                sb.append(replacement)
            }
            return sb.toString()
        }

        fun stripAccentsStatic(str: String): String = stripAccents(str)
    }

    data class Suggestion(
        val text: String,
        val score: Double,
        val isCorrection: Boolean = false,
        val isNextWord: Boolean = false,
        val isGesture: Boolean = false,
        val confidence: Float = 0f
    )

    data class CharPoint(val char: Char, val x: Float, val y: Float)

    data class UserWordEntry(val word: String, val timestamp: Long)

    private val binaryDictionary = BinaryDictionary()
    private val userDictionary = UserDictionary(context)
    private val patternLearningManager = PatternLearningManager(context)
    private val calibrationManager = TouchCalibrationManager(context)
    private val beamSearchDecoder = BeamSearchDecoder(calibrationManager)
    private val diacriticManager = DiacriticManager()

    private val gestureDecoder = GestureDecoder { stripAccents(it) }
    private val autocorrector = Autocorrector(
        diacriticManager = diacriticManager,
        patternLearningManager = patternLearningManager,
        isKnownWordFn = { isKnownWord(it) },
        isKnownWordExactFn = { isKnownWordExact(it) },
        weightedDistanceFn = { s1, s2 -> weightedDistance(s1, s2) },
        isSpanishActiveFn = { isSpanishActive() },
    ) { prev1, prev2, currentWord -> isSpanishForContext(prev1, prev2, currentWord) }

    private val initMutex = Mutex()

    @Volatile private var keyCenters: Map<Char, PointF> = emptyMap()
    @Volatile private var avgKeyPitch: Float = 100.0f
    @Volatile private var hasEnyeKey: Boolean = false
    @Volatile private var charPenaltyMatrix: DoubleArray = DoubleArray(27 * 27) { idx ->
        val i = idx / 27
        val j = idx % 27
        when {
            i == j -> 0.0
            (i == 26 && j == 13) || (i == 13 && j == 26) -> 0.18
            else -> 0.85
        }
    }
    @Volatile private var activeLangsKey: String = ""
    @Volatile private var lastPurgedLangsKey: String? = null
    private val lexicalCache = LruCache<String, List<Suggestion>>(CACHE_SIZE)
    private val predictionCache = LruCache<String, List<Suggestion>>(CACHE_SIZE)
    private val knownExactCache = LruCache<String, Boolean>(500)
    private val baseWordCache = LruCache<String, Boolean>(500)
    private val binaryFreqCache = LruCache<String, Int>(500)
    private val accentVariantsCache = LruCache<String, List<Suggestion>>(500)

    @Volatile private var isBaseLoaded = false
    @Volatile private var isUserLoaded = false
    @Volatile private var currentLanguage = "es"

    private fun rebuildCharPenaltyMatrix(centers: Map<Char, PointF>, pitch: Float) {
        val enyePresent = centers.containsKey('ñ')
        val nCenter = centers['n']
        val safePitch = pitch.toDouble().coerceAtLeast(40.0)
        val matrix = DoubleArray(27 * 27)
        for (i in 0 until 27) {
            val c1 = if (i == 26) 'ñ' else ('a'.code + i).toChar()
            val p1 = centers[c1] ?: if (i == 26) nCenter else null
            val p1FallbackEnye = (i == 26 && !enyePresent && nCenter != null)
            for (j in 0 until 27) {
                if (i == j) {
                    matrix[i * 27 + j] = 0.0
                } else if ((i == 26 && j == 13) || (i == 13 && j == 26)) {
                    matrix[i * 27 + j] = if (enyePresent) 0.22 else 0.18
                } else {
                    val c2 = if (j == 26) 'ñ' else ('a'.code + j).toChar()
                    val p2 = centers[c2] ?: if (j == 26) nCenter else null
                    val p2FallbackEnye = (j == 26 && !enyePresent && nCenter != null)
                    matrix[i * 27 + j] = if (p1 != null && p2 != null) {
                        val dx = (p1.x - p2.x).toDouble()
                        val dy = (p1.y - p2.y).toDouble()
                        val distRatio = kotlin.math.sqrt(dx * dx + dy * dy) / safePitch
                        val basePenalty = if (distRatio <= 1.80) {
                            (distRatio / 2.10).coerceIn(0.25, 0.86)
                        } else {
                            (0.86 + (distRatio - 1.80) * 0.16).coerceIn(0.86, 1.25)
                        }
                        if (p1FallbackEnye || p2FallbackEnye) {
                            (basePenalty + 0.12).coerceAtMost(1.25)
                        } else {
                            basePenalty
                        }
                    } else {
                        0.85
                    }
                }
            }
        }
        hasEnyeKey = enyePresent
        charPenaltyMatrix = matrix
    }

    private fun isSpanishActive(): Boolean {
        val buffers = binaryDictionary.activeBuffers
        return if (buffers.isNotEmpty()) {
            buffers.any { (langCode) -> langCode.startsWith("es", ignoreCase = true) }
        } else {
            currentLanguage.startsWith("es", ignoreCase = true)
        }
    }

    private fun areKeyCentersEquivalent(a: Map<Char, PointF>, b: Map<Char, PointF>): Boolean {
        if (a === b) return true
        if (a.size != b.size) return false
        for ((ch, ptA) in a) {
            val ptB = b[ch] ?: return false
            if (kotlin.math.abs(ptA.x - ptB.x) > 1.0f || kotlin.math.abs(ptA.y - ptB.y) > 1.0f) {
                return false
            }
        }
        return true
    }

    fun updateKeyCenters(centers: Map<Char, PointF>) {
        if (areKeyCentersEquivalent(this.keyCenters, centers)) return
        this.keyCenters = centers

        var effectivePitch = avgKeyPitch
        val letterCenters = centers.entries.asSequence().filter { it.key.isLetter() }.map { it.value }.toList()
        val pitchPoints = if (letterCenters.size >= 2) letterCenters else centers.values.toList()

        if (pitchPoints.isNotEmpty()) {
            var minX = Float.MAX_VALUE
            var maxX = Float.MIN_VALUE
            for (pt in pitchPoints) {
                if (pt.x < minX) minX = pt.x
                if (pt.x > maxX) maxX = pt.x
            }
            if (minX <= maxX) {
                calibrationManager.updateKeyboardCenterX((minX + maxX) * 0.5f)
            }
        } else {
            calibrationManager.updateKeyboardCenterX(null)
        }

        if (pitchPoints.size >= 2) {
            var distSum = 0.0
            var count = 0
            for (i in pitchPoints.indices) {
                var minSq = Float.MAX_VALUE
                for (j in pitchPoints.indices) {
                    if (i == j) continue
                    val dx = pitchPoints[i].x - pitchPoints[j].x
                    val dy = pitchPoints[i].y - pitchPoints[j].y
                    val dSq = dx * dx + dy * dy
                    if (dSq > 1f && dSq < minSq) {
                        minSq = dSq
                    }
                }
                if (minSq < Float.MAX_VALUE) {
                    distSum += kotlin.math.sqrt(minSq.toDouble())
                    count++
                }
            }
            if (count > 0) {
                effectivePitch = (distSum / count).toFloat().coerceIn(40f, 300f)
                avgKeyPitch = effectivePitch
                calibrationManager.updateAvgKeyPitch(effectivePitch)
            }
        }
        rebuildCharPenaltyMatrix(centers, effectivePitch)
        lexicalCache.evictAll()
        predictionCache.evictAll()
    }

    fun resetCalibration() {
        calibrationManager.reset(floating = calibrationManager.isFloatingMode)
        predictionCache.evictAll()
    }

    internal fun getCalibrationOffset(): Pair<Float, Float> {
        return calibrationManager.offsetX to calibrationManager.offsetY
    }

    fun setLayoutType(type: String) {
        calibrationManager.setLayoutType(type)
        lexicalCache.evictAll()
        predictionCache.evictAll()
    }

    fun setFloatingMode(isFloating: Boolean) {
        calibrationManager.setFloatingMode(isFloating)
        lexicalCache.evictAll()
        predictionCache.evictAll()
    }

    fun setLandscapeMode(isLandscape: Boolean) {
        if (calibrationManager.isLandscapeMode != isLandscape) {
            calibrationManager.setLandscapeMode(isLandscape)
            predictionCache.evictAll()
        }
    }

    fun registerConfirmedWordTouch(touchPoints: List<TouchPoint>, confirmedWord: String) {
        val letters = confirmedWord.filter { it.isLetter() }
        if (touchPoints.size != letters.length) return
        val centers = keyCenters
        val pitch = avgKeyPitch
        for (i in letters.indices) {
            val rawChar = letters[i].lowercaseChar()
            val normChar = stripAccents(rawChar.toString()).firstOrNull() ?: rawChar
            val center = centers[rawChar] ?: centers[normChar] ?: if (rawChar == 'ñ') centers['n'] else null
            center?.let {
                calibrationManager.registerTouchSample(
                    touchX = touchPoints[i].x,
                    touchY = touchPoints[i].y,
                    keyCenterX = it.x,
                    keyCenterY = it.y,
                    avgKeyPitch = pitch
                )
            }
        }
    }

    suspend fun ensureUserDictionaryLoaded(forceReload: Boolean = false) {
        if (!forceReload && isUserLoaded) return
        initMutex.withLock {
            if (!forceReload && isUserLoaded) return
            withContext(Dispatchers.IO) {
                userDictionary.loadUserDictionary()
                isUserLoaded = true
            }
        }
    }

    suspend fun initialize(
        lang: String = currentLanguage,
        secondaryLangs: List<String> = emptyList(),
        forceUserDictReload: Boolean = false,
        includeBase: Boolean = true
    ) = initMutex.withLock {
        val targetLangs = if (secondaryLangs.isNotEmpty()) {
            listOf(lang) + secondaryLangs.filter { it != lang }
        } else {
            listOf(lang)
        }

        val currentLoadedLangs = binaryDictionary.activeBuffers.map { it.langCode }
        val primaryChanged = currentLanguage != lang
        val languagesChanged = currentLoadedLangs != targetLangs

        if (!forceUserDictReload && isUserLoaded && isBaseLoaded && !primaryChanged && !languagesChanged) return@withLock

        withContext(Dispatchers.IO) {
            calibrationManager.ensureLoaded()
            if (lastPurgedLangsKey == null) {
                lastPurgedLangsKey = try {
                    context.getSharedPreferences(PREFS_ENGINE_META, Context.MODE_PRIVATE)
                        .getString(KEY_LAST_PURGED_LANGS, "") ?: ""
                } catch (_: Exception) {
                    ""
                }
            }
            if (forceUserDictReload || !isUserLoaded) {
                userDictionary.loadUserDictionary()
                isUserLoaded = true
            }
            if (includeBase && (!isBaseLoaded || primaryChanged || languagesChanged)) {
                binaryDictionary.loadDictionaries(context, lang, secondaryLangs)
                activeLangsKey = binaryDictionary.activeBuffers.joinToString(",") { it.langCode }
                isBaseLoaded = binaryDictionary.activeBuffers.isNotEmpty()
            } else if (activeLangsKey.isEmpty() && binaryDictionary.activeBuffers.isNotEmpty()) {
                activeLangsKey = binaryDictionary.activeBuffers.joinToString(",") { it.langCode }
            }
            currentLanguage = lang
            patternLearningManager.setActiveLanguages(targetLangs)
            clearCaches()
            if (isBaseLoaded && (forceUserDictReload || lastPurgedLangsKey != activeLangsKey)) {
                purgeBaseWordsFromUserDictionary()
                lastPurgedLangsKey = activeLangsKey
                try {
                    context.getSharedPreferences(PREFS_ENGINE_META, Context.MODE_PRIVATE).edit {
                        putString(KEY_LAST_PURGED_LANGS, activeLangsKey)
                    }
                } catch (_: Exception) {}
            }
        }
    }

    private fun sbEqualsLower(sb: StringBuilder, targetLower: String): Boolean {
        if (sb.length != targetLower.length) return false
        for (i in sb.indices) {
            if (sb[i].lowercaseChar() != targetLower[i]) return false
        }
        return true
    }

    private fun sbEqualsNorm(sb: StringBuilder, targetNorm: String): Boolean {
        if (sb.length != targetNorm.length) return false
        for (i in sb.indices) {
            if (normalizeCharFast(sb[i]) != targetNorm[i]) return false
        }
        return true
    }

    private fun targetStartsWithSbLower(targetLower: String, sb: StringBuilder): Boolean {
        if (sb.length > targetLower.length) return false
        for (i in sb.indices) {
            if (sb[i].lowercaseChar() != targetLower[i]) return false
        }
        return true
    }

    private fun targetStartsWithSbNorm(targetNorm: String, sb: StringBuilder): Boolean {
        if (sb.length > targetNorm.length) return false
        for (i in sb.indices) {
            if (normalizeCharFast(sb[i]) != targetNorm[i]) return false
        }
        return true
    }

    private fun sbStartsWithLower(sb: StringBuilder, prefixLower: String): Boolean {
        if (sb.length < prefixLower.length) return false
        for (i in prefixLower.indices) {
            if (sb[i].lowercaseChar() != prefixLower[i]) return false
        }
        return true
    }

    private fun sbStartsWithNorm(sb: StringBuilder, prefixNorm: String): Boolean {
        if (sb.length < prefixNorm.length) return false
        for (i in prefixNorm.indices) {
            if (normalizeCharFast(sb[i]) != prefixNorm[i]) return false
        }
        return true
    }

    private fun getWordFrequencyInBuffer(langBuf: BinaryDictionary.LanguageBuffer, targetLower: String): Int {
        val key = "${langBuf.langCode}|$targetLower"
        binaryFreqCache[key]?.let { return it }
        val buffer = langBuf.buffer.duplicate().order(ByteOrder.BIG_ENDIAN)
        buffer.position(langBuf.headerSize)
        val sb = StringBuilder(targetLower.length + 8)
        val cursor = BinaryDictionary.NodeCursor()
        val freq = findExactWordFrequencyRecursive(buffer, targetLower, sb, cursor)
        binaryFreqCache.put(key, freq)
        return freq
    }

    private fun getBinaryWordFrequency(targetLower: String): Int {
        var best = 0
        for (langBuf in binaryDictionary.activeBuffers) {
            val freq = getWordFrequencyInBuffer(langBuf, targetLower)
            if (freq > best) best = freq
        }
        return best
    }

    private fun findExactWordFrequencyRecursive(
        buffer: ByteBuffer,
        targetLower: String,
        sb: StringBuilder,
        cursor: BinaryDictionary.NodeCursor
    ): Int {
        val count = try { binaryDictionary.readPtNodeCount(buffer) } catch (_: Exception) { 0 }
        val prefixLen = sb.length
        repeat(count) {
            if (!buffer.hasRemaining()) {
                sb.setLength(prefixLen)
                return 0
            }
            binaryDictionary.parseNextNodeInto(buffer, sb, prefixLen, cursor)
            if (cursor.isTerminal && sbEqualsLower(sb, targetLower)) {
                return cursor.frequency.coerceAtLeast(1)
            }
            if (sb.length < targetLower.length && targetStartsWithSbLower(targetLower, sb) && cursor.childrenAddr != null) {
                val savedPos = buffer.position()
                buffer.position(cursor.addressBase + cursor.childrenAddr!!)
                val found = findExactWordFrequencyRecursive(buffer, targetLower, sb, cursor)
                if (found > 0) return found
                buffer.position(savedPos)
            }
        }
        sb.setLength(prefixLen)
        return 0
    }

    private fun detectSentenceLanguage(previousWord: String?, prev2: String?): String? {
        val buffers = binaryDictionary.activeBuffers
        if (buffers.size <= 1) return null

        val contextWords = listOfNotNull(previousWord, prev2)
            .map { WordSanitizer.sanitizeToken(it).cleanWord.lowercase(Locale.ROOT) }
            .filter { it.length >= 2 }
        if (contextWords.isEmpty()) return null

        var esScore = 0
        var enScore = 0
        for ((idx, word) in contextWords.withIndex()) {
            val weight = if (idx == 0) 2 else 1
            var freqEs = 0
            var freqEn = 0
            for (buf in buffers) {
                if (buf.langCode.startsWith("es", ignoreCase = true)) {
                    freqEs = maxOf(freqEs, getWordFrequencyInBuffer(buf, word))
                }
                if (buf.langCode.startsWith("en", ignoreCase = true)) {
                    freqEn = maxOf(freqEn, getWordFrequencyInBuffer(buf, word))
                }
            }
            when {
                freqEn > 0 && (freqEs == 0 || freqEn >= freqEs * 2) -> enScore += weight
                freqEs > 0 && (freqEn == 0 || freqEs >= freqEn * 2) -> esScore += weight
            }
        }
        return when {
            enScore > esScore * 2 -> "en"
            esScore > enScore * 2 -> "es"
            else -> null
        }
    }

    private fun isSpanishForContext(previousWord: String?, prev2: String?, currentWord: String? = null): Boolean {
        if (!isSpanishActive()) return false
        val buffers = binaryDictionary.activeBuffers
        return buffers.size <= 1 || when (detectSentenceLanguage(previousWord, prev2)) {
            "en" -> false
            "es" -> true
            else -> {
                val clean = currentWord?.let { WordSanitizer.sanitizeToken(it).cleanWord.lowercase(Locale.ROOT) } ?: ""
                if (clean.length >= 2) {
                    var freqEs = 0
                    var freqEn = 0
                    for (buf in buffers) {
                        if (buf.langCode.startsWith("es", ignoreCase = true)) {
                            freqEs = maxOf(freqEs, getWordFrequencyInBuffer(buf, clean))
                        }
                        if (buf.langCode.startsWith("en", ignoreCase = true)) {
                            freqEn = maxOf(freqEn, getWordFrequencyInBuffer(buf, clean))
                        }
                    }
                    if (freqEn > 0 && freqEs == 0) {
                        return false
                    }
                }
                currentLanguage.startsWith("es", ignoreCase = true)
            }
        }
    }

    private fun purgeBaseWordsFromUserDictionary() {
        val userWords = userDictionary.getUserWords()
        if (userWords.isEmpty()) return
        val toRemove = userWords.filter { isBaseDictionaryWord(it) }
        if (toRemove.isNotEmpty() && userDictionary.removeUserWords(toRemove, immediateSave = true)) {
            lexicalCache.evictAll()
            predictionCache.evictAll()
            knownExactCache.evictAll()
            accentVariantsCache.evictAll()
        }
    }

    // ------------------------------------------------------------------
    // Consultas
    // ------------------------------------------------------------------

    fun isKnownWord(word: String): Boolean {
        val lower = word.lowercase(Locale.ROOT)
        val norm = stripAccents(lower)

        return userDictionary.isWordInTrie(lower) ||
            (norm != lower && userDictionary.isWordInTrie(norm)) ||
            isKnownWordInBinary(lower) ||
            (norm != lower && isKnownWordInBinary(norm))
    }

    /**
     * Comprueba si la palabra exacta (respetando presencia o ausencia de tildes) existe en el diccionario.
     * Permite diferenciar palabras con tilde obligatoria ("canción" existe, "cancion" NO existe)
     * de homógrafos reales ("paso" y "pasó" existen ambos; "esta" y "está" existen ambos).
     */
    fun isKnownWordExact(word: String): Boolean {
        val lower = word.lowercase(Locale.ROOT)
        if (userDictionary.isWordInTrie(lower)) return true
        val langsKey = activeLangsKey
        val cacheKey = "$langsKey|$lower"
        knownExactCache.get(cacheKey)?.let { return it }
        val found = isKnownWordExactInBinary(lower)
        knownExactCache.put(cacheKey, found)
        return found
    }

    fun isBaseDictionaryWord(word: String): Boolean {
        val lower = word.lowercase(Locale.ROOT)
        val langsKey = activeLangsKey
        val cacheKey = "$langsKey|$lower"
        baseWordCache.get(cacheKey)?.let { return it }
        if (knownExactCache.get(cacheKey) == true) {
            baseWordCache.put(cacheKey, true)
            return true
        }
        val found = isKnownWordInBinary(lower)
        baseWordCache.put(cacheKey, found)
        return found
    }

    private fun isKnownWordExactInBinary(targetLower: String): Boolean {
        val targetNorm = stripAccents(targetLower)
        val sb = StringBuilder(targetNorm.length + 8)
        val cursor = BinaryDictionary.NodeCursor()
        for ((_, rawBuffer, headerSize) in binaryDictionary.activeBuffers) {
            val buffer = rawBuffer.duplicate().order(ByteOrder.BIG_ENDIAN)
            buffer.position(headerSize)
            sb.setLength(0)
            if (isKnownWordExactInBinaryRecursive(buffer, targetLower, targetNorm, sb, cursor)) return true
        }
        return false
    }

    private fun isKnownWordExactInBinaryRecursive(
        buffer: ByteBuffer,
        targetLower: String,
        targetNorm: String,
        sb: StringBuilder,
        cursor: BinaryDictionary.NodeCursor
    ): Boolean {
        val count = try { binaryDictionary.readPtNodeCount(buffer) } catch (_: Exception) { 0 }
        val prefixLen = sb.length
        repeat(count) {
            if (!buffer.hasRemaining()) {
                sb.setLength(prefixLen)
                return false
            }
            binaryDictionary.parseNextNodeInto(buffer, sb, prefixLen, cursor)

            if (cursor.isTerminal && sbEqualsLower(sb, targetLower)) {
                return true
            }

            if (sb.length < targetNorm.length &&
                (targetStartsWithSbLower(targetLower, sb) || targetStartsWithSbNorm(targetNorm, sb)) &&
                cursor.childrenAddr != null
            ) {
                val savedPos = buffer.position()
                buffer.position(cursor.addressBase + cursor.childrenAddr!!)
                if (isKnownWordExactInBinaryRecursive(buffer, targetLower, targetNorm, sb, cursor)) return true
                buffer.position(savedPos)
            }
        }
        sb.setLength(prefixLen)
        return false
    }

    private fun isKnownWordInBinary(target: String): Boolean {
        val targetLower = target.lowercase(Locale.ROOT)
        val targetNorm = stripAccents(targetLower)
        val sb = StringBuilder(targetNorm.length + 8)
        val cursor = BinaryDictionary.NodeCursor()
        for ((_, rawBuffer, headerSize) in binaryDictionary.activeBuffers) {
            val buffer = rawBuffer.duplicate().order(ByteOrder.BIG_ENDIAN)
            buffer.position(headerSize)
            sb.setLength(0)
            if (isKnownWordInBinaryRecursive(buffer, targetLower, targetNorm, sb, cursor)) return true
        }
        return false
    }

    private fun isKnownWordInBinaryRecursive(
        buffer: ByteBuffer,
        targetLower: String,
        targetNorm: String,
        sb: StringBuilder,
        cursor: BinaryDictionary.NodeCursor
    ): Boolean {
        val count = try { binaryDictionary.readPtNodeCount(buffer) } catch (_: Exception) { 0 }
        val prefixLen = sb.length
        repeat(count) {
            if (!buffer.hasRemaining()) {
                sb.setLength(prefixLen)
                return false
            }
            binaryDictionary.parseNextNodeInto(buffer, sb, prefixLen, cursor)

            if (cursor.isTerminal && (sbEqualsLower(sb, targetLower) || sbEqualsNorm(sb, targetNorm))) {
                return true
            }

            if (sb.length < targetNorm.length &&
                (targetStartsWithSbLower(targetLower, sb) || targetStartsWithSbNorm(targetNorm, sb)) &&
                cursor.childrenAddr != null
            ) {
                val savedPos = buffer.position()
                buffer.position(cursor.addressBase + cursor.childrenAddr!!)
                if (isKnownWordInBinaryRecursive(buffer, targetLower, targetNorm, sb, cursor)) return true
                buffer.position(savedPos)
            }
        }
        sb.setLength(prefixLen)
        return false
    }

    // ------------------------------------------------------------------
    // Sugerencias
    // ------------------------------------------------------------------

    fun getSuggestions(
        currentWord: String,
        previousWord: String? = null,
        prev2: String? = null,
        touchPoints: List<TouchPoint> = emptyList(),
        limit: Int = 5,
        isEmailField: Boolean = false
    ): List<Suggestion> {
        if (!isBaseLoaded) return emptyList()

        val sanitized = WordSanitizer.sanitizeToken(currentWord)
        val lowPrefix = sanitized.cleanWord.lowercase(Locale.ROOT)

        val langsKey = activeLangsKey
        val normPrev1 = previousWord?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val normPrev2 = prev2?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val tpHash = if (touchPoints.isNotEmpty()) {
            StringBuilder(touchPoints.size * 8).apply {
                for (i in touchPoints.indices) {
                    if (i > 0) append(';')
                    val pt = touchPoints[i]
                    append((pt.x / 20).toInt()).append(',').append((pt.y / 20).toInt())
                }
            }.toString()
        } else ""

        val storeLimit = maxOf(limit, 15)
        val emailFlag = if (isEmailField) "1" else "0"
        val hasLeadingInterrogative = sanitized.leadingPunctuation.any { it == '¿' || it == '¡' }
        val qFlag = if (hasLeadingInterrogative) "1" else "0"
        val cacheKey = "curr:${lowPrefix}_p1:${normPrev1}_p2:${normPrev2}_tp:${tpHash}_langs:${langsKey}_em:${emailFlag}_q:${qFlag}_lim:$storeLimit"
        predictionCache.get(cacheKey)?.let { cached ->
            return cached.take(limit).map { it.copy(text = matchCase(sanitized.cleanWord, it.text)) }
        }

        val result = mutableListOf<Suggestion>()

        // 1. Predicción N-Gramas de siguiente palabra
        if (lowPrefix.isEmpty() && !previousWord.isNullOrEmpty()) {
            val localPredictions = patternLearningManager.predictNextWords(
                prev2,
                previousWord,
                limit = limit,
                language = currentLanguage,
                includeFallbacks = false
            )
            val binaryPredictions = binaryDictionary.getBinaryBigramPredictions(
                previousWord = previousWord,
                limit = limit,
                allowBlockingIndexBuild = false
            ) { stripAccents(it) }

            val mergedMap = LinkedHashMap<String, Double>()
            val casedNames = HashMap<String, String>()
            localPredictions.forEach { (nextWord, score) ->
                val key = nextWord.lowercase(Locale.ROOT)
                mergedMap[key] = score
                if (nextWord != key) casedNames[key] = nextWord
            }
            binaryPredictions.forEach { (nextWord, score) ->
                val key = nextWord.lowercase(Locale.ROOT)
                val scaledScore = score * 80.0
                val existing = mergedMap[key]
                mergedMap[key] = if (existing != null) {
                    maxOf(existing, scaledScore) + minOf(existing, scaledScore) * 0.15
                } else {
                    scaledScore
                }
            }

            mergedMap.entries.sortedByDescending { it.value }.take(limit).forEach { (nextWord, score) ->
                val displayWord = casedNames[nextWord] ?: patternLearningManager.resolveProperCase(nextWord)
                result.add(Suggestion(displayWord, score, isCorrection = false, isNextWord = true, confidence = 0.85f))
            }

            if (result.size < limit) {
                val fallbacks = patternLearningManager.getTopFallbackWords(currentLanguage, limit - result.size, result.map { it.text.lowercase(Locale.ROOT) }.toSet())
                var fallbackScore = 15.0
                for (word in fallbacks) {
                    if (result.size >= limit) break
                    result.add(Suggestion(word, fallbackScore, isCorrection = false, isNextWord = true, confidence = 0.80f))
                    fallbackScore = maxOf(1.0, fallbackScore - 2.0)
                }
            }
        }

        if (lowPrefix.isNotEmpty()) {
            val lexicalKey = "$lowPrefix|$langsKey|$emailFlag"
            val cachedLexical = lexicalCache.get(lexicalKey)
            if (cachedLexical != null) {
                result.addAll(cachedLexical)
            } else {
                val lexicalCandidates = mutableListOf<Suggestion>()
                // 2. Coincidencias de prefijo (tolerante a tildes iniciales e intermedias)
                findPrefixMatches(lowPrefix, lexicalCandidates, isEmailField = isEmailField)

                // 3. Corrección fuzzy (Damerau-Levenshtein incremental en Trie)
                val fuzzyMaxDist = when {
                    lowPrefix.length <= 1 -> 0.0
                    lowPrefix.length == 2 -> 0.95
                    lowPrefix.length == 3 -> 1.25
                    lowPrefix.length == 4 -> 1.45
                    else -> 1.6
                }
                if (fuzzyMaxDist > 0.0) {
                    lexicalCandidates.addAll(findFuzzyMatches(lowPrefix, fuzzyMaxDist))
                }

                // 3b. Recuperación de espacio omitido (ej. "holacomo" -> "hola como")
                if (lowPrefix.length >= 5 && !isKnownWord(lowPrefix)) {
                    findSpaceSplitCandidates(lowPrefix, lexicalCandidates)
                }

                val allDedupedLexical = lexicalCandidates
                    .groupBy { it.text.lowercase(Locale.ROOT) }
                    .mapValues { entry -> entry.value.maxByOrNull { it.score }!! }
                    .values
                    .sortedByDescending { it.score }
                val dedupedLexical = if (allDedupedLexical.size <= LEXICAL_CANDIDATE_CAP) {
                    allDedupedLexical
                } else {
                    val normTarget = stripAccents(lowPrefix)
                    val topSlice = ArrayList<Suggestion>(LEXICAL_CANDIDATE_CAP + 4)
                    val seenLower = HashSet<String>(LEXICAL_CANDIDATE_CAP * 2)
                    for (i in 0 until LEXICAL_CANDIDATE_CAP) {
                        val item = allDedupedLexical[i]
                        topSlice.add(item)
                        seenLower.add(item.text.lowercase(Locale.ROOT))
                    }
                    // Preservar variantes exactas/acentuadas de lowPrefix aunque queden fuera del Top-80
                    for (i in LEXICAL_CANDIDATE_CAP until allDedupedLexical.size) {
                        val item = allDedupedLexical[i]
                        val low = item.text.lowercase(Locale.ROOT)
                        if (low !in seenLower && stripAccents(low) == normTarget) {
                            topSlice.add(item)
                            seenLower.add(low)
                        }
                    }
                    topSlice
                }
                lexicalCache.put(lexicalKey, dedupedLexical)
                result.addAll(dedupedLexical)
            }
        }

        // 4. Deduplicación inicial antes de re-evaluación probabilística
        // Cuando lowPrefix no está vacío, result proviene directamente de dedupedLexical (ya deduplicado y ordenado).
        val dedupedCandidates = if (lowPrefix.isNotEmpty()) {
            ArrayList(result)
        } else {
            result
                .groupBy { it.text.lowercase(Locale.ROOT) }
                .mapValues { entry -> entry.value.maxByOrNull { it.score }!! }
                .values
                .sortedByDescending { it.score }
                .toMutableList()
        }

        // 5. Reevaluación probabilística con Beam Search, Modelo Espacial y Unigramas frecuentes
        val centers = keyCenters
        val letterCount = lowPrefix.count { it.isLetter() }
        if (touchPoints.isNotEmpty() && touchPoints.size == letterCount && centers.isNotEmpty() && dedupedCandidates.isNotEmpty()) {
            val ranked = beamSearchDecoder.rankHypotheses(
                touchPoints = touchPoints,
                suggestions = dedupedCandidates,
                keyCenters = centers,
                patternLearningManager = patternLearningManager,
                previousWord = previousWord,
                prev2 = prev2,
                beamWidth = maxOf(limit, 25)
            )
            if (ranked.isNotEmpty()) {
                val origMap = dedupedCandidates.associateBy { it.text.lowercase(Locale.ROOT) }
                dedupedCandidates.clear()
                dedupedCandidates.addAll(
                    ranked.map { candidate ->
                        val orig = origMap[candidate.word.lowercase(Locale.ROOT)]
                        val isCorr = orig?.isCorrection ?: false
                        Suggestion(candidate.word, candidate.totalScore, isCorrection = isCorr, confidence = candidate.confidence)
                    }
                )
            }
        } else if (lowPrefix.isNotEmpty()) {
            for (i in dedupedCandidates.indices) {
                val cand = dedupedCandidates[i]
                val ctxScore = patternLearningManager.calculateContextScore(cand.text.lowercase(Locale.ROOT), previousWord, prev2)
                if (ctxScore != 1.0) {
                    dedupedCandidates[i] = cand.copy(score = cand.score * ctxScore)
                }
            }
            dedupedCandidates.sortByDescending { it.score }
        }

        // 6. Resolución gramatical y contextual de tildes y diacríticos (solo si la frase actual es español)
        val effectiveSpanish = isSpanishForContext(previousWord, prev2, sanitized.cleanWord)
        if (lowPrefix.length >= 2 && dedupedCandidates.isNotEmpty() && effectiveSpanish) {
            val hasLeadingInterrogative = sanitized.leadingPunctuation.any { it == '¿' || it == '¡' }
            val resolvedDiacritic = diacriticManager.resolveDiacriticCandidate(
                typedWord = currentWord,
                candidates = dedupedCandidates,
                previousWord = previousWord,
                prev2 = prev2,
                patternLearningManager = patternLearningManager,
                isKnownWordExactFn = { isKnownWordExact(it) },
                isSpanishActive = true,
                hasLeadingInterrogative = hasLeadingInterrogative
            )

            if (resolvedDiacritic != null) {
                val topScore = (dedupedCandidates.firstOrNull()?.score ?: 100.0) * 1.25
                val winnerLower = resolvedDiacritic.text.lowercase(Locale.ROOT)
                val normPrefix = stripAccents(lowPrefix)

                // Si la palabra tiene ambas variantes válidas (par diacrítico u homógrafo), asegurar que la contraparte
                // esté disponible como segunda opción para las cápsulas de sugerencias
                val isDiacritic = diacriticManager.isDiacriticWord(normPrefix)
                val counterpartSuggestion = if (isDiacritic || isKnownWordExact(normPrefix)) {
                    val existingCounterpart = dedupedCandidates.find { cand ->
                        val cl = cand.text.lowercase(Locale.ROOT)
                        stripAccents(cl) == normPrefix && cl != winnerLower
                    }
                    existingCounterpart ?: diacriticManager.getDiacriticCounterpart(winnerLower)?.let { cp ->
                        Suggestion(cp, topScore * 0.85, isCorrection = false, confidence = 0.85f)
                    }
                } else null

                dedupedCandidates.removeAll { it.text.lowercase(Locale.ROOT) == winnerLower }
                if (counterpartSuggestion != null) {
                    dedupedCandidates.removeAll { it.text.equals(counterpartSuggestion.text, ignoreCase = true) }
                    dedupedCandidates.add(0, counterpartSuggestion.copy(score = topScore * 0.9))
                }
                dedupedCandidates.add(0, resolvedDiacritic.copy(score = topScore))
            }
        }

        val finalResult = dedupedCandidates
            .take(storeLimit)

        predictionCache.put(cacheKey, finalResult)
        return finalResult.take(limit).map { it.copy(text = matchCase(sanitized.cleanWord, it.text)) }
    }

    private fun findSpaceSplitCandidates(lowPrefix: String, out: MutableList<Suggestion>) {
        var bestSplit: Pair<String, Double>? = null
        for (i in 2..(lowPrefix.length - 2)) {
            val left = lowPrefix.substring(0, i)
            val right = lowPrefix.substring(i)
            val freqL = getBinaryWordFrequency(left)
            if (freqL < 40) continue
            val freqR = getBinaryWordFrequency(right)
            if (freqR < 40) continue
            val ctxScore = patternLearningManager.calculateContextScore(right, left, null)
            val combinedScore = minOf(freqL, freqR).toDouble() * 0.85 * ctxScore
            if (bestSplit == null || combinedScore > bestSplit.second) {
                bestSplit = "$left $right" to combinedScore
            }
        }
        bestSplit?.let { (phrase, score) ->
            out.add(Suggestion(phrase, score, isCorrection = false, confidence = 0.72f))
        }
    }

    private class TopKCollector(
        private val maxSize: Int,
        private var maxVisitedNodes: Int
    ) {
        private val heap = PriorityQueue<Suggestion>(maxSize + 1, compareBy { it.score })
        private var visited = 0

        fun canVisitMore(): Boolean = visited < maxVisitedNodes

        fun markVisited(): Boolean {
            visited++
            return visited <= maxVisitedNodes
        }

        fun setBranchBudget(budget: Int) {
            visited = 0
            maxVisitedNodes = budget
        }

        fun minThresholdScore(): Double =
            if (heap.size < maxSize) Double.NEGATIVE_INFINITY else (heap.peek()?.score ?: Double.NEGATIVE_INFINITY)

        fun add(suggestion: Suggestion) {
            if (heap.size < maxSize) {
                heap.offer(suggestion)
            } else if ((heap.peek()?.score ?: Double.MAX_VALUE) < suggestion.score) {
                heap.poll()
                heap.offer(suggestion)
            }
        }

        fun toList(): List<Suggestion> = heap.toList()
    }

    private fun findPrefixMatches(
        prefix: String,
        result: MutableList<Suggestion>,
        isEmailField: Boolean = false
    ) {
        val prefixLower = prefix.lowercase(Locale.ROOT)
        val targetNorm = stripAccents(prefixLower)
        val userTypedAccents = prefixLower != targetNorm

        val userCollector = TopKCollector(TOP_K_LIMIT, maxVisitedNodes = 2000)
        val userSb = StringBuilder(targetNorm.length + 8)
        userDictionary.readLock { root ->
            searchPrefixInUserTrie(root, userSb, prefixLower, targetNorm, userTypedAccents, isEmailField, userCollector)
        }
        result.addAll(userCollector.toList())

        for ((_, rawBuffer, headerSize, isPrimary) in binaryDictionary.activeBuffers) {
            val dup = rawBuffer.duplicate().order(ByteOrder.BIG_ENDIAN)
            dup.position(headerSize)
            val langWeight = if (isPrimary) 1.0 else 0.95
            val binCollector = TopKCollector(TOP_K_LIMIT, maxVisitedNodes = 2500)
            val sb = StringBuilder(targetNorm.length + 16)
            val cursor = BinaryDictionary.NodeCursor()
            searchPrefixInBinary(dup, prefixLower, targetNorm, userTypedAccents, sb, cursor, binCollector, langWeight)
            result.addAll(binCollector.toList())
        }
    }

    private fun searchPrefixInUserTrie(
        node: UserDictionary.TrieNode,
        sb: StringBuilder,
        targetLower: String,
        targetNorm: String,
        userTypedAccents: Boolean,
        isEmailField: Boolean,
        collector: TopKCollector
    ) {
        if (!collector.canVisitMore()) return
        val depth = sb.length
        if (depth < targetLower.length) {
            val expectedChar = targetLower[depth]
            val expectedNorm = targetNorm[depth]
            node.children.forEach { (char, child) ->
                val charNorm = normalizeCharFast(char)
                val matches = if (userTypedAccents) char == expectedChar else charNorm == expectedNorm
                if (matches) {
                    sb.append(char)
                    searchPrefixInUserTrie(child, sb, targetLower, targetNorm, userTypedAccents, isEmailField, collector)
                    sb.setLength(depth)
                }
            }
        } else {
            collectAllFromNodeBfs(node, sb.toString(), targetLower, isEmailField, collector)
        }
    }

    private fun collectAllFromNodeBfs(
        startNode: UserDictionary.TrieNode,
        startWord: String,
        target: String,
        isEmailField: Boolean,
        collector: TopKCollector
    ) {
        val targetLower = target.lowercase(Locale.ROOT)
        val targetHasAt = targetLower.contains('@')
        val queue = ArrayDeque<Pair<UserDictionary.TrieNode, String>>()
        queue.addLast(startNode to startWord)

        while (queue.isNotEmpty() && collector.canVisitMore()) {
            val (node, word) = queue.removeFirst()
            if (!collector.markVisited()) break

            if (node.isWord) {
                val wordLower = word.lowercase(Locale.ROOT)
                val isEmailEntry = wordLower.contains('@')
                if (isEmailEntry && !shouldSuggestEmail(wordLower, targetLower, isEmailField)) {
                    // Correo demasiado prematuro para el prefijo actual: omitir sin cortar el subárbol
                } else {
                    val isExact = wordLower == targetLower
                    val isAccentMatch = !isExact && stripAccents(wordLower) == stripAccents(targetLower)
                    val learnCount = userDictionary.getWordCount(wordLower)

                    val userBoost = if (node.isUserWord) USER_WORD_BOOST else 1.0
                    val exactBoost = when {
                        isExact -> EXACT_MATCH_BOOST
                        isAccentMatch -> ACCENT_MATCH_BOOST
                        else -> EXACT_PREFIX_BOOST
                    }
                    val learnedBoost = 1.0 + min(learnCount * LEARNED_WORD_BOOST_STEP, LEARNED_WORD_BOOST_CAP.toDouble())
                    val emailFactor = if (isEmailEntry && !isEmailField && !targetHasAt && !isExact) {
                        NON_EMAIL_FIELD_EMAIL_SCORE_FACTOR
                    } else {
                        1.0
                    }

                    val score = node.frequency * userBoost * exactBoost * learnedBoost * emailFactor
                    val displayWord = node.originalWord ?: word

                    collector.add(Suggestion(
                        text = displayWord,
                        score = score,
                        isCorrection = isAccentMatch,
                        confidence = if (isExact || isAccentMatch) 0.95f else 0.85f
                    ))
                }
            }

            node.children.forEach { (char, child) ->
                if (collector.canVisitMore()) {
                    queue.addLast(child to (word + char))
                }
            }
        }
    }

    private fun searchPrefixInBinary(
        buffer: ByteBuffer,
        targetLower: String,
        targetNorm: String,
        userTypedAccents: Boolean,
        sb: StringBuilder,
        cursor: BinaryDictionary.NodeCursor,
        collector: TopKCollector,
        langWeight: Double
    ) {
        if (!collector.canVisitMore()) return

        val count = try { binaryDictionary.readPtNodeCount(buffer) } catch (_: Exception) { 0 }
        val prefixLen = sb.length
        repeat(count) {
            if (!buffer.hasRemaining() || !collector.markVisited()) {
                sb.setLength(prefixLen)
                return@repeat
            }
            binaryDictionary.parseNextNodeInto(buffer, sb, prefixLen, cursor)

            val matchesPrefix = if (userTypedAccents) {
                sbStartsWithLower(sb, targetLower)
            } else {
                sbStartsWithNorm(sb, targetNorm)
            }

            val shouldDescend = if (userTypedAccents) {
                targetStartsWithSbLower(targetLower, sb)
            } else {
                targetStartsWithSbNorm(targetNorm, sb)
            }

            if (matchesPrefix) {
                if (cursor.isTerminal) {
                    val wordText = sb.toString()
                    val nodeLower = wordText.lowercase(Locale.ROOT)
                    val isExactMatch = nodeLower == targetLower
                    val isAccentMatch = !isExactMatch && stripAccents(nodeLower) == targetNorm

                    val exactBoost = when {
                        isExactMatch -> EXACT_MATCH_BOOST
                        isAccentMatch -> ACCENT_MATCH_BOOST
                        else -> EXACT_PREFIX_BOOST
                    }

                    val learnCount = userDictionary.getWordCount(nodeLower)
                    val userBoost = if (userDictionary.contains(nodeLower)) USER_WORD_BOOST else 1.0
                    val learnedBoost = 1.0 + min(learnCount * LEARNED_WORD_BOOST_STEP, LEARNED_WORD_BOOST_CAP.toDouble())

                    val score = cursor.frequency * exactBoost * langWeight * userBoost * learnedBoost
                    val confidence = if (isExactMatch || isAccentMatch) 0.95f else 0.85f

                    collector.add(Suggestion(
                        text = wordText,
                        score = score,
                        isCorrection = isAccentMatch,
                        confidence = confidence
                    ))
                }
                if (cursor.childrenAddr != null && collector.canVisitMore()) {
                    val childPos = cursor.addressBase + cursor.childrenAddr!!
                    if (childPos in 0 until buffer.limit()) {
                        val savedPos = buffer.position()
                        collectAllFromBinaryBfs(buffer, childPos, sb.toString(), collector, langWeight)
                        buffer.position(savedPos)
                    }
                }
            } else if (shouldDescend && cursor.childrenAddr != null && collector.canVisitMore()) {
                val childPos = cursor.addressBase + cursor.childrenAddr!!
                if (childPos in 0 until buffer.limit()) {
                    val savedPos = buffer.position()
                    buffer.position(childPos)
                    searchPrefixInBinary(buffer, targetLower, targetNorm, userTypedAccents, sb, cursor, collector, langWeight)
                    buffer.position(savedPos)
                }
            }
        }
        sb.setLength(prefixLen)
    }

    private fun collectAllFromBinaryBfs(
        buffer: ByteBuffer,
        startAddr: Int,
        startPrefix: String,
        collector: TopKCollector,
        langWeight: Double
    ) {
        if (startAddr !in 0 until buffer.limit()) return
        val queue = ArrayDeque<Pair<Int, String>>()
        queue.addLast(startAddr to startPrefix)
        val sb = StringBuilder(startPrefix.length + 16)
        val cursor = BinaryDictionary.NodeCursor()
        val maxPossibleBoost = EXACT_PREFIX_BOOST * langWeight * USER_WORD_BOOST * (1.0 + LEARNED_WORD_BOOST_CAP)

        while (queue.isNotEmpty() && collector.canVisitMore()) {
            val (addr, prefix) = queue.removeFirst()
            if (addr !in 0 until buffer.limit()) continue
            buffer.position(addr)
            val count = try { binaryDictionary.readPtNodeCount(buffer) } catch (_: Exception) { 0 }
            sb.setLength(0)
            sb.append(prefix)
            val prefixLen = sb.length

            repeat(count) {
                if (!buffer.hasRemaining() || !collector.markVisited()) {
                    sb.setLength(prefixLen)
                    return@repeat
                }
                binaryDictionary.parseNextNodeInto(buffer, sb, prefixLen, cursor)

                if (cursor.isTerminal) {
                    val upperBoundScore = cursor.frequency * maxPossibleBoost
                    if (upperBoundScore > collector.minThresholdScore()) {
                        val wordText = sb.toString()
                        val nodeLower = wordText.lowercase(Locale.ROOT)
                        val learnCount = userDictionary.getWordCount(nodeLower)
                        val userBoost = if (userDictionary.contains(nodeLower)) USER_WORD_BOOST else 1.0
                        val learnedBoost = 1.0 + min(learnCount * LEARNED_WORD_BOOST_STEP, LEARNED_WORD_BOOST_CAP.toDouble())

                        val score = cursor.frequency * EXACT_PREFIX_BOOST * langWeight * userBoost * learnedBoost
                        if (score > collector.minThresholdScore()) {
                            collector.add(Suggestion(
                                text = wordText,
                                score = score,
                                isCorrection = false,
                                confidence = 0.80f
                            ))
                        }
                    }
                }

                if (cursor.childrenAddr != null && collector.canVisitMore()) {
                    val nextAddr = cursor.addressBase + cursor.childrenAddr!!
                    if (nextAddr in 0 until buffer.limit()) {
                        queue.addLast(nextAddr to sb.toString())
                    }
                }
            }
        }
    }

    private fun findFuzzyMatches(typed: String, maxDist: Double): List<Suggestion> {
        val fuzzyResults = mutableListOf<Suggestion>()
        val target = typed.lowercase(Locale.ROOT)
        val m = target.length
        val rowPool = if (m < 32) fuzzyRowPool.get()!! else Array(64) { DoubleArray(m + 1) }
        val initialRow = rowPool[0]
        for (j in 0..m) initialRow[j] = j * 0.75

        val userCollector = TopKCollector(FUZZY_MAX_CANDIDATES, maxVisitedNodes = 2500)
        val userSb = StringBuilder(m + 8)
        userDictionary.readLock { root ->
            searchFuzzyInMemory(root, userSb, target, initialRow, null, 0.0, '\u0000', 1, rowPool, maxDist, userCollector)
        }
        fuzzyResults.addAll(userCollector.toList())

        val sb = StringBuilder(m + 8)
        val cursor = BinaryDictionary.NodeCursor()
        for ((_, rawBuffer, headerSize, isPrimary) in binaryDictionary.activeBuffers) {
            val dup = rawBuffer.duplicate().order(ByteOrder.BIG_ENDIAN)
            dup.position(headerSize)
            val langWeight = if (isPrimary) 1.0 else 0.85
            val binCollector = TopKCollector(FUZZY_MAX_CANDIDATES, maxVisitedNodes = 5000)
            sb.setLength(0)
            searchFuzzyInBinaryRoot(dup, sb, cursor, target, initialRow, rowPool, maxDist, binCollector, langWeight)
            fuzzyResults.addAll(binCollector.toList())
        }

        return fuzzyResults
    }

    private fun searchFuzzyInMemory(
        node: UserDictionary.TrieNode,
        sb: StringBuilder,
        target: String,
        prevRow: DoubleArray,
        prevPrevRow: DoubleArray?,
        prevRowMin: Double,
        prevChar: Char,
        depth: Int,
        rowPool: Array<DoubleArray>,
        maxDist: Double,
        collector: TopKCollector
    ) {
        if (!collector.canVisitMore()) return
        val m = target.length

        if (node.isWord && sb.length >= 2) {
            val isEmailEntry = sb.indexOf("@") >= 0
            if (!isEmailEntry || target.contains('@')) {
                val totalDist = prevRow[m]
                if (totalDist > 0.01 && totalDist <= maxDist) {
                    val proximityBonus = 1.0 / (1.0 + totalDist)
                    val userBoost = if (node.isUserWord) USER_WORD_BOOST else 1.0
                    val score = node.frequency * proximityBonus * proximityBonus * userBoost

                    collector.add(Suggestion(
                        text = node.originalWord ?: sb.toString(),
                        score = score,
                        isCorrection = true,
                        confidence = proximityBonus.toFloat()
                    ))
                }
            }
        }

        val currRow = if (depth < rowPool.size) rowPool[depth] else DoubleArray(m + 1)
        val prevLen = sb.length
        node.children.forEach { (rawChar, child) ->
            if (!collector.markVisited()) return@forEach
            val ch = rawChar.lowercaseChar()
            currRow[0] = prevRow[0] + 0.75
            var minInRow = currRow[0]

            for (j in 1..m) {
                val subCost = charPenalty(ch, target[j - 1])
                var best = minOf(
                    prevRow[j] + 0.75,
                    currRow[j - 1] + 0.75,
                    prevRow[j - 1] + subCost
                )
                if (prevPrevRow != null && j >= 2 && ch == target[j - 2] && prevChar == target[j - 1]) {
                    val transCost = prevPrevRow[j - 2] + 0.65
                    if (transCost < best) best = transCost
                }
                currRow[j] = best
                if (best < minInRow) minInRow = best
            }

            val canContinue = minInRow <= maxDist || (prevRowMin + 0.65 <= maxDist)
            if (canContinue) {
                sb.append(rawChar)
                searchFuzzyInMemory(child, sb, target, currRow, prevRow, minInRow, ch, depth + 1, rowPool, maxDist, collector)
                sb.setLength(prevLen)
            }
        }
    }

    private fun searchFuzzyInBinaryRoot(
        buffer: ByteBuffer,
        sb: StringBuilder,
        cursor: BinaryDictionary.NodeCursor,
        target: String,
        initialRow: DoubleArray,
        rowPool: Array<DoubleArray>,
        maxDist: Double,
        collector: TopKCollector,
        langWeight: Double
    ) {
        if (target.isEmpty()) return
        val count = try { binaryDictionary.readPtNodeCount(buffer) } catch (_: Exception) { 0 }
        val tier0 = ArrayList<BinaryDictionary.ParsedNode>(4)
        val tier1 = ArrayList<BinaryDictionary.ParsedNode>(4)
        val tier2 = ArrayList<Pair<BinaryDictionary.ParsedNode, Double>>(count)

        val rawFirst = normalizeCharFast(target[0])
        val targetFirst = if (rawFirst == 'ñ') 'n' else rawFirst
        val targetSecond = target.getOrNull(1)?.let { c ->
            val n = normalizeCharFast(c)
            if (n == 'ñ') 'n' else n
        }

        repeat(count) {
            if (!buffer.hasRemaining()) return@repeat
            val node = binaryDictionary.parseNextNode(buffer, "")
            val ch = node.word.firstOrNull() ?: '\u0000'
            val normCh = normalizeCharFast(ch)
            val chKey = if (normCh == 'ñ') 'n' else normCh
            when {
                chKey == targetFirst -> tier0.add(node)
                targetSecond != null && chKey == targetSecond -> tier1.add(node)
                else -> {
                    val pen = charPenalty(ch.lowercaseChar(), target[0])
                    if (maxDist > 0.85 || pen <= maxDist) {
                        tier2.add(node to pen)
                    }
                }
            }
        }

        if (tier0.isNotEmpty()) {
            collector.setBranchBudget(5000)
            for (node in tier0) {
                if (!collector.canVisitMore()) break
                processRootFuzzyBinaryNode(
                    buffer = buffer, node = node, sb = sb, cursor = cursor, target = target,
                    initialRow = initialRow, rowPool = rowPool, maxDist = maxDist, collector = collector, langWeight = langWeight
                )
            }
        }

        if (tier1.isNotEmpty()) {
            collector.setBranchBudget(1200)
            for (node in tier1) {
                if (!collector.canVisitMore()) break
                processRootFuzzyBinaryNode(
                    buffer = buffer, node = node, sb = sb, cursor = cursor, target = target,
                    initialRow = initialRow, rowPool = rowPool, maxDist = maxDist, collector = collector, langWeight = langWeight
                )
            }
        }

        if (tier2.isNotEmpty()) {
            tier2.sortBy { it.second }
            collector.setBranchBudget(1500)
            for ((node, _) in tier2) {
                if (!collector.canVisitMore()) break
                processRootFuzzyBinaryNode(
                    buffer = buffer, node = node, sb = sb, cursor = cursor, target = target,
                    initialRow = initialRow, rowPool = rowPool, maxDist = maxDist, collector = collector, langWeight = langWeight
                )
            }
        }
    }

    private fun processRootFuzzyBinaryNode(
        buffer: ByteBuffer,
        node: BinaryDictionary.ParsedNode,
        sb: StringBuilder,
        cursor: BinaryDictionary.NodeCursor,
        target: String,
        initialRow: DoubleArray,
        rowPool: Array<DoubleArray>,
        maxDist: Double,
        collector: TopKCollector,
        langWeight: Double
    ) {
        sb.setLength(0)
        sb.append(node.word)
        processFuzzyBinarySegment(
            buffer = buffer,
            sb = sb,
            segStart = 0,
            isTerminal = node.isTerminal,
            frequency = node.frequency,
            childrenAddr = node.childrenAddr,
            addressBase = node.addressBase,
            cursor = cursor,
            target = target,
            prevRow = initialRow,
            prevPrevRow = null,
            prevRowMin = 0.0,
            prevChar = '\u0000',
            depth = 1,
            rowPool = rowPool,
            maxDist = maxDist,
            collector = collector,
            langWeight = langWeight
        )
        sb.setLength(0)
    }

    private fun searchFuzzyInBinary(
        buffer: ByteBuffer,
        sb: StringBuilder,
        cursor: BinaryDictionary.NodeCursor,
        target: String,
        prevRow: DoubleArray,
        prevPrevRow: DoubleArray?,
        prevRowMin: Double,
        prevChar: Char,
        depth: Int,
        rowPool: Array<DoubleArray>,
        maxDist: Double,
        collector: TopKCollector,
        langWeight: Double
    ) {
        if (!collector.canVisitMore()) return
        val count = try { binaryDictionary.readPtNodeCount(buffer) } catch (_: Exception) { 0 }
        val prefixLen = sb.length
        repeat(count) {
            if (!buffer.hasRemaining() || !collector.markVisited()) {
                sb.setLength(prefixLen)
                return@repeat
            }
            binaryDictionary.parseNextNodeInto(buffer, sb, prefixLen, cursor)
            processFuzzyBinarySegment(
                buffer = buffer,
                sb = sb,
                segStart = prefixLen,
                isTerminal = cursor.isTerminal,
                frequency = cursor.frequency,
                childrenAddr = cursor.childrenAddr,
                addressBase = cursor.addressBase,
                cursor = cursor,
                target = target,
                prevRow = prevRow,
                prevPrevRow = prevPrevRow,
                prevRowMin = prevRowMin,
                prevChar = prevChar,
                depth = depth,
                rowPool = rowPool,
                maxDist = maxDist,
                collector = collector,
                langWeight = langWeight
            )
        }
        sb.setLength(prefixLen)
    }

    private fun processFuzzyBinarySegment(
        buffer: ByteBuffer,
        sb: StringBuilder,
        segStart: Int,
        isTerminal: Boolean,
        frequency: Int,
        childrenAddr: Int?,
        addressBase: Int,
        cursor: BinaryDictionary.NodeCursor,
        target: String,
        prevRow: DoubleArray,
        prevPrevRow: DoubleArray?,
        prevRowMin: Double,
        prevChar: Char,
        depth: Int,
        rowPool: Array<DoubleArray>,
        maxDist: Double,
        collector: TopKCollector,
        langWeight: Double
    ) {
        val m = target.length
        val wordLen = sb.length

        var currPrevRow = prevRow
        var currPrevPrevRow = prevPrevRow
        var currPrevMin = prevRowMin
        var currPrevChar = prevChar
        var currDepth = depth
        var minInRow = Double.MAX_VALUE
        var canContinue = true

        for (idx in segStart until wordLen) {
            val ch = sb[idx].lowercaseChar()
            val currRow = if (currDepth < rowPool.size) rowPool[currDepth] else DoubleArray(m + 1)
            currRow[0] = currPrevRow[0] + 0.75
            var rowMin = currRow[0]

            for (j in 1..m) {
                val subCost = charPenalty(ch, target[j - 1])
                var best = minOf(
                    currPrevRow[j] + 0.75,
                    currRow[j - 1] + 0.75,
                    currPrevRow[j - 1] + subCost
                )
                if (currPrevPrevRow != null && j >= 2 && ch == target[j - 2] && currPrevChar == target[j - 1]) {
                    val transCost = currPrevPrevRow[j - 2] + 0.65
                    if (transCost < best) best = transCost
                }
                currRow[j] = best
                if (best < rowMin) rowMin = best
            }

            canContinue = rowMin <= maxDist || (currPrevMin + 0.65 <= maxDist)
            currPrevPrevRow = currPrevRow
            currPrevRow = currRow
            currPrevMin = rowMin
            currPrevChar = ch
            currDepth++
            minInRow = rowMin
            if (!canContinue) break
        }

        if (canContinue) {
            if (isTerminal && wordLen >= 2) {
                val totalDist = currPrevRow[m]
                if (totalDist > 0.01 && totalDist <= maxDist) {
                    val proximityBonus = 1.0 / (1.0 + totalDist)
                    val score = frequency * proximityBonus * proximityBonus * langWeight

                    collector.add(Suggestion(
                        text = sb.toString(),
                        score = score,
                        isCorrection = true,
                        confidence = (proximityBonus * langWeight).toFloat()
                    ))
                }
            }
            if (childrenAddr != null && collector.canVisitMore()) {
                val savedPos = buffer.position()
                buffer.position(addressBase + childrenAddr)
                searchFuzzyInBinary(
                    buffer = buffer,
                    sb = sb,
                    cursor = cursor,
                    target = target,
                    prevRow = currPrevRow,
                    prevPrevRow = currPrevPrevRow,
                    prevRowMin = minInRow,
                    prevChar = currPrevChar,
                    depth = currDepth,
                    rowPool = rowPool,
                    maxDist = maxDist,
                    collector = collector,
                    langWeight = langWeight
                )
                buffer.position(savedPos)
            }
        }
    }

    private fun charPenalty(c1: Char, c2: Char): Double {
        if (c1 == c2) return 0.0
        val n1 = normalizeCharFast(c1)
        val n2 = normalizeCharFast(c2)
        if (n1 == n2) {
            return if ((c1 == 'ñ' || c1 == 'Ñ') != (c2 == 'ñ' || c2 == 'Ñ')) {
                if (hasEnyeKey) 0.22 else 0.18
            } else {
                0.15
            }
        }
        val idx1 = charToMatrixIndex(n1)
        val idx2 = charToMatrixIndex(n2)
        if (idx1 >= 0 && idx2 >= 0) {
            return charPenaltyMatrix[idx1 * 27 + idx2]
        }
        return 0.85
    }

    private fun weightedDistance(s1: String, s2: String): Double {
        if (s1 == s2) return 0.0
        val n1 = stripAccents(s1)
        val n2 = stripAccents(s2)
        if (n1 == n2) return 0.15

        val len1 = s1.length
        val len2 = s2.length
        val dp = if (len1 < 32 && len2 < 32) {
            distanceDpPool.get()!!
        } else {
            Array(len1 + 1) { DoubleArray(len2 + 1) }
        }

        for (i in 0..len1) dp[i][0] = i * 0.75
        for (j in 0..len2) dp[0][j] = j * 0.75

        for (i in 1..len1) {
            for (j in 1..len2) {
                val cost = charPenalty(s1[i - 1], s2[j - 1])
                var best = minOf(
                    dp[i - 1][j] + 0.75,
                    dp[i][j - 1] + 0.75,
                    dp[i - 1][j - 1] + cost
                )
                if (i > 1 && j > 1 && s1[i - 1] == s2[j - 2] && s1[i - 2] == s2[j - 1]) {
                    val transCost = dp[i - 2][j - 2] + 0.65
                    if (transCost < best) best = transCost
                }
                dp[i][j] = best
            }
        }
        return dp[len1][len2]
    }

    // ------------------------------------------------------------------
    // Gestos & Autocorrección
    // ------------------------------------------------------------------

    fun getGestureSuggestions(
        points: List<PointF>,
        keyMap: List<CharPoint>,
        limit: Int = 5,
        previousWord: String? = null,
        prev2: String? = null,
        timestamps: List<Long> = emptyList(),
        livePreview: Boolean = false
    ): List<Suggestion> {
        if (!isBaseLoaded) return emptyList()
        val calibratedPoints = points.map { calibrationManager.calibrate(it.x, it.y) }
        val gestureResults = gestureDecoder.getGestureSuggestions(
            points = calibratedPoints,
            keyMap = keyMap,
            activeBuffers = binaryDictionary.activeBuffers,
            userDict = userDictionary,
            binaryDict = binaryDictionary,
            limit = maxOf(limit, 5),
            patternLearningManager = patternLearningManager,
            previousWord = previousWord,
            prev2 = prev2,
            timestamps = timestamps,
            livePreview = livePreview
        ).toMutableList()

        if (gestureResults.isNotEmpty() && isSpanishForContext(previousWord, prev2)) {
            val topWord = gestureResults.first().text
            val resolved = diacriticManager.resolveDiacriticCandidate(
                typedWord = topWord,
                candidates = gestureResults,
                previousWord = previousWord,
                prev2 = prev2,
                patternLearningManager = patternLearningManager,
                isKnownWordExactFn = { isKnownWordExact(it) },
                isSpanishActive = true
            )
            if (resolved != null && resolved.text.lowercase(Locale.ROOT) != topWord.lowercase(Locale.ROOT)) {
                val topFirst = gestureResults.first()
                val topScore = topFirst.score * 1.1
                val topConfidence = maxOf(resolved.confidence, topFirst.confidence)
                gestureResults.removeAll { it.text.equals(resolved.text, ignoreCase = true) }
                gestureResults.add(0, resolved.copy(score = topScore, isGesture = true, confidence = topConfidence))
            }
        }

        return gestureResults.take(limit)
    }

    private fun findExactNormalizedVariants(targetNorm: String): List<Suggestion> {
        val langsKey = activeLangsKey
        val cacheKey = "$langsKey|$targetNorm"
        accentVariantsCache.get(cacheKey)?.let { return it }

        val out = mutableListOf<Suggestion>()
        val sb = StringBuilder(targetNorm.length + 8)
        userDictionary.readLock { root ->
            collectExactNormalizedFromUserTrie(root, sb, targetNorm, 0, out)
        }
        val cursor = BinaryDictionary.NodeCursor()
        for ((_, rawBuffer, headerSize, isPrimary) in binaryDictionary.activeBuffers) {
            val dup = rawBuffer.duplicate().order(ByteOrder.BIG_ENDIAN)
            dup.position(headerSize)
            val langWeight = if (isPrimary) 1.0 else 0.95
            sb.setLength(0)
            collectExactNormalizedFromBinary(dup, targetNorm, sb, cursor, langWeight, out)
        }
        val deduped = out
            .groupBy { it.text.lowercase(Locale.ROOT) }
            .mapValues { entry -> entry.value.maxByOrNull { it.score }!! }
            .values
            .sortedByDescending { it.score }
        accentVariantsCache.put(cacheKey, deduped)
        return deduped
    }

    private fun collectExactNormalizedFromUserTrie(
        node: UserDictionary.TrieNode,
        sb: StringBuilder,
        targetNorm: String,
        depth: Int,
        out: MutableList<Suggestion>
    ) {
        if (depth == targetNorm.length) {
            if (node.isWord) {
                val currentWord = sb.toString()
                val wordLower = currentWord.lowercase(Locale.ROOT)
                val learnCount = userDictionary.getWordCount(wordLower)
                val userBoost = if (node.isUserWord) USER_WORD_BOOST else 1.0
                val learnedBoost = 1.0 + min(learnCount * LEARNED_WORD_BOOST_STEP, LEARNED_WORD_BOOST_CAP.toDouble())
                val score = node.frequency * userBoost * EXACT_MATCH_BOOST * learnedBoost
                out.add(Suggestion(
                    text = node.originalWord ?: currentWord,
                    score = score,
                    isCorrection = wordLower != targetNorm,
                    confidence = 0.95f
                ))
            }
            return
        }
        val expected = targetNorm[depth]
        node.children.forEach { (ch, child) ->
            val chNorm = normalizeCharFast(ch)
            if (chNorm == expected) {
                sb.append(ch)
                collectExactNormalizedFromUserTrie(child, sb, targetNorm, depth + 1, out)
                sb.setLength(depth)
            }
        }
    }

    private fun collectExactNormalizedFromBinary(
        buffer: ByteBuffer,
        targetNorm: String,
        sb: StringBuilder,
        cursor: BinaryDictionary.NodeCursor,
        langWeight: Double,
        out: MutableList<Suggestion>
    ) {
        val count = try { binaryDictionary.readPtNodeCount(buffer) } catch (_: Exception) { 0 }
        val prefixLen = sb.length
        repeat(count) {
            if (!buffer.hasRemaining()) {
                sb.setLength(prefixLen)
                return@repeat
            }
            binaryDictionary.parseNextNodeInto(buffer, sb, prefixLen, cursor)
            if (sb.length <= targetNorm.length) {
                var matches = true
                for (i in prefixLen until sb.length) {
                    if (normalizeCharFast(sb[i]) != targetNorm[i]) {
                        matches = false
                        break
                    }
                }
                if (matches) {
                    if (sb.length == targetNorm.length) {
                        if (cursor.isTerminal) {
                            val nodeWord = sb.toString()
                            val nodeLower = nodeWord.lowercase(Locale.ROOT)
                            val learnCount = userDictionary.getWordCount(nodeLower)
                            val userBoost = if (userDictionary.contains(nodeLower)) USER_WORD_BOOST else 1.0
                            val learnedBoost = 1.0 + min(learnCount * LEARNED_WORD_BOOST_STEP, LEARNED_WORD_BOOST_CAP.toDouble())
                            val score = cursor.frequency * EXACT_MATCH_BOOST * langWeight * userBoost * learnedBoost
                            out.add(Suggestion(
                                text = nodeWord,
                                score = score,
                                isCorrection = nodeLower != targetNorm,
                                confidence = 0.95f
                            ))
                        }
                    } else if (cursor.childrenAddr != null) {
                        val childPos = cursor.addressBase + cursor.childrenAddr!!
                        if (childPos in 0 until buffer.limit()) {
                            val savedPos = buffer.position()
                            buffer.position(childPos)
                            collectExactNormalizedFromBinary(buffer, targetNorm, sb, cursor, langWeight, out)
                            buffer.position(savedPos)
                        }
                    }
                }
            }
        }
        sb.setLength(prefixLen)
    }

    fun getAutocorrectionFromCandidates(
        typedWord: String,
        candidates: List<Suggestion>,
        previousWord: String? = null,
        prev2: String? = null
    ): Suggestion? {
        return resolveAutocorrection(
            typedWord = typedWord,
            precomputedCandidates = candidates,
            previousWord = previousWord,
            prev2 = prev2,
            touchPoints = emptyList()
        )
    }

    fun getAutocorrection(
        typedWord: String,
        previousWord: String? = null,
        prev2: String? = null,
        touchPoints: List<TouchPoint> = emptyList()
    ): Suggestion? {
        return resolveAutocorrection(
            typedWord = typedWord,
            precomputedCandidates = null,
            previousWord = previousWord,
            prev2 = prev2,
            touchPoints = touchPoints
        )
    }

    private fun resolveAutocorrection(
        typedWord: String,
        precomputedCandidates: List<Suggestion>?,
        previousWord: String?,
        prev2: String?,
        touchPoints: List<TouchPoint>
    ): Suggestion? {
        if (!isBaseLoaded) return null
        val sanitized = WordSanitizer.sanitizeToken(typedWord)
        val cleaned = sanitized.cleanWord
        val isSpanish = isSpanishForContext(previousWord, prev2, cleaned)
        if (!isSpanish) {
            if (cleaned == "i" || cleaned == "im" || cleaned == "i'm" || cleaned == "i'll" || cleaned == "i've" || cleaned == "i'd" ||
                cleaned == "i’m" || cleaned == "i’ll" || cleaned == "i’ve" || cleaned == "i’d"
            ) {
                return autocorrector.getAutocorrection(typedWord, emptyList(), previousWord, prev2)
            }
        }
        val isDiacritic = isSpanish && diacriticManager.isDiacriticWord(cleaned)
        if (cleaned.length < 2 && !isDiacritic) return null
        if (WordSanitizer.isAutocorrectImmune(typedWord, cleaned)) return null

        val lower = cleaned.lowercase(Locale.ROOT)
        if (!isSpanish) {
            if (isKnownWordExact(cleaned)) return null
        } else {
            val norm = stripAccents(lower)
            if (lower != norm) {
                if (isKnownWordExact(cleaned)) return null
            } else {
                val accentVariants = findExactNormalizedVariants(norm)
                val exactKnown = accentVariants.any { it.text.lowercase(Locale.ROOT) == norm }
                if (!userDictionary.isWordInTrie(norm)) {
                    knownExactCache.put("$activeLangsKey|$norm", exactKnown)
                }
                if (exactKnown || accentVariants.any { it.text.lowercase(Locale.ROOT) != norm }) {
                    val casedCandidates = accentVariants.map { it.copy(text = matchCase(cleaned, it.text)) }
                    return autocorrector.getAutocorrection(
                        typedWord = typedWord,
                        candidates = casedCandidates,
                        previousWord = previousWord,
                        prev2 = prev2
                    )
                }
            }
        }

        val candidates = precomputedCandidates
            ?: getSuggestions(typedWord, previousWord = previousWord, prev2 = prev2, touchPoints = touchPoints, limit = 15)
        return autocorrector.getAutocorrection(
            typedWord = typedWord,
            candidates = candidates,
            previousWord = previousWord,
            prev2 = prev2
        )
    }

    fun warmBigramIndices() {
        binaryDictionary.warmBigramIndices()
    }

    fun getBinaryBigramPredictions(previousWord: String, limit: Int = 5): List<Pair<String, Double>> {
        return binaryDictionary.getBinaryBigramPredictions(previousWord, limit, stripAccentsFn = { stripAccents(it) })
    }

    private fun matchCase(input: String, suggestion: String): String {
        if (input.isEmpty() || suggestion.isEmpty()) return suggestion
        if (suggestion.contains('@')) return suggestion
        val isAllUpper = input.length > 1 && input.all { it.isUpperCase() }
        val isFirstUpper = input[0].isUpperCase()
        return when {
            isAllUpper -> suggestion.uppercase(Locale.ROOT)
            isFirstUpper -> suggestion.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
            suggestion.any { it.isUpperCase() } -> suggestion
            else -> patternLearningManager.resolveProperCase(suggestion.lowercase(Locale.ROOT))
        }
    }

    // ------------------------------------------------------------------
    // Aprendizaje
    // ------------------------------------------------------------------

    fun clearCaches() {
        lexicalCache.evictAll()
        predictionCache.evictAll()
        knownExactCache.evictAll()
        baseWordCache.evictAll()
        binaryFreqCache.evictAll()
        accentVariantsCache.evictAll()
    }

    private fun invalidatePredictionCacheForContext(learnedLower: String, prev1: String?) {
        val normPrev1 = prev1?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val p1Marker = if (normPrev1.isNotEmpty()) "_p1:${normPrev1}_" else null
        val learnedCurrMarker = "curr:${learnedLower}_"
        val learnedP1Marker = "_p1:${learnedLower}_"
        val keys = predictionCache.snapshot().keys
        for (key in keys) {
            if ((p1Marker != null && key.contains(p1Marker)) ||
                key.startsWith(learnedCurrMarker) ||
                key.contains(learnedP1Marker)
            ) {
                predictionCache.remove(key)
            }
        }
    }

    fun flushPendingWrites(blocking: Boolean = false) {
        userDictionary.flushPendingSave(blocking)
        patternLearningManager.flushPendingSave(blocking)
    }

    fun isLearnedWord(word: String): Boolean {
        val clean = WordSanitizer.sanitizeToken(word).cleanWord.lowercase(Locale.ROOT)
        return clean.isNotEmpty() &&
            (userDictionary.contains(clean) || (!isBaseDictionaryWord(clean) && patternLearningManager.hasUnigram(clean)))
    }

    fun getAccentedBaseWord(word: String): String? {
        val norm = stripAccents(word.lowercase(Locale.ROOT))
        if (norm.isEmpty()) return null
        val variants = findExactNormalizedVariants(norm)
        val accentedVariants = variants.filter { it.text.lowercase(Locale.ROOT) != norm }
        if (accentedVariants.isEmpty()) return null
        for ((variantText) in accentedVariants) {
            if (!userDictionary.contains(variantText.lowercase(Locale.ROOT)) || isBaseDictionaryWord(variantText)) {
                return variantText
            }
        }
        return null
    }

    fun learnFromInput(word: String, prev1: String? = null, prev2: String? = null, boostImmediate: Boolean = false) {
        val sanitized = WordSanitizer.sanitizeToken(word)
        val trimmed = sanitized.cleanWord.trim()
        val w = trimmed.lowercase(Locale.ROOT)
        if (!WordSanitizer.isAutoLearnableWord(trimmed)) return

        // Solo sustituir por la versión con tilde cuando la forma escrita NO existe como palabra válida sin tilde
        // y NO es un par diacrítico (así "cancion" -> "canción", pero "esta", "paso", "él", "que" se aprenden tal cual fueron usados).
        val exactKnown = isKnownWordExact(w)
        val effectiveSpanish = isSpanishForContext(prev1, prev2, trimmed)
        val targetWord = if (!w.contains('@') && !w.any { it.isDigit() } && !exactKnown && (!effectiveSpanish || !diacriticManager.isDiacriticWord(w))) {
            if (effectiveSpanish) getAccentedBaseWord(w) ?: trimmed else trimmed
        } else {
            trimmed
        }
        val targetLower = targetWord.lowercase(Locale.ROOT)

        patternLearningManager.recordSequence(prev2, prev1, targetWord)

        // Si la palabra ya pertenece al diccionario del teclado (base/sistema),
        // no debe guardarse en el diccionario personal del usuario bajo ninguna circunstancia.
        val knownInBase = (exactKnown && !userDictionary.contains(w)) ||
            isBaseDictionaryWord(targetLower) ||
            (targetLower != w && isBaseDictionaryWord(w))
        if (knownInBase) {
            invalidatePredictionCacheForContext(targetLower, prev1)
            return
        }

        val count = userDictionary.recordWordCount(targetLower)

        if (boostImmediate || count >= MIN_LEARN_COUNT || userDictionary.contains(targetLower)) {
            if (!userDictionary.contains(targetLower) || boostImmediate) {
                userDictionary.addUserWord(
                    targetWord,
                    frequency = if (boostImmediate) 175 else 110,
                    immediateSave = false
                )
                lexicalCache.evictAll()
                knownExactCache.evictAll()
                accentVariantsCache.evictAll()
                predictionCache.evictAll()
                return
            }
        }
        invalidatePredictionCacheForContext(targetLower, prev1)
    }

    fun unlearnCorrection(word: String, prev1: String? = null, prev2: String? = null) {
        val sanitized = WordSanitizer.sanitizeToken(word)
        val clean = sanitized.cleanWord.trim()
        if (clean.length < 2) return

        patternLearningManager.unlearnSequence(prev2, prev1, clean)
        userDictionary.unlearnAutoLearnedWord(clean)
        lexicalCache.evictAll()
        predictionCache.evictAll()
        knownExactCache.evictAll()
        accentVariantsCache.evictAll()
    }

    fun removeLearnedWord(word: String) {
        val sanitized = WordSanitizer.sanitizeToken(word)
        val clean = sanitized.cleanWord.trim()
        if (clean.isEmpty()) return

        userDictionary.removeUserWord(clean)
        patternLearningManager.removeWord(clean)
        lexicalCache.evictAll()
        predictionCache.evictAll()
        knownExactCache.evictAll()
        accentVariantsCache.evictAll()
    }

    fun addUserWord(word: String) {
        userDictionary.addUserWord(word, frequency = 380)
        lexicalCache.evictAll()
        predictionCache.evictAll()
        knownExactCache.evictAll()
        accentVariantsCache.evictAll()
    }

    fun updateUserWord(oldWord: String, newWord: String) {
        if (!userDictionary.updateUserWord(oldWord, newWord)) return
        if (!oldWord.trim().equals(newWord.trim(), ignoreCase = true)) {
            patternLearningManager.removeWord(oldWord)
        }
        lexicalCache.evictAll()
        predictionCache.evictAll()
        knownExactCache.evictAll()
        accentVariantsCache.evictAll()
    }

    fun removeUserWord(word: String) {
        userDictionary.removeUserWord(word)
        patternLearningManager.removeWord(word)
        lexicalCache.evictAll()
        predictionCache.evictAll()
        knownExactCache.evictAll()
        accentVariantsCache.evictAll()
    }

    fun getUserWordEntries(): List<UserWordEntry> = userDictionary.getUserWordEntries().map { UserWordEntry(it.word, it.timestamp) }

    fun getUserWords(): List<String> = userDictionary.getUserWords()

    fun removeAllUserWords() {
        userDictionary.removeAllUserWords()
        lexicalCache.evictAll()
        predictionCache.evictAll()
        knownExactCache.evictAll()
        accentVariantsCache.evictAll()
    }

    fun reloadUserDataFromDisk(reloadUserDict: Boolean = true, reloadNgrams: Boolean = true) {
        if (reloadUserDict) {
            userDictionary.loadUserDictionary()
            isUserLoaded = true
            lastPurgedLangsKey = ""
            try {
                context.getSharedPreferences(PREFS_ENGINE_META, Context.MODE_PRIVATE).edit {
                    remove(KEY_LAST_PURGED_LANGS)
                }
            } catch (_: Exception) {}
        }
        if (reloadNgrams) {
            patternLearningManager.reloadFromDisk()
        }
        clearCaches()
    }
}

package com.example.mantiskeyboard.logic.engine

import android.content.Context
import android.graphics.PointF
import android.util.Log
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.ln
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
        private const val FUZZY_MAX_CANDIDATES = 400
        private const val MIN_LEARN_COUNT = 2

        // Pesos de scoring
        private const val USER_WORD_BOOST = 2.6
        private const val EXACT_PREFIX_BOOST = 1.0
        private const val EXACT_MATCH_BOOST = 10.0
        private const val ACCENT_MATCH_BOOST = 10.0
        private const val LEARNED_WORD_BOOST_STEP = 0.05
        private const val LEARNED_WORD_BOOST_CAP = 10

        fun stripAccents(str: String): String {
            if (str.isEmpty()) return str
            val sb = java.lang.StringBuilder(str.length)
            for (ch in str) {
                val replacement = when (ch) {
                    'á', 'Á' -> if (ch.isUpperCase()) 'A' else 'a'
                    'é', 'É' -> if (ch.isUpperCase()) 'E' else 'e'
                    'í', 'Í' -> if (ch.isUpperCase()) 'I' else 'i'
                    'ó', 'Ó' -> if (ch.isUpperCase()) 'O' else 'o'
                    'ú', 'Ú', 'ü', 'Ü' -> if (ch.isUpperCase()) 'U' else 'u'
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
    private val calibrationManager = TouchCalibrationManager()
    private val beamSearchDecoder = BeamSearchDecoder(calibrationManager)
    private val diacriticManager = DiacriticManager()

    private val gestureDecoder = GestureDecoder { stripAccents(it) }
    private val autocorrector = Autocorrector(
        diacriticManager = diacriticManager,
        patternLearningManager = patternLearningManager,
        isKnownWordFn = { isKnownWord(it) },
        isKnownWordExactFn = { isKnownWordExact(it) },
        weightedDistanceFn = { s1, s2 -> weightedDistance(s1, s2) }
    )

    @Volatile private var keyCenters: Map<Char, PointF> = emptyMap()
    private val predictionCache = LruCache<String, List<Suggestion>>(CACHE_SIZE)

    @Volatile private var isBaseLoaded = false
    @Volatile private var isUserLoaded = false
    @Volatile private var currentLanguage = "es"

    fun updateKeyCenters(centers: Map<Char, PointF>) {
        this.keyCenters = centers
    }

    fun resetCalibration() {
        calibrationManager.reset()
        predictionCache.evictAll()
    }

    fun setLayoutType(type: String) {
        predictionCache.evictAll()
    }

    fun registerConfirmedWordTouch(touchPoints: List<TouchPoint>, confirmedWord: String) {
        if (touchPoints.size != confirmedWord.length) return
        val minLen = minOf(touchPoints.size, confirmedWord.length)
        val centers = keyCenters
        for (i in 0 until minLen) {
            val char = stripAccents(confirmedWord[i].lowercaseChar().toString()).firstOrNull() ?: confirmedWord[i].lowercaseChar()
            val center = centers[char]
            if (center != null) {
                calibrationManager.registerTouchSample(
                    touchX = touchPoints[i].x,
                    touchY = touchPoints[i].y,
                    keyCenterX = center.x,
                    keyCenterY = center.y
                )
            }
        }
    }

    suspend fun initialize(
        lang: String = currentLanguage,
        secondaryLangs: List<String> = emptyList(),
        forceUserDictReload: Boolean = false,
        includeBase: Boolean = true
    ) {
        val targetLangs = if (secondaryLangs.isNotEmpty()) {
            listOf(lang) + secondaryLangs.filter { it != lang }
        } else {
            listOf(lang)
        }

        val currentLoadedLangs = binaryDictionary.activeBuffers.map { it.langCode }
        val primaryChanged = currentLanguage != lang
        val languagesChanged = currentLoadedLangs != targetLangs

        if (!forceUserDictReload && isUserLoaded && isBaseLoaded && !primaryChanged && !languagesChanged) return

        currentLanguage = lang
        predictionCache.evictAll()

        withContext(Dispatchers.IO) {
            if (forceUserDictReload || !isUserLoaded) {
                userDictionary.loadUserDictionary()
                isUserLoaded = true
            }
            if (includeBase && (!isBaseLoaded || primaryChanged || languagesChanged)) {
                binaryDictionary.loadDictionaries(context, lang, secondaryLangs)
                isBaseLoaded = binaryDictionary.activeBuffers.isNotEmpty()
            }
            if (isBaseLoaded) {
                purgeBaseWordsFromUserDictionary()
            }
        }
    }

    private fun purgeBaseWordsFromUserDictionary() {
        val userWords = userDictionary.getUserWords()
        var purgedAny = false
        for (w in userWords) {
            if (isBaseDictionaryWord(w)) {
                userDictionary.removeUserWord(w)
                purgedAny = true
            }
        }
        if (purgedAny) {
            userDictionary.saveUserDictionaryNow()
            predictionCache.evictAll()
        }
    }

    // ------------------------------------------------------------------
    // Consultas
    // ------------------------------------------------------------------

    fun isKnownWord(word: String): Boolean {
        val lower = word.lowercase()
        val norm = stripAccents(lower)

        if (userDictionary.isWordInTrie(lower) || (norm != lower && userDictionary.isWordInTrie(norm))) {
            return true
        }
        return isKnownWordInBinary(lower) || (norm != lower && isKnownWordInBinary(norm))
    }

    /**
     * Comprueba si la palabra exacta (respetando presencia o ausencia de tildes) existe en el diccionario.
     * Permite diferenciar palabras con tilde obligatoria ("canción" existe, "cancion" NO existe)
     * de homógrafos reales ("paso" y "pasó" existen ambos; "esta" y "está" existen ambos).
     */
    fun isKnownWordExact(word: String): Boolean {
        val lower = word.lowercase()
        if (userDictionary.isWordInTrie(lower)) return true
        return isKnownWordExactInBinary(lower)
    }

    fun isBaseDictionaryWord(word: String): Boolean {
        val lower = word.lowercase()
        return isKnownWordExactInBinary(lower) || isKnownWordInBinary(lower)
    }

    private fun isKnownWordExactInBinary(targetLower: String): Boolean {
        val targetNorm = stripAccents(targetLower)
        for (langBuf in binaryDictionary.activeBuffers) {
            val buffer = langBuf.buffer.duplicate().order(ByteOrder.BIG_ENDIAN)
            buffer.position(langBuf.headerSize)
            if (isKnownWordExactInBinaryRecursive(buffer, targetLower, targetNorm, "")) return true
        }
        return false
    }

    private fun isKnownWordExactInBinaryRecursive(
        buffer: ByteBuffer,
        targetLower: String,
        targetNorm: String,
        prefix: String
    ): Boolean {
        val count = try { binaryDictionary.readPtNodeCount(buffer) } catch (_: Exception) { 0 }
        repeat(count) {
            if (!buffer.hasRemaining()) return false
            val node = binaryDictionary.parseNextNode(buffer, prefix)
            val nodeLower = node.word.lowercase()
            val nodeNorm = stripAccents(nodeLower)

            if (node.isTerminal && nodeLower == targetLower) {
                return true
            }

            if ((targetLower.startsWith(nodeLower) || targetNorm.startsWith(nodeNorm)) && node.childrenAddr != null) {
                val savedPos = buffer.position()
                buffer.position(node.addressBase + node.childrenAddr)
                if (isKnownWordExactInBinaryRecursive(buffer, targetLower, targetNorm, node.word)) return true
                buffer.position(savedPos)
            }
        }
        return false
    }

    private fun isKnownWordInBinary(target: String): Boolean {
        val targetLower = target.lowercase()
        val targetNorm = stripAccents(targetLower)
        for (langBuf in binaryDictionary.activeBuffers) {
            val buffer = langBuf.buffer.duplicate().order(ByteOrder.BIG_ENDIAN)
            buffer.position(langBuf.headerSize)
            if (isKnownWordInBinaryRecursive(buffer, targetLower, targetNorm, "")) return true
        }
        return false
    }

    private fun isKnownWordInBinaryRecursive(
        buffer: ByteBuffer,
        targetLower: String,
        targetNorm: String,
        prefix: String
    ): Boolean {
        val count = try { binaryDictionary.readPtNodeCount(buffer) } catch (_: Exception) { 0 }
        repeat(count) {
            if (!buffer.hasRemaining()) return false
            val node = binaryDictionary.parseNextNode(buffer, prefix)
            val nodeLower = node.word.lowercase()
            val nodeNorm = stripAccents(nodeLower)

            if (node.isTerminal && (nodeLower == targetLower || nodeNorm == targetNorm)) {
                return true
            }

            if ((targetLower.startsWith(nodeLower) || targetNorm.startsWith(nodeNorm)) && node.childrenAddr != null) {
                val savedPos = buffer.position()
                buffer.position(node.addressBase + node.childrenAddr)
                if (isKnownWordInBinaryRecursive(buffer, targetLower, targetNorm, node.word)) return true
                buffer.position(savedPos)
            }
        }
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
        limit: Int = 5
    ): List<Suggestion> {
        if (!isBaseLoaded) return emptyList()

        val sanitized = WordSanitizer.sanitizeToken(currentWord)
        val lowPrefix = sanitized.cleanWord.lowercase()

        val activeLangsKey = binaryDictionary.activeBuffers.joinToString(",") { it.langCode }
        val tpHash = if (touchPoints.isNotEmpty()) {
            touchPoints.joinToString(";") { "${(it.x / 10).toInt()},${(it.y / 10).toInt()}" }
        } else ""

        val cacheKey = "curr:${lowPrefix}_p1:${previousWord}_p2:${prev2}_tp:${tpHash}_langs:$activeLangsKey"
        predictionCache.get(cacheKey)?.let { cached ->
            return cached.take(limit).map { it.copy(text = matchCase(sanitized.cleanWord, it.text)) }
        }

        val result = mutableListOf<Suggestion>()

        // 1. Predicción N-Gramas de siguiente palabra
        if (lowPrefix.isEmpty() && !previousWord.isNullOrEmpty()) {
            val localPredictions = patternLearningManager.predictNextWords(prev2, previousWord, limit = limit, language = currentLanguage)
            val binaryPredictions = binaryDictionary.getBinaryBigramPredictions(previousWord, limit = limit) { stripAccents(it) }

            val mergedMap = LinkedHashMap<String, Double>()
            localPredictions.forEach { (nextWord, score) -> mergedMap[nextWord.lowercase()] = score }
            binaryPredictions.forEach { (nextWord, score) ->
                val key = nextWord.lowercase()
                mergedMap[key] = maxOf(mergedMap[key] ?: 0.0, score)
            }

            mergedMap.entries.sortedByDescending { it.value }.take(limit).forEach { (nextWord, score) ->
                result.add(Suggestion(nextWord, score, isCorrection = false, isNextWord = true, confidence = 0.85f))
            }

            if (result.size < limit) {
                val fallbacks = patternLearningManager.getTopFallbackWords(currentLanguage, limit - result.size, result.map { it.text.lowercase() }.toSet())
                var fallbackScore = 15.0
                for (word in fallbacks) {
                    if (result.size >= limit) break
                    result.add(Suggestion(word, fallbackScore, isCorrection = false, isNextWord = true, confidence = 0.80f))
                    fallbackScore = maxOf(1.0, fallbackScore - 2.0)
                }
            }
        }

        if (lowPrefix.isNotEmpty()) {
            // 2. Coincidencias de prefijo (tolerante a tildes iniciales e intermedias)
            findPrefixMatches(lowPrefix, result)

            // 3. Corrección fuzzy
            val fuzzyMaxDist = when {
                lowPrefix.length <= 2 -> 0.4
                lowPrefix.length <= 4 -> 0.9
                else -> 1.6
            }
            result.addAll(findFuzzyMatches(lowPrefix, fuzzyMaxDist))
        }

        // 4. Deduplicación inicial antes de re-evaluación probabilística
        val dedupedCandidates = result
            .groupBy { it.text.lowercase() }
            .mapValues { entry -> entry.value.maxByOrNull { it.score }!! }
            .values
            .sortedByDescending { it.score }
            .toMutableList()

        // 5. Re-evaluación probabilística con Beam Search y Modelo Espacial
        val centers = keyCenters
        if (touchPoints.size == lowPrefix.length && touchPoints.isNotEmpty() && centers.isNotEmpty() && dedupedCandidates.isNotEmpty()) {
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
                val origMap = dedupedCandidates.associateBy { it.text.lowercase() }
                dedupedCandidates.clear()
                dedupedCandidates.addAll(ranked.map { candidate ->
                    val orig = origMap[candidate.word.lowercase()]
                    val isCorr = orig?.isCorrection ?: false
                    val conf = orig?.confidence ?: 0.85f
                    Suggestion(candidate.word, candidate.totalScore, isCorrection = isCorr, confidence = conf)
                })
            }
        } else if (lowPrefix.isNotEmpty() && (!previousWord.isNullOrEmpty() || !prev2.isNullOrEmpty())) {
            // Aplicar multiplicador de contexto N-grama incluso cuando no hay touchPoints espaciales
            for (i in dedupedCandidates.indices) {
                val cand = dedupedCandidates[i]
                val ctxScore = patternLearningManager.calculateContextScore(cand.text.lowercase(), previousWord, prev2)
                if (ctxScore != 1.0) {
                    dedupedCandidates[i] = cand.copy(score = cand.score * ctxScore)
                }
            }
            dedupedCandidates.sortByDescending { it.score }
        }

        // 6. Resolución gramatical y contextual de tildes y diacríticos
        if (lowPrefix.length >= 2 && dedupedCandidates.isNotEmpty()) {
            val resolvedDiacritic = diacriticManager.resolveDiacriticCandidate(
                typedWord = sanitized.cleanWord,
                candidates = dedupedCandidates,
                previousWord = previousWord,
                prev2 = prev2,
                patternLearningManager = patternLearningManager,
                isKnownWordExactFn = { isKnownWordExact(it) }
            )

            if (resolvedDiacritic != null) {
                val topScore = (dedupedCandidates.firstOrNull()?.score ?: 100.0) * 1.25
                val winnerLower = resolvedDiacritic.text.lowercase()
                val normPrefix = stripAccents(lowPrefix)

                // Si la palabra tiene ambas variantes válidas (par diacrítico o homógrafo), asegurar que la contraparte
                // esté disponible como segunda opción para las cápsulas de sugerencias
                val isDiacritic = diacriticManager.isDiacriticWord(normPrefix)
                val counterpartSuggestion = if (isDiacritic || isKnownWordExact(normPrefix)) {
                    val existingCounterpart = dedupedCandidates.find { cand ->
                        val cl = cand.text.lowercase()
                        stripAccents(cl) == normPrefix && cl != winnerLower
                    }
                    existingCounterpart ?: diacriticManager.getDiacriticCounterpart(winnerLower)?.let { cp ->
                        Suggestion(cp, topScore * 0.85, isCorrection = false, confidence = 0.85f)
                    }
                } else null

                dedupedCandidates.removeAll { it.text.lowercase() == winnerLower }
                if (counterpartSuggestion != null) {
                    dedupedCandidates.removeAll { it.text.lowercase() == counterpartSuggestion.text.lowercase() }
                    dedupedCandidates.add(0, counterpartSuggestion.copy(score = topScore * 0.9))
                }
                dedupedCandidates.add(0, resolvedDiacritic.copy(score = topScore))
            }
        }

        val finalResult = dedupedCandidates
            .take(maxOf(limit, 5))

        predictionCache.put(cacheKey, finalResult)
        return finalResult.take(limit).map { it.copy(text = matchCase(sanitized.cleanWord, it.text)) }
    }

    private fun findPrefixMatches(prefix: String, result: MutableList<Suggestion>) {
        val targetNorm = stripAccents(prefix.lowercase())
        val userTypedAccents = prefix.lowercase() != targetNorm

        userDictionary.readLock { root ->
            searchPrefixInUserTrie(root, "", prefix.lowercase(), targetNorm, userTypedAccents, result)
        }

        for (langBuf in binaryDictionary.activeBuffers) {
            val dup = langBuf.buffer.duplicate().order(ByteOrder.BIG_ENDIAN)
            dup.position(langBuf.headerSize)
            val langWeight = if (langBuf.isPrimary) 1.0 else 0.95
            searchPrefixInBinary(dup, prefix, "", result, langWeight)
        }
    }

    private fun searchPrefixInUserTrie(
        node: UserDictionary.TrieNode,
        currentWord: String,
        targetLower: String,
        targetNorm: String,
        userTypedAccents: Boolean,
        result: MutableList<Suggestion>
    ) {
        if (result.size >= TOP_K_LIMIT) return
        val depth = currentWord.length
        if (depth < targetLower.length) {
            val expectedChar = targetLower[depth]
            val expectedNorm = targetNorm[depth]
            node.children.forEach { (char, child) ->
                val charNorm = stripAccents(char.toString()).firstOrNull() ?: char
                val matches = if (userTypedAccents) char == expectedChar else charNorm == expectedNorm
                if (matches) {
                    searchPrefixInUserTrie(child, currentWord + char, targetLower, targetNorm, userTypedAccents, result)
                }
            }
        } else {
            collectAllFromNode(node, currentWord, targetLower, result)
        }
    }

    private fun collectAllFromNode(
        node: UserDictionary.TrieNode,
        word: String,
        target: String,
        result: MutableList<Suggestion>
    ) {
        if (result.size >= TOP_K_LIMIT) return

        if (node.isWord) {
            val wordLower = word.lowercase()
            val targetLower = target.lowercase()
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

            val score = node.frequency * userBoost * exactBoost * learnedBoost
            val displayWord = node.originalWord ?: word

            result.add(Suggestion(
                text = displayWord,
                score = score,
                isCorrection = isAccentMatch,
                confidence = if (isExact || isAccentMatch) 0.95f else 0.85f
            ))
        }

        node.children.forEach { (char, child) ->
            collectAllFromNode(child, word + char, target, result)
        }
    }

    private fun searchPrefixInBinary(
        buffer: ByteBuffer,
        target: String,
        prefix: String,
        result: MutableList<Suggestion>,
        langWeight: Double
    ) {
        if (result.size >= TOP_K_LIMIT) return

        val targetLower = target.lowercase()
        val targetNorm = stripAccents(targetLower)
        val userTypedAccents = targetLower != targetNorm

        val count = try { binaryDictionary.readPtNodeCount(buffer) } catch (_: Exception) { 0 }
        repeat(count) {
            if (!buffer.hasRemaining()) return@repeat
            val node = binaryDictionary.parseNextNode(buffer, prefix)
            val nodeLower = node.word.lowercase()
            val nodeNorm = stripAccents(nodeLower)

            val matchesPrefix = if (userTypedAccents) {
                nodeLower.startsWith(targetLower)
            } else {
                nodeNorm.startsWith(targetNorm)
            }

            val shouldDescend = if (userTypedAccents) {
                targetLower.startsWith(nodeLower)
            } else {
                targetNorm.startsWith(nodeNorm)
            }

            if (matchesPrefix) {
                if (node.isTerminal) {
                    val isExactMatch = nodeLower == targetLower
                    val isAccentMatch = !isExactMatch && nodeNorm == targetNorm

                    val exactBoost = when {
                        isExactMatch -> EXACT_MATCH_BOOST
                        isAccentMatch -> ACCENT_MATCH_BOOST
                        else -> EXACT_PREFIX_BOOST
                    }

                    val learnCount = userDictionary.getWordCount(nodeLower)
                    val userBoost = if (userDictionary.contains(nodeLower)) USER_WORD_BOOST else 1.0
                    val learnedBoost = 1.0 + min(learnCount * LEARNED_WORD_BOOST_STEP, LEARNED_WORD_BOOST_CAP.toDouble())

                    val score = node.frequency * exactBoost * langWeight * userBoost * learnedBoost
                    val confidence = if (isExactMatch || isAccentMatch) 0.95f else 0.85f

                    result.add(Suggestion(
                        text = node.word,
                        score = score,
                        isCorrection = isAccentMatch,
                        confidence = confidence
                    ))
                }
                if (node.childrenAddr != null) {
                    val savedPos = buffer.position()
                    buffer.position(node.addressBase + node.childrenAddr)
                    collectAllFromBinary(buffer, node.word, target, result, langWeight)
                    buffer.position(savedPos)
                }
            } else if (shouldDescend && node.childrenAddr != null) {
                val savedPos = buffer.position()
                buffer.position(node.addressBase + node.childrenAddr)
                searchPrefixInBinary(buffer, target, node.word, result, langWeight)
                buffer.position(savedPos)
            }
        }
    }

    private fun collectAllFromBinary(
        buffer: ByteBuffer,
        prefix: String,
        target: String,
        result: MutableList<Suggestion>,
        langWeight: Double
    ) {
        if (result.size >= TOP_K_LIMIT) return

        val count = try { binaryDictionary.readPtNodeCount(buffer) } catch (_: Exception) { 0 }
        repeat(count) {
            if (!buffer.hasRemaining()) return@repeat
            val node = binaryDictionary.parseNextNode(buffer, prefix)
            val nodeLower = node.word.lowercase()

            if (node.isTerminal) {
                val learnCount = userDictionary.getWordCount(nodeLower)
                val userBoost = if (userDictionary.contains(nodeLower)) USER_WORD_BOOST else 1.0
                val learnedBoost = 1.0 + min(learnCount * LEARNED_WORD_BOOST_STEP, LEARNED_WORD_BOOST_CAP.toDouble())

                val score = node.frequency * EXACT_PREFIX_BOOST * langWeight * userBoost * learnedBoost

                result.add(Suggestion(
                    text = node.word,
                    score = score,
                    isCorrection = false,
                    confidence = 0.80f
                ))
            }

            if (node.childrenAddr != null) {
                val savedPos = buffer.position()
                buffer.position(node.addressBase + node.childrenAddr)
                collectAllFromBinary(buffer, node.word, target, result, langWeight)
                buffer.position(savedPos)
            }
        }
    }

    private fun findFuzzyMatches(typed: String, maxDist: Double): List<Suggestion> {
        val fuzzyResults = mutableListOf<Suggestion>()
        val target = typed.lowercase()

        userDictionary.readLock { root ->
            searchFuzzyInMemory(root, "", target, 0.0, maxDist, fuzzyResults)
        }

        for (langBuf in binaryDictionary.activeBuffers) {
            val dup = langBuf.buffer.duplicate().order(ByteOrder.BIG_ENDIAN)
            dup.position(langBuf.headerSize)
            val langWeight = if (langBuf.isPrimary) 1.0 else 0.85
            searchFuzzyInBinary(dup, "", target, 0.0, maxDist, fuzzyResults, langWeight)
        }

        return fuzzyResults
    }

    private fun searchFuzzyInMemory(
        node: UserDictionary.TrieNode,
        currentWord: String,
        target: String,
        accumDist: Double,
        maxDist: Double,
        results: MutableList<Suggestion>
    ) {
        if (accumDist > maxDist || results.size >= FUZZY_MAX_CANDIDATES) return

        if (node.isWord && currentWord.length >= 2) {
            val lenDiff = abs(currentWord.length - target.length)
            val totalDist = accumDist + lenDiff * 0.75
            if (totalDist <= maxDist) {
                val proximityBonus = 1.0 / (1.0 + totalDist)
                val userBoost = if (node.isUserWord) USER_WORD_BOOST else 1.0
                val score = node.frequency * proximityBonus * userBoost

                results.add(Suggestion(
                    text = currentWord,
                    score = score,
                    isCorrection = true,
                    confidence = proximityBonus.toFloat()
                ))
            }
        }

        node.children.forEach { (char, child) ->
            val pos = currentWord.length
            val penalty = if (pos < target.length) {
                charPenalty(char, target[pos])
            } else {
                0.75
            }
            val nextDist = accumDist + penalty
            if (nextDist <= maxDist) {
                searchFuzzyInMemory(child, currentWord + char, target, nextDist, maxDist, results)
            }
        }
    }

    private fun searchFuzzyInBinary(
        buffer: ByteBuffer,
        prefix: String,
        target: String,
        accumDist: Double,
        maxDist: Double,
        results: MutableList<Suggestion>,
        langWeight: Double
    ) {
        if (accumDist > maxDist || results.size >= FUZZY_MAX_CANDIDATES) return

        val count = try { binaryDictionary.readPtNodeCount(buffer) } catch (_: Exception) { 0 }
        repeat(count) {
            if (!buffer.hasRemaining()) return@repeat
            val node = binaryDictionary.parseNextNode(buffer, prefix)
            val segment = node.word.substring(prefix.length)

            var segmentDist = 0.0
            var currPos = prefix.length

            for (ch in segment) {
                val pen = if (currPos < target.length) charPenalty(ch, target[currPos]) else 0.75
                segmentDist += pen
                currPos++
            }

            val newDist = accumDist + segmentDist

            if (newDist <= maxDist) {
                if (node.isTerminal && node.word.length >= 2) {
                    val lenDiff = abs(node.word.length - target.length)
                    val totalDist = newDist + lenDiff * 0.75

                    if (totalDist <= maxDist) {
                        val proximityBonus = 1.0 / (1.0 + totalDist)
                        val score = node.frequency * proximityBonus * langWeight

                        results.add(Suggestion(
                            text = node.word,
                            score = score,
                            isCorrection = true,
                            confidence = (proximityBonus * langWeight).toFloat()
                        ))
                    }
                }
                if (node.childrenAddr != null) {
                    val savedPos = buffer.position()
                    buffer.position(node.addressBase + node.childrenAddr)
                    searchFuzzyInBinary(buffer, node.word, target, newDist, maxDist, results, langWeight)
                    buffer.position(savedPos)
                }
            }
        }
    }

    private fun charPenalty(c1: Char, c2: Char): Double {
        if (c1 == c2) return 0.0
        val norm1 = stripAccents(c1.toString())
        val norm2 = stripAccents(c2.toString())
        if (norm1 == norm2) return 0.15

        val k1 = norm1.firstOrNull()?.lowercaseChar() ?: c1.lowercaseChar()
        val k2 = norm2.firstOrNull()?.lowercaseChar() ?: c2.lowercaseChar()
        val p1 = keyCenters[k1]
        val p2 = keyCenters[k2]
        if (p1 != null && p2 != null) {
            val dx = (p1.x - p2.x).toDouble()
            val dy = (p1.y - p2.y).toDouble()
            val dist = kotlin.math.sqrt(dx * dx + dy * dy)
            return (dist / 120.0).coerceIn(0.25, 0.9)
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
        val dp = Array(len1 + 1) { DoubleArray(len2 + 1) }

        for (i in 0..len1) dp[i][0] = i * 0.75
        for (j in 0..len2) dp[0][j] = j * 0.75

        for (i in 1..len1) {
            for (j in 1..len2) {
                val cost = charPenalty(s1[i - 1], s2[j - 1])
                dp[i][j] = minOf(
                    dp[i - 1][j] + 0.75,
                    dp[i][j - 1] + 0.75,
                    dp[i - 1][j - 1] + cost
                )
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
        limit: Int = 5
    ): List<Suggestion> {
        if (!isBaseLoaded) return emptyList()
        return gestureDecoder.getGestureSuggestions(
            points = points,
            keyMap = keyMap,
            activeBuffers = binaryDictionary.activeBuffers,
            userDict = userDictionary,
            binaryDict = binaryDictionary,
            limit = limit
        )
    }

    fun getAutocorrection(
        typedWord: String,
        previousWord: String? = null,
        prev2: String? = null,
        touchPoints: List<TouchPoint> = emptyList()
    ): Suggestion? {
        val candidates = getSuggestions(typedWord, previousWord = previousWord, prev2 = prev2, touchPoints = touchPoints, limit = 5)
        return autocorrector.getAutocorrection(
            typedWord = typedWord,
            candidates = candidates,
            previousWord = previousWord,
            prev2 = prev2
        )
    }

    fun getBinaryBigramPredictions(previousWord: String, limit: Int = 5): List<Pair<String, Double>> {
        return binaryDictionary.getBinaryBigramPredictions(previousWord, limit, stripAccentsFn = { stripAccents(it) })
    }

    private fun matchCase(input: String, suggestion: String): String {
        if (input.isEmpty() || suggestion.isEmpty()) return suggestion
        val isAllUpper = input.length > 1 && input.all { it.isUpperCase() }
        val isFirstUpper = input[0].isUpperCase()
        return when {
            isAllUpper -> suggestion.uppercase(Locale.ROOT)
            isFirstUpper -> suggestion.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
            suggestion.any { it.isUpperCase() } -> suggestion
            else -> suggestion.lowercase(Locale.ROOT)
        }
    }

    // ------------------------------------------------------------------
    // Aprendizaje
    // ------------------------------------------------------------------

    fun clearCaches() {
        predictionCache.evictAll()
    }

    fun getAccentedBaseWord(word: String): String? {
        val norm = stripAccents(word.lowercase())
        if (norm.isEmpty()) return null
        for (langBuf in binaryDictionary.activeBuffers) {
            val buffer = langBuf.buffer.duplicate().order(ByteOrder.BIG_ENDIAN)
            buffer.position(langBuf.headerSize)
            val match = findAccentedWordInBinaryRecursive(buffer, norm, "")
            if (match != null) return match
        }
        return null
    }

    private fun findAccentedWordInBinaryRecursive(buffer: ByteBuffer, targetNorm: String, prefix: String): String? {
        val count = try { binaryDictionary.readPtNodeCount(buffer) } catch (_: Exception) { 0 }
        repeat(count) {
            if (!buffer.hasRemaining()) return null
            val node = binaryDictionary.parseNextNode(buffer, prefix)
            val nodeNorm = stripAccents(node.word.lowercase())

            if (node.isTerminal && nodeNorm == targetNorm && node.word.lowercase() != targetNorm) {
                return node.word
            }

            if (targetNorm.startsWith(nodeNorm) && node.childrenAddr != null) {
                val savedPos = buffer.position()
                buffer.position(node.addressBase + node.childrenAddr)
                val res = findAccentedWordInBinaryRecursive(buffer, targetNorm, node.word)
                if (res != null) return res
                buffer.position(savedPos)
            }
        }
        return null
    }

    fun learnFromInput(word: String, prev1: String? = null, prev2: String? = null, boostImmediate: Boolean = false) {
        val sanitized = WordSanitizer.sanitizeToken(word)
        val trimmed = sanitized.cleanWord.trim()
        val w = trimmed.lowercase()
        if (w.length < 2) return

        // Solo sustituir por la versión con tilde cuando la forma escrita NO existe como palabra válida sin tilde
        // y NO es un par diacrítico (así "cancion" -> "canción", pero "esta", "paso", "el", "que" se aprenden tal cual fueron usados).
        val exactKnown = isKnownWordExact(w)
        val targetWord = if (!w.contains('@') && !w.any { it.isDigit() } && !exactKnown && !diacriticManager.isDiacriticWord(w)) {
            getAccentedBaseWord(w) ?: trimmed
        } else {
            trimmed
        }
        val targetLower = targetWord.lowercase()

        patternLearningManager.recordSequence(prev2, prev1, targetWord)

        // Si la palabra ya pertenece al diccionario del teclado (base/sistema),
        // no debe guardarse en el diccionario personal del usuario bajo ninguna circunstancia.
        if (isBaseDictionaryWord(targetLower) || isBaseDictionaryWord(w)) {
            predictionCache.evictAll()
            return
        }

        val count = userDictionary.recordWordCount(targetLower)

        if (boostImmediate || count >= MIN_LEARN_COUNT || userDictionary.contains(targetLower)) {
            if (!userDictionary.contains(targetLower) || boostImmediate) {
                userDictionary.addUserWord(targetWord, frequency = if (boostImmediate) 350 else 200)
            }
        }
        predictionCache.evictAll()
    }

    fun unlearnCorrection(word: String, prev1: String? = null, prev2: String? = null) {
        val sanitized = WordSanitizer.sanitizeToken(word)
        val clean = sanitized.cleanWord.trim()
        if (clean.length < 2) return

        patternLearningManager.unlearnSequence(prev2, prev1, clean)
        userDictionary.unlearnAutoLearnedWord(clean)
        predictionCache.evictAll()
    }

    fun removeLearnedWord(word: String) {
        val sanitized = WordSanitizer.sanitizeToken(word)
        val clean = sanitized.cleanWord.trim()
        if (clean.isEmpty()) return

        userDictionary.removeUserWord(clean)
        patternLearningManager.removeWord(clean)
        predictionCache.evictAll()
    }

    fun addUserWord(word: String) {
        userDictionary.addUserWord(word, frequency = 800)
        predictionCache.evictAll()
    }

    fun removeUserWord(word: String) {
        userDictionary.removeUserWord(word)
        patternLearningManager.removeWord(word)
        predictionCache.evictAll()
    }

    fun getUserWordEntries(): List<UserWordEntry> = userDictionary.getUserWordEntries().map { UserWordEntry(it.word, it.timestamp) }

    fun getUserWords(): List<String> = userDictionary.getUserWords()

    fun removeAllUserWords() {
        userDictionary.removeAllUserWords()
        predictionCache.evictAll()
    }

    fun reloadUserDataFromDisk(reloadUserDict: Boolean = true, reloadNgrams: Boolean = true) {
        if (reloadUserDict) {
            userDictionary.loadUserDictionary()
            isUserLoaded = true
        }
        if (reloadNgrams) {
            patternLearningManager.reloadFromDisk()
        }
        predictionCache.evictAll()
    }
}

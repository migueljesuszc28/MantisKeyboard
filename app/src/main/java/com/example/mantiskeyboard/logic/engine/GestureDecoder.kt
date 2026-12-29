package com.example.mantiskeyboard.logic.engine

import android.graphics.PointF
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.PriorityQueue
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Decodificador de gestos de deslizamiento (Glide Typing) basado en SHARK² (canales de ubicación y forma)
 * con tablas espaciales O(1) y recorrido de trie binario sin asignaciones por nodo.
 * Optimizado para QWERTY (con o sin 'ñ' dedicada) y teclado hexagonal.
 */
class GestureDecoder(
    private val stripAccentsFn: (String) -> String
) {

    companion object {
        private const val NUM_KEYS = 27 // 0..25 = a..z, 26 = ñ
        private const val ENYE_IDX = 26
        private const val N_IDX = 13
        private const val IGNORABLE_CHAR = -2
        private const val INVALID_CHAR = -1
        private const val MAX_WORD_LEN = 32
        private const val MAX_TRIE_DEPTH = 32
        private const val ENYE_ON_N_PENALTY = 0.24f
        private const val MIN_SPATIAL_PROB = 0.008
    }

    private class TopKCollector(
        private val maxSize: Int,
        private val maxVisitedNodes: Int
    ) {
        private val heap = PriorityQueue<PredictionEngine.Suggestion>(maxSize + 1, compareBy { it.score })
        private var visited = 0

        fun canVisitMore(): Boolean = visited < maxVisitedNodes

        fun remainingBudget(): Int = (maxVisitedNodes - visited).coerceAtLeast(0)

        fun visitedCount(): Int = visited

        fun markVisited(): Boolean {
            visited++
            return visited <= maxVisitedNodes
        }

        fun minThresholdScore(): Double {
            return if (heap.size < maxSize) 0.0 else (heap.peek()?.score ?: 0.0)
        }

        fun add(suggestion: PredictionEngine.Suggestion) {
            if (heap.size < maxSize) {
                heap.offer(suggestion)
            } else if ((heap.peek()?.score ?: Double.MAX_VALUE) < suggestion.score) {
                heap.poll()
                heap.offer(suggestion)
            }
        }

        fun mergeFrom(other: TopKCollector) {
            for (s in other.heap) {
                add(s)
            }
        }

        fun toList(): List<PredictionEngine.Suggestion> = heap.toList()
    }

    private class KeyGeometry(
        val keyX: FloatArray,
        val keyY: FloatArray,
        val hasKey: BooleanArray,
        val hasDedicatedEnye: Boolean,
        val keyPitch: Float
    )

    private class PreparedGesture(
        val n: Int,
        val userX: FloatArray,
        val userY: FloatArray,
        val normUserX: FloatArray,
        val normUserY: FloatArray,
        val userPathLen: Float,
        val distTable: FloatArray,      // [27 * n] en unidades de keyPitch
        val startDist: FloatArray,      // [27] en unidades de keyPitch
        val endDist: FloatArray,        // [27] en unidades de keyPitch
        val isStartChar: BooleanArray,  // [27]
        val isEndChar: BooleanArray,    // [27]
        val nextReachable: IntArray,    // [27 * n] índice mínimo >= t dentro de passRadius, o -1
        val hasDwellOnKey: BooleanArray,// [27]
        val useNPosForEnye: Boolean,    // true si en QWERTY con 'ñ', el trazo pasa por 'n' y no por 'ñ'
        val band: Int
    )

    /**
     * Buffers reutilizables por invocación (thread-safe al crearse una vez por llamada)
     * para evitar asignaciones dentro del recorrido del trie y del scorer SHARK².
     */
    private class ScoreScratch(n: Int) {
        val wordKeys = IntArray(MAX_WORD_LEN)
        val polyKeys = IntArray(MAX_WORD_LEN)
        val polyX = FloatArray(MAX_WORD_LEN)
        val polyY = FloatArray(MAX_WORD_LEN)
        val idealX = FloatArray(n)
        val idealY = FloatArray(n)
        val normIdealX = FloatArray(n)
        val normIdealY = FloatArray(n)
        val sb = StringBuilder(MAX_WORD_LEN + 8)
        val cursors = Array(MAX_TRIE_DEPTH + 1) { BinaryDictionary.NodeCursor() }
    }

    private class RootBinaryBranch(
        val word: String,
        val currIndex: Int,
        val startDist: Float,
        val isTerminal: Boolean,
        val frequency: Int,
        val childrenPos: Int
    )

    private class CachedKeyGeometry(
        val keyMapRef: List<PredictionEngine.CharPoint>,
        val geometry: KeyGeometry
    )

    @Volatile
    private var cachedGeometry: CachedKeyGeometry? = null

    private fun getOrBuildKeyGeometry(keyMap: List<PredictionEngine.CharPoint>): KeyGeometry {
        val existing = cachedGeometry
        if (existing != null && existing.keyMapRef === keyMap) {
            return existing.geometry
        }
        val built = buildKeyGeometry(keyMap)
        cachedGeometry = CachedKeyGeometry(keyMap, built)
        return built
    }

    fun getGestureSuggestions(
        points: List<PointF>,
        keyMap: List<PredictionEngine.CharPoint>,
        activeBuffers: List<BinaryDictionary.LanguageBuffer>,
        userDict: UserDictionary,
        binaryDict: BinaryDictionary,
        limit: Int = 5,
        patternLearningManager: PatternLearningManager? = null,
        previousWord: String? = null,
        prev2: String? = null,
        timestamps: List<Long> = emptyList(),
        livePreview: Boolean = false
    ): List<PredictionEngine.Suggestion> {
        if (points.size < 2 || keyMap.isEmpty()) return emptyList()

        val geom = getOrBuildKeyGeometry(keyMap)
        val sampleCount = if (livePreview) 24 else 32
        val passRadius = if (livePreview) 1.02f else 1.12f
        val prepared = prepareGesture(points, timestamps, geom, sampleCount, passRadius) ?: return emptyList()

        val scratch = ScoreScratch(prepared.n)
        var results = collectCandidates(
            prepared = prepared,
            geom = geom,
            scratch = scratch,
            activeBuffers = activeBuffers,
            userDict = userDict,
            binaryDict = binaryDict,
            livePreview = livePreview
        )

        // Fallback tolerante si el trazo fue muy impreciso y no produjo candidatos en el corredor normal
        if (results.isEmpty() && !livePreview) {
            val widePrepared = prepareGesture(points, timestamps, geom, sampleCount, passRadius = 1.45f)
            if (widePrepared != null) {
                results = collectCandidates(
                    prepared = widePrepared,
                    geom = geom,
                    scratch = scratch,
                    activeBuffers = activeBuffers,
                    userDict = userDict,
                    binaryDict = binaryDict,
                    livePreview = false
                )
            }
        }

        if (results.isEmpty()) return emptyList()

        // Bigramas del diccionario binario para contexto (omitir en livePreview para mantener 0ms de bloqueo)
        val binaryBigramMap: Map<String, Double> = if (!livePreview && !previousWord.isNullOrBlank()) {
            val preds = binaryDict.getBinaryBigramPredictions(
                previousWord = previousWord,
                limit = 16,
                stripAccentsFn = stripAccentsFn,
                allowBlockingIndexBuild = false
            )
            if (preds.isNotEmpty()) {
                val map = HashMap<String, Double>(preds.size * 2)
                for ((w, sc) in preds) {
                    map[w.lowercase(Locale.ROOT)] = sc
                }
                map
            } else emptyMap()
        } else emptyMap()

        val hasContext = !previousWord.isNullOrBlank() || !prev2.isNullOrBlank()

        // Deduplicar y aplicar re-ranking contextual y de usuario SOLO sobre la lista corta Top-K (≤ 80 palabras)
        val bestByLower = LinkedHashMap<String, PredictionEngine.Suggestion>(results.size * 2)
        for (s in results) {
            val key = s.text.lowercase(Locale.ROOT)
            val existing = bestByLower[key]
            if (existing == null || s.score > existing.score) {
                bestByLower[key] = s
            }
        }

        val reranked = ArrayList<PredictionEngine.Suggestion>(bestByLower.size)
        for ((lower, suggestion) in bestByLower) {
            var mult = 1.0

            // Impulso moderado a palabras personales aprendidas (sin secuestrar trazos ajenos)
            if (userDict.contains(lower)) {
                mult *= 1.22
            }

            // Contexto del usuario (PatternLearningManager)
            if (patternLearningManager != null) {
                if (hasContext) {
                    val ctxScore = patternLearningManager.calculateContextScore(lower, previousWord, prev2)
                    if (ctxScore > 1.0) {
                        mult *= 1.0 + (ln(ctxScore) * 0.26).coerceIn(0.0, 0.45)
                    }
                } else {
                    val uniBoost = patternLearningManager.getUnigramBoost(suggestion.text)
                    mult *= uniBoost.coerceIn(1.0, 1.24)
                }
            }

            // Contexto de bigramas del diccionario binario (ej. "buenos" -> "días"; biScore en (0, 1])
            if (binaryBigramMap.isNotEmpty()) {
                val biScore = binaryBigramMap[lower]
                if (biScore != null && biScore > 0.0) {
                    mult *= 1.0 + (biScore * 0.32).coerceIn(0.0, 0.32)
                }
            }

            reranked.add(
                if (mult != 1.0) suggestion.copy(score = suggestion.score * mult) else suggestion
            )
        }

        reranked.sortByDescending { it.score }
        return if (reranked.size <= limit) reranked else reranked.subList(0, limit)
    }

    private fun collectCandidates(
        prepared: PreparedGesture,
        geom: KeyGeometry,
        scratch: ScoreScratch,
        activeBuffers: List<BinaryDictionary.LanguageBuffer>,
        userDict: UserDictionary,
        binaryDict: BinaryDictionary,
        livePreview: Boolean
    ): MutableList<PredictionEngine.Suggestion> {
        val results = ArrayList<PredictionEngine.Suggestion>(96)
        val userMaxSize = if (livePreview) 32 else 56
        val userBudget = if (livePreview) 4_000 else 10_000
        val binMaxSize = if (livePreview) 40 else 72
        val binBudget = if (livePreview) 45_000 else 95_000

        // 1. Diccionario de usuario en memoria
        val userCollector = TopKCollector(maxSize = userMaxSize, maxVisitedNodes = userBudget)
        userDict.readLock { root ->
            scratch.sb.setLength(0)
            searchGestureInMemoryRoot(root, prepared, geom, scratch, userCollector)
        }
        results.addAll(userCollector.toList())

        // 2. Diccionarios binarios activos (zero-allocation DFS con parseNextNodeInto)
        for (langBuf in activeBuffers) {
            val dup = langBuf.buffer.duplicate().order(ByteOrder.BIG_ENDIAN)
            dup.position(langBuf.headerSize)
            val langWeight = if (langBuf.isPrimary) 1.0 else 0.88
            val binCollector = TopKCollector(maxSize = binMaxSize, maxVisitedNodes = binBudget)
            searchGestureInBinaryRoot(dup, prepared, geom, scratch, binCollector, binaryDict, langWeight)
            results.addAll(binCollector.toList())
        }

        return results
    }

    internal fun allocateBranchBudget(remainingBudget: Int, branchesLeft: Int): Int {
        if (remainingBudget <= 0) return 0
        if (branchesLeft <= 1) return remainingBudget
        val fairShare = maxOf(1, remainingBudget / branchesLeft)
        val minPerRemaining = minOf(25, fairShare)
        val maxAllowed = (remainingBudget - (branchesLeft - 1) * minPerRemaining).coerceAtLeast(fairShare)
        val weighted = (remainingBudget * 0.55).toInt()
        return weighted.coerceIn(fairShare, maxAllowed)
    }

    private fun charToKeyIdx(c: Char, hasDedicatedEnye: Boolean): Int {
        return when (c) {
            in 'a'..'z' -> c.code - 'a'.code
            in 'A'..'Z' -> c.code - 'A'.code
            'ñ', 'Ñ' -> if (hasDedicatedEnye) ENYE_IDX else N_IDX
            'á', 'à', 'ä', 'â', 'ã', 'å', 'Á', 'À', 'Ä', 'Â', 'Ã', 'Å' -> 0
            'é', 'è', 'ë', 'ê', 'É', 'È', 'Ë', 'Ê' -> 4
            'í', 'ì', 'ï', 'î', 'Í', 'Ì', 'Ï', 'Î' -> 8
            'ó', 'ò', 'ö', 'ô', 'õ', 'Ó', 'Ò', 'Ö', 'Ô', 'Õ' -> 14
            'ú', 'ù', 'ü', 'û', 'Ú', 'Ù', 'Ü', 'Û' -> 20
            'ç', 'Ç' -> 2
            '\'', '-' -> IGNORABLE_CHAR
            else -> INVALID_CHAR
        }
    }

    private fun buildKeyGeometry(keyMap: List<PredictionEngine.CharPoint>): KeyGeometry {
        val keyX = FloatArray(NUM_KEYS)
        val keyY = FloatArray(NUM_KEYS)
        val hasKey = BooleanArray(NUM_KEYS)

        // Detectar primero si existe tecla 'ñ' dedicada en el layout
        var hasDedicatedEnye = false
        for (i in keyMap.indices) {
            val ch = keyMap[i].char
            if (ch == 'ñ' || ch == 'Ñ') {
                hasDedicatedEnye = true
                break
            }
        }

        for (i in keyMap.indices) {
            val cp = keyMap[i]
            val idx = charToKeyIdx(cp.char, hasDedicatedEnye)
            if (idx in 0 until NUM_KEYS) {
                keyX[idx] = cp.x
                keyY[idx] = cp.y
                hasKey[idx] = true
            }
        }

        val pitch = computeKeyPitch(keyMap)
        return KeyGeometry(keyX, keyY, hasKey, hasDedicatedEnye && hasKey[ENYE_IDX], pitch)
    }

    private fun computeKeyPitch(keyMap: List<PredictionEngine.CharPoint>): Float {
        if (keyMap.size < 2) return 100f
        var minDistSum = 0f
        var count = 0
        for (i in keyMap.indices) {
            val xi = keyMap[i].x
            val yi = keyMap[i].y
            var minDSq = Float.MAX_VALUE
            for (j in keyMap.indices) {
                if (i == j) continue
                val dx = xi - keyMap[j].x
                val dy = yi - keyMap[j].y
                val dSq = dx * dx + dy * dy
                if (dSq > 1f && dSq < minDSq) {
                    minDSq = dSq
                }
            }
            if (minDSq < Float.MAX_VALUE) {
                minDistSum += sqrt(minDSq)
                count++
            }
        }
        return if (count > 0) (minDistSum / count).coerceAtLeast(32f) else 100f
    }

    private fun prepareGesture(
        points: List<PointF>,
        timestamps: List<Long>,
        geom: KeyGeometry,
        sampleCount: Int,
        passRadius: Float
    ): PreparedGesture? {
        val pitch = geom.keyPitch
        val minStepSq = maxOf(9f, (pitch * 0.04f) * (pitch * 0.04f))

        // 1. Limpiar micro-jitter preservando exactamente el primer y el último punto
        val rawSize = points.size
        val cleanX = FloatArray(rawSize)
        val cleanY = FloatArray(rawSize)
        var cleanCount = 0
        for (i in 0 until rawSize) {
            val p = points[i]
            if (cleanCount == 0 || i == rawSize - 1) {
                cleanX[cleanCount] = p.x
                cleanY[cleanCount] = p.y
                cleanCount++
            } else {
                val dx = p.x - cleanX[cleanCount - 1]
                val dy = p.y - cleanY[cleanCount - 1]
                if (dx * dx + dy * dy >= minStepSq) {
                    cleanX[cleanCount] = p.x
                    cleanY[cleanCount] = p.y
                    cleanCount++
                }
            }
        }
        // Evitar último punto duplicado exacto
        if (cleanCount > 2) {
            val dx = cleanX[cleanCount - 1] - cleanX[cleanCount - 2]
            val dy = cleanY[cleanCount - 1] - cleanY[cleanCount - 2]
            if (dx * dx + dy * dy < 0.25f) {
                cleanCount--
            }
        }
        if (cleanCount < 2) return null

        // 2. Suavizado selectivo que preserva esquinas y vértices de trazos dispersos
        val smoothX = FloatArray(cleanCount)
        val smoothY = FloatArray(cleanCount)
        smoothX[0] = cleanX[0]
        smoothY[0] = cleanY[0]
        smoothX[cleanCount - 1] = cleanX[cleanCount - 1]
        smoothY[cleanCount - 1] = cleanY[cleanCount - 1]
        val maxSmoothSegSq = (pitch * 0.45f) * (pitch * 0.45f)
        for (i in 1 until cleanCount - 1) {
            val v1x = cleanX[i] - cleanX[i - 1]
            val v1y = cleanY[i] - cleanY[i - 1]
            val v2x = cleanX[i + 1] - cleanX[i]
            val v2y = cleanY[i + 1] - cleanY[i]
            val len1Sq = v1x * v1x + v1y * v1y
            val len2Sq = v2x * v2x + v2y * v2y
            var applySmooth = false
            if (len1Sq > 0f && len2Sq > 0f && len1Sq <= maxSmoothSegSq && len2Sq <= maxSmoothSegSq) {
                val cosAngle = (v1x * v2x + v1y * v2y) / sqrt(len1Sq * len2Sq)
                if (cosAngle > 0.72f) {
                    applySmooth = true
                }
            }
            if (applySmooth) {
                smoothX[i] = 0.15f * cleanX[i - 1] + 0.70f * cleanX[i] + 0.15f * cleanX[i + 1]
                smoothY[i] = 0.15f * cleanY[i - 1] + 0.70f * cleanY[i] + 0.15f * cleanY[i + 1]
            } else {
                smoothX[i] = cleanX[i]
                smoothY[i] = cleanY[i]
            }
        }

        // 3. Longitud acumulada y remuestreo uniforme por longitud de arco a N puntos
        var totalLen = 0f
        for (i in 0 until cleanCount - 1) {
            val dx = smoothX[i + 1] - smoothX[i]
            val dy = smoothY[i + 1] - smoothY[i]
            totalLen += sqrt(dx * dx + dy * dy)
        }
        if (totalLen < pitch * 0.15f) return null

        val n = sampleCount
        val userX = FloatArray(n)
        val userY = FloatArray(n)
        resamplePolyline(smoothX, smoothY, cleanCount, totalLen, userX, userY, n)

        // 4. Forma normalizada (SHARK² Shape Channel: centroide en origen y escala RMS)
        val normUserX = FloatArray(n)
        val normUserY = FloatArray(n)
        normalizeShape(userX, userY, n, pitch, normUserX, normUserY)

        // 5. Detección O(1) de pausas (dwell) sobre teclas para letras dobles
        val hasDwellOnKey = BooleanArray(NUM_KEYS)
        if (timestamps.size == points.size && points.size >= 3) {
            val maxMoveSq = (pitch * 0.28f) * (pitch * 0.28f)
            val dwellKeyRadiusSq = (pitch * 0.60f) * (pitch * 0.60f)
            for (i in 1 until points.size) {
                val dt = timestamps[i] - timestamps[i - 1]
                if (dt >= 65L) {
                    val pPrev = points[i - 1]
                    val pCurr = points[i]
                    val dx = pCurr.x - pPrev.x
                    val dy = pCurr.y - pPrev.y
                    if (dx * dx + dy * dy <= maxMoveSq) {
                        for (k in 0 until NUM_KEYS) {
                            if (!geom.hasKey[k]) continue
                            val kx = geom.keyX[k] - pPrev.x
                            val ky = geom.keyY[k] - pPrev.y
                            if (kx * kx + ky * ky <= dwellKeyRadiusSq) {
                                hasDwellOnKey[k] = true
                            }
                        }
                    }
                }
            }
        }

        // 6. Tabla O(1) de distancias normalizadas en unidades de keyPitch
        val invPitch = 1f / pitch
        val distTable = FloatArray(NUM_KEYS * n)
        for (k in 0 until NUM_KEYS) {
            val base = k * n
            if (!geom.hasKey[k]) {
                for (t in 0 until n) distTable[base + t] = 99f
                continue
            }
            val kx = geom.keyX[k]
            val ky = geom.keyY[k]
            for (t in 0 until n) {
                val dx = kx - userX[t]
                val dy = ky - userY[t]
                distTable[base + t] = sqrt(dx * dx + dy * dy) * invPitch
            }
        }

        // Soporte inteligente de 'ñ' sobre 'n' incluso en QWERTY español con 'ñ' dedicada
        var useNPosForEnye = false
        if (geom.hasDedicatedEnye && geom.hasKey[N_IDX]) {
            val enyeBase = ENYE_IDX * n
            val nBase = N_IDX * n
            var minRawEnye = Float.MAX_VALUE
            var minN = Float.MAX_VALUE
            for (t in 0 until n) {
                val dEnye = distTable[enyeBase + t]
                val dN = distTable[nBase + t]
                if (dEnye < minRawEnye) minRawEnye = dEnye
                if (dN < minN) minN = dN
                val fallback = dN + ENYE_ON_N_PENALTY
                if (fallback < dEnye) {
                    distTable[enyeBase + t] = fallback
                }
            }
            useNPosForEnye = (minN + ENYE_ON_N_PENALTY) < minRawEnye
        }

        // 7. Distancias de anclaje exactas al punto inicial (t=0) y final (t=n-1)
        val startDist = FloatArray(NUM_KEYS)
        val endDist = FloatArray(NUM_KEYS)
        val isStartChar = BooleanArray(NUM_KEYS)
        val isEndChar = BooleanArray(NUM_KEYS)
        var startCount = 0
        var endCount = 0
        val edgeThreshold = 1.22f

        for (k in 0 until NUM_KEYS) {
            if (!geom.hasKey[k]) {
                startDist[k] = 99f
                endDist[k] = 99f
                continue
            }
            val base = k * n
            val sd = distTable[base]
            startDist[k] = sd
            if (sd <= edgeThreshold) {
                isStartChar[k] = true
                startCount++
            }

            val ed = distTable[base + n - 1]
            endDist[k] = ed
            if (ed <= edgeThreshold) {
                isEndChar[k] = true
                endCount++
            }
        }

        // Fallback si el dedo aterrizó o despegó algo lejos de los centros
        if (startCount == 0) {
            val wideEdge = 1.85f
            for (k in 0 until NUM_KEYS) {
                if (geom.hasKey[k] && startDist[k] <= wideEdge) {
                    isStartChar[k] = true
                    startCount++
                }
            }
        }
        if (endCount == 0) {
            val wideEdge = 1.85f
            for (k in 0 until NUM_KEYS) {
                if (geom.hasKey[k] && endDist[k] <= wideEdge) {
                    isEndChar[k] = true
                    endCount++
                }
            }
        }
        if (startCount == 0 || endCount == 0) return null

        // 8. Tabla O(1) de alcanzabilidad monotónica hacia adelante
        val nextReachable = IntArray(NUM_KEYS * n)
        for (k in 0 until NUM_KEYS) {
            val base = k * n
            if (!geom.hasKey[k]) {
                for (t in 0 until n) nextReachable[base + t] = -1
                continue
            }
            var nextIdx = -1
            for (t in n - 1 downTo 0) {
                if (distTable[base + t] <= passRadius) {
                    nextIdx = t
                }
                nextReachable[base + t] = nextIdx
            }
        }

        return PreparedGesture(
            n = n,
            userX = userX,
            userY = userY,
            normUserX = normUserX,
            normUserY = normUserY,
            userPathLen = totalLen,
            distTable = distTable,
            startDist = startDist,
            endDist = endDist,
            isStartChar = isStartChar,
            isEndChar = isEndChar,
            nextReachable = nextReachable,
            hasDwellOnKey = hasDwellOnKey,
            useNPosForEnye = useNPosForEnye,
            band = 2
        )
    }

    private fun resamplePolyline(
        srcX: FloatArray,
        srcY: FloatArray,
        srcCount: Int,
        totalLen: Float,
        dstX: FloatArray,
        dstY: FloatArray,
        dstCount: Int
    ) {
        dstX[0] = srcX[0]
        dstY[0] = srcY[0]
        if (dstCount <= 1) return
        if (totalLen <= 0.0001f || srcCount < 2) {
            for (i in 1 until dstCount) {
                dstX[i] = srcX[srcCount - 1]
                dstY[i] = srcY[srcCount - 1]
            }
            return
        }

        val step = totalLen / (dstCount - 1)
        var segIdx = 0
        var segStartDist = 0f
        var segDx = srcX[1] - srcX[0]
        var segDy = srcY[1] - srcY[0]
        var segLen = sqrt(segDx * segDx + segDy * segDy)

        for (i in 1 until dstCount - 1) {
            val targetDist = i * step
            while (segIdx < srcCount - 2 && segStartDist + segLen < targetDist) {
                segStartDist += segLen
                segIdx++
                segDx = srcX[segIdx + 1] - srcX[segIdx]
                segDy = srcY[segIdx + 1] - srcY[segIdx]
                segLen = sqrt(segDx * segDx + segDy * segDy)
            }
            val ratio = if (segLen > 0.0001f) ((targetDist - segStartDist) / segLen).coerceIn(0f, 1f) else 0f
            dstX[i] = srcX[segIdx] + ratio * segDx
            dstY[i] = srcY[segIdx] + ratio * segDy
        }

        dstX[dstCount - 1] = srcX[srcCount - 1]
        dstY[dstCount - 1] = srcY[srcCount - 1]
    }

    private fun normalizeShape(
        srcX: FloatArray,
        srcY: FloatArray,
        n: Int,
        pitch: Float,
        outX: FloatArray,
        outY: FloatArray
    ) {
        var sumX = 0f
        var sumY = 0f
        for (i in 0 until n) {
            sumX += srcX[i]
            sumY += srcY[i]
        }
        val invN = 1f / n
        val mx = sumX * invN
        val my = sumY * invN

        var varSum = 0f
        for (i in 0 until n) {
            val dx = srcX[i] - mx
            val dy = srcY[i] - my
            varSum += dx * dx + dy * dy
        }
        val rms = sqrt(varSum * invN)
        val scale = maxOf(rms, pitch * 0.35f)
        val invScale = 1f / scale
        for (i in 0 until n) {
            outX[i] = (srcX[i] - mx) * invScale
            outY[i] = (srcY[i] - my) * invScale
        }
    }

    // ------------------------------------------------------------------
    // Recorrido del Trie en memoria (UserDictionary)
    // ------------------------------------------------------------------

    private fun searchGestureInMemoryRoot(
        root: UserDictionary.TrieNode,
        prepared: PreparedGesture,
        geom: KeyGeometry,
        scratch: ScoreScratch,
        collector: TopKCollector
    ) {
        if (!collector.canVisitMore()) return
        val hasDedicatedEnye = geom.hasDedicatedEnye

        val matchingChildren = ArrayList<Triple<Char, UserDictionary.TrieNode, Float>>(12)
        for ((char, child) in root.children) {
            val idx = charToKeyIdx(char, hasDedicatedEnye)
            if (idx in 0 until NUM_KEYS && prepared.isStartChar[idx]) {
                matchingChildren.add(Triple(char, child, prepared.startDist[idx]))
            }
        }
        matchingChildren.sortBy { it.third }

        var remainingBudget = collector.remainingBudget()
        for (i in matchingChildren.indices) {
            if (remainingBudget <= 0) break
            val (char, child, _) = matchingChildren[i]
            val branchesLeft = matchingChildren.size - i
            val branchBudget = allocateBranchBudget(remainingBudget, branchesLeft)
            val branchCollector = TopKCollector(maxSize = 56, maxVisitedNodes = branchBudget)
            branchCollector.markVisited()
            scratch.sb.setLength(0)
            scratch.sb.append(char)
            searchGestureInMemoryDfs(child, prepared, geom, scratch, branchCollector, lastPointIndex = 0)
            collector.mergeFrom(branchCollector)
            remainingBudget -= branchCollector.visitedCount()
        }
    }

    private fun searchGestureInMemoryDfs(
        node: UserDictionary.TrieNode,
        prepared: PreparedGesture,
        geom: KeyGeometry,
        scratch: ScoreScratch,
        collector: TopKCollector,
        lastPointIndex: Int
    ) {
        val sb = scratch.sb
        val len = sb.length

        if (node.isWord && len >= 2) {
            evaluateCandidateAndCollect(
                wordSeq = sb,
                originalWord = node.originalWord,
                freq = node.frequency,
                langWeight = 1.0,
                prepared = prepared,
                geom = geom,
                scratch = scratch,
                collector = collector
            )
        }

        if (len >= MAX_WORD_LEN || !collector.canVisitMore()) return

        val n = prepared.n
        val nextReachable = prepared.nextReachable
        val hasDedicatedEnye = geom.hasDedicatedEnye

        for ((char, child) in node.children) {
            if (!collector.canVisitMore()) return
            val idx = charToKeyIdx(char, hasDedicatedEnye)
            val nextIdx = when {
                idx == IGNORABLE_CHAR -> lastPointIndex
                idx < 0 -> -1
                else -> nextReachable[idx * n + lastPointIndex]
            }
            if (nextIdx >= 0) {
                if (!collector.markVisited()) return
                sb.append(char)
                searchGestureInMemoryDfs(child, prepared, geom, scratch, collector, nextIdx)
                sb.setLength(len)
            }
        }
    }

    // ------------------------------------------------------------------
    // Recorrido del Trie Binario (Zero-Allocation con parseNextNodeInto)
    // ------------------------------------------------------------------

    private fun searchGestureInBinaryRoot(
        buffer: ByteBuffer,
        prepared: PreparedGesture,
        geom: KeyGeometry,
        scratch: ScoreScratch,
        collector: TopKCollector,
        binaryDict: BinaryDictionary,
        langWeight: Double
    ) {
        if (!collector.canVisitMore()) return
        val count = try { binaryDict.readPtNodeCount(buffer) } catch (_: Exception) { 0 }
        val sb = scratch.sb
        val cursor = scratch.cursors[0]
        val n = prepared.n
        val nextReachable = prepared.nextReachable
        val hasDedicatedEnye = geom.hasDedicatedEnye

        val matchingBranches = ArrayList<RootBinaryBranch>(16)
        var remainingNodes = count
        while (remainingNodes-- > 0) {
            if (!buffer.hasRemaining()) break
            binaryDict.parseNextNodeInto(buffer, sb, prefixLen = 0, out = cursor)
            if (sb.isEmpty() || sb.length > MAX_WORD_LEN) continue

            val firstIdx = charToKeyIdx(sb[0], hasDedicatedEnye)
            if (firstIdx < 0 || !prepared.isStartChar[firstIdx]) continue

            var possible = true
            var currIndex = 0
            for (cPos in 1 until sb.length) {
                val idx = charToKeyIdx(sb[cPos], hasDedicatedEnye)
                if (idx == IGNORABLE_CHAR) continue
                if (idx < 0) {
                    possible = false
                    break
                }
                val nextIdx = nextReachable[idx * n + currIndex]
                if (nextIdx < 0) {
                    possible = false
                    break
                }
                currIndex = nextIdx
            }

            if (possible) {
                val childrenPos = cursor.childrenAddr?.let { cursor.addressBase + it } ?: -1
                matchingBranches.add(
                    RootBinaryBranch(
                        word = sb.toString(),
                        currIndex = currIndex,
                        startDist = prepared.startDist[firstIdx],
                        isTerminal = cursor.isTerminal,
                        frequency = cursor.frequency,
                        childrenPos = childrenPos
                    )
                )
            }
        }

        matchingBranches.sortBy { it.startDist }

        var remainingBudget = collector.remainingBudget()
        for (idx in matchingBranches.indices) {
            if (remainingBudget <= 0) break
            val branch = matchingBranches[idx]

            if (branch.isTerminal && branch.word.length >= 2) {
                evaluateCandidateAndCollect(
                    wordSeq = branch.word,
                    originalWord = branch.word,
                    freq = branch.frequency,
                    langWeight = langWeight,
                    prepared = prepared,
                    geom = geom,
                    scratch = scratch,
                    collector = collector
                )
            }

            if (branch.childrenPos >= 0) {
                val branchesLeft = matchingBranches.size - idx
                val branchBudget = allocateBranchBudget(remainingBudget, branchesLeft)
                val branchCollector = TopKCollector(maxSize = 72, maxVisitedNodes = branchBudget)
                sb.setLength(0)
                sb.append(branch.word)
                buffer.position(branch.childrenPos)
                searchGestureInBinaryDfs(
                    buffer = buffer,
                    depth = 1,
                    prefixLen = branch.word.length,
                    lastPointIndex = branch.currIndex,
                    prepared = prepared,
                    geom = geom,
                    scratch = scratch,
                    collector = branchCollector,
                    binaryDict = binaryDict,
                    langWeight = langWeight
                )
                collector.mergeFrom(branchCollector)
                remainingBudget -= branchCollector.visitedCount()
            }
        }
    }

    private fun searchGestureInBinaryDfs(
        buffer: ByteBuffer,
        depth: Int,
        prefixLen: Int,
        lastPointIndex: Int,
        prepared: PreparedGesture,
        geom: KeyGeometry,
        scratch: ScoreScratch,
        collector: TopKCollector,
        binaryDict: BinaryDictionary,
        langWeight: Double
    ) {
        if (!collector.canVisitMore() || depth > MAX_TRIE_DEPTH) return
        val count = try { binaryDict.readPtNodeCount(buffer) } catch (_: Exception) { 0 }
        val sb = scratch.sb
        val cursor = scratch.cursors[depth]
        val n = prepared.n
        val nextReachable = prepared.nextReachable
        val hasDedicatedEnye = geom.hasDedicatedEnye

        var remainingNodes = count
        while (remainingNodes-- > 0) {
            if (!buffer.hasRemaining() || !collector.canVisitMore()) break
            binaryDict.parseNextNodeInto(buffer, sb, prefixLen, cursor)
            val newLen = sb.length
            if (newLen > MAX_WORD_LEN) continue

            var possible = true
            var currIndex = lastPointIndex
            for (cPos in prefixLen until newLen) {
                val idx = charToKeyIdx(sb[cPos], hasDedicatedEnye)
                if (idx == IGNORABLE_CHAR) continue
                if (idx < 0) {
                    possible = false
                    break
                }
                val nextIdx = nextReachable[idx * n + currIndex]
                if (nextIdx < 0) {
                    possible = false
                    break
                }
                currIndex = nextIdx
            }

            if (possible) {
                if (!collector.markVisited()) break
                if (cursor.isTerminal && newLen >= 2) {
                    evaluateCandidateAndCollect(
                        wordSeq = sb,
                        originalWord = null,
                        freq = cursor.frequency,
                        langWeight = langWeight,
                        prepared = prepared,
                        geom = geom,
                        scratch = scratch,
                        collector = collector
                    )
                }
                val childrenAddr = cursor.childrenAddr
                if (childrenAddr != null && depth < MAX_TRIE_DEPTH && collector.canVisitMore()) {
                    val savedPos = buffer.position()
                    val targetPos = cursor.addressBase + childrenAddr
                    if (targetPos in 0 until buffer.limit()) {
                        buffer.position(targetPos)
                        searchGestureInBinaryDfs(
                            buffer = buffer,
                            depth = depth + 1,
                            prefixLen = newLen,
                            lastPointIndex = currIndex,
                            prepared = prepared,
                            geom = geom,
                            scratch = scratch,
                            collector = collector,
                            binaryDict = binaryDict,
                            langWeight = langWeight
                        )
                    }
                    buffer.position(savedPos)
                }
            }
        }
        sb.setLength(prefixLen)
    }

    // ------------------------------------------------------------------
    // Evaluador SHARK² (Ubicación Bidireccional + Forma + Anclaje)
    // ------------------------------------------------------------------

    private fun evaluateCandidateAndCollect(
        wordSeq: CharSequence,
        originalWord: String?,
        freq: Int,
        langWeight: Double,
        prepared: PreparedGesture,
        geom: KeyGeometry,
        scratch: ScoreScratch,
        collector: TopKCollector
    ) {
        val len = wordSeq.length
        if (len < 2 || len > MAX_WORD_LEN) return

        val hasDedicatedEnye = geom.hasDedicatedEnye
        val wordKeys = scratch.wordKeys
        var m = 0
        for (i in 0 until len) {
            val idx = charToKeyIdx(wordSeq[i], hasDedicatedEnye)
            if (idx == IGNORABLE_CHAR) continue
            if (idx < 0 || !geom.hasKey[idx]) return
            wordKeys[m++] = idx
        }
        if (m < 2) return

        val firstKey = wordKeys[0]
        val lastKey = wordKeys[m - 1]
        if (!prepared.isStartChar[firstKey] || !prepared.isEndChar[lastKey]) return

        // Colapsar letras consecutivas repetidas (ej. "perro" -> p-e-r-o, "bass" -> b-a-s)
        val polyKeys = scratch.polyKeys
        val polyX = scratch.polyX
        val polyY = scratch.polyY
        var u = 0
        var dupCount = 0
        var dwellMatchedDups = 0
        var enyeFallbackCount = 0

        for (i in 0 until m) {
            val k = wordKeys[i]
            if (u > 0 && polyKeys[u - 1] == k) {
                dupCount++
                if (prepared.hasDwellOnKey[k]) {
                    dwellMatchedDups++
                }
                continue
            }
            polyKeys[u] = k
            if (k == ENYE_IDX && prepared.useNPosForEnye && geom.hasKey[N_IDX]) {
                polyX[u] = geom.keyX[N_IDX]
                polyY[u] = geom.keyY[N_IDX]
                enyeFallbackCount++
            } else {
                polyX[u] = geom.keyX[k]
                polyY[u] = geom.keyY[k]
            }
            u++
        }
        if (u < 2) return

        // Longitud del trazo ideal de la palabra candidata
        var idealPathLen = 0f
        for (i in 0 until u - 1) {
            val dx = polyX[i + 1] - polyX[i]
            val dy = polyY[i + 1] - polyY[i]
            idealPathLen += sqrt(dx * dx + dy * dy)
        }
        if (idealPathLen < 1f) return

        val pitch = geom.keyPitch
        val n = prepared.n
        val distTable = prepared.distTable

        // Canal 1: Anclaje de inicio/fin + alineación monotónica con parada en valle local (soporta "banana")
        val startErr = prepared.startDist[firstKey]
        val endErr = prepared.endDist[lastKey]
        var sumLetterErr = startErr + endErr
        var prevT = 0

        for (j in 1 until u - 1) {
            val k = polyKeys[j]
            val rowBase = k * n
            var minD = Float.MAX_VALUE
            var bestT = prevT
            for (t in prevT until n) {
                val d = distTable[rowBase + t]
                if (d < minD) {
                    minD = d
                    bestT = t
                } else if (minD <= 0.65f && d > minD + 0.24f) {
                    break
                }
            }
            if (minD > 1.38f) return
            sumLetterErr += minD
            prevT = bestT
        }
        val meanLetterErr = sumLetterErr / u

        // Canal 2: Remuestrear plantilla ideal a N puntos y comparar Ubicación Bidireccional + Forma SHARK²
        val idealX = scratch.idealX
        val idealY = scratch.idealY
        resamplePolyline(polyX, polyY, u, idealPathLen, idealX, idealY, n)

        val userX = prepared.userX
        val userY = prepared.userY
        val invPitch = 1f / pitch
        val band = prepared.band

        // 2a. Path -> Ideal (penaliza atajos como "por" para "perro" o "ha" para "hola")
        var sumPathToIdeal = 0f
        for (t in 0 until n) {
            val ux = userX[t]
            val uy = userY[t]
            val sMin = if (t - band > 0) t - band else 0
            val sMax = if (t + band < n - 1) t + band else n - 1
            var bestSq = Float.MAX_VALUE
            for (s in sMin..sMax) {
                val dx = ux - idealX[s]
                val dy = uy - idealY[s]
                val dSq = dx * dx + dy * dy
                if (dSq < bestSq) bestSq = dSq
            }
            sumPathToIdeal += sqrt(bestSq)
        }
        val pathToIdealErr = (sumPathToIdeal / n) * invPitch
        if (pathToIdealErr > 1.45f) return

        // 2b. Ideal -> Path (penaliza palabras más largas con desvíos que el usuario nunca trazó)
        var sumIdealToPath = 0f
        for (s in 0 until n) {
            val ix = idealX[s]
            val iy = idealY[s]
            val tMin = if (s - band > 0) s - band else 0
            val tMax = if (s + band < n - 1) s + band else n - 1
            var bestSq = Float.MAX_VALUE
            for (t in tMin..tMax) {
                val dx = ix - userX[t]
                val dy = iy - userY[t]
                val dSq = dx * dx + dy * dy
                if (dSq < bestSq) bestSq = dSq
            }
            sumIdealToPath += sqrt(bestSq)
        }
        val idealToPathErr = (sumIdealToPath / n) * invPitch
        val locErr = 0.56f * pathToIdealErr + 0.44f * idealToPathErr
        if (locErr > 1.38f) return

        // 2c. Canal de Forma SHARK² (invariante a desplazamiento global del pulgar y ligera escala)
        val normIdealX = scratch.normIdealX
        val normIdealY = scratch.normIdealY
        normalizeShape(idealX, idealY, n, pitch, normIdealX, normIdealY)

        val normUserX = prepared.normUserX
        val normUserY = prepared.normUserY
        val shapeBand = if (band > 2) band - 1 else band
        var sumShape = 0f
        for (t in 0 until n) {
            val ux = normUserX[t]
            val uy = normUserY[t]
            val sMin = if (t - shapeBand > 0) t - shapeBand else 0
            val sMax = if (t + shapeBand < n - 1) t + shapeBand else n - 1
            var bestSq = Float.MAX_VALUE
            for (s in sMin..sMax) {
                val dx = ux - normIdealX[s]
                val dy = uy - normIdealY[s]
                val dSq = dx * dx + dy * dy
                if (dSq < bestSq) bestSq = dSq
            }
            sumShape += sqrt(bestSq)
        }
        val shapeErr = sumShape / n

        // Canal 3: Proporción de longitud de trayectoria
        val pathRatio = prepared.userPathLen / maxOf(idealPathLen, pitch * 0.45f)
        val lenErr = when {
            pathRatio > 1.35f -> (pathRatio - 1.35f) * 0.85f
            pathRatio < 0.78f -> (0.78f - pathRatio) * 1.35f
            else -> 0f
        }

        // Probabilidad espacial Gaussiana combinada
        val startEndErr = 0.5f * (startErr + endErr)
        val weightedSqErr =
            1.65 * startEndErr * startEndErr +
            1.45 * meanLetterErr * meanLetterErr +
            2.45 * locErr * locErr +
            1.35 * shapeErr * shapeErr +
            0.95 * lenErr * lenErr

        val spatialProb = exp(-weightedSqErr)
        if (spatialProb < MIN_SPATIAL_PROB) return

        // Factor de pausas (dwell) para letras dobles y ligera penalización por fallback 'ñ' sobre 'n'
        var structuralMult = 1.0
        if (dwellMatchedDups > 0) {
            var b = 1.0
            repeat(dwellMatchedDups) { b *= 1.24 }
            structuralMult *= b
        }
        val unmatchedDups = dupCount - dwellMatchedDups
        if (unmatchedDups > 0) {
            var p = 1.0
            repeat(unmatchedDups) { p *= 0.96 }
            structuralMult *= p
        }
        if (enyeFallbackCount > 0) {
            structuralMult *= 0.92
        }

        // Frecuencia suavizada (geometría manda; la frecuencia desempata candidatos cercanos)
        val clampedFreq = freq.coerceIn(1, 255)
        val freqNorm = ln(clampedFreq.toDouble() + 2.0) / ln(257.0)
        val freqWeight = 0.35 + 0.65 * freqNorm

        val score = spatialProb * freqWeight * structuralMult * langWeight * 1000.0
        if (score <= collector.minThresholdScore()) return

        val confidence = (spatialProb * (0.65 + 0.35 * freqNorm) * langWeight).toFloat().coerceIn(0f, 1f)
        val text = originalWord ?: wordSeq.toString()
        collector.add(PredictionEngine.Suggestion(text, score, isGesture = true, confidence = confidence))
    }
}

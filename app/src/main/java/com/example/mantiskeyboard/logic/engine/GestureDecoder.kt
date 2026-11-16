package com.example.mantiskeyboard.logic.engine

import android.graphics.PointF
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.PriorityQueue
import kotlin.math.ln

/**
 * Decodificador de gestos de deslizamiento (Glide Typing) optimizado para teclado hexagonal y QWERTY.
 * Incluye soporte para 'ñ' sobre 'n', recolección Top-K sin sesgo alfabético,
 * detección de esquinas y pausas (dwell) para letras dobles.
 */
class GestureDecoder(
    private val stripAccentsFn: (String) -> String
) {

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
        timestamps: List<Long> = emptyList()
    ): List<PredictionEngine.Suggestion> {
        if (points.size < 2 || keyMap.isEmpty()) return emptyList()

        val charPointMap = keyMap.associateBy { normalizeCharKey(it.char) }
        val hexRadius = computeHexRadius(keyMap)
        val resampledPoints = resampleGesturePoints(points, 35)
        if (resampledPoints.size < 2) return emptyList()

        var totalPathLength = 0f
        for (i in 0 until resampledPoints.size - 1) {
            totalPathLength += kotlin.math.sqrt(
                distSq(resampledPoints[i + 1].x, resampledPoints[i + 1].y, resampledPoints[i].x, resampledPoints[i].y)
            )
        }

        val cornerPoints = findCornerPoints(resampledPoints)
        val dwellPoints = findDwellPoints(points, timestamps, hexRadius)
        val startPoint = resampledPoints.first()
        val endPoint = resampledPoints.last()

        val maxEdgeDistSq = (hexRadius * 2.5f) * (hexRadius * 2.5f)
        val startChars = keyMap.filter { distSq(it.x, it.y, startPoint.x, startPoint.y) <= maxEdgeDistSq }
            .map { foldBaseChar(it.char) }.toSet()
        val endChars = keyMap.filter { distSq(it.x, it.y, endPoint.x, endPoint.y) <= maxEdgeDistSq }
            .map { foldBaseChar(it.char) }.toSet()

        if (startChars.isEmpty() || endChars.isEmpty()) return emptyList()

        val results = mutableListOf<PredictionEngine.Suggestion>()

        // 1. Buscar en diccionario de usuario con Top-K
        val userCollector = TopKCollector(maxSize = 60, maxVisitedNodes = 3500)
        userDict.readLock { root ->
            searchGestureInMemory(
                root, "", resampledPoints, cornerPoints, dwellPoints, charPointMap,
                userCollector, hexRadius, totalPathLength, 0, startChars, endChars
            )
        }
        results.addAll(userCollector.toList())

        // 2. Buscar en diccionarios binarios con Top-K (evita corte alfabético)
        for (langBuf in activeBuffers) {
            val dup = langBuf.buffer.duplicate().order(ByteOrder.BIG_ENDIAN)
            dup.position(langBuf.headerSize)
            val langWeight = if (langBuf.isPrimary) 1.0 else 0.85
            val binCollector = TopKCollector(maxSize = 80, maxVisitedNodes = 9000)
            searchGestureInBinary(
                dup, "", resampledPoints, cornerPoints, dwellPoints, charPointMap,
                binCollector, hexRadius, totalPathLength, 0, startChars, endChars,
                binaryDict, userDict, langWeight
            )
            results.addAll(binCollector.toList())
        }

        val deduped = results
            .groupBy { it.text.lowercase() }
            .mapValues { entry -> entry.value.maxByOrNull { it.score }!! }
            .values
            .map { suggestion ->
                if (patternLearningManager != null) {
                    val hasContext = !previousWord.isNullOrEmpty() || !prev2.isNullOrEmpty()
                    val boost = if (hasContext) {
                        val ctxScore = patternLearningManager.calculateContextScore(suggestion.text.lowercase(), previousWord, prev2)
                        if (ctxScore > 1.0) 1.0 + ln(ctxScore) * 0.45 else 1.0
                    } else {
                        patternLearningManager.getUnigramBoost(suggestion.text)
                    }
                    suggestion.copy(score = suggestion.score * boost)
                } else {
                    suggestion
                }
            }

        return deduped
            .sortedByDescending { it.score }
            .take(limit)
    }

    private fun normalizeCharKey(c: Char): Char {
        val stripped = stripAccentsFn(c.toString())
        return stripped.firstOrNull()?.lowercaseChar() ?: c.lowercaseChar()
    }

    private fun foldBaseChar(c: Char): Char {
        return when (val low = normalizeCharKey(c)) {
            'á', 'à', 'ä', 'â', 'ã', 'å' -> 'a'
            'é', 'è', 'ë', 'ê' -> 'e'
            'í', 'ì', 'ï', 'î' -> 'i'
            'ó', 'ò', 'ö', 'ô', 'õ' -> 'o'
            'ú', 'ù', 'ü', 'û' -> 'u'
            'ç' -> 'c'
            'ñ' -> 'n'
            else -> low
        }
    }

    private fun lookupKeyPoint(c: Char, charPointMap: Map<Char, PredictionEngine.CharPoint>): PredictionEngine.CharPoint? {
        return charPointMap[normalizeCharKey(c)] ?: charPointMap[foldBaseChar(c)]
    }

    private fun distSq(x1: Float, y1: Float, x2: Float, y2: Float): Float {
        val dx = x1 - x2
        val dy = y1 - y2
        return dx * dx + dy * dy
    }

    private fun computeHexRadius(keyMap: List<PredictionEngine.CharPoint>): Float {
        if (keyMap.size < 2) return 100f
        var minDistSum = 0f
        var count = 0
        for (i in keyMap.indices) {
            var minDSq = Float.MAX_VALUE
            for (j in keyMap.indices) {
                if (i == j) continue
                val dSq = distSq(keyMap[i].x, keyMap[i].y, keyMap[j].x, keyMap[j].y)
                if (dSq > 1f && dSq < minDSq) {
                    minDSq = dSq
                }
            }
            if (minDSq < Float.MAX_VALUE) {
                minDistSum += kotlin.math.sqrt(minDSq)
                count++
            }
        }
        return if (count > 0) (minDistSum / count) / 2f else 100f
    }

    private fun resampleGesturePoints(points: List<PointF>, targetCount: Int): List<PointF> {
        val cleanPoints = mutableListOf<PointF>()
        for (p in points) {
            if (cleanPoints.isEmpty() || distSq(p.x, p.y, cleanPoints.last().x, cleanPoints.last().y) > 9f) {
                cleanPoints.add(p)
            }
        }
        if (cleanPoints.size <= 2) return cleanPoints

        var totalLength = 0f
        for (i in 0 until cleanPoints.size - 1) {
            totalLength += kotlin.math.sqrt(distSq(cleanPoints[i + 1].x, cleanPoints[i + 1].y, cleanPoints[i].x, cleanPoints[i].y))
        }
        if (totalLength <= 0f) return cleanPoints

        val interval = totalLength / (targetCount - 1)
        val resampled = mutableListOf<PointF>()
        resampled.add(cleanPoints.first())

        var accumulated = 0f
        var currIdx = 0
        var currPt = cleanPoints[0]

        while (currIdx < cleanPoints.size - 1 && resampled.size < targetCount) {
            val nextPt = cleanPoints[currIdx + 1]
            val segLen = kotlin.math.sqrt(distSq(nextPt.x, nextPt.y, currPt.x, currPt.y))

            if (accumulated + segLen >= interval) {
                val ratio = (interval - accumulated) / segLen
                val nx = currPt.x + ratio * (nextPt.x - currPt.x)
                val ny = currPt.y + ratio * (nextPt.y - currPt.y)
                val newPt = PointF(nx, ny)
                resampled.add(newPt)
                currPt = newPt
                accumulated = 0f
            } else {
                accumulated += segLen
                currPt = nextPt
                currIdx++
            }
        }
        if (resampled.size < targetCount) {
            resampled.add(cleanPoints.last())
        }
        return resampled
    }

    private fun findCornerPoints(points: List<PointF>): List<PointF> {
        if (points.size < 3) return emptyList()
        val corners = mutableListOf<PointF>()
        for (i in 1 until points.size - 1) {
            val pPrev = points[i - 1]
            val pCurr = points[i]
            val pNext = points[i + 1]

            val v1x = pCurr.x - pPrev.x
            val v1y = pCurr.y - pPrev.y
            val v2x = pNext.x - pCurr.x
            val v2y = pNext.y - pCurr.y

            val len1Sq = v1x * v1x + v1y * v1y
            val len2Sq = v2x * v2x + v2y * v2y

            if (len1Sq > 0f && len2Sq > 0f) {
                val len1 = kotlin.math.sqrt(len1Sq)
                val len2 = kotlin.math.sqrt(len2Sq)
                val dot = (v1x * v2x + v1y * v2y) / (len1 * len2)
                if (dot < 0.75f) {
                    corners.add(pCurr)
                }
            }
        }
        return corners
    }

    private fun findDwellPoints(points: List<PointF>, timestamps: List<Long>, hexRadius: Float): List<PointF> {
        if (timestamps.size != points.size || points.size < 3) return emptyList()
        val dwells = mutableListOf<PointF>()
        val maxStepDistSq = (hexRadius * 0.45f) * (hexRadius * 0.45f)
        for (i in 1 until points.size) {
            val dt = timestamps[i] - timestamps[i - 1]
            if (dt >= 65L) {
                val dSq = distSq(points[i].x, points[i].y, points[i - 1].x, points[i - 1].y)
                if (dSq <= maxStepDistSq) {
                    dwells.add(points[i - 1])
                }
            }
        }
        return dwells
    }

    private fun searchGestureInMemory(
        node: UserDictionary.TrieNode,
        word: String,
        resampledPoints: List<PointF>,
        cornerPoints: List<PointF>,
        dwellPoints: List<PointF>,
        charPointMap: Map<Char, PredictionEngine.CharPoint>,
        collector: TopKCollector,
        hexRadius: Float,
        totalPathLength: Float,
        lastPointIndex: Int,
        startChars: Set<Char>,
        endChars: Set<Char>
    ) {
        if (!collector.canVisitMore()) return

        if (node.isWord && word.length >= 2) {
            val boost = if (node.isUserWord) 2.6 else 1.0
            val score = calculateGestureScore(
                word, resampledPoints, cornerPoints, dwellPoints, charPointMap,
                node.frequency, hexRadius, totalPathLength, endChars
            ) * boost
            if (score > 0) {
                val confidence = (score / 350.0).toFloat().coerceIn(0f, 1f)
                collector.add(PredictionEngine.Suggestion(node.originalWord ?: word, score, isGesture = true, confidence = confidence))
            }
        }

        if (word.isEmpty()) {
            val matchingChildren = node.children.entries
                .filter { (char, _) -> foldBaseChar(char) in startChars }
                .map { (char, child) ->
                    val cp = lookupKeyPoint(char, charPointMap)
                    val dSq = if (cp != null) {
                        distSq(cp.x, cp.y, resampledPoints.first().x, resampledPoints.first().y)
                    } else Float.MAX_VALUE
                    Triple(char, child, dSq)
                }
                .sortedBy { it.third }

            var remainingBudget = collector.remainingBudget()
            for (idx in matchingChildren.indices) {
                if (remainingBudget <= 0) break
                val (char, child, _) = matchingChildren[idx]
                val branchesLeft = matchingChildren.size - idx
                val branchBudget = maxOf(1, remainingBudget / branchesLeft)
                val branchCollector = TopKCollector(maxSize = 60, maxVisitedNodes = branchBudget)
                branchCollector.markVisited()
                searchGestureInMemory(
                    child, char.toString(), resampledPoints, cornerPoints, dwellPoints, charPointMap,
                    branchCollector, hexRadius, totalPathLength, 0, startChars, endChars
                )
                collector.mergeFrom(branchCollector)
                remainingBudget -= branchCollector.visitedCount()
            }
            return
        }

        node.children.forEach { (char, child) ->
            if (!collector.markVisited()) return@forEach
            val nextIndex = isCharPossibleInGesture(word, char, resampledPoints, charPointMap, hexRadius, lastPointIndex, startChars)
            if (nextIndex >= 0) {
                searchGestureInMemory(
                    child, word + char, resampledPoints, cornerPoints, dwellPoints, charPointMap,
                    collector, hexRadius, totalPathLength, nextIndex, startChars, endChars
                )
            }
        }
    }

    private fun searchGestureInBinary(
        buffer: ByteBuffer,
        prefix: String,
        resampledPoints: List<PointF>,
        cornerPoints: List<PointF>,
        dwellPoints: List<PointF>,
        charPointMap: Map<Char, PredictionEngine.CharPoint>,
        collector: TopKCollector,
        hexRadius: Float,
        totalPathLength: Float,
        lastPointIndex: Int,
        startChars: Set<Char>,
        endChars: Set<Char>,
        binaryDict: BinaryDictionary,
        userDict: UserDictionary,
        langWeight: Double = 1.0
    ) {
        if (!collector.canVisitMore()) return

        val count = try { binaryDict.readPtNodeCount(buffer) } catch (_: Exception) { 0 }

        if (prefix.isEmpty()) {
            val matchingBranches = mutableListOf<Triple<BinaryDictionary.ParsedNode, Int, Float>>()
            repeat(count) {
                if (!buffer.hasRemaining()) return@repeat
                val node = binaryDict.parseNextNode(buffer, prefix)
                val segment = node.word
                var possible = true
                var tempWord = ""
                var currIndex = 0

                for (ch in segment) {
                    val nextIdx = isCharPossibleInGesture(tempWord, ch, resampledPoints, charPointMap, hexRadius, currIndex, startChars)
                    if (nextIdx < 0) {
                        possible = false
                        break
                    }
                    tempWord += ch
                    currIndex = nextIdx
                }

                if (possible && node.word.isNotEmpty()) {
                    val cp = lookupKeyPoint(node.word.first(), charPointMap)
                    val dSq = if (cp != null) {
                        distSq(cp.x, cp.y, resampledPoints.first().x, resampledPoints.first().y)
                    } else Float.MAX_VALUE
                    matchingBranches.add(Triple(node, currIndex, dSq))
                }
            }

            matchingBranches.sortBy { it.third }
            var remainingBudget = collector.remainingBudget()
            for (idx in matchingBranches.indices) {
                if (remainingBudget <= 0) break
                val (node, currIndex, _) = matchingBranches[idx]
                if (node.isTerminal && node.word.length >= 2) {
                    val userBoost = if (userDict.contains(node.word)) 2.6 else 1.0
                    val score = calculateGestureScore(
                        node.word, resampledPoints, cornerPoints, dwellPoints, charPointMap,
                        node.frequency, hexRadius, totalPathLength, endChars
                    ) * langWeight * userBoost
                    if (score > 0) {
                        val confidence = ((score / 350.0) * langWeight).toFloat().coerceIn(0f, 1f)
                        collector.add(PredictionEngine.Suggestion(node.word, score, isGesture = true, confidence = confidence))
                    }
                }
                if (node.childrenAddr != null) {
                    val branchesLeft = matchingBranches.size - idx
                    val branchBudget = maxOf(1, remainingBudget / branchesLeft)
                    val branchCollector = TopKCollector(maxSize = 80, maxVisitedNodes = branchBudget)
                    buffer.position(node.addressBase + node.childrenAddr)
                    searchGestureInBinary(
                        buffer, node.word, resampledPoints, cornerPoints, dwellPoints, charPointMap,
                        branchCollector, hexRadius, totalPathLength, currIndex, startChars, endChars,
                        binaryDict, userDict, langWeight
                    )
                    collector.mergeFrom(branchCollector)
                    remainingBudget -= branchCollector.visitedCount()
                }
            }
            return
        }

        repeat(count) {
            if (!buffer.hasRemaining() || !collector.markVisited()) return@repeat
            val node = binaryDict.parseNextNode(buffer, prefix)
            val segment = node.word.substring(prefix.length)

            var possible = true
            var tempWord = prefix
            var currIndex = lastPointIndex

            for (ch in segment) {
                val nextIdx = isCharPossibleInGesture(tempWord, ch, resampledPoints, charPointMap, hexRadius, currIndex, startChars)
                if (nextIdx < 0) {
                    possible = false
                    break
                }
                tempWord += ch
                currIndex = nextIdx
            }

            if (possible) {
                if (node.isTerminal && node.word.length >= 2) {
                    val userBoost = if (userDict.contains(node.word)) 2.6 else 1.0
                    val score = calculateGestureScore(
                        node.word, resampledPoints, cornerPoints, dwellPoints, charPointMap,
                        node.frequency, hexRadius, totalPathLength, endChars
                    ) * langWeight * userBoost
                    if (score > 0) {
                        val confidence = ((score / 350.0) * langWeight).toFloat().coerceIn(0f, 1f)
                        collector.add(PredictionEngine.Suggestion(node.word, score, isGesture = true, confidence = confidence))
                    }
                }
                if (node.childrenAddr != null && collector.canVisitMore()) {
                    val savedPos = buffer.position()
                    buffer.position(node.addressBase + node.childrenAddr)
                    searchGestureInBinary(
                        buffer, node.word, resampledPoints, cornerPoints, dwellPoints, charPointMap,
                        collector, hexRadius, totalPathLength, currIndex, startChars, endChars,
                        binaryDict, userDict, langWeight
                    )
                    buffer.position(savedPos)
                }
            }
        }
    }

    private fun isCharPossibleInGesture(
        word: String,
        nextChar: Char,
        resampledPoints: List<PointF>,
        charPointMap: Map<Char, PredictionEngine.CharPoint>,
        hexRadius: Float,
        lastPointIndex: Int,
        startChars: Set<Char>
    ): Int {
        val foldedChar = foldBaseChar(nextChar)
        if (word.isEmpty()) {
            if (foldedChar !in startChars) return -1
            return 0
        }
        val cp = lookupKeyPoint(nextChar, charPointMap) ?: return -1
        val thresholdSq = (hexRadius * 2.2f) * (hexRadius * 2.2f)
        for (i in lastPointIndex until resampledPoints.size) {
            if (distSq(cp.x, cp.y, resampledPoints[i].x, resampledPoints[i].y) < thresholdSq) {
                return i
            }
        }
        return -1
    }

    private fun calculateGestureScore(
        word: String,
        resampledPoints: List<PointF>,
        cornerPoints: List<PointF>,
        dwellPoints: List<PointF>,
        charPointMap: Map<Char, PredictionEngine.CharPoint>,
        freq: Int,
        hexRadius: Float,
        totalPathLength: Float,
        endChars: Set<Char>
    ): Double {
        if (word.length < 2) return 0.0
        val lastFoldedChar = foldBaseChar(word.last())
        if (lastFoldedChar !in endChars) return 0.0

        var totalNormalizedDist = 0.0
        var lastPointIdx = 0
        var cornerMatchBonus = 0.0
        var dwellDoubleLetterBonus = 1.0
        val matchedCorners = if (cornerPoints.isNotEmpty()) BooleanArray(cornerPoints.size) else null
        var idealWordPathLength = 0f
        var prevCp: PredictionEngine.CharPoint? = null
        var prevFoldedChar: Char? = null

        val dwellRadiusSq = (hexRadius * 1.15f) * (hexRadius * 1.15f)

        for (char in word) {
            val folded = foldBaseChar(char)
            val cp = lookupKeyPoint(char, charPointMap) ?: return 0.0
            if (prevCp != null) {
                idealWordPathLength += kotlin.math.sqrt(distSq(prevCp.x, prevCp.y, cp.x, cp.y))
            }

            if (prevFoldedChar == folded && dwellPoints.isNotEmpty()) {
                val hasDwellNearKey = dwellPoints.any { distSq(cp.x, cp.y, it.x, it.y) <= dwellRadiusSq }
                if (hasDwellNearKey) {
                    dwellDoubleLetterBonus *= 1.18
                }
            }
            prevFoldedChar = folded
            prevCp = cp

            var minDistSq = Double.MAX_VALUE
            var bestIdx = lastPointIdx

            for (i in lastPointIdx until resampledPoints.size) {
                val dSq = distSq(cp.x, cp.y, resampledPoints[i].x, resampledPoints[i].y).toDouble()
                if (dSq < minDistSq) {
                    minDistSq = dSq
                    bestIdx = i
                }
            }
            val minDist = kotlin.math.sqrt(minDistSq)
            if (minDist > hexRadius * 2.5) return 0.0
            totalNormalizedDist += minDist / hexRadius
            lastPointIdx = bestIdx

            val cornerThresholdSq = (hexRadius * 1.2f) * (hexRadius * 1.2f)
            if (matchedCorners != null) {
                var matchedForChar = false
                for (cIdx in cornerPoints.indices) {
                    val corner = cornerPoints[cIdx]
                    if (distSq(cp.x, cp.y, corner.x, corner.y) < cornerThresholdSq) {
                        matchedCorners[cIdx] = true
                        matchedForChar = true
                    }
                }
                if (matchedForChar) {
                    cornerMatchBonus += 0.25
                }
            }
        }

        val lastCharPos = lookupKeyPoint(word.last(), charPointMap) ?: return 0.0
        val distToEnd = kotlin.math.sqrt(distSq(lastCharPos.x, lastCharPos.y, resampledPoints.last().x, resampledPoints.last().y))
        if (distToEnd > hexRadius * 2.2f) return 0.0

        val avgDist = totalNormalizedDist / word.length
        if (avgDist > 2.2) return 0.0

        val unmatchedCorners = matchedCorners?.count { !it } ?: 0
        val unmatchedCornerPenalty = if (unmatchedCorners > 1) {
            1.0 / (1.0 + 0.28 * (unmatchedCorners - 1))
        } else 1.0

        val excessPathPenalty = when {
            idealWordPathLength > 0f && totalPathLength > idealWordPathLength * 1.75f -> {
                val ratio = totalPathLength / idealWordPathLength
                1.0 / (1.0 + 0.45 * (ratio - 1.75f))
            }
            word.length <= 2 && totalPathLength > hexRadius * 5.0f -> 0.55
            else -> 1.0
        }

        val proximityFactor = 1.0 / (1.0 + 0.6 * avgDist)
        val freqScore = ln(freq.toDouble() + 2.0)
        return freqScore * proximityFactor * (1.0 + cornerMatchBonus) * dwellDoubleLetterBonus *
            unmatchedCornerPenalty * excessPathPenalty * 100.0
    }
}

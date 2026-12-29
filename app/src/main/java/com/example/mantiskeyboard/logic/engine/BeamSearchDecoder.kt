package com.example.mantiskeyboard.logic.engine

import android.graphics.PointF
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow

/**
 * Decodificador Beam Search probabilístico inspirado en la arquitectura de Gboard.
 * Evalúa múltiples hipótesis en paralelo combinando la probabilidad del modelo
 * espacial táctil 2D P(Touch|Key) con la probabilidad del modelo de lenguaje P(LM).
 */
class BeamSearchDecoder(
    private val calibrationManager: TouchCalibrationManager = TouchCalibrationManager()
) {

    companion object {
        private const val DEFAULT_BEAM_WIDTH = 15
        private const val DEFAULT_KEY_SIGMA = 40.0f // Desviación estándar espacial base en px

        private fun normalizeKeyChar(c: Char): Char {
            return when (c.lowercaseChar()) {
                'á', 'à', 'ä', 'â' -> 'a'
                'é', 'è', 'ë', 'ê' -> 'e'
                'í', 'ì', 'ï', 'î' -> 'i'
                'ó', 'ò', 'ö', 'ô' -> 'o'
                'ú', 'ù', 'ü', 'û' -> 'u'
                else -> c.lowercaseChar()
            }
        }
    }

    data class CandidateHypothesis(
        val word: String,
        val spatialScore: Double,
        val lmScore: Double,
        val totalScore: Double,
        val confidence: Float = 0.85f
    )

    /**
     * Calcula la probabilidad espacial Gaussiana 2D para un toque (x, y) respecto a la tecla dada.
     */
    fun calculateSpatialProbability(
        touchX: Float,
        touchY: Float,
        keyCenterX: Float,
        keyCenterY: Float,
        sigma: Float = DEFAULT_KEY_SIGMA
    ): Double {
        val calib = calibrationManager.calibrate(touchX, touchY)
        val dx = calib.x - keyCenterX
        val dy = calib.y - keyCenterY
        val distSq = (dx * dx + dy * dy).toDouble()
        val twoSigmaSq = (2.0 * sigma * sigma)
        return exp(-distSq / twoSigmaSq)
    }

    private class CachedSigma(val keyCenters: Map<Char, PointF>, val sigma: Float)

    @Volatile
    private var cachedSigma: CachedSigma? = null

    private fun estimateKeyRadius(keyCenters: Map<Char, PointF>): Float {
        val cached = cachedSigma
        if (cached != null && cached.keyCenters === keyCenters) {
            return cached.sigma
        }
        if (keyCenters.size < 2) return DEFAULT_KEY_SIGMA
        val letterCenters = keyCenters.entries.filter { it.key.isLetter() }.map { it.value }
        val centers = if (letterCenters.size >= 2) letterCenters else keyCenters.values.toList()
        var distSum = 0.0
        var count = 0
        for (i in centers.indices) {
            var minSq = Float.MAX_VALUE
            for (j in centers.indices) {
                if (i == j) continue
                val dx = centers[i].x - centers[j].x
                val dy = centers[i].y - centers[j].y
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
        val computed = if (count > 0) {
            val avgDist = (distSum / count).toFloat()
            (avgDist * 0.72f).coerceIn(22.0f, 120.0f)
        } else {
            DEFAULT_KEY_SIGMA
        }
        cachedSigma = CachedSigma(keyCenters, computed)
        return computed
    }

    private fun calculateSpatialProbabilityPrecalibrated(
        calibX: Float,
        calibY: Float,
        keyCenterX: Float,
        keyCenterY: Float,
        twoSigmaSq: Double
    ): Double {
        val dx = calibX - keyCenterX
        val dy = calibY - keyCenterY
        val distSq = (dx * dx + dy * dy).toDouble()
        return exp(-distSq / twoSigmaSq)
    }

    private fun tapProbabilityPrecalibrated(
        calibX: Float,
        calibY: Float,
        rawChar: Char,
        keyCenters: Map<Char, PointF>,
        twoSigmaSq: Double
    ): Double {
        val normalizedChar = normalizeKeyChar(rawChar)
        return if (rawChar == 'ñ') {
            val directCenter = keyCenters['ñ']
            val nCenter = keyCenters['n']
            if (directCenter == null && nCenter == null) {
                0.50
            } else {
                val directProb = directCenter?.let {
                    calculateSpatialProbabilityPrecalibrated(calibX, calibY, it.x, it.y, twoSigmaSq)
                } ?: 0.0
                val fallbackProb = nCenter?.let {
                    calculateSpatialProbabilityPrecalibrated(calibX, calibY, it.x, it.y, twoSigmaSq) *
                        if (directCenter == null) 0.90 else 0.75
                } ?: 0.0
                maxOf(directProb, fallbackProb)
            }
        } else {
            val center = keyCenters[rawChar] ?: keyCenters[normalizedChar]
            if (center != null) {
                calculateSpatialProbabilityPrecalibrated(calibX, calibY, center.x, center.y, twoSigmaSq)
            } else {
                0.50
            }
        }
    }

    private class SpatialDpScratch {
        var chars = CharArray(32)
        var rowA = DoubleArray(33)
        var rowB = DoubleArray(33)
        var rowC = DoubleArray(33)

        fun ensureCapacity(cols: Int) {
            if (rowA.size <= cols) {
                val newSize = maxOf(cols + 1, rowA.size * 2)
                rowA = DoubleArray(newSize)
                rowB = DoubleArray(newSize)
                rowC = DoubleArray(newSize)
            }
        }

        fun extractLetters(word: String): Int {
            if (chars.size < word.length) {
                chars = CharArray(maxOf(word.length, chars.size * 2))
            }
            var count = 0
            for (i in word.indices) {
                val ch = word[i]
                if (ch.isLetter()) {
                    chars[count++] = ch.lowercaseChar()
                }
            }
            return count
        }
    }

    /**
     * Evalúa una secuencia de toques táctiles contra las teclas esperadas de una palabra candidata.
     * Para completaciones de prefijo usa alineación directa; para correcciones usa alineación
     * elástica que tolera transposiciones, omisiones e inserciones sin desfasar las letras restantes.
     */
    fun scoreWordSpatial(
        touchPoints: List<TouchPoint>,
        candidateWord: String,
        keyCenters: Map<Char, PointF>,
        isCompletion: Boolean = false
    ): Double {
        if (touchPoints.isEmpty() || candidateWord.isEmpty()) return 1.0
        val n = touchPoints.size
        val calibX = FloatArray(n)
        val calibY = FloatArray(n)
        for (i in 0 until n) {
            val tp = touchPoints[i]
            val c = calibrationManager.calibrate(tp.x, tp.y)
            calibX[i] = c.x
            calibY[i] = c.y
        }
        val adaptiveSigma = estimateKeyRadius(keyCenters)
        return scoreWordSpatialPrecalibrated(
            calibX = calibX,
            calibY = calibY,
            candidateWord = candidateWord,
            keyCenters = keyCenters,
            twoSigmaSq = 2.0 * adaptiveSigma * adaptiveSigma,
            isCompletion = isCompletion,
            scratch = SpatialDpScratch()
        )
    }

    private fun scoreWordSpatialPrecalibrated(
        calibX: FloatArray,
        calibY: FloatArray,
        candidateWord: String,
        keyCenters: Map<Char, PointF>,
        twoSigmaSq: Double,
        isCompletion: Boolean,
        scratch: SpatialDpScratch
    ): Double {
        val n = calibX.size
        if (n == 0 || candidateWord.isEmpty()) return 1.0

        val m = scratch.extractLetters(candidateWord)
        if (m == 0) return 1.0
        val alignedChars = scratch.chars

        if (isCompletion || n == 1 || m == 1) {
            var totalSpatialProb = 1.0
            val minLen = minOf(n, m)
            for (i in 0 until minLen) {
                val prob = tapProbabilityPrecalibrated(calibX[i], calibY[i], alignedChars[i], keyCenters, twoSigmaSq)
                totalSpatialProb *= prob.coerceAtLeast(0.01)
            }
            val lenDiff = kotlin.math.abs(n - m)
            val lenPenalty = if (isCompletion && m >= n) {
                exp(-0.08 * lenDiff)
            } else {
                exp(-1.55 * lenDiff)
            }
            return totalSpatialProb * lenPenalty
        }

        val transposeLogPenalty = if (n == 2 && m == 2) ln(0.18) else ln(0.72)
        if (n == m) {
            scratch.ensureCapacity(n)
            val dp = scratch.rowA
            dp[0] = 0.0
            dp[1] = ln(tapProbabilityPrecalibrated(calibX[0], calibY[0], alignedChars[0], keyCenters, twoSigmaSq).coerceAtLeast(0.01))
            for (i in 2..n) {
                val direct = dp[i - 1] + ln(
                    tapProbabilityPrecalibrated(calibX[i - 1], calibY[i - 1], alignedChars[i - 1], keyCenters, twoSigmaSq).coerceAtLeast(0.01)
                )
                val swapped = dp[i - 2] +
                    ln(tapProbabilityPrecalibrated(calibX[i - 2], calibY[i - 2], alignedChars[i - 1], keyCenters, twoSigmaSq).coerceAtLeast(0.01)) +
                    ln(tapProbabilityPrecalibrated(calibX[i - 1], calibY[i - 1], alignedChars[i - 2], keyCenters, twoSigmaSq).coerceAtLeast(0.01)) +
                    transposeLogPenalty
                dp[i] = maxOf(direct, swapped)
            }
            return exp(dp[n])
        }

        if (n < m) {
            scratch.ensureCapacity(m)
            var prevPrev = scratch.rowA
            var prev = scratch.rowB
            var curr = scratch.rowC
            val maxSkip = m - n
            for (j in 0..m) prev[j] = if (j <= maxSkip) 0.0 else Double.NEGATIVE_INFINITY
            for (i in 1..n) {
                val jStart = i
                val jEnd = m - (n - i)
                for (j in 0 until jStart) curr[j] = Double.NEGATIVE_INFINITY
                for (j in jStart..jEnd) {
                    var best = if (j > jStart) curr[j - 1] else Double.NEGATIVE_INFINITY
                    val match = prev[j - 1] + ln(
                        tapProbabilityPrecalibrated(calibX[i - 1], calibY[i - 1], alignedChars[j - 1], keyCenters, twoSigmaSq).coerceAtLeast(0.01)
                    )
                    if (match > best) best = match
                    if (i >= 2) {
                        val swap = prevPrev[j - 2] +
                            ln(tapProbabilityPrecalibrated(calibX[i - 2], calibY[i - 2], alignedChars[j - 1], keyCenters, twoSigmaSq).coerceAtLeast(0.01)) +
                            ln(tapProbabilityPrecalibrated(calibX[i - 1], calibY[i - 1], alignedChars[j - 2], keyCenters, twoSigmaSq).coerceAtLeast(0.01)) +
                            transposeLogPenalty
                        if (swap > best) best = swap
                    }
                    curr[j] = best
                }
                for (j in (jEnd + 1)..m) curr[j] = Double.NEGATIVE_INFINITY
                val tmp = prevPrev
                prevPrev = prev
                prev = curr
                curr = tmp
            }
            return exp(prev[m]) * exp(-1.55 * (m - n))
        }

        // n > m (inserción de toques extra)
        scratch.ensureCapacity(n)
        var prevPrev = scratch.rowA
        var prev = scratch.rowB
        var curr = scratch.rowC
        val maxSkip = n - m
        for (i in 0..n) prev[i] = if (i <= maxSkip) 0.0 else Double.NEGATIVE_INFINITY
        for (j in 1..m) {
            val iStart = j
            val iEnd = n - (m - j)
            for (i in 0 until iStart) curr[i] = Double.NEGATIVE_INFINITY
            for (i in iStart..iEnd) {
                var best = if (i > iStart) curr[i - 1] else Double.NEGATIVE_INFINITY
                val match = prev[i - 1] + ln(
                    tapProbabilityPrecalibrated(calibX[i - 1], calibY[i - 1], alignedChars[j - 1], keyCenters, twoSigmaSq).coerceAtLeast(0.01)
                )
                if (match > best) best = match
                if (j >= 2) {
                    val swap = prevPrev[i - 2] +
                        ln(tapProbabilityPrecalibrated(calibX[i - 2], calibY[i - 2], alignedChars[j - 1], keyCenters, twoSigmaSq).coerceAtLeast(0.01)) +
                        ln(tapProbabilityPrecalibrated(calibX[i - 1], calibY[i - 1], alignedChars[j - 2], keyCenters, twoSigmaSq).coerceAtLeast(0.01)) +
                        transposeLogPenalty
                    if (swap > best) best = swap
                }
                curr[i] = best
            }
            for (i in (iEnd + 1)..n) curr[i] = Double.NEGATIVE_INFINITY
            val tmp = prevPrev
            prevPrev = prev
            prev = curr
            curr = tmp
        }
        return exp(prev[n]) * exp(-1.55 * (n - m))
    }

    /**
     * Ordena y combina puntuaciones espaciales y de lenguaje en hipótesis consolidadas,
     * preservando la escala lineal del motor léxico y calibrando la confianza espacial.
     */
    fun rankHypotheses(
        touchPoints: List<TouchPoint>,
        suggestions: List<PredictionEngine.Suggestion>,
        keyCenters: Map<Char, PointF>,
        patternLearningManager: PatternLearningManager?,
        previousWord: String?,
        prev2: String?,
        beamWidth: Int = DEFAULT_BEAM_WIDTH
    ): List<CandidateHypothesis> {
        if (suggestions.isEmpty()) return emptyList()

        val hasSpatial = touchPoints.isNotEmpty() && keyCenters.isNotEmpty()
        val calibX: FloatArray
        val calibY: FloatArray
        val twoSigmaSq: Double
        val scratch = if (hasSpatial) SpatialDpScratch() else null
        if (hasSpatial) {
            val n = touchPoints.size
            calibX = FloatArray(n)
            calibY = FloatArray(n)
            for (i in 0 until n) {
                val tp = touchPoints[i]
                val c = calibrationManager.calibrate(tp.x, tp.y)
                calibX[i] = c.x
                calibY[i] = c.y
            }
            val adaptiveSigma = estimateKeyRadius(keyCenters)
            twoSigmaSq = 2.0 * adaptiveSigma * adaptiveSigma
        } else {
            calibX = FloatArray(0)
            calibY = FloatArray(0)
            twoSigmaSq = 2.0 * DEFAULT_KEY_SIGMA * DEFAULT_KEY_SIGMA
        }

        return suggestions.map { suggestion ->
            val candidateText = suggestion.text
            val candidateLetterCount = candidateText.count { it.isLetter() }.coerceAtLeast(1)
            val isCompletion = !suggestion.isCorrection && candidateLetterCount >= touchPoints.size
            val spatialProb = if (hasSpatial && scratch != null) {
                scoreWordSpatialPrecalibrated(
                    calibX = calibX,
                    calibY = calibY,
                    candidateWord = candidateText,
                    keyCenters = keyCenters,
                    twoSigmaSq = twoSigmaSq,
                    isCompletion = isCompletion,
                    scratch = scratch
                )
            } else {
                1.0
            }

            val ngramScore = patternLearningManager?.calculateContextScore(
                word = candidateText,
                prev1 = previousWord,
                prev2 = prev2
            ) ?: 1.0

            val lmAdjustedScore = suggestion.score.coerceAtLeast(0.1) * ngramScore.coerceAtLeast(1.0)
            val alignedCount = if (hasSpatial) minOf(touchPoints.size, candidateLetterCount).coerceAtLeast(1) else 1
            val perTapSpatial = if (hasSpatial) {
                spatialProb.coerceAtLeast(1e-9).pow(1.0 / alignedCount).coerceIn(0.0, 1.0)
            } else {
                1.0
            }

            // Multiplicador espacial acotado [0.22, 1.60] para preservar la comparabilidad de umbrales en Autocorrector
            val spatialFactor = if (hasSpatial) {
                0.22 + 1.38 * perTapSpatial.pow(1.25)
            } else {
                1.0
            }

            val totalScore = lmAdjustedScore * spatialFactor
            val spatialScoreNorm = ln(spatialProb * 100.0 + 1.0)
            val lmLogScore = ln(lmAdjustedScore + 2.0)

            val calibratedConfidence = if (!hasSpatial) {
                suggestion.confidence
            } else if (!suggestion.isCorrection) {
                maxOf(suggestion.confidence, (0.55 + 0.45 * perTapSpatial).toFloat()).coerceIn(0f, 0.99f)
            } else {
                (suggestion.confidence * (0.78 + 0.37 * perTapSpatial)).toFloat().coerceIn(0f, 0.98f)
            }

            CandidateHypothesis(
                word = candidateText,
                spatialScore = spatialScoreNorm,
                lmScore = lmLogScore,
                totalScore = totalScore,
                confidence = calibratedConfidence
            )
        }
        .sortedByDescending { it.totalScore }
        .take(beamWidth)
    }
}

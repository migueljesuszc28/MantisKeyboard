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

    private fun estimateKeyRadius(keyCenters: Map<Char, PointF>): Float {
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
        if (count > 0) {
            val avgDist = (distSum / count).toFloat()
            return (avgDist * 0.72f).coerceIn(22.0f, 120.0f)
        }
        return DEFAULT_KEY_SIGMA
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
            isCompletion = isCompletion
        )
    }

    private fun scoreWordSpatialPrecalibrated(
        calibX: FloatArray,
        calibY: FloatArray,
        candidateWord: String,
        keyCenters: Map<Char, PointF>,
        twoSigmaSq: Double,
        isCompletion: Boolean
    ): Double {
        val n = calibX.size
        if (n == 0 || candidateWord.isEmpty()) return 1.0

        val alignedChars = candidateWord.filter { it.isLetter() }
        val m = alignedChars.length
        if (m == 0) return 1.0

        if (isCompletion || n == 1 || m == 1) {
            var totalSpatialProb = 1.0
            val minLen = minOf(n, m)
            for (i in 0 until minLen) {
                val prob = tapProbabilityPrecalibrated(calibX[i], calibY[i], alignedChars[i].lowercaseChar(), keyCenters, twoSigmaSq)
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
            val dp = DoubleArray(n + 1)
            dp[0] = 0.0
            dp[1] = ln(tapProbabilityPrecalibrated(calibX[0], calibY[0], alignedChars[0].lowercaseChar(), keyCenters, twoSigmaSq).coerceAtLeast(0.01))
            for (i in 2..n) {
                val direct = dp[i - 1] + ln(
                    tapProbabilityPrecalibrated(calibX[i - 1], calibY[i - 1], alignedChars[i - 1].lowercaseChar(), keyCenters, twoSigmaSq).coerceAtLeast(0.01)
                )
                val swapped = dp[i - 2] +
                    ln(tapProbabilityPrecalibrated(calibX[i - 2], calibY[i - 2], alignedChars[i - 1].lowercaseChar(), keyCenters, twoSigmaSq).coerceAtLeast(0.01)) +
                    ln(tapProbabilityPrecalibrated(calibX[i - 1], calibY[i - 1], alignedChars[i - 2].lowercaseChar(), keyCenters, twoSigmaSq).coerceAtLeast(0.01)) +
                    transposeLogPenalty
                dp[i] = maxOf(direct, swapped)
            }
            return exp(dp[n])
        }

        if (n < m) {
            val dp = Array(n + 1) { DoubleArray(m + 1) { Double.NEGATIVE_INFINITY } }
            for (j in 0..(m - n)) dp[0][j] = 0.0
            for (i in 1..n) {
                for (j in i..(m - (n - i))) {
                    var best = if (j > i) dp[i][j - 1] else Double.NEGATIVE_INFINITY
                    val match = dp[i - 1][j - 1] + ln(
                        tapProbabilityPrecalibrated(calibX[i - 1], calibY[i - 1], alignedChars[j - 1].lowercaseChar(), keyCenters, twoSigmaSq).coerceAtLeast(0.01)
                    )
                    if (match > best) best = match
                    if (i >= 2) {
                        val swap = dp[i - 2][j - 2] +
                            ln(tapProbabilityPrecalibrated(calibX[i - 2], calibY[i - 2], alignedChars[j - 1].lowercaseChar(), keyCenters, twoSigmaSq).coerceAtLeast(0.01)) +
                            ln(tapProbabilityPrecalibrated(calibX[i - 1], calibY[i - 1], alignedChars[j - 2].lowercaseChar(), keyCenters, twoSigmaSq).coerceAtLeast(0.01)) +
                            transposeLogPenalty
                        if (swap > best) best = swap
                    }
                    dp[i][j] = best
                }
            }
            return exp(dp[n][m]) * exp(-1.55 * (m - n))
        }

        // n > m (inserción de toques extra)
        val dp = Array(m + 1) { DoubleArray(n + 1) { Double.NEGATIVE_INFINITY } }
        for (i in 0..(n - m)) dp[0][i] = 0.0
        for (j in 1..m) {
            for (i in j..(n - (m - j))) {
                var best = if (i > j) dp[j][i - 1] else Double.NEGATIVE_INFINITY
                val match = dp[j - 1][i - 1] + ln(
                    tapProbabilityPrecalibrated(calibX[i - 1], calibY[i - 1], alignedChars[j - 1].lowercaseChar(), keyCenters, twoSigmaSq).coerceAtLeast(0.01)
                )
                if (match > best) best = match
                if (j >= 2) {
                    val swap = dp[j - 2][i - 2] +
                        ln(tapProbabilityPrecalibrated(calibX[i - 2], calibY[i - 2], alignedChars[j - 1].lowercaseChar(), keyCenters, twoSigmaSq).coerceAtLeast(0.01)) +
                        ln(tapProbabilityPrecalibrated(calibX[i - 1], calibY[i - 1], alignedChars[j - 2].lowercaseChar(), keyCenters, twoSigmaSq).coerceAtLeast(0.01)) +
                        transposeLogPenalty
                    if (swap > best) best = swap
                }
                dp[j][i] = best
            }
        }
        return exp(dp[m][n]) * exp(-1.55 * (n - m))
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
            val spatialProb = if (hasSpatial) {
                scoreWordSpatialPrecalibrated(
                    calibX = calibX,
                    calibY = calibY,
                    candidateWord = candidateText,
                    keyCenters = keyCenters,
                    twoSigmaSq = twoSigmaSq,
                    isCompletion = isCompletion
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

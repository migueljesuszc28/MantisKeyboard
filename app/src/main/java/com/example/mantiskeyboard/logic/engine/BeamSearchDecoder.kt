package com.example.mantiskeyboard.logic.engine

import android.graphics.PointF
import kotlin.math.exp
import kotlin.math.ln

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
        private const val SPATIAL_WEIGHT = 0.60
        private const val LM_WEIGHT = 0.40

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
        val totalScore: Double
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
        var minSq = Float.MAX_VALUE
        val centers = keyCenters.values.toList()
        val limit = minOf(centers.size, 12)
        for (i in 0 until limit) {
            for (j in i + 1 until limit) {
                val dx = centers[i].x - centers[j].x
                val dy = centers[i].y - centers[j].y
                val dSq = dx * dx + dy * dy
                if (dSq > 1f && dSq < minSq) {
                    minSq = dSq
                }
            }
        }
        if (minSq < Float.MAX_VALUE) {
            val dist = kotlin.math.sqrt(minSq)
            return (dist * 0.45f).coerceIn(18.0f, 100.0f)
        }
        return DEFAULT_KEY_SIGMA
    }

    /**
     * Evalúa una secuencia de toques táctiles contra las teclas esperadas de una palabra candidata.
     */
    fun scoreWordSpatial(
        touchPoints: List<TouchPoint>,
        candidateWord: String,
        keyCenters: Map<Char, PointF>,
        isCompletion: Boolean = false
    ): Double {
        if (touchPoints.isEmpty() || candidateWord.isEmpty()) return 1.0

        val alignedChars = candidateWord.filter { it.isLetter() }
        if (alignedChars.isEmpty()) return 1.0

        val adaptiveSigma = estimateKeyRadius(keyCenters)
        var totalSpatialProb = 1.0
        val minLen = minOf(touchPoints.size, alignedChars.length)

        for (i in 0 until minLen) {
            val tp = touchPoints[i]
            val rawChar = alignedChars[i].lowercaseChar()
            val normalizedChar = normalizeKeyChar(rawChar)

            val spatialProb = if (rawChar == 'ñ') {
                val directCenter = keyCenters['ñ']
                val nCenter = keyCenters['n']
                if (directCenter == null && nCenter == null) {
                    0.50
                } else {
                    val directProb = directCenter?.let {
                        calculateSpatialProbability(tp.x, tp.y, it.x, it.y, sigma = adaptiveSigma)
                    } ?: 0.0
                    val fallbackProb = nCenter?.let {
                        calculateSpatialProbability(tp.x, tp.y, it.x, it.y, sigma = adaptiveSigma) *
                            if (directCenter == null) 0.90 else 0.75
                    } ?: 0.0
                    maxOf(directProb, fallbackProb)
                }
            } else {
                val center = keyCenters[rawChar] ?: keyCenters[normalizedChar]
                if (center != null) {
                    calculateSpatialProbability(tp.x, tp.y, center.x, center.y, sigma = adaptiveSigma)
                } else {
                    0.50 // Probabilidad neutra para caracteres sin centro conocido
                }
            }

            totalSpatialProb *= spatialProb.coerceAtLeast(0.01)
        }

        // Si es un completado de prefijo legítimo (candidateWord es más larga que los toques),
        // aplicamos solo un decaimiento suave por longitud para preferir completaciones concisas
        // sin destruir palabras largas válidas; si es una corrección fuzzy de distinta longitud, penalizar más.
        val lenDiff = kotlin.math.abs(touchPoints.size - alignedChars.length)
        val lenPenalty = if (isCompletion && alignedChars.length >= touchPoints.size) {
            exp(-0.08 * lenDiff)
        } else {
            exp(-0.40 * lenDiff)
        }

        return totalSpatialProb * lenPenalty
    }

    /**
     * Ordena y combina puntuaciones espaciales y de lenguaje en hipótesis consolidadas.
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

        return suggestions.map { suggestion ->
            val candidateText = suggestion.text
            val candidateLetterCount = candidateText.count { it.isLetter() }
            val isCompletion = !suggestion.isCorrection && candidateLetterCount >= touchPoints.size
            val spatialProb = if (touchPoints.isNotEmpty() && keyCenters.isNotEmpty()) {
                scoreWordSpatial(touchPoints, candidateText, keyCenters, isCompletion = isCompletion)
            } else {
                1.0
            }

            val ngramScore = patternLearningManager?.calculateContextScore(
                word = candidateText,
                prev1 = previousWord,
                prev2 = prev2
            ) ?: 1.0

            val lmLogScore = ln(suggestion.score.coerceAtLeast(0.1) + 2.0) + ln(ngramScore.coerceAtLeast(1.0))
            val spatialScoreNorm = ln(spatialProb * 100.0 + 1.0)

            val combinedLogScore = (spatialScoreNorm * SPATIAL_WEIGHT) + (lmLogScore * LM_WEIGHT)
            val totalScore = exp(combinedLogScore.coerceAtMost(25.0))

            CandidateHypothesis(
                word = candidateText,
                spatialScore = spatialScoreNorm,
                lmScore = lmLogScore,
                totalScore = totalScore
            )
        }
        .sortedByDescending { it.totalScore }
        .take(beamWidth)
    }
}

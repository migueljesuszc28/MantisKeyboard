package com.example.mantiskeyboard.logic.engine

/**
 * Encapsula la lógica de autocorrección inteligente basada en confianza,
 * distancia Levenshtein ponderada y margen competitivo respecto al segundo candidato.
 */
class Autocorrector(
    private val diacriticManager: DiacriticManager = DiacriticManager(),
    private val patternLearningManager: PatternLearningManager? = null,
    private val isKnownWordFn: (String) -> Boolean,
    private val isKnownWordExactFn: (String) -> Boolean = isKnownWordFn,
    private val weightedDistanceFn: (String, String) -> Double
) {

    companion object {
        private const val AUTOCORRECT_MIN_WORD_LEN = 3
        private const val AUTOCORRECT_MAX_DISTANCE = 2.0
        private const val AUTOCORRECT_MIN_CONFIDENCE = 0.35f
        private const val SCORE_MARGIN_RATIO = 1.3
    }

    fun getAutocorrection(
        typedWord: String,
        candidates: List<PredictionEngine.Suggestion>,
        previousWord: String? = null,
        prev2: String? = null
    ): PredictionEngine.Suggestion? {
        val sanitized = WordSanitizer.sanitizeToken(typedWord)
        val cleaned = sanitized.cleanWord
        val isDiacritic = diacriticManager.isDiacriticWord(cleaned)
        if (cleaned.length < AUTOCORRECT_MIN_WORD_LEN && !isDiacritic) return null
        if (WordSanitizer.isAutocorrectImmune(typedWord, cleaned)) return null

        // 1. Evaluar tildes (incondicionales, pares diacríticos y homógrafos contextuales)
        val resolvedDiacritic = diacriticManager.resolveDiacriticCandidate(
            typedWord = cleaned,
            candidates = candidates,
            previousWord = previousWord,
            prev2 = prev2,
            patternLearningManager = patternLearningManager,
            isKnownWordExactFn = isKnownWordExactFn
        )

        if (resolvedDiacritic != null) {
            if (resolvedDiacritic.text.lowercase() != cleaned.lowercase()) {
                return resolvedDiacritic.copy(
                    isCorrection = true,
                    confidence = maxOf(resolvedDiacritic.confidence, 0.9f)
                )
            }
            // La forma escrita coincide exactamente con la variante preferida por el contexto/diccionario
            return null
        }

        if (cleaned.length < AUTOCORRECT_MIN_WORD_LEN) return null

        // Si la palabra escrita ya es una palabra válida exacta (con sus tildes correctas), no reemplazar automáticamente
        if (isKnownWordExactFn(cleaned)) return null

        // Filtrar solo verdaderas correcciones (excluir completaciones de prefijos incompletos)
        val corrections = candidates
            .filter { it.isCorrection }
            .sortedByDescending { it.score }

        if (corrections.isEmpty()) return null

        val best = corrections[0]
        val secondScore = corrections.getOrNull(1)?.score ?: 0.0

        // Verificar el margen del primer candidato frente al segundo
        if (secondScore > 0.0 && best.score < secondScore * SCORE_MARGIN_RATIO) {
            return null
        }

        val dist = weightedDistanceFn(cleaned.lowercase(), best.text.lowercase())
        if (dist > AUTOCORRECT_MAX_DISTANCE) return null
        if (best.confidence < AUTOCORRECT_MIN_CONFIDENCE) return null

        return best
    }
}

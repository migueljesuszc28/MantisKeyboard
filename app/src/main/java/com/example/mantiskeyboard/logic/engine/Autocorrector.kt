package com.example.mantiskeyboard.logic.engine

import java.util.Locale

/**
 * Encapsula la lógica de autocorrección inteligente basada en confianza,
 * distancia Levenshtein ponderada y margen competitivo respecto al segundo candidato.
 */
class Autocorrector(
    private val diacriticManager: DiacriticManager = DiacriticManager(),
    private val patternLearningManager: PatternLearningManager? = null,
    private val isKnownWordFn: (String) -> Boolean,
    private val isKnownWordExactFn: (String) -> Boolean = isKnownWordFn,
    private val weightedDistanceFn: (String, String) -> Double,
    private val isSpanishActiveFn: () -> Boolean = { true },
    private val isSentenceSpanishFn: ((String?, String?, String?) -> Boolean)? = null
) {

    companion object {
        private const val AUTOCORRECT_MIN_WORD_LEN = 2
        private const val AUTOCORRECT_MAX_DISTANCE = 2.0
        private const val AUTOCORRECT_MIN_CONFIDENCE = 0.35f
        private const val SCORE_MARGIN_RATIO = 1.24
        private const val SCORE_MARGIN_RATIO_SHORT = 1.10

        private val ENGLISH_I_CONTRACTIONS = setOf(
            "i'm", "i'll", "i've", "i'd",
            "i’m", "i’ll", "i’ve", "i’d"
        )
    }

    fun getAutocorrection(
        typedWord: String,
        candidates: List<PredictionEngine.Suggestion>,
        previousWord: String? = null,
        prev2: String? = null
    ): PredictionEngine.Suggestion? {
        val sanitized = WordSanitizer.sanitizeToken(typedWord)
        val cleaned = sanitized.cleanWord
        val hasLeadingInterrogative = sanitized.leadingPunctuation.any { it == '¿' || it == '¡' }
        val isSpanish = isSentenceSpanishFn?.invoke(previousWord, prev2, cleaned) ?: isSpanishActiveFn()

        // Regla idiomática en inglés: "i" -> "I" y contracciones ("i'm" -> "I'm", "im" -> "I'm")
        if (!isSpanish) {
            if (cleaned == "i") {
                return PredictionEngine.Suggestion("I", 100.0, isCorrection = true, confidence = 0.99f)
            }
            if (cleaned in ENGLISH_I_CONTRACTIONS) {
                return PredictionEngine.Suggestion("I" + cleaned.substring(1), 100.0, isCorrection = true, confidence = 0.99f)
            }
            if (cleaned == "im" && !isKnownWordExactFn("im")) {
                return PredictionEngine.Suggestion("I'm", 100.0, isCorrection = true, confidence = 0.96f)
            }
        }

        val isDiacritic = isSpanish && diacriticManager.isDiacriticWord(cleaned)
        if (cleaned.length < AUTOCORRECT_MIN_WORD_LEN && !isDiacritic) return null
        if (WordSanitizer.isAutocorrectImmune(typedWord, cleaned)) return null

        // 1. Evaluar tildes (incondicionales, pares diacríticos y homógrafos contextuales)
        val resolvedDiacritic = if (isSpanish) {
            diacriticManager.resolveDiacriticCandidate(
                typedWord = typedWord,
                candidates = candidates,
                previousWord = previousWord,
                prev2 = prev2,
                patternLearningManager = patternLearningManager,
                isKnownWordExactFn = isKnownWordExactFn,
                isSpanishActive = true,
                hasLeadingInterrogative = hasLeadingInterrogative
            )
        } else null

        if (resolvedDiacritic != null) {
            if (resolvedDiacritic.text.lowercase(Locale.ROOT) != cleaned.lowercase(Locale.ROOT)) {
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

        // No reemplazar prefijos incompletos de palabras válidas muy probables (ej. "hol" -> "hola", "ho" -> "hola")
        val cleanedLower = cleaned.lowercase(Locale.ROOT)
        val bestLower = best.text.lowercase(Locale.ROOT)
        val topPrefixCompletion = candidates
            .filter { !it.isCorrection && it.text.lowercase(Locale.ROOT).startsWith(cleanedLower) && it.text.length > cleaned.length }
            .maxByOrNull { it.score }
        if (topPrefixCompletion != null && topPrefixCompletion.score >= best.score * 0.85) {
            return null
        }

        val dist = weightedDistanceFn(cleanedLower, bestLower)
        val maxDist = if (cleaned.length == 2) 0.95 else AUTOCORRECT_MAX_DISTANCE
        val minConf = if (cleaned.length == 2) 0.40f else AUTOCORRECT_MIN_CONFIDENCE
        if (dist > maxDist) return null
        if (best.confidence < minConf) return null

        val bestNorm = PredictionEngine.stripAccents(bestLower)
        val second = corrections.firstOrNull {
            PredictionEngine.stripAccents(it.text.lowercase(Locale.ROOT)) != bestNorm
        }
        if (second != null && second.score > 0.0) {
            val marginRatio = if (cleaned.length <= 4) SCORE_MARGIN_RATIO_SHORT else SCORE_MARGIN_RATIO
            val secondDist = weightedDistanceFn(cleanedLower, second.text.lowercase(Locale.ROOT))
            val clearlyCloser = dist + 0.15 < secondDist && best.score > second.score
            if (!clearlyCloser && best.score < second.score * marginRatio) {
                return null
            }
        }

        var resolvedBest = best
        if (isSpanish) {
            val sameBaseSiblings = corrections.filter {
                PredictionEngine.stripAccents(it.text.lowercase(Locale.ROOT)) == bestNorm
            }
            if (sameBaseSiblings.size > 1 || diacriticManager.isDiacriticWord(bestNorm)) {
                val diacriticWinner = diacriticManager.resolveDiacriticCandidate(
                    typedWord = best.text,
                    candidates = sameBaseSiblings,
                    previousWord = previousWord,
                    prev2 = prev2,
                    patternLearningManager = patternLearningManager,
                    isKnownWordExactFn = isKnownWordExactFn,
                    isSpanishActive = true,
                    hasLeadingInterrogative = hasLeadingInterrogative
                )
                if (diacriticWinner != null && diacriticWinner.text.lowercase(Locale.ROOT) != bestLower) {
                    val casedText = when {
                        best.text.length > 1 && best.text.all { it.isUpperCase() } -> diacriticWinner.text.uppercase(Locale.ROOT)
                        best.text.firstOrNull()?.isUpperCase() == true -> diacriticWinner.text.replaceFirstChar {
                            if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString()
                        }
                        else -> diacriticWinner.text
                    }
                    resolvedBest = best.copy(text = casedText)
                }
            }
        }

        // En contexto no español (inglés o frase detectada en inglés), no forzar tildes del español (ej. "mas" -> "más")
        if (!isSpanish && PredictionEngine.stripAccents(resolvedBest.text.lowercase(Locale.ROOT)) == PredictionEngine.stripAccents(cleanedLower)) {
            return null
        }

        return resolvedBest
    }
}

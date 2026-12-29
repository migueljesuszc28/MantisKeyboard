package com.example.mantiskeyboard.logic.engine

import java.util.Locale

/**
 * Gestor de desambiguación sintáctica y gramatical de tildes/acentos diacríticos y homógrafos.
 * Distingue entre:
 * 1. Palabras con tilde incondicional (ej. "canción", "árbol", "teléfono", "fácil") -> la forma sin tilde NO existe.
 * 2. Pares diacríticos gramaticales (ej. "el/él", "tu/tú", "mi/mí", "si/sí", "mas/más", "que/qué").
 * 3. Homógrafos verbales/nominales donde ambas formas existen en el diccionario (ej. "esta/está", "paso/pasó", "hablo/habló").
 */
class DiacriticManager {

    enum class ContextPreference {
        PREFER_ACCENTED,
        PREFER_UNACCENTED,
        NEUTRAL
    }

    companion object {
        // Pares diacríticos clásicos en español: FormaSinTilde -> FormaConTilde
        val DIACRITIC_PAIRS = mapOf(
            "el" to "él",
            "tu" to "tú",
            "mi" to "mí",
            "si" to "sí",
            "se" to "sé",
            "mas" to "más",
            "te" to "té",
            "de" to "dé",
            "aun" to "aún",
            "esta" to "está",
            "este" to "esté",
            "como" to "cómo",
            "que" to "qué",
            "donde" to "dónde",
            "adonde" to "adónde",
            "cuando" to "cuándo",
            "quien" to "quién",
            "quienes" to "quiénes",
            "cual" to "cuál",
            "cuales" to "cuáles",
            "cuanto" to "cuánto",
            "cuantos" to "cuántos",
            "cuanta" to "cuánta",
            "cuantas" to "cuántas",
            "solo" to "sólo"
        )

        private val REVERSE_DIACRITIC_PAIRS = DIACRITIC_PAIRS.entries.associate { (k, v) -> v to k }

        private val INTERROGATIVE_WORDS = setOf(
            "que", "como", "donde", "adonde", "cuando", "quien", "quienes",
            "cual", "cuales", "cuanto", "cuantos", "cuanta", "cuantas"
        )

        // Palabras agudas (sustantivos/adverbios/gentilicios) cuya forma con tilde domina ampliamente
        // sobre homógrafos raros o secundarios (ej. "mamá/mama", "papá/papa", "bebé/bebe", "café/cafe").
        private val DOMINANT_ACCENTED_WORDS = setOf(
            "mama", "papa", "bebe", "cafe", "sofa", "menu", "pure", "champu", "bambu",
            "comite", "mani", "aji", "rubi", "colibri", "jabali", "peru", "panama",
            "bogota", "canada", "paris", "berlin", "moscu", "ingles", "frances",
            "portugues", "japones", "aleman", "irlandes", "escoces", "holandes",
            "pais", "raiz", "maiz", "baul", "asi", "aqui", "ahi", "alli", "aca", "alla",
            "ademas", "despues", "detras", "atras", "jamas", "quizas", "quiza", "ojala"
        )

        private val FEMININE_POTATO_TRIGGERS = setOf(
            "la", "una", "esa", "esta", "otra", "mucha", "poca", "cada", "alguna", "ninguna", "toda"
        )

        private val VERB_BEBE_TRIGGERS = setOf(
            "él", "ella", "usted", "se", "lo", "la", "le", "me", "te", "nos",
            "no", "ya", "siempre", "nunca", "también", "tambien", "tampoco", "quien", "quién"
        )

        // Preposiciones tras las cuales "el", "mi", "si" llevan tilde obligatoria ("con él", "para mí", "por sí")
        private val PREPOSITIONS_FOR_PRONOUNS = setOf(
            "a", "ante", "bajo", "con", "contra", "de", "desde", "en", "entre",
            "hacia", "hasta", "para", "por", "según", "segun", "sin", "sobre", "tras"
        )

        // Preposiciones que para "el" casi siempre forman artículo ("en el", "de el/del", "por el", "con el" es ambiguo pero "sin él" y "para él" son pronombre)
        private val STRONG_EL_PRONOUN_PREPS = setOf(
            "sin", "hacia", "contra", "entre", "según", "segun", "tras", "sobre"
        )

        private val EL_PRONOUN_CONTEXT_VERBS = setOf(
            "es", "fue", "era", "todo", "nada", "hablé", "hable", "hablo", "hablando",
            "fui", "estuve", "voy", "va", "dije", "digo", "di", "dio", "vi", "vio",
            "pensé", "pense", "pienso", "creo", "junto", "cerca", "lejos", "acerca", "depende"
        )

        // Contextos donde "esta" / "este" actúan como demostrativos (SIN tilde): "en esta", "de esta", "con esta", "para esta", "por esta", "toda esta"
        private val DEMONSTRATIVE_TRIGGERS = setOf(
            "en", "de", "con", "para", "por", "a", "toda", "todo", "sobre", "desde", "hasta", "durante", "bajo", "ante", "contra", "entre", "hacia", "sin", "tras"
        )

        // Contextos donde "está" actúa como verbo (CON tilde): "ya está", "no está", "cómo está", "dónde está", "él está", "ella está", "que está", "si está", "todo está"
        private val VERB_ESTA_TRIGGERS = setOf(
            "ya", "no", "sí", "si", "como", "cómo", "donde", "dónde", "cuando", "cuándo",
            "quien", "quién", "quienes", "quiénes", "cual", "cuál", "cuales", "cuáles",
            "que", "qué", "él", "ella", "usted", "eso", "esto", "aquello",
            "todo", "nada", "alguien", "nadie", "me", "te", "se", "nos", "le", "les",
            "lo", "la", "también", "tambien", "tampoco", "siempre", "nunca", "todavía", "todavia",
            "aún", "aun", "aquí", "aqui", "ahí", "ahi", "allí", "alli", "acá", "aca", "allá", "alla",
            "así", "asi", "hoy", "ahora", "solo", "sola", "quizá", "quizás", "quiza", "ojalá", "ojala"
        )

        // Contextos que preceden a verbos interrogativos/exclamativos ("qué", "cómo", "dónde", "cuándo", "quién", "cuál")
        private val INTERROGATIVE_TRIGGERS = setOf(
            "dime", "saber", "mira", "pregunta", "preguntó", "pregunto",
            "explica", "imaginas", "importa", "recuerdo", "recuerdas", "sabes", "sabe", "sabemos",
            "saben", "cuéntame", "cuentame", "depende", "adivina", "veamos"
        )

        // Preposiciones que antes de que/como/donde suelen formar interrogativas indirectas o directas ("por qué", "para qué", "a dónde", "de dónde", "hasta cuándo")
        private val INTERROGATIVE_PREPS = mapOf(
            "que" to setOf("por", "para"),
            "donde" to setOf("a", "de", "hacia", "hasta", "por"),
            "adonde" to setOf("a", "hacia", "para"),
            "cuando" to setOf("hasta", "desde", "para"),
            "quien" to setOf("con", "para", "por", "de", "a"),
            "quienes" to setOf("con", "para", "por", "de", "a")
        )

        // Contextos que fuerzan "que" / "como" relativo o conjunción (SIN tilde)
        private val RELATIVE_QUE_TRIGGERS = setOf(
            "el", "la", "los", "las", "lo", "al", "del", "un", "una", "unos", "unas",
            "algo", "nada", "todo", "mucho", "poco", "mismo", "misma", "igual", "mejor", "peor",
            "mayor", "menor", "antes", "después", "despues", "siempre", "nunca", "claro", "seguro",
            "creo", "pienso", "digo", "dice", "dijo", "espero", "quiero", "quieres", "quiere",
            "tengo", "tienes", "tiene", "tenemos", "tienen", "hay", "había", "habia", "parece",
            "siento", "vemos", "veo", "es", "era", "fue", "será", "sera", "está", "esta",
            "para", "sin", "hasta", "desde", "aunque", "mientras", "bien", "mal", "tan", "tanto"
        )

        // Determinantes, posesivos y pronombres de 1ª persona que exigen SUSTANTIVO o PRESENTE ("yo paso", "el paso", "mi trabajo", "un canto", "este camino") -> SIN tilde
        private val UNACCENTED_HOMOGRAPH_TRIGGERS = setOf(
            "yo", "el", "la", "los", "las", "un", "una", "unos", "unas", "mi", "mis",
            "tu", "tus", "su", "sus", "nuestro", "nuestra", "este", "esta", "ese", "esa",
            "aquel", "aquella", "cada", "todo", "algún", "algun", "ningún", "ningun",
            "buen", "mal", "gran", "primer", "último", "ultimo", "otro", "otra", "mismo",
            "mucho", "poco", "tanto", "al", "del", "de", "en", "con", "por", "para", "sin", "sobre"
        )

        // Pronombres de 3ª persona, pronombres átonos y adverbios de pasado que exigen PASADO ("qué pasó", "él habló", "ya llegó", "ayer trabajó", "me llamó", "se quedó") -> CON tilde
        private val ACCENTED_PAST_VERB_TRIGGERS = setOf(
            "él", "ella", "usted", "eso", "esto", "quién", "quien", "qué", "cómo", "cuándo", "dónde",
            "ayer", "anoche", "anteayer", "ya", "jamás", "jamas", "recién", "recien",
            "me", "te", "se", "nos", "le", "les", "lo", "la"
        )

        private val TU_NEUTRAL_TRIGGERS = setOf("y", "o", "pero", "si", "que", "como", "cuando", "donde", "porque")
        private val AFFIRMATIVE_QUE_P2 = setOf("claro", "creo", "dijo", "digo", "dice", "pienso", "seguro", "obvio", "supuesto")
        private val SI_PREPOSITION_TRIGGERS = setOf("a", "entre", "para", "contra")
        private val SE_ACCENTED_TRIGGERS = setOf("no", "yo", "ya", "lo", "sí", "si", "bien", "solo", "sólo", "tampoco")
        private val TE_ACCENTED_TRIGGERS = setOf("un", "el", "del", "tomar", "quiero", "beber", "taza")
        private val DE_SUBJUNCTIVE_TRIGGERS = setOf("me", "te", "le", "nos", "les", "no", "ojalá", "ojala")
        private val ESTE_STANDALONE_SUBJUNCTIVE_PREV1 = setOf("cuando", "ojalá", "ojala", "aunque")
        private val ESTE_SUBJUNCTIVE_PREV1 = setOf("que", "no", "cuando", "donde", "aunque", "ojalá", "ojala")
        private val ESTE_SUBJUNCTIVE_P2 = setOf("espero", "quiero", "cuando", "donde", "no")
        private val INTERROGATIVE_PREP_P2_EXTRAS = setOf("sé", "se", "entiendo", "dime", "pregunta")
        private val VERB_BEBE_QUE_P2 = setOf("dice", "dijo", "digo", "creo", "pienso", "parece", "veo", "siento")
        private val YO_SUBJUNCTIVE_P2 = setOf("que", "para", "cuando", "aunque", "ojalá", "ojala", "si")
    }

    /**
     * Determina si una palabra pertenece a un par diacrítico conocido.
     */
    fun isDiacriticWord(word: String): Boolean {
        val low = word.lowercase(Locale.ROOT)
        return DIACRITIC_PAIRS.containsKey(low) || REVERSE_DIACRITIC_PAIRS.containsKey(low)
    }

    /**
     * Devuelve la contraparte diacrítica de una palabra si existe (ej. "esta" -> "está", "está" -> "esta").
     */
    fun getDiacriticCounterpart(word: String): String? {
        val low = word.lowercase(Locale.ROOT)
        return DIACRITIC_PAIRS[low] ?: REVERSE_DIACRITIC_PAIRS[low]
    }

    /**
     * Evalúa mediante reglas gramaticales y sintácticas si el contexto exige la variante con o sin tilde.
     */
    fun evaluateGrammaticalContext(
        normWord: String,
        accentedWord: String,
        previousWord: String?,
        prev2: String?,
        isDiacriticPair: Boolean,
        accentedDominatesFrequency: Boolean = true,
        hasLeadingInterrogative: Boolean = false
    ): ContextPreference {
        val prev1 = previousWord?.trim()?.lowercase(Locale.ROOT) ?: ""
        val p2 = prev2?.trim()?.lowercase(Locale.ROOT) ?: ""

        if (isDiacriticPair) {
            return when (normWord) {
                "mas" -> {
                    // En español moderno, "más" (cantidad) se usa >99% de las veces frente a "mas" (= pero)
                    ContextPreference.PREFER_ACCENTED
                }
                "el" -> {
                    if (prev1 in STRONG_EL_PRONOUN_PREPS ||
                        ((prev1 == "para" || prev1 == "con" || prev1 == "a" || prev1 == "de" || prev1 == "por" || prev1 == "en") && p2 in EL_PRONOUN_CONTEXT_VERBS)
                    ) {
                        ContextPreference.PREFER_ACCENTED
                    } else if (prev1 == "con" || prev1 == "para" || prev1 == "por" || prev1 == "de" || prev1 == "a") {
                        ContextPreference.NEUTRAL
                    } else {
                        ContextPreference.PREFER_UNACCENTED
                    }
                }
                "mi" -> {
                    if (prev1 in PREPOSITIONS_FOR_PRONOUNS && prev1 != "en") {
                        ContextPreference.PREFER_ACCENTED // "para mí", "por mí", "a mí", "de mí", "sin mí"
                    } else {
                        ContextPreference.PREFER_UNACCENTED // "mi casa", "en mi"
                    }
                }
                "tu" -> {
                    if (prev1.isEmpty() || prev1 in TU_NEUTRAL_TRIGGERS) {
                        ContextPreference.NEUTRAL
                    } else if (prev1 in PREPOSITIONS_FOR_PRONOUNS) {
                        ContextPreference.PREFER_UNACCENTED // "en tu", "con tu", "para tu", "por tu", "de tu"
                    } else {
                        ContextPreference.PREFER_UNACCENTED
                    }
                }
                "si" -> {
                    if (prev1 in SI_PREPOSITION_TRIGGERS || (prev1 == "que" && (p2.isEmpty() || p2 in AFFIRMATIVE_QUE_P2))) {
                        ContextPreference.PREFER_ACCENTED // "que sí", "por sí", "para sí"
                    } else {
                        ContextPreference.PREFER_UNACCENTED
                    }
                }
                "se" -> {
                    if (prev1 in SE_ACCENTED_TRIGGERS) {
                        ContextPreference.PREFER_ACCENTED // "no sé", "yo sé", "ya sé", "lo sé"
                    } else {
                        ContextPreference.PREFER_UNACCENTED // "se fue", "se puede", "que se"
                    }
                }
                "te" -> {
                    if (prev1 in TE_ACCENTED_TRIGGERS) {
                        ContextPreference.PREFER_ACCENTED // "un té", "el té"
                    } else {
                        ContextPreference.PREFER_UNACCENTED // "te quiero", "te digo"
                    }
                }
                "de" -> {
                    if (prev1 in DE_SUBJUNCTIVE_TRIGGERS || (p2 == "espero" && prev1 == "que") || (p2 == "quiero" && prev1 == "que")) {
                        ContextPreference.PREFER_ACCENTED // "me dé", "no le dé", "espero que dé"
                    } else {
                        ContextPreference.PREFER_UNACCENTED
                    }
                }
                "esta" -> {
                    if (prev1 in DEMONSTRATIVE_TRIGGERS && prev1 != "todo") {
                        ContextPreference.PREFER_UNACCENTED // "en esta", "de esta", "con esta", "para esta"
                    } else if (prev1 in VERB_ESTA_TRIGGERS) {
                        ContextPreference.PREFER_ACCENTED // "ya está", "no está", "cómo está", "dónde está", "que está"
                    } else {
                        ContextPreference.NEUTRAL
                    }
                }
                "este" -> {
                    if (prev1 in ESTE_STANDALONE_SUBJUNCTIVE_PREV1 ||
                        (prev1 in ESTE_SUBJUNCTIVE_PREV1 && p2 in ESTE_SUBJUNCTIVE_P2)
                    ) {
                        ContextPreference.PREFER_ACCENTED // "cuando esté", "ojalá esté", "espero que esté"
                    } else {
                        ContextPreference.PREFER_UNACCENTED
                    }
                }
                in INTERROGATIVE_WORDS -> {
                    if (hasLeadingInterrogative && prev1 !in RELATIVE_QUE_TRIGGERS) {
                        ContextPreference.PREFER_ACCENTED // "¿qué", "¿cómo", "¿dónde", "¿quién", "¿cuál"
                    } else if (prev1 in INTERROGATIVE_TRIGGERS) {
                        ContextPreference.PREFER_ACCENTED // "dime qué", "mira cómo", "sabes dónde"
                    } else if (p2 == "no" && (prev1 == "sé" || prev1 == "se")) {
                        ContextPreference.PREFER_ACCENTED // "no sé qué", "no sé cómo", "no sé dónde"
                    } else if (INTERROGATIVE_PREPS[normWord]?.contains(prev1) == true && (p2.isEmpty() || p2 in INTERROGATIVE_TRIGGERS || p2 in INTERROGATIVE_PREP_P2_EXTRAS)) {
                        ContextPreference.PREFER_ACCENTED // "¿por qué", "no sé por qué", "¿a dónde"
                    } else if (prev1 in RELATIVE_QUE_TRIGGERS) {
                        ContextPreference.PREFER_UNACCENTED // "creo que", "dijo que", "el que", "lo que", "tengo que"
                    } else {
                        ContextPreference.PREFER_UNACCENTED
                    }
                }
                "aun" -> {
                    if (prev1 == "ni") {
                        ContextPreference.PREFER_UNACCENTED // "ni aun"
                    } else {
                        ContextPreference.PREFER_ACCENTED // "aún no", "no ha llegado aún", "más aún"
                    }
                }
                "solo" -> {
                    // Según la RAE actual, "solo" no requiere tilde
                    ContextPreference.PREFER_UNACCENTED
                }
                else -> ContextPreference.NEUTRAL
            }
        } else {
            // Sustantivos/adverbios agudos frecuentes ("mamá", "papá", "bebé", "café", "sofá", "inglés", "así", "aquí", etc.)
            if (normWord in DOMINANT_ACCENTED_WORDS) {
                if (normWord == "papa" && prev1 in FEMININE_POTATO_TRIGGERS) {
                    return ContextPreference.PREFER_UNACCENTED // "la papa", "una papa", "esa papa"
                }
                if (normWord == "bebe" && (prev1 in VERB_BEBE_TRIGGERS || (prev1 == "que" && p2 in VERB_BEBE_QUE_P2))) {
                    return ContextPreference.PREFER_UNACCENTED // "él bebe", "se bebe", "no bebe"
                }
                return ContextPreference.PREFER_ACCENTED
            }

            val endsWithAccentedVowel = when (accentedWord.lastOrNull()) {
                'ó', 'é', 'á', 'í', 'ú' -> true
                else -> false
            }
            if (endsWithAccentedVowel) {
                // Clase A: Homógrafos agudos verbales/nominales (ej. "paso/pasó", "hablo/habló", "hable/hablé", "trabajo/trabajó")
                if (prev1 == "yo") {
                    // "yo pasé", "yo hablé", "yo llamé" -> pretérito (CON tilde), salvo subjuntivo tras "que"/"ojalá"
                    if (accentedWord.endsWith('é') && p2 !in YO_SUBJUNCTIVE_P2) {
                        return ContextPreference.PREFER_ACCENTED
                    }
                    return ContextPreference.PREFER_UNACCENTED
                }
                if (prev1 in UNACCENTED_HOMOGRAPH_TRIGGERS) {
                    return ContextPreference.PREFER_UNACCENTED
                }
                if (prev1 in ACCENTED_PAST_VERB_TRIGGERS) {
                    return ContextPreference.PREFER_ACCENTED
                }
                return ContextPreference.NEUTRAL
            } else {
                // Clase B: Sustantivos/adjetivos esdrújulos o llanos (ej. "página/pagina", "número/numero", "público/publico",
                // "término/termino", "artículo/articulo", "médico/medico", "canción", "también", "árbol", "fácil", "teléfono")
                if (prev1 == "yo") {
                    return ContextPreference.PREFER_UNACCENTED // "yo publico", "yo termino", "yo practico", "yo numero"
                }
                return if (accentedDominatesFrequency) {
                    ContextPreference.PREFER_ACCENTED
                } else {
                    ContextPreference.NEUTRAL
                }
            }
        }
    }

    /**
     * Evalúa el contexto previo para decidir si una palabra debe llevar tilde o no.
     * - Si el usuario ya escribió explícitamente una tilde (ej. "canción" o "él"), se respeta siempre.
     * - Si la forma sin tilde NO existe en el diccionario (ej. "cancion", "tambien", "telefono", "arbol", "facil"),
     *   es una tilde incondicional y siempre se devuelve la versión con tilde.
     * - Si ambas formas (con y sin tilde) existen en el diccionario (pares diacríticos o homógrafos como "paso/pasó"),
     *   combina las reglas gramaticales de contexto con el historial N-grama.
     */
    fun resolveDiacriticCandidate(
        typedWord: String,
        candidates: List<PredictionEngine.Suggestion>,
        previousWord: String?,
        prev2: String?,
        patternLearningManager: PatternLearningManager?,
        isKnownWordExactFn: ((String) -> Boolean)? = null,
        isSpanishActive: Boolean = true,
        hasLeadingInterrogative: Boolean = false
    ): PredictionEngine.Suggestion? {
        if (!isSpanishActive || candidates.isEmpty()) return null

        val sanitized = WordSanitizer.sanitizeToken(typedWord)
        val cleanTyped = sanitized.cleanWord.ifEmpty { typedWord }
        val effectiveLeadingInterrogative = hasLeadingInterrogative ||
            sanitized.leadingPunctuation.any { it == '¿' || it == '¡' }

        val lowTyped = cleanTyped.lowercase(Locale.ROOT)
        val normTyped = PredictionEngine.stripAccentsStatic(lowTyped)

        // Si el usuario ya ingresó una tilde explícitamente, no degradarla jamás
        if (lowTyped != normTyped) {
            return candidates.find { it.text.lowercase(Locale.ROOT) == lowTyped }
        }

        val isDiacritic = isDiacriticWord(normTyped)
        val unaccentedCandidate = candidates.find { it.text.lowercase(Locale.ROOT) == normTyped }
        val accentedFromList = candidates.find { candidate ->
            val lowCand = candidate.text.lowercase(Locale.ROOT)
            PredictionEngine.stripAccentsStatic(lowCand) == normTyped && lowCand != normTyped
        }
        val accentedCandidate = accentedFromList ?: if (isDiacritic) {
            DIACRITIC_PAIRS[normTyped]?.let { counterpart ->
                PredictionEngine.Suggestion(
                    text = counterpart,
                    score = (unaccentedCandidate?.score ?: 100.0),
                    isCorrection = true,
                    confidence = 0.9f
                )
            }
        } else null

        val unaccentedExistsInDict = isKnownWordExactFn?.invoke(normTyped) ?: (unaccentedCandidate != null)

        // CASO 1: Tilde Incondicional (la forma sin tilde NO es una palabra válida en español, ej. "cancion", "tambien", "telefono", "arbol", "facil")
        if (!isDiacritic && !unaccentedExistsInDict && accentedCandidate != null) {
            return accentedCandidate
        }

        // CASO 2: Ambas formas son válidas (Par Diacrítico como "el/él", "esta/está" o Homógrafo como "paso/pasó", "página/pagina")
        if (accentedCandidate != null) {
            val accentedDominatesFreq = unaccentedCandidate == null || accentedCandidate.score >= unaccentedCandidate.score
            val accentedLower = accentedCandidate.text.lowercase(Locale.ROOT)
            val grammarPref = evaluateGrammaticalContext(
                normWord = normTyped,
                accentedWord = accentedLower,
                previousWord = previousWord,
                prev2 = prev2,
                isDiacriticPair = isDiacritic,
                accentedDominatesFrequency = accentedDominatesFreq,
                hasLeadingInterrogative = effectiveLeadingInterrogative
            )

            val scoreUnaccented = patternLearningManager?.calculateContextScore(normTyped, previousWord, prev2) ?: 1.0
            val scoreAccented = patternLearningManager?.calculateContextScore(accentedLower, previousWord, prev2) ?: 1.0

            return when (grammarPref) {
                ContextPreference.PREFER_ACCENTED -> {
                    // Regla gramatical o léxica favorece la tilde (ej. "ya está", "qué pasó", "para mí", "no sé", "página", "mamá", "papá")
                    if (scoreUnaccented > scoreAccented * 2.5 && unaccentedCandidate != null) {
                        unaccentedCandidate
                    } else {
                        accentedCandidate
                    }
                }
                ContextPreference.PREFER_UNACCENTED -> {
                    // Regla gramatical favorece SIN tilde (ej. "en esta", "yo hablo", "el paso", "mi trabajo", "dijo que")
                    if (scoreAccented > scoreUnaccented * 2.5) {
                        accentedCandidate
                    } else {
                        unaccentedCandidate ?: PredictionEngine.Suggestion(normTyped, accentedCandidate.score, isCorrection = false, confidence = 0.9f)
                    }
                }
                ContextPreference.NEUTRAL -> {
                    // Sin disparador gramatical fuerte: decidir por N-gramas aprendidos
                    if (scoreAccented > scoreUnaccented * 1.25) {
                        accentedCandidate
                    } else {
                        unaccentedCandidate ?: PredictionEngine.Suggestion(normTyped, accentedCandidate.score, isCorrection = false, confidence = 0.9f)
                    }
                }
            }
        }

        return unaccentedCandidate
    }
}

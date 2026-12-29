package com.example.mantiskeyboard.logic.engine

/**
 * Utilidad de sanitización de texto e inmunidad de autocorrección.
 * Aísla los signos de puntuación de las palabras léxicas para evitar que la
 * autocorrección o la búsqueda en diccionarios borren o alteren comas, puntos
 * o formatos especiales (emails, URLs, acrónimos).
 */
object WordSanitizer {

    data class SanitizedToken(
        val rawToken: String,
        val cleanWord: String,
        val leadingPunctuation: String = "",
        val trailingPunctuation: String = ""
    ) {
        val hasTrailingPunctuation: Boolean
            get() = trailingPunctuation.isNotEmpty()
    }

    private val PUNCTUATION_SET = setOf(
        ',', '.', '!', '?', ';', ':', '"', '\'', '(', ')', '[', ']', '{', '}', '«', '»', '—', '-',
        '¿', '¡', '“', '”', '‘', '’', '…', '/', '\\', '*', '_', '~', '`', '|', '•'
    )

    private val SENTENCE_TERMINATORS = setOf('.', '!', '?', '…', ';', ':')
    private val CLOSING_WRAPPER_CHARS = setOf('"', '\'', '”', '’', ')', ']', '}', '»')

    private val EMAIL_REGEX = Regex("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")
    private val URL_REGEX = Regex("^(https?://|www\\.)[A-Za-z0-9.-]+\\.[A-Za-z]{2,}.*$")

    private fun isOuterStripChar(ch: Char): Boolean {
        if (ch in PUNCTUATION_SET) return true
        if (ch.isLetterOrDigit() || ch == '@' || ch == '#') return false
        val type = Character.getType(ch)
        return type == Character.OTHER_SYMBOL.toInt() ||
            type == Character.MATH_SYMBOL.toInt() ||
            type == Character.CURRENCY_SYMBOL.toInt() ||
            type == Character.MODIFIER_SYMBOL.toInt() ||
            type == Character.OTHER_PUNCTUATION.toInt() ||
            type == Character.START_PUNCTUATION.toInt() ||
            type == Character.END_PUNCTUATION.toInt() ||
            type == Character.INITIAL_QUOTE_PUNCTUATION.toInt() ||
            type == Character.FINAL_QUOTE_PUNCTUATION.toInt() ||
            type == Character.DASH_PUNCTUATION.toInt() ||
            type == Character.SURROGATE.toInt()
    }

    private fun matchesEmailFast(token: String): Boolean {
        return token.length >= 5 && token.contains('@') && EMAIL_REGEX.matches(token)
    }

    private fun matchesUrlFast(token: String): Boolean {
        if (token.length < 7) return false
        val hasPrefix = token.startsWith("http://", ignoreCase = true) ||
            token.startsWith("https://", ignoreCase = true) ||
            token.startsWith("www.", ignoreCase = true)
        return hasPrefix && token.contains('.') && URL_REGEX.matches(token)
    }

    /**
     * Desinfecta un token de entrada separando los signos de puntuación iniciales y finales
     * de la palabra limpia principal.
     */
    fun sanitizeToken(rawToken: String): SanitizedToken {
        if (rawToken.isEmpty()) return SanitizedToken("", "")

        // Si es un email o URL directo, lo conservamos entero sin quitar puntos
        if (matchesEmailFast(rawToken) || matchesUrlFast(rawToken)) {
            return SanitizedToken(rawToken, rawToken)
        }

        var start = 0
        var end = rawToken.length - 1

        while (start < rawToken.length && isOuterStripChar(rawToken[start])) {
            start++
        }

        while (end >= start && isOuterStripChar(rawToken[end])) {
            end--
        }

        if (start > end) {
            return SanitizedToken(rawToken, "", leadingPunctuation = rawToken)
        }

        val leading = rawToken.substring(0, start)
        val clean = rawToken.substring(start, end + 1)
        val trailing = rawToken.substring(end + 1)

        return SanitizedToken(
            rawToken = rawToken,
            cleanWord = clean,
            leadingPunctuation = leading,
            trailingPunctuation = trailing
        )
    }

    /**
     * Indica si un token termina una oración (ej. "hola.", "sí!", "¿qué?\"", "frío...")
     * sin confundir URLs o emails con fin de oración.
     */
    fun endsSentence(rawToken: String): Boolean {
        if (rawToken.isEmpty()) return false
        if (matchesEmailFast(rawToken) || matchesUrlFast(rawToken)) return false
        var idx = rawToken.length - 1
        while (idx >= 0 && rawToken[idx] in CLOSING_WRAPPER_CHARS) {
            idx--
        }
        return idx >= 0 && rawToken[idx] in SENTENCE_TERMINATORS
    }

    /**
     * Extrae (prev1, prev2) respetando los límites de oración (puntos, saltos de línea, signos finales),
     * evitando que el contexto o los N-gramas crucen de una frase a otra.
     */
    fun extractPreviousContext(textBefore: String, hasActiveCurrentToken: Boolean): Pair<String, String> {
        if (textBefore.isEmpty()) return "" to ""
        val paragraphStart = textBefore.lastIndexOf('\n') + 1
        var i = textBefore.length - 1

        fun skipSpacesBackwards() {
            while (i >= paragraphStart && (textBefore[i] == ' ' || textBefore[i] == '\t' || textBefore[i] == '\r')) {
                i--
            }
        }

        fun nextTokenBackwards(): String? {
            skipSpacesBackwards()
            if (i < paragraphStart) return null
            val end = i + 1
            while (i >= paragraphStart && textBefore[i] != ' ' && textBefore[i] != '\t' && textBefore[i] != '\r') {
                i--
            }
            return textBefore.substring(i + 1, end)
        }

        if (hasActiveCurrentToken) {
            // Saltar el token activo actual (el último token del párrafo)
            if (nextTokenBackwards() == null) return "" to ""
        }

        val prev1Raw = nextTokenBackwards() ?: return "" to ""
        if (endsSentence(prev1Raw)) return "" to ""
        val prev1Clean = sanitizeToken(prev1Raw).cleanWord

        val prev2Raw = nextTokenBackwards()
        val prev2Clean = if (prev2Raw != null && !endsSentence(prev2Raw)) {
            sanitizeToken(prev2Raw).cleanWord
        } else {
            ""
        }

        return prev1Clean to prev2Clean
    }

    /**
     * Comprueba si un token representa una dirección de correo electrónico completa.
     */
    fun isEmail(token: String): Boolean {
        return matchesEmailFast(token)
    }

    /**
     * Comprueba si el texto contiene al menos una letra (descarta números puros,
     * horas, fechas, montos o símbolos sin letras).
     */
    fun hasLetter(token: String): Boolean {
        return token.any { it.isLetter() }
    }

    /**
     * Determina si un token puede aprenderse automáticamente durante la escritura.
     * Rechaza números, tokens con dígitos (códigos, horas, medidas) y URLs.
     * Los correos electrónicos se gestionan por su propia ruta explícita.
     */
    fun isAutoLearnableWord(token: String): Boolean {
        val trimmed = token.trim()
        if (trimmed.length < 2) return false
        if (!hasLetter(trimmed)) return false
        if (trimmed.any { it.isDigit() }) return false
        if (matchesUrlFast(trimmed) || matchesEmailFast(trimmed)) return false
        return true
    }

    /**
     * Determina si una palabra es inmune a la autocorrección (evita alterar acrónimos,
     * formatos especiales, números o hashtags/mentions).
     */
    fun isAutocorrectImmune(rawToken: String, cleanWord: String): Boolean {
        if (cleanWord.length < 2) return true

        // 1. Mentions, Hashtags y correos (completos o en progreso con '@')
        if (rawToken.startsWith("@") || rawToken.startsWith("#") || rawToken.contains('@')) return true

        // 2. Emails y URLs
        if (matchesEmailFast(rawToken) || matchesUrlFast(rawToken)) return true

        // 3. Números o palabras que contienen dígitos (ej. "iPhone13", "123")
        if (cleanWord.any { it.isDigit() }) return true

        // 4. Acrónimos y siglas en mayúsculas sostenidas de 2+ letras (ej. "GPS", "API", "USA", "JSON")
        if (cleanWord.all { it.isUpperCase() }) return true

        return false
    }
}

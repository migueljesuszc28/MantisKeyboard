package com.example.mantiskeyboard.logic.engine

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.E
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Evaluador aritmético y científico seguro para:
 * - Calculadora rápida inline en la barra de sugerencias ([evaluate], [extractTrailingExpression]).
 * - Panel de calculadora interactivo ([evaluatePanel]).
 *
 * Soporta +, -, *, ×, /, ÷, % (porcentaje contextual), ^, ², ³, √, !, π, e,
 * multiplicación implícita (2(3+4), 2π, 3√9), paréntesis, separadores de miles/decimales
 * y funciones científicas (sin, cos, tan, sqrt, log, ln, abs).
 */
object QuickMathEvaluator {

    enum class AngleUnit { DEG, RAD }

    data class MathEvaluation(
        val formattedResult: String,
        val endsWithEquals: Boolean,
        val rawExpression: String = "",
        val formattedGrouped: String? = null,
        val rawSpanLength: Int = 0
    )

    private const val MAX_INLINE_EXPR_LENGTH = 64
    private const val MAX_PANEL_EXPR_LENGTH = 128
    private const val MAX_FACTORIAL_INPUT = 170

    private val SCIENTIFIC_FUNCTIONS = setOf("sin", "cos", "tan", "sqrt", "log", "ln", "abs")

    /**
     * Evalúa un token inline (sin espacios, o con espacios cuando proviene de [extractTrailingExpression]).
     *
     * Para evitar falsos positivos con fechas (12/05/2026), teléfonos (555-1234) o palabras:
     * - Si termina en '=' (ej. "45*3=", "100-25=", "10/4=", "sin(30)="), evalúa cualquier operador/función.
     * - Si NO termina en '=' (ej. "45*3", "12+8", "200+10%", "√16"), exige un operador inequívoco
     *   (+, *, ×, ÷, %, ^, ², ³, √, !).
     */
    fun evaluate(
        rawToken: String,
        angleUnit: AngleUnit = AngleUnit.DEG
    ): MathEvaluation? {
        val trimmed = rawToken.trim()
        if (trimmed.length < 2 || trimmed.length > MAX_INLINE_EXPR_LENGTH) return null
        val endsWithEquals = trimmed.endsWith('=')
        val exprRaw = (if (endsWithEquals) trimmed.dropLast(1) else trimmed).trim()
        if (exprRaw.length < 2) return null

        val compact = exprRaw.filterNot { it.isWhitespace() }
        if (compact.length < 2) return null

        var hasOperatorOrFunc = false
        var hasUnambiguousOperator = false
        var hasDigitOrConstant = false
        var i = 0
        while (i < compact.length) {
            val ch = compact[i]
            val prev = if (i > 0) compact[i - 1] else '\u0000'
            val prevCanImplicitMultiply = prev.isDigit() || prev == ')' || prev == 'π' ||
                prev == '%' || prev == '²' || prev == '³' || prev == '!'
            when {
                ch.isDigit() -> {
                    hasDigitOrConstant = true
                    i++
                }
                ch == 'π' -> {
                    hasDigitOrConstant = true
                    if (prevCanImplicitMultiply || endsWithEquals) {
                        hasOperatorOrFunc = true
                        hasUnambiguousOperator = true
                    }
                    i++
                }
                ch == '+' || ch == '*' || ch == '×' || ch == '÷' || ch == '%' ||
                    ch == '^' || ch == '²' || ch == '³' || ch == '√' || ch == '!' -> {
                    hasOperatorOrFunc = true
                    hasUnambiguousOperator = true
                    i++
                }
                ch == '-' || ch == '−' || ch == '/' -> {
                    if (i > 0) hasOperatorOrFunc = true
                    i++
                }
                ch == '(' -> {
                    if (prevCanImplicitMultiply) {
                        hasOperatorOrFunc = true
                        hasUnambiguousOperator = true
                    }
                    i++
                }
                ch == ')' || ch == '.' || ch == ',' -> i++
                ch.isLetter() -> {
                    val start = i
                    while (i < compact.length && compact[i].isLetter()) i++
                    val ident = compact.substring(start, i).lowercase(Locale.ROOT)
                    if (ident == "e") {
                        if (!endsWithEquals) return null
                        hasDigitOrConstant = true
                        if (prevCanImplicitMultiply) {
                            hasOperatorOrFunc = true
                            hasUnambiguousOperator = true
                        }
                    } else if (ident == "pi") {
                        if (!endsWithEquals) return null
                        hasDigitOrConstant = true
                        if (prevCanImplicitMultiply) {
                            hasOperatorOrFunc = true
                            hasUnambiguousOperator = true
                        }
                    } else if (ident in SCIENTIFIC_FUNCTIONS) {
                        if (!endsWithEquals) return null
                        if (i >= compact.length || compact[i] != '(') return null
                        hasOperatorOrFunc = true
                        hasUnambiguousOperator = true
                    } else {
                        return null
                    }
                }
                else -> return null
            }
        }

        if (!hasDigitOrConstant || !hasOperatorOrFunc) return null
        if (!endsWithEquals && !hasUnambiguousOperator) return null

        val lastChar = compact.last()
        val endsWithPi = compact.endsWith("pi", ignoreCase = true)
        if (!lastChar.isDigit() && lastChar != ')' && lastChar != '%' &&
            lastChar != '²' && lastChar != '³' && lastChar != '!' &&
            lastChar != 'π' && lastChar != 'e' && lastChar != 'E' && !endsWithPi
        ) {
            return null
        }

        val normalized = normalizeExpression(compact) ?: return null
        val parser = Parser(normalized, angleUnit)
        val value = parser.parseExpression() ?: return null
        if (!parser.isAtEnd() || !value.isFinite()) return null

        val formatted = formatNumber(value) ?: return null
        val grouped = formatGroupedNumber(value, formatted)
        return MathEvaluation(
            formattedResult = formatted,
            endsWithEquals = endsWithEquals,
            rawExpression = exprRaw,
            formattedGrouped = grouped,
            rawSpanLength = rawToken.length
        )
    }

    /**
     * Extrae y evalúa una expresión matemática al final de [textBefore] cuando termina en `=`
     * y contiene espacios (ej. `"Total: 120 + 35 ="`). Si no termina en `=` o no es válida, retorna null.
     */
    fun extractTrailingExpression(
        textBefore: String,
        angleUnit: AngleUnit = AngleUnit.DEG
    ): MathEvaluation? {
        if (textBefore.isEmpty() || !textBefore.endsWith('=')) return null
        val maxStart = (textBefore.length - MAX_INLINE_EXPR_LENGTH).coerceAtLeast(0)
        var start = textBefore.length - 1
        while (start > maxStart) {
            val prev = textBefore[start - 1]
            if (isMathCandidateChar(prev)) {
                start--
            } else {
                break
            }
        }
        // Recortar espacios o texto no matemático al inicio del segmento capturado
        while (start < textBefore.length - 1) {
            val ch = textBefore[start]
            if (ch.isWhitespace() || ch == ':' || ch == '=') {
                start++
            } else {
                break
            }
        }
        // Si empieza por una palabra no matemática seguida de espacio (ej. "es 10 + 5="), avanzar tras el espacio
        var candidate = textBefore.substring(start)
        while (candidate.isNotEmpty()) {
            val eval = evaluate(candidate, angleUnit)
            if (eval != null) {
                return eval.copy(rawSpanLength = candidate.length)
            }
            val nextSpace = candidate.indexOf(' ')
            if (nextSpace == -1) break
            candidate = candidate.substring(nextSpace + 1).trimStart()
        }
        return null
    }

    /**
     * Evalúa una expresión del Panel de Calculadora en tiempo real.
     * Auto-cierra paréntesis pendientes para mostrar vista previa en vivo mientras se escribe.
     * Retorna null si la expresión está vacía, incompleta o es un número simple sin operación.
     */
    fun evaluatePanel(
        expression: String,
        angleUnit: AngleUnit = AngleUnit.DEG,
        allowSingleConstantOrNumber: Boolean = false
    ): MathEvaluation? {
        val compact = expression.filterNot { it.isWhitespace() }
        if (compact.isEmpty() || compact.length > MAX_PANEL_EXPR_LENGTH) return null

        val balanced = autoCloseParentheses(compact) ?: return null
        val normalized = normalizeExpression(balanced) ?: return null

        if (!allowSingleConstantOrNumber) {
            val hasOp = normalized.anyIndexed { idx, c ->
                c == '+' || c == '*' || c == '/' || c == '%' || c == '^' ||
                    c == '²' || c == '³' || c == '√' || c == '!' ||
                    (c == '-' && idx > 0) ||
                    (c == '(' && idx > 0) ||
                    (c == ')' && idx < normalized.lastIndex) ||
                    c.isLetter()
            }
            if (!hasOp) return null
        }

        val parser = Parser(normalized, angleUnit)
        val value = parser.parseExpression() ?: return null
        if (!parser.isAtEnd() || !value.isFinite()) return null

        val formatted = formatNumber(value) ?: return null
        val grouped = formatGroupedNumber(value, formatted)
        return MathEvaluation(
            formattedResult = formatted,
            endsWithEquals = false,
            rawExpression = expression.trim(),
            formattedGrouped = grouped,
            rawSpanLength = expression.length
        )
    }

    private inline fun String.anyIndexed(predicate: (Int, Char) -> Boolean): Boolean {
        for (i in indices) {
            if (predicate(i, this[i])) return true
        }
        return false
    }

    private fun isMathCandidateChar(ch: Char): Boolean {
        return ch.isDigit() || ch.isLetter() || ch == ' ' ||
            ch == '+' || ch == '-' || ch == '−' || ch == '*' || ch == '×' ||
            ch == '/' || ch == '÷' || ch == '%' || ch == '^' ||
            ch == '²' || ch == '³' || ch == '√' || ch == '!' ||
            ch == 'π' || ch == '(' || ch == ')' || ch == '.' || ch == ','
    }

    private fun autoCloseParentheses(input: String): String? {
        var openCount = 0
        for (ch in input) {
            if (ch == '(') openCount++
            else if (ch == ')') {
                openCount--
                if (openCount < 0) return null
            }
        }
        return if (openCount > 0) input + ")".repeat(openCount) else input
    }

    /**
     * Normaliza símbolos visuales y resuelve separadores de miles vs coma decimal por cada literal numérico.
     */
    private fun normalizeExpression(compact: String): String? {
        val sb = StringBuilder(compact.length)
        var i = 0
        while (i < compact.length) {
            val ch = compact[i]
            when {
                ch.isDigit() || ch == '.' || ch == ',' -> {
                    val start = i
                    while (i < compact.length && (compact[i].isDigit() || compact[i] == '.' || compact[i] == ',')) {
                        i++
                    }
                    val normalizedNum = normalizeNumberLiteral(compact.substring(start, i)) ?: return null
                    sb.append(normalizedNum)
                }
                ch == '×' -> {
                    sb.append('*')
                    i++
                }
                ch == '÷' -> {
                    sb.append('/')
                    i++
                }
                ch == '−' -> {
                    sb.append('-')
                    i++
                }
                else -> {
                    sb.append(ch)
                    i++
                }
            }
        }
        return sb.toString()
    }

    private fun normalizeNumberLiteral(raw: String): String? {
        if (raw == "." || raw == ",") return null
        val commaCount = raw.count { it == ',' }
        val dotCount = raw.count { it == '.' }

        val cleaned = when {
            commaCount == 0 && dotCount <= 1 -> raw
            commaCount > 0 && dotCount > 0 -> {
                val lastComma = raw.lastIndexOf(',')
                val lastDot = raw.lastIndexOf('.')
                if (lastComma < lastDot) {
                    // Formato US: 1,234.56
                    if (dotCount > 1) return null
                    raw.replace(",", "")
                } else {
                    // Formato EU: 1.234,56
                    if (commaCount > 1) return null
                    raw.replace(".", "").replace(',', '.')
                }
            }
            commaCount > 1 -> {
                // Múltiples comas => separador de miles (1,000,000)
                if (!THOUSANDS_COMMA_REGEX.matches(raw)) return null
                raw.replace(",", "")
            }
            dotCount > 1 -> {
                // Múltiples puntos => separador de miles (1.000.000)
                if (!THOUSANDS_DOT_REGEX.matches(raw)) return null
                raw.replace(".", "")
            }
            commaCount == 1 -> {
                // Una sola coma: si coincide con miles (ej. 1,000 o 25,000) quitarla; si no, decimal (1,5 / 0,125)
                if (SINGLE_THOUSANDS_COMMA_REGEX.matches(raw)) {
                    raw.replace(",", "")
                } else {
                    raw.replace(',', '.')
                }
            }
            else -> raw
        }
        return if (cleaned.isEmpty() || cleaned == ".") null else cleaned
    }

    private val THOUSANDS_COMMA_REGEX = Regex("""^[1-9]\d{0,2}(,\d{3})+$""")
    private val THOUSANDS_DOT_REGEX = Regex("""^[1-9]\d{0,2}(\.\d{3})+$""")
    private val SINGLE_THOUSANDS_COMMA_REGEX = Regex("""^[1-9]\d{0,2},\d{3}$""")

    private fun formatNumber(value: Double): String? {
        if (!value.isFinite()) return null
        val cleanValue = if (abs(value) < 1e-12) 0.0 else value
        return try {
            if (cleanValue != 0.0 && (abs(cleanValue) >= 1e12 || abs(cleanValue) < 1e-7)) {
                val sci = String.format(Locale.US, "%.6e", cleanValue)
                val parts = sci.split('e', 'E')
                if (parts.size == 2) {
                    val mantissa = BigDecimal(parts[0]).stripTrailingZeros().toPlainString()
                    val exp = parts[1].toInt()
                    "${mantissa}e$exp"
                } else {
                    sci
                }
            } else {
                val bd = BigDecimal.valueOf(cleanValue)
                    .setScale(8, RoundingMode.HALF_UP)
                    .stripTrailingZeros()
                bd.toPlainString()
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun formatGroupedNumber(value: Double, plainFormatted: String): String? {
        if (!value.isFinite() || plainFormatted.contains('e', ignoreCase = true)) return null
        if (abs(value) < 1000.0) return null
        return try {
            val symbols = DecimalFormatSymbols(Locale.US)
            val formatter = DecimalFormat("#,##0.########", symbols)
            val grouped = formatter.format(BigDecimal(plainFormatted))
            if (grouped != plainFormatted) grouped else null
        } catch (_: Exception) {
            null
        }
    }

    private data class TermResult(val value: Double, val isPercentage: Boolean)

    private class Parser(
        private val input: String,
        private val angleUnit: AngleUnit
    ) {
        private var pos = 0

        fun isAtEnd(): Boolean = pos >= input.length

        private fun peek(): Char = if (pos < input.length) input[pos] else '\u0000'

        fun parseExpression(): Double? {
            val first = parseTerm() ?: return null
            var left = if (first.isPercentage) first.value / 100.0 else first.value
            while (!isAtEnd()) {
                val op = peek()
                if (op != '+' && op != '-') break
                pos++
                val rightTerm = parseTerm() ?: return null
                left = if (rightTerm.isPercentage) {
                    val delta = left * (rightTerm.value / 100.0)
                    if (op == '+') left + delta else left - delta
                } else {
                    if (op == '+') left + rightTerm.value else left - rightTerm.value
                }
            }
            return left
        }

        private fun parseTerm(): TermResult? {
            var left = parseUnary() ?: return null
            while (!isAtEnd()) {
                val op = peek()
                if (op == '*' || op == '/') {
                    pos++
                    val right = parseUnary() ?: return null
                    val leftVal = if (left.isPercentage) left.value / 100.0 else left.value
                    val rightVal = if (right.isPercentage) right.value / 100.0 else right.value
                    val combined = if (op == '/') {
                        if (rightVal == 0.0) return null
                        leftVal / rightVal
                    } else {
                        leftVal * rightVal
                    }
                    left = TermResult(combined, isPercentage = false)
                } else if (startsImplicitMultiplication()) {
                    val right = parseUnary() ?: return null
                    val leftVal = if (left.isPercentage) left.value / 100.0 else left.value
                    val rightVal = if (right.isPercentage) right.value / 100.0 else right.value
                    left = TermResult(leftVal * rightVal, isPercentage = false)
                } else {
                    break
                }
            }
            return left
        }

        private fun startsImplicitMultiplication(): Boolean {
            if (isAtEnd()) return false
            val ch = peek()
            return ch == '(' || ch == 'π' || ch == '√' || ch.isLetter()
        }

        private fun parseUnary(): TermResult? {
            val ch = peek()
            if (ch == '+') {
                pos++
                return parseUnary()
            }
            if (ch == '-') {
                pos++
                val inner = parseUnary() ?: return null
                return TermResult(-inner.value, isPercentage = inner.isPercentage)
            }
            if (ch == '√') {
                pos++
                val inner = parseUnary() ?: return null
                val innerVal = if (inner.isPercentage) inner.value / 100.0 else inner.value
                if (innerVal < 0.0) return null
                return TermResult(sqrt(innerVal), isPercentage = false)
            }
            return parsePower()
        }

        private fun parsePower(): TermResult? {
            val base = parsePostfix() ?: return null
            if (!isAtEnd() && peek() == '^') {
                pos++
                val exponent = parseUnary() ?: return null
                val baseVal = if (base.isPercentage) base.value / 100.0 else base.value
                val expVal = if (exponent.isPercentage) exponent.value / 100.0 else exponent.value
                val result = baseVal.pow(expVal)
                if (!result.isFinite()) return null
                return TermResult(result, isPercentage = false)
            }
            return base
        }

        private fun parsePostfix(): TermResult? {
            var value = parsePrimary() ?: return null
            var isPercentage = false
            while (!isAtEnd()) {
                when (peek()) {
                    '%' -> {
                        pos++
                        if (isPercentage) {
                            value /= 100.0
                        } else {
                            isPercentage = true
                        }
                    }
                    '²' -> {
                        pos++
                        if (isPercentage) {
                            value /= 100.0
                            isPercentage = false
                        }
                        value *= value
                    }
                    '³' -> {
                        pos++
                        if (isPercentage) {
                            value /= 100.0
                            isPercentage = false
                        }
                        value = value * value * value
                    }
                    '!' -> {
                        pos++
                        if (isPercentage) {
                            value /= 100.0
                            isPercentage = false
                        }
                        value = factorial(value) ?: return null
                    }
                    else -> return TermResult(value, isPercentage)
                }
                if (!value.isFinite()) return null
            }
            return TermResult(value, isPercentage)
        }

        private fun factorial(v: Double): Double? {
            if (!v.isFinite() || v < 0.0 || v > MAX_FACTORIAL_INPUT) return null
            val rounded = floor(v)
            if (abs(v - rounded) > 1e-9) return null
            val n = rounded.toInt()
            var acc = 1.0
            for (k in 2..n) {
                acc *= k
                if (!acc.isFinite()) return null
            }
            return acc
        }

        private fun parsePrimary(): Double? {
            if (isAtEnd()) return null
            val ch = peek()
            if (ch == '(') {
                pos++
                val inner = parseExpression() ?: return null
                if (isAtEnd() || peek() != ')') return null
                pos++
                return inner
            }
            if (ch == 'π') {
                pos++
                return PI
            }
            if (ch.isLetter()) {
                val start = pos
                while (!isAtEnd() && peek().isLetter()) pos++
                val ident = input.substring(start, pos).lowercase(Locale.ROOT)
                return when (ident) {
                    "pi" -> PI
                    "e" -> E
                    in SCIENTIFIC_FUNCTIONS -> {
                        if (isAtEnd() || peek() != '(') return null
                        pos++
                        val arg = parseExpression() ?: return null
                        if (isAtEnd() || peek() != ')') return null
                        pos++
                        applyFunction(ident, arg)
                    }
                    else -> null
                }
            }
            val start = pos
            var dotCount = 0
            while (!isAtEnd()) {
                val c = peek()
                if (c.isDigit()) {
                    pos++
                } else if (c == '.') {
                    dotCount++
                    if (dotCount > 1) return null
                    pos++
                } else {
                    break
                }
            }
            if (pos == start) return null
            val numStr = input.substring(start, pos)
            if (numStr == ".") return null
            return numStr.toDoubleOrNull()
        }

        private fun applyFunction(name: String, arg: Double): Double? {
            val rad = if (angleUnit == AngleUnit.DEG) Math.toRadians(arg) else arg
            val res = when (name) {
                "sin" -> sin(rad)
                "cos" -> cos(rad)
                "tan" -> {
                    val c = cos(rad)
                    if (abs(c) < 1e-12) return null
                    tan(rad)
                }
                "sqrt" -> if (arg < 0.0) return null else sqrt(arg)
                "log" -> if (arg <= 0.0) return null else log10(arg)
                "ln" -> if (arg <= 0.0) return null else ln(arg)
                "abs" -> abs(arg)
                else -> return null
            }
            return if (res.isFinite()) res else null
        }
    }
}

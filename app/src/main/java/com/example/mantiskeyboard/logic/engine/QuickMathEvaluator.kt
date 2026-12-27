package com.example.mantiskeyboard.logic.engine

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs

/**
 * Evaluador aritmético rápido y seguro para sugerir resultados de cálculos en la barra de sugerencias.
 * Soporta +, -, *, ×, /, ÷, %, paréntesis y decimales (. o ,).
 *
 * Para evitar falsos positivos con fechas (12/05/2026) o teléfonos (555-1234):
 * - Si termina en '=' (ej. "45*3=", "100-25=", "10/4="), evalúa cualquier operador soportado.
 * - Si NO termina en '=' (ej. "45*3", "12+8"), solo evalúa cuando contiene un operador inequívoco (+, *, ×, ÷, %).
 */
object QuickMathEvaluator {

    data class MathEvaluation(
        val formattedResult: String,
        val endsWithEquals: Boolean
    )

    private const val MAX_EXPR_LENGTH = 48

    fun evaluate(rawToken: String): MathEvaluation? {
        if (rawToken.length < 3 || rawToken.length > MAX_EXPR_LENGTH) return null
        val endsWithEquals = rawToken.endsWith('=')
        val exprRaw = if (endsWithEquals) rawToken.dropLast(1) else rawToken
        if (exprRaw.length < 3) return null

        var hasOperator = false
        var hasUnambiguousOperator = false
        var digitCount = 0

        for (i in exprRaw.indices) {
            val ch = exprRaw[i]
            when {
                ch.isDigit() -> digitCount++
                ch == '+' || ch == '*' || ch == '×' || ch == '÷' || ch == '%' -> {
                    hasOperator = true
                    hasUnambiguousOperator = true
                }
                ch == '-' || ch == '/' -> {
                    if (i > 0) hasOperator = true
                }
                ch == '(' || ch == ')' || ch == '.' || ch == ',' -> {}
                else -> return null
            }
        }

        if (digitCount < 2 || !hasOperator) return null
        if (!endsWithEquals && !hasUnambiguousOperator) return null

        val lastChar = exprRaw.last()
        if (!lastChar.isDigit() && lastChar != ')' && lastChar != '%') return null

        // Normalizar símbolos visuales y coma decimal
        val normalized = exprRaw
            .replace('×', '*')
            .replace('÷', '/')
            .replace(',', '.')

        val parser = Parser(normalized)
        val value = parser.parseExpression() ?: return null
        if (!parser.isAtEnd() || !value.isFinite()) return null
        if (abs(value) > 1e13) return null

        val formatted = formatNumber(value) ?: return null
        return MathEvaluation(formattedResult = formatted, endsWithEquals = endsWithEquals)
    }

    private fun formatNumber(value: Double): String? {
        if (!value.isFinite()) return null
        val cleanValue = if (abs(value) < 1e-12) 0.0 else value
        return try {
            val bd = BigDecimal.valueOf(cleanValue)
                .setScale(6, RoundingMode.HALF_UP)
                .stripTrailingZeros()
            bd.toPlainString()
        } catch (_: Exception) {
            null
        }
    }

    private class Parser(private val input: String) {
        private var pos = 0

        fun isAtEnd(): Boolean = pos >= input.length

        private fun peek(): Char = if (pos < input.length) input[pos] else '\u0000'

        fun parseExpression(): Double? {
            var left = parseTerm() ?: return null
            while (!isAtEnd()) {
                val op = peek()
                if (op != '+' && op != '-') break
                pos++
                val right = parseTerm() ?: return null
                left = if (op == '+') left + right else left - right
            }
            return left
        }

        private fun parseTerm(): Double? {
            var left = parseUnary() ?: return null
            while (!isAtEnd()) {
                val op = peek()
                if (op != '*' && op != '/') break
                pos++
                val right = parseUnary() ?: return null
                if (op == '/') {
                    if (right == 0.0) return null
                    left /= right
                } else {
                    left *= right
                }
            }
            return left
        }

        private fun parseUnary(): Double? {
            val ch = peek()
            if (ch == '+') {
                pos++
                return parseUnary()
            }
            if (ch == '-') {
                pos++
                val inner = parseUnary() ?: return null
                return -inner
            }
            var value = parsePrimary() ?: return null
            if (!isAtEnd() && peek() == '%') {
                pos++
                value /= 100.0
            }
            return value
        }

        private fun parsePrimary(): Double? {
            if (isAtEnd()) return null
            if (peek() == '(') {
                pos++
                val inner = parseExpression() ?: return null
                if (isAtEnd() || peek() != ')') return null
                pos++
                return inner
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
    }
}

package com.example.mantiskeyboard.logic.engine

import com.example.mantiskeyboard.logic.engine.QuickMathEvaluator.AngleUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickMathEvaluatorTest {

    @Test
    fun contextualPercentages_behaveLikeRealCalculator() {
        assertEquals("220", QuickMathEvaluator.evaluate("200+10%")?.formattedResult)
        assertEquals("80", QuickMathEvaluator.evaluate("100-20%")?.formattedResult)
        assertEquals("20", QuickMathEvaluator.evaluate("200*10%")?.formattedResult)
        assertEquals("0.5", QuickMathEvaluator.evaluate("50%")?.formattedResult)
        assertEquals("121", QuickMathEvaluator.evaluate("100+10%+10%")?.formattedResult)
    }

    @Test
    fun implicitMultiplication_worksForParenthesesConstantsAndRoots() {
        assertEquals("14", QuickMathEvaluator.evaluate("2(3+4)")?.formattedResult)
        assertEquals("45", QuickMathEvaluator.evaluate("(2+3)(4+5)")?.formattedResult)
        assertEquals("9", QuickMathEvaluator.evaluate("3√9")?.formattedResult)
        assertEquals("6.28318531", QuickMathEvaluator.evaluate("2π=")?.formattedResult)
    }

    @Test
    fun powersRootsAndFactorials_evaluateCorrectly() {
        assertEquals("1024", QuickMathEvaluator.evaluate("2^10")?.formattedResult)
        assertEquals("25", QuickMathEvaluator.evaluate("5²")?.formattedResult)
        assertEquals("27", QuickMathEvaluator.evaluate("3³")?.formattedResult)
        assertEquals("4", QuickMathEvaluator.evaluate("√16")?.formattedResult)
        assertEquals("120", QuickMathEvaluator.evaluate("5!")?.formattedResult)
        assertEquals("512", QuickMathEvaluator.evaluate("2^3^2")?.formattedResult)
    }

    @Test
    fun scientificFunctions_workWithEqualsAndPanelMode() {
        assertEquals("0.5", QuickMathEvaluator.evaluate("sin(30)=", AngleUnit.DEG)?.formattedResult)
        assertEquals("1", QuickMathEvaluator.evaluate("cos(0)=", AngleUnit.DEG)?.formattedResult)
        assertEquals("2", QuickMathEvaluator.evaluate("log(100)=")?.formattedResult)
        assertEquals("1", QuickMathEvaluator.evaluate("ln(e)=")?.formattedResult)
        assertEquals("9", QuickMathEvaluator.evaluate("sqrt(81)=")?.formattedResult)
        assertEquals("7", QuickMathEvaluator.evaluate("abs(-7)=")?.formattedResult)

        // RAD mode
        assertEquals("1", QuickMathEvaluator.evaluatePanel("sin(π/2)", AngleUnit.RAD)?.formattedResult)
        // Without '=' inline, scientific words should not fire false positives
        assertNull(QuickMathEvaluator.evaluate("sin(30)"))
        assertNull(QuickMathEvaluator.evaluate("sin"))
        assertNull(QuickMathEvaluator.evaluate("log"))
    }

    @Test
    fun thousandsSeparatorsVsDecimalComma_disambiguatesCorrectly() {
        assertEquals("1500", QuickMathEvaluator.evaluate("1,000+500")?.formattedResult)
        assertEquals("1,500", QuickMathEvaluator.evaluate("1,000+500")?.formattedGrouped)
        assertEquals("1260.5", QuickMathEvaluator.evaluate("1,250.50+10")?.formattedResult)
        assertEquals("1260.5", QuickMathEvaluator.evaluate("1.250,50+10")?.formattedResult)
        assertEquals("4", QuickMathEvaluator.evaluate("1,5+2,5")?.formattedResult)
        assertEquals("1", QuickMathEvaluator.evaluate("0,125*8")?.formattedResult)
    }

    @Test
    fun extractTrailingExpression_handlesSpacedEquationsEndingWithEquals() {
        val eval = QuickMathEvaluator.extractTrailingExpression("Total: 120 + 35 =")
        assertNotNull(eval)
        assertEquals("155", eval?.formattedResult)
        assertTrue(eval?.endsWithEquals == true)
        assertEquals("120 + 35 =".length, eval?.rawSpanLength)
    }

    @Test
    fun antiFalsePositives_ignoreDatesAndPhoneNumbers() {
        assertNull(QuickMathEvaluator.evaluate("12/05/2026"))
        assertNull(QuickMathEvaluator.evaluate("555-1234"))
        // But explicit '=' evaluates them
        assertEquals("2.5", QuickMathEvaluator.evaluate("10/4=")?.formattedResult)
        assertEquals("75", QuickMathEvaluator.evaluate("100-25=")?.formattedResult)
    }

    @Test
    fun evaluatePanel_autoClosesParenthesesAndIgnoresPlainNumberByDefault() {
        assertNull(QuickMathEvaluator.evaluatePanel("42"))
        assertEquals("42", QuickMathEvaluator.evaluatePanel("42", allowSingleConstantOrNumber = true)?.formattedResult)
        assertEquals("0.5", QuickMathEvaluator.evaluatePanel("sin(30", AngleUnit.DEG)?.formattedResult)
        assertEquals("40", QuickMathEvaluator.evaluatePanel("2*(12+8")?.formattedResult)
    }
}

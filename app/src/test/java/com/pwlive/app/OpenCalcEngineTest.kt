package com.pwlive.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenCalcEngineTest {
    private val engine = OpenCalcEngine()

    @Test
    fun percentagesMatchOpenCalc() {
        assertEquals("95", engine.evaluate("100*95%", false).formattedValue)
        assertEquals("5.2", engine.evaluate("5+4%", false).formattedValue)
        assertEquals("53.56", engine.evaluate("(50+2)+3%", false).formattedValue)
        assertEquals("0.52", engine.evaluate("(50+2)%", false).formattedValue)
        assertEquals("1", engine.evaluate("5#2", false).formattedValue)
    }

    @Test
    fun unicodeMinusPreservesLargeSubtraction() {
        assertEquals(
            "56,822,580,033,001",
            engine.evaluate("56822586669526−6636525", false).formattedValue
        )
    }

    @Test
    fun factorialAndPowerMatchOpenCalc() {
        assertEquals("720", engine.evaluate("(3!)!", false).formattedValue)
        assertEquals("120", engine.evaluate("5!", false).formattedValue)
        assertEquals("11.313708499", engine.evaluate("2^3.5", false).formattedValue)
        assertEquals("0.00032", engine.evaluate("5^-5", false).formattedValue)
    }

    @Test
    fun rootsAndTrigonometryMatchOpenCalc() {
        assertEquals("2", engine.evaluate("√2^2", false).formattedValue)
        assertEquals("3", engine.evaluate("√9", false).formattedValue)
        assertEquals("1", engine.evaluate("cos(0)", false).formattedValue)
        assertEquals("-0.6427876097", engine.evaluate("sin(220)", true).formattedValue)
        assertEquals("1", engine.evaluate("tan(45)", true).formattedValue)
    }

    @Test
    fun logarithmsAndInverseFunctionsMatchOpenCalc() {
        assertEquals("3", engine.evaluate("log₂(8)", false).formattedValue)
        assertEquals("100", engine.evaluate("10^2", false).formattedValue)
        assertEquals("1.5707963268", engine.evaluate("arcco(0)", false).formattedValue)
    }

    @Test
    fun openCalcErrorsArePreserved() {
        assertEquals("Can't divide by 0", engine.evaluate("1/0", false).errorMessage)
        assertEquals("Domain error", engine.evaluate("ln(0)", false).errorMessage)
        assertTrue(engine.evaluate("√-1", false).errorMessage != null)
    }

    @Test
    fun allOpenCalcFunctionAliasesRemainAvailable() {
        assertEquals("1", engine.evaluate("exp(0)", false).formattedValue)
        assertEquals("2", engine.evaluate("logtwo(4)", false).formattedValue)
        assertEquals("2", engine.evaluate("logten(100)", false).formattedValue)
        assertEquals("90", engine.evaluate("arcsi(1)", true).formattedValue)
        assertEquals("0", engine.evaluate("arcta(0)", true).formattedValue)
    }

    @Test
    fun scientificNotationAndNumberingOptionsMatchOpenCalc() {
        val scientific = OpenCalcEngine(
            numberPrecision = 10,
            numberingSystem = com.darkempire78.opencalculator.calculator.parser.NumberingSystem.INTERNATIONAL,
            numberIntoScientificNotation = true
        )
        assertEquals("1.000E+4", scientific.evaluate("10000", false).formattedValue)
        assertEquals("0.1000", scientific.evaluate("0.1", false).formattedValue)

        val indian = OpenCalcEngine(
            numberingSystem = com.darkempire78.opencalculator.calculator.parser.NumberingSystem.INDIAN
        )
        assertEquals("1,23,456", indian.evaluate("123456", false).formattedValue)
    }

    @Test
    fun infinityErrorsAreDistinguishedFromOtherOpenCalcErrors() {
        val evaluation = engine.evaluate("10^10001", false)
        assertTrue(evaluation.isInfinity)
        assertEquals("Value too large", evaluation.errorMessage)
    }

    @Test
    fun strictEvaluationRejectsTrailingAndMalformedInput() {
        val invalidExpressions = listOf(
            "2 3",
            "2+3abc",
            "2+",
            "1..2",
            ".",
            "(2+3",
            "2+3)"
        )

        invalidExpressions.forEach { expression ->
            assertEquals(
                "Expected strict syntax rejection for $expression",
                "Syntax error",
                engine.evaluate(expression, false).errorMessage
            )
        }
    }

    @Test
    fun previewMayCloseIncompleteParenthesesButEqualsDoesNot() {
        assertEquals("5", engine.evaluatePreview("(2+3", false).formattedValue)
        assertEquals("Syntax error", engine.evaluate("(2+3", false).errorMessage)
    }

    @Test
    fun tangentSingularitiesRespectTheSelectedAngleMode() {
        assertEquals("Domain error", engine.evaluate("tan(90)", true).errorMessage)
        assertEquals("Domain error", engine.evaluate("tan(π/2)", false).errorMessage)
        assertEquals("1", engine.evaluate("tan(45)", true).formattedValue)
        assertNotNull(engine.evaluate("tan(89)", true).formattedValue)
    }

    @Test
    fun zeroToNegativePowerIsRejectedWithoutLeakingToNextEvaluation() {
        assertEquals("Can't divide by 0", engine.evaluate("0^-1", false).errorMessage)

        val next = engine.evaluate("2+2", false)
        assertTrue(next.isSuccess)
        assertEquals("4", next.formattedValue)
        assertNull(next.errorMessage)
        assertFalse(next.isInfinity)
    }
}
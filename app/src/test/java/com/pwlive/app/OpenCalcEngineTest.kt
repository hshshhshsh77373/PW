package com.pwlive.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenCalcEngineTest {
    private val engine = OpenCalcEngine()

    @Test
    fun percentagesMatchOpenCalc() {
        assertEquals("95", engine.evaluate("100*95%", false).formattedValue)
        assertEquals("5.2", engine.evaluate("5+4%", false).formattedValue)
        assertEquals("53.56", engine.evaluate("(50+2)+3%", false).formattedValue)
        assertEquals("1", engine.evaluate("5#2", false).formattedValue)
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
}
package com.pwlive.app

import com.darkempire78.opencalculator.calculator.Calculator
import com.darkempire78.opencalculator.calculator.division_by_0
import com.darkempire78.opencalculator.calculator.domain_error
import com.darkempire78.opencalculator.calculator.is_infinity
import com.darkempire78.opencalculator.calculator.parser.Expression
import com.darkempire78.opencalculator.calculator.parser.NumberFormatter
import com.darkempire78.opencalculator.calculator.parser.NumberingSystem
import com.darkempire78.opencalculator.calculator.require_real_number
import com.darkempire78.opencalculator.calculator.syntax_error
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormatSymbols
import java.util.Locale

/**
 * PW-facing adapter around the original OpenCalc evaluator.
 *
 * The parser, evaluator, factorial implementation, percentage normalization,
 * error flags, and number formatter are compiled from OpenCalc unchanged.
 * This class only supplies the activity-level behavior that OpenCalc's
 * MainActivity normally provides around those classes.
 */
class OpenCalcEngine(
    private val numberPrecision: Int = 10,
    private val numberingSystem: NumberingSystem = NumberingSystem.INTERNATIONAL,
    private val numberIntoScientificNotation: Boolean = false
) {
    private val decimalSymbols = DecimalFormatSymbols.getInstance()
    private val decimalSeparator = decimalSymbols.decimalSeparator.toString()
    private val groupingSeparator = decimalSymbols.groupingSeparator.toString()
    private val calculator = Calculator(numberPrecision)

    data class Evaluation(
        val value: BigDecimal = BigDecimal.ZERO,
        val formattedValue: String = "",
        val errorMessage: String? = null,
        val isInfinity: Boolean = false
    ) {
        val isSuccess: Boolean
            get() = errorMessage == null
    }

    fun evaluate(input: String, degreeMode: Boolean): Evaluation {
        resetErrorFlags()
        if (input.isEmpty()) return Evaluation()

        // The calculator UI uses a typographic minus for the keypad, while
        // OpenCalc's parser expects the ASCII minus operator.
        val cleanExpression = Expression().getCleanExpression(
            input.replace('−', '-'),
            decimalSeparator,
            groupingSeparator
        )
        val value = calculator.evaluate(cleanExpression, degreeMode)

        val error = when {
            syntax_error -> "Syntax error"
            domain_error -> "Domain error"
            require_real_number -> "Real number required"
            division_by_0 -> "Can't divide by 0"
            is_infinity -> {
                if (value < BigDecimal.ZERO) "-Infinity" else "Value too large"
            }
            else -> null
        }

        if (error != null) {
            return Evaluation(
                value = value,
                errorMessage = error,
                isInfinity = is_infinity
            )
        }

        val rounded = roundResult(value)
        return Evaluation(
            value = rounded,
            formattedValue = formatResult(rounded)
        )
    }

    fun normalizeInputForDisplay(value: String): String =
        NumberFormatter.format(value, decimalSeparator, groupingSeparator, numberingSystem)

    fun decimalSeparator(): String = decimalSeparator

    private fun resetErrorFlags() {
        division_by_0 = false
        domain_error = false
        syntax_error = false
        is_infinity = false
        require_real_number = false
    }

    private fun roundResult(result: BigDecimal): BigDecimal {
        var rounded = result.setScale(numberPrecision, RoundingMode.HALF_EVEN)
        if (numberIntoScientificNotation &&
            (rounded >= BigDecimal(9999) || rounded <= BigDecimal("0.1"))
        ) {
            // This is the same rounding path used by OpenCalc's MainActivity.
            rounded = BigDecimal(String.format(Locale.US, "%.4g", result))
        }

        // Match OpenCalc's zero normalization after rounding.
        val tempResult = rounded.toString().replace("E-", "").replace("E", "")
        if (tempResult.all { it == '0' } || rounded.toString().startsWith("0E")) {
            rounded = BigDecimal.ZERO
        }
        return rounded
    }

    private fun formatResult(result: BigDecimal): String {
        var formatted = NumberFormatter.format(
            result.toString().replace(".", decimalSeparator),
            decimalSeparator,
            groupingSeparator,
            numberingSystem
        )

        if (!numberIntoScientificNotation ||
            !(result >= BigDecimal(9999) || result <= BigDecimal("0.1"))
        ) {
            val resultParts = result.toString().split('.')
            if (resultParts.size > 1) {
                val fraction = resultParts[1].trimEnd('0')
                val withoutZeros = if (fraction.isEmpty()) {
                    resultParts[0]
                } else {
                    "${resultParts[0]}.$fraction"
                }
                formatted = NumberFormatter.format(
                    withoutZeros.replace(".", decimalSeparator),
                    decimalSeparator,
                    groupingSeparator,
                    numberingSystem
                )
            }
        }
        return formatted
    }
}
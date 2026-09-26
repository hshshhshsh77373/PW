package com.pwlive.app

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * UI-only floating calculator shell.
 *
 * The keypad deliberately mirrors the supplied calculator reference. Calculation
 * behavior will be connected to the OpenCalc engine in a later pass.
 */
class FloatingCalculatorView(
    context: Context,
    private val onClose: () -> Unit,
    private val onMinimize: () -> Unit
) : FrameLayout(context) {

    private val density = resources.displayMetrics.density
    private fun dp(value: Int): Int = (value * density + 0.5f).toInt()

    private val panelBackground = Color.parseColor("#11182C")
    private val displayBackground = Color.parseColor("#202943")
    private val textPrimary = Color.parseColor("#F4F7FF")
    private val textSecondary = Color.parseColor("#B9C9F7")
    private val blue = Color.parseColor("#62B7FF")
    private val blueFill = Color.parseColor("#1777D8")
    private val grayFill = Color.parseColor("#596378")
    private val greenFill = Color.parseColor("#22D889")
    private val pinkFill = Color.parseColor("#DB29F4")
    private val pressRipple = Color.parseColor("#80FFFFFF")

    private var inverseEnabled = false
    private var degreeModeEnabled = true
    private var degreeButton: Button? = null
    private var modeIndicator: TextView? = null
    private val dynamicKeys = mutableMapOf<String, Button>()

    private data class CalculatorKey(
        val id: String,
        val label: String
    )

    init {
        setPadding(dp(10), dp(8), dp(10), dp(8))
        background = GradientDrawable().apply {
            setColor(panelBackground)
            cornerRadius = dp(28).toFloat()
            setStroke(dp(1), Color.parseColor("#6DA6FF"))
        }
        elevation = dp(24).toFloat()
        clipChildren = false
        clipToPadding = false
        buildUi()
    }

    private fun buildUi() {
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(2), dp(4), dp(2))
        }
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, 0, dp(4))
        }
        val headerIcon = TextView(context).apply {
            text = "▦"
            textSize = 24f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#B9D8FF"))
            background = rounded(Color.parseColor("#344467"), Color.parseColor("#8DBFFF"), 14)
        }
        header.addView(headerIcon, LinearLayout.LayoutParams(dp(38), dp(38)).apply {
            rightMargin = dp(10)
        })
        header.addView(TextView(context).apply {
            text = "Calculator"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f)
            gravity = Gravity.CENTER_VERTICAL
        })
        header.addView(headerButton("−", Color.parseColor("#9BB5E8")) { onMinimize() })
        header.addView(headerButton("□", Color.parseColor("#C8DDFF")) { })
        header.addView(headerButton("×", Color.parseColor("#FF9CAF"), true) { onClose() })
        header.addView(TextView(context).apply {
            text = "⠿"
            textSize = 24f
            gravity = Gravity.CENTER
            setTextColor(textPrimary)
            layoutParams = LinearLayout.LayoutParams(dp(26), dp(40)).apply {
                leftMargin = dp(3)
            }
        })
        content.addView(header, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(48)
        ))

        val display = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = rounded(displayBackground, Color.parseColor("#8EAFFF"), 24)
        }
        val displayTop = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        displayTop.addView(TextView(context).apply {
            text = "DEG"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textSecondary)
            layoutParams = LinearLayout.LayoutParams(0, dp(24), 1f)
        }.also { modeIndicator = it })
        displayTop.addView(TextView(context).apply {
            text = "⋮"
            textSize = 26f
            setTextColor(textPrimary)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(28))
            addPressFeedback(this)
            setOnClickListener { /* overflow UI is reserved for the logic pass */ }
        })
        display.addView(displayTop)
        display.addView(TextView(context).apply {
            text = "sin(π)×6"
            textSize = 34f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(textPrimary)
            gravity = Gravity.END
            singleLine = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(58)
            )
        })
        display.addView(TextView(context).apply {
            text = "0.328821990892737"
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textPrimary)
            gravity = Gravity.END
            singleLine = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(38)
            )
        })
        content.addView(display, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(178)
        ).apply {
            topMargin = dp(2)
            bottomMargin = dp(10)
        })

        val displayHandle = View(context).apply {
            background = rounded(Color.parseColor("#59B9FF"), Color.TRANSPARENT, 6)
        }
        content.addView(displayHandle, LinearLayout.LayoutParams(dp(48), dp(5)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(10)
        })

        val rows = listOf(
            listOf(CalculatorKey("sqrt", "√"), CalculatorKey("pi", "π"), CalculatorKey("power", "^"), CalculatorKey("factorial", "!")),
            listOf(CalculatorKey("degree", "DEG"), CalculatorKey("sin", "sin"), CalculatorKey("cos", "cos"), CalculatorKey("tan", "tan")),
            listOf(CalculatorKey("inverse", "INV"), CalculatorKey("e", "e"), CalculatorKey("ln", "ln"), CalculatorKey("log", "log")),
            listOf(CalculatorKey("clear", "AC"), CalculatorKey("parentheses", "( )"), CalculatorKey("percent", "%"), CalculatorKey("divide", "÷")),
            listOf(CalculatorKey("seven", "7"), CalculatorKey("eight", "8"), CalculatorKey("nine", "9"), CalculatorKey("multiply", "×")),
            listOf(CalculatorKey("four", "4"), CalculatorKey("five", "5"), CalculatorKey("six", "6"), CalculatorKey("subtract", "−")),
            listOf(CalculatorKey("one", "1"), CalculatorKey("two", "2"), CalculatorKey("three", "3"), CalculatorKey("add", "+")),
            listOf(CalculatorKey("zero", "0"), CalculatorKey("decimal", "."), CalculatorKey("backspace", "⌫"), CalculatorKey("equals", "="))
        )
        rows.forEachIndexed { rowIndex, labels ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            labels.forEach { key ->
                val button = calculatorButton(key, rowIndex)
                row.addView(button, LinearLayout.LayoutParams(0, dp(54), 1f).apply {
                    leftMargin = dp(4)
                    rightMargin = dp(4)
                    topMargin = dp(4)
                    bottomMargin = if (rowIndex == rows.lastIndex) dp(2) else dp(4)
                })
            }
            content.addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(62)
            ))
        }

        val resizeHandle = TextView(context).apply {
            text = "◢"
            textSize = 23f
            setTextColor(Color.parseColor("#D6E0FF"))
            gravity = Gravity.CENTER
            alpha = 0.9f
            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        animate().scaleX(0.9f).scaleY(0.9f).setDuration(55).start()
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        animate().scaleX(1f).scaleY(1f).setDuration(100).start()
                    }
                }
                true
            }
        }
        addView(resizeHandle, LayoutParams(dp(30), dp(30), Gravity.BOTTOM or Gravity.END).apply {
            rightMargin = dp(4)
            bottomMargin = dp(2)
        })

        // Only the reference panel chrome is active in this pass.
        isClickable = true
    }

    private fun headerButton(
        label: String,
        color: Int,
        danger: Boolean = false,
        action: () -> Unit
    ): TextView = TextView(context).apply {
        text = label
        textSize = 21f
        gravity = Gravity.CENTER
        setTextColor(color)
        background = rounded(
            if (danger) Color.parseColor("#6B365C") else Color.parseColor("#334365"),
            if (danger) Color.parseColor("#FF83A6") else Color.parseColor("#86A7E9"),
            12
        )
        layoutParams = LinearLayout.LayoutParams(dp(42), dp(38)).apply {
            leftMargin = dp(5)
        }
        addPressFeedback(this)
        setOnClickListener { action() }
    }

    private fun calculatorButton(key: CalculatorKey, row: Int): Button = Button(context).apply {
        text = if (key.id == "backspace") "" else key.label
        textSize = when {
            key.label.length > 2 -> 14f
            key.label == "√" || key.label == "π" -> 22f
            else -> 20f
        }
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(textPrimary)
        isAllCaps = false
        minWidth = 0
        minHeight = 0
        includeFontPadding = false
        stateListAnimator = null
        background = RippleDrawable(
            ColorStateList.valueOf(pressRipple),
            when {
                key.label == "=" -> rounded(pinkFill, Color.parseColor("#FF74FF"), 28)
                key.label == "AC" -> rounded(greenFill, Color.parseColor("#87FFC7"), 28)
                key.label in setOf("÷", "×", "−", "+") -> rounded(blueFill, Color.parseColor("#63C0FF"), 28)
                row < 3 || key.label == "%" -> rounded(Color.parseColor("#2B3A61"), Color.parseColor("#8AB8FF"), 28)
                else -> rounded(grayFill, Color.parseColor("#AAB9D6"), 28)
            },
            null
        )
        if (key.id == "backspace") {
            setCompoundDrawablesWithIntrinsicBounds(R.drawable.calculator_backspace, 0, 0, 0)
            compoundDrawablePadding = 0
        }
        addPressFeedback(this)
        dynamicKeys[key.id] = this
        if (key.id == "degree") degreeButton = this
        setOnClickListener {
            when (key.id) {
                "inverse" -> toggleInverseLabels()
                "degree" -> toggleDegreeMode()
                else -> {
                    // Every key is intentionally interactive in this UI pass.
                    // Calculator input and evaluation are connected later.
                }
            }
        }
    }

    /**
     * Gives each key the short travel and release animation of a physical
     * keyboard key. Returning false preserves Android's normal click dispatch.
     */
    private fun addPressFeedback(view: View) {
        view.isHapticFeedbackEnabled = true
        view.setOnTouchListener { pressedView, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    pressedView.animate()
                        .scaleX(0.94f)
                        .scaleY(0.94f)
                        .translationY(dp(2).toFloat())
                        .setDuration(55)
                        .start()
                    // VIRTUAL_KEY is available on the app's API 21 minimum and
                    // gives the same short key-tap feedback used by OpenCalc.
                    pressedView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    pressedView.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .translationY(0f)
                        .setDuration(100)
                        .start()
                }
            }
            false
        }
    }

    private fun toggleInverseLabels() {
        inverseEnabled = !inverseEnabled
        setDynamicLabel("sqrt", if (inverseEnabled) "x²" else "√")
        setDynamicLabel("sin", if (inverseEnabled) "sin⁻¹" else "sin")
        setDynamicLabel("cos", if (inverseEnabled) "cos⁻¹" else "cos")
        setDynamicLabel("tan", if (inverseEnabled) "tan⁻¹" else "tan")
        setDynamicLabel("ln", if (inverseEnabled) "e^" else "ln")
        setDynamicLabel("log", if (inverseEnabled) "10^" else "log")
    }

    private fun setDynamicLabel(id: String, label: String) {
        dynamicKeys[id]?.apply {
            text = label
            textSize = when {
                label.length >= 5 -> 14f
                label.length >= 3 -> 16f
                label == "√" || label == "π" -> 22f
                else -> 20f
            }
        }
    }

    private fun toggleDegreeMode() {
        degreeModeEnabled = !degreeModeEnabled
        val mode = if (degreeModeEnabled) "DEG" else "RAD"
        degreeButton?.text = mode
        modeIndicator?.text = mode
    }

    private fun rounded(fill: Int, stroke: Int, radius: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radius).toFloat()
            if (stroke != Color.TRANSPARENT) setStroke(dp(1), stroke)
        }
}
package com.pwlive.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Native version of the reference player's floating annotation layer.
 *
 * The video itself remains inside the WebView. This controller owns only the
 * overlay, so ordinary finger taps continue to reach the page while stylus
 * input is rendered by [StylusAnnotationView].
 */
internal class AnnotationOverlayController(
    private val context: Context,
    private val root: FrameLayout,
    private val webView: WebView
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val overlay = FrameLayout(context).apply {
        setBackgroundColor(Color.TRANSPARENT)
        clipChildren = false
        clipToPadding = false
    }
    private val stylusView = StylusAnnotationView(context)
    private val density = context.resources.displayMetrics.density
    private val dp: (Float) -> Int = { (it * density + 0.5f).toInt() }

    private var videoDetected = false
    private var toolbarExpanded = false
    private var floatingIcon: ImageView? = null
    private var toolbar: LinearLayout? = null
    private var settingsPanel: View? = null
    private var selectedTool = AnnotationTool.LASER
    private var stylusIndicator = StylusIndicator.WAITING
    private var laserSettings = loadLaserSettings()
    private var penSettings = loadDrawingSettings("pen", DrawingSettings())
    private var highlighterSettings = loadDrawingSettings(
        "highlighter",
        DrawingSettings(color = 0xFFFFD54F.toInt(), width = 14f, opacity = 0.42f)
    )
    private var fastLaserColors = loadFastColors()
    private var dropperArmed = false
    private var isPlaying = true
    private var showFadeSlider = false

    init {
        root.addView(
            overlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        overlay.addView(
            stylusView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        stylusView.onStylusIndicatorChanged = {
            stylusIndicator = it
            updateStatusChip()
        }
        stylusView.onDropperSampleRequested = { x, y ->
            sampleColor(x, y)?.let {
                laserSettings = laserSettings.copy(color = it)
                saveLaserSettings()
                refreshSettingsPanel()
            }
            dropperArmed = false
            stylusView.dropperArmed = false
        }
        overlay.visibility = View.GONE
    }

    fun setVideoDetected(detected: Boolean) {
        if (videoDetected == detected) return
        videoDetected = detected
        context.runOnUiThreadCompat {
            if (detected) {
                if (floatingIcon == null) createFloatingIcon()
                overlay.visibility = View.VISIBLE
                floatingIcon?.visibility = View.VISIBLE
                stylusView.annotationEnabled = true
                overlay.bringToFront()
            } else {
                toolbarExpanded = false
                settingsPanel?.let { overlay.removeView(it) }
                settingsPanel = null
                toolbar?.let { overlay.removeView(it) }
                toolbar = null
                floatingIcon?.visibility = View.GONE
                stylusView.annotationEnabled = false
                overlay.visibility = View.GONE
            }
        }
    }

    fun dispose() {
        root.removeView(overlay)
    }

    private fun createFloatingIcon() {
        val icon = ImageView(context).apply {
            contentDescription = "Open annotation tools"
            setImageResource(R.drawable.annotation_pencil)
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = FrameLayout.LayoutParams(dp(82f), dp(82f)).apply {
                leftMargin = dp(26f)
                topMargin = dp(180f)
            }
            elevation = dp(8f).toFloat()
        }
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0f
        var startY = 0f
        var moved = false
        icon.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = view.translationX
                    startY = view.translationY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!moved && (dx * dx + dy * dy) > dp(6f).toFloat().let { it * it }) moved = true
                    if (moved) {
                        view.translationX = startX + dx
                        view.translationY = startY + dy
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        view.performClick()
                        openToolbar()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> true
                else -> false
            }
        }
        overlay.addView(icon)
        floatingIcon = icon
    }

    private fun openToolbar() {
        toolbarExpanded = true
        floatingIcon?.visibility = View.GONE
        if (toolbar == null) createToolbar()
        toolbar?.visibility = View.VISIBLE
        toolbar?.bringToFront()
        stylusView.annotationEnabled = videoDetected
    }

    private fun closeToolbar() {
        toolbarExpanded = false
        settingsPanel?.let { overlay.removeView(it) }
        settingsPanel = null
        toolbar?.visibility = View.GONE
        floatingIcon?.visibility = if (videoDetected) View.VISIBLE else View.GONE
        stylusView.annotationEnabled = videoDetected
    }

    private fun createToolbar() {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8f), dp(7f), dp(8f), dp(7f))
            background = rounded(Color.argb(240, 17, 20, 27), dp(24f), 0)
            elevation = dp(14f).toFloat()
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply { bottomMargin = dp(76f) }
        }
        var dragDownX = 0f
        var dragDownY = 0f
        var dragStartX = 0f
        var dragStartY = 0f
        row.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragDownX = event.rawX
                    dragDownY = event.rawY
                    dragStartX = view.translationX
                    dragStartY = view.translationY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    view.translationX = dragStartX + event.rawX - dragDownX
                    view.translationY = dragStartY + event.rawY - dragDownY
                    true
                }
                else -> false
            }
        }

        row.addView(toolButton(R.drawable.laser_pointer, "Laser pointer") {
            val wasSelected = selectedTool == AnnotationTool.LASER
            selectedTool = AnnotationTool.LASER
            updateStylus()
            closeSettingsPanel()
            if (wasSelected) showSettingsPanel(AnnotationTool.LASER)
            updateToolbarSelection()
        })
        row.addView(toolButton(R.drawable.annotation_pencil, "Pen") {
            val wasSelected = selectedTool == AnnotationTool.PEN
            selectedTool = AnnotationTool.PEN
            updateStylus()
            closeSettingsPanel()
            if (wasSelected) showSettingsPanel(AnnotationTool.PEN)
            updateToolbarSelection()
        })
        row.addView(toolButton(R.drawable.ic_annotation_highlight, "Highlighter") {
            val wasSelected = selectedTool == AnnotationTool.HIGHLIGHTER
            selectedTool = AnnotationTool.HIGHLIGHTER
            updateStylus()
            closeSettingsPanel()
            if (wasSelected) showSettingsPanel(AnnotationTool.HIGHLIGHTER)
            updateToolbarSelection()
        })
        row.addView(toolButton(R.drawable.ic_annotation_eraser, "Eraser") {
            selectedTool = AnnotationTool.ERASER
            closeSettingsPanel()
            updateStylus()
            updateToolbarSelection()
        })
        row.addView(divider())
        row.addView(toolButton(R.drawable.ic_annotation_pause, "Pause or resume video") {
            toggleVideoPlayback()
        })
        row.addView(toolButton(R.drawable.ic_annotation_screenshot, "Take screenshot") {
            captureScreenshot()
        })
        row.addView(divider())
        row.addView(toolButton(R.drawable.ic_annotation_undo, "Undo annotation") {
            stylusView.undo()
        })
        row.addView(toolButton(R.drawable.ic_annotation_redo, "Redo annotation") {
            stylusView.redo()
        })
        row.addView(toolButton(R.drawable.ic_annotation_delete, "Clear annotations") {
            stylusView.clearAnnotations()
        })
        row.addView(statusChip())
        row.addView(toolButton(R.drawable.ic_annotation_close, "Close annotation tools") {
            closeToolbar()
        })
        toolbar = row
        overlay.addView(row)
        updateToolbarSelection()
    }

    private fun toolButton(icon: Int, description: String, action: () -> Unit): ImageButton {
        return ImageButton(context).apply {
            contentDescription = description
            if (description == "Pause or resume video") tag = PLAY_TAG
            setImageResource(icon)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
            background = rounded(Color.TRANSPARENT, dp(12f), 0)
            layoutParams = LinearLayout.LayoutParams(dp(39f), dp(39f)).apply {
                marginStart = dp(1.5f)
                marginEnd = dp(1.5f)
            }
            setOnClickListener { action() }
        }
    }

    private fun divider(): View = View(context).apply {
        setBackgroundColor(Color.argb(36, 255, 255, 255))
        layoutParams = LinearLayout.LayoutParams(dp(1f), dp(24f)).apply {
            marginStart = dp(4f)
            marginEnd = dp(4f)
        }
    }

    private fun statusChip(): TextView = TextView(context).apply {
        tag = STATUS_TAG
        textSize = 10f
        setTextColor(Color.WHITE.withAlpha(0.78f))
        gravity = Gravity.CENTER
        setPadding(dp(8f), dp(6f), dp(8f), dp(6f))
        background = rounded(Color.argb(20, 255, 255, 255), dp(12f), 0)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = dp(3f); marginEnd = dp(3f) }
        setStatusText(this)
    }

    private fun updateStatusChip() {
        toolbar?.findViewWithTag<TextView>(STATUS_TAG)?.let { setStatusText(it) }
    }

    private fun setStatusText(view: TextView) {
        view.text = when (stylusIndicator) {
            StylusIndicator.DETECTED -> "●  Stylus detected"
            StylusIndicator.HOVERING -> "●  Stylus hovering"
            StylusIndicator.WAITING -> "●  Waiting for stylus"
        }
        view.setTextColor(
            if (stylusIndicator == StylusIndicator.DETECTED) Color.rgb(99, 230, 190)
            else Color.WHITE.withAlpha(0.78f)
        )
    }

    private fun updateToolbarSelection() {
        toolbar?.let { row ->
            val selectedColor = Color.argb(66, 255, 82, 100)
            for (index in 0 until minOf(4, row.childCount)) {
                val child = row.getChildAt(index)
                if (child is ImageButton) {
                    child.background = rounded(
                        if ((index == 0 && selectedTool == AnnotationTool.LASER) ||
                            (index == 1 && selectedTool == AnnotationTool.PEN) ||
                            (index == 2 && selectedTool == AnnotationTool.HIGHLIGHTER) ||
                            (index == 3 && selectedTool == AnnotationTool.ERASER)
                        ) selectedColor else Color.TRANSPARENT,
                        dp(12f),
                        0
                    )
                }
            }
        }
    }

    private fun showSettingsPanel(tool: AnnotationTool) {
        closeSettingsPanel()
        val panel = when (tool) {
            AnnotationTool.LASER -> buildLaserPanel()
            AnnotationTool.PEN, AnnotationTool.HIGHLIGHTER -> buildDrawingPanel(tool)
            AnnotationTool.ERASER -> return
        }
        settingsPanel = panel
        overlay.addView(
            panel,
            FrameLayout.LayoutParams(
                minOf(dp(390f), context.resources.displayMetrics.widthPixels - dp(16f)),
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply { bottomMargin = dp(142f) }
        )
        panel.bringToFront()
        toolbar?.bringToFront()
        panel.bringToFront()
    }

    private fun closeSettingsPanel() {
        settingsPanel?.let { overlay.removeView(it) }
        settingsPanel = null
    }

    private fun refreshSettingsPanel() {
        val current = when {
            selectedTool == AnnotationTool.LASER && settingsPanel != null -> AnnotationTool.LASER
            selectedTool == AnnotationTool.PEN && settingsPanel != null -> AnnotationTool.PEN
            selectedTool == AnnotationTool.HIGHLIGHTER && settingsPanel != null -> AnnotationTool.HIGHLIGHTER
            else -> null
        }
        current?.let { showSettingsPanel(it) }
    }

    private fun panelBase(): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14f), dp(14f), dp(14f), dp(14f))
        background = rounded(Color.argb(247, 21, 25, 34), dp(22f), 0)
        elevation = dp(18f).toFloat()
        isClickable = true
        setOnTouchListener { _, _ -> true }
    }

    private fun buildLaserPanel(): View {
        val panel = panelBase()
        addHeader(panel, R.drawable.ic_annotation_tune, "Laser pointer", "${laserSettings.size.roundToInt()} px")

        val fastRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fastLaserColors.forEach { color ->
            fastRow.addView(colorChip(color, color == laserSettings.color) {
                laserSettings = laserSettings.copy(color = color)
                saveLaserSettings()
                refreshSettingsPanel()
            })
        }
        if (fastLaserColors.size < 8) {
            fastRow.addView(textButton("+", "Save fast color") {
                fastLaserColors = (fastLaserColors + laserSettings.color).take(8)
                saveFastColors()
                refreshSettingsPanel()
            })
        }
        fastRow.addView(TextView(context).apply {
            text = if (fastLaserColors.size < 8) "Save fast" else "8/8 fast"
            textSize = 10f
            setTextColor(Color.WHITE.withAlpha(0.45f))
            layoutParams = LinearLayout.LayoutParams(0, dp(30f), 1f).apply { marginStart = dp(8f) }
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
        })
        panel.addView(fastRow)
        panel.addView(paletteRows(laserSettings.color) {
            laserSettings = laserSettings.copy(color = it)
            saveLaserSettings()
            refreshSettingsPanel()
        })

        val actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        actionRow.addView(textButton(if (dropperArmed) "⌾  Tap video" else "⌾  Dropper", "Sample a video color") {
            dropperArmed = !dropperArmed
            stylusView.dropperArmed = dropperArmed
            refreshSettingsPanel()
        })
        val current = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10f), dp(4f), dp(4f), dp(4f))
            background = rounded(Color.argb(20, 255, 255, 255), dp(14f), 1)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6f)
            }
        }
        current.addView(View(context).apply {
            background = rounded(laserSettings.color, dp(11f), 1)
            layoutParams = LinearLayout.LayoutParams(dp(21f), dp(21f))
        })
        current.addView(TextView(context).apply {
            text = "Current color\n${annotationColorToHex(laserSettings.color)}"
            textSize = 11f
            setTextColor(Color.WHITE)
            setPadding(dp(8f), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        current.addView(textButton("▣", "Paste HEX color") {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val value = clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
            parseHexColor(value)?.let {
                laserSettings = laserSettings.copy(color = it)
                saveLaserSettings()
                refreshSettingsPanel()
            }
        })
        actionRow.addView(current)
        panel.addView(actionRow)

        panel.addView(label("Size"))
        panel.addView(slider(
            4f, 34f, laserSettings.size,
            Color.rgb(255, 82, 100)
        ) {
            laserSettings = laserSettings.copy(size = it)
            saveLaserSettings()
            stylusView.laserSettings = laserSettings
        })

        val options = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        options.addView(togglePill("Tail", laserSettings.tail) {
            laserSettings = laserSettings.copy(tail = true, mode = LaserMode.TRAIL)
            saveLaserSettings()
            refreshSettingsPanel()
        })
        options.addView(togglePill("No tail", !laserSettings.tail) {
            laserSettings = laserSettings.copy(tail = false, mode = LaserMode.DOT)
            saveLaserSettings()
            refreshSettingsPanel()
        })
        val fadePill = togglePill("${laserSettings.fadeDelayMs / 100f / 10f}s fade", laserSettings.fadeDelayMs <= 1_500L) {
            laserSettings = laserSettings.copy(
                fadeDelayMs = if (laserSettings.fadeDelayMs <= 1_500L) 2_000L else 1_500L
            )
            saveLaserSettings()
            refreshSettingsPanel()
        }
        fadePill.setOnLongClickListener {
            showFadeSlider = !showFadeSlider
            refreshSettingsPanel()
            true
        }
        options.addView(fadePill)
        options.addView(TextView(context).apply {
            text = "64 colors"
            textSize = 10f
            setTextColor(Color.WHITE.withAlpha(0.42f))
            layoutParams = LinearLayout.LayoutParams(0, dp(30f), 1f)
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
        })
        panel.addView(options)
        if (showFadeSlider) {
            panel.addView(label("Fade"))
            panel.addView(slider(250f, 5_000f, laserSettings.fadeDelayMs.toFloat(), Color.rgb(255, 82, 100)) {
                laserSettings = laserSettings.copy(fadeDelayMs = it.roundToInt().toLong())
                saveLaserSettings()
                stylusView.laserSettings = laserSettings
            })
        }
        panel.addView(description(
            "Laser tails stay visible while the stylus is active, then fade after the selected idle time. Pen and highlighter strokes stay until cleared."
        ))
        return panel
    }

    private fun buildDrawingPanel(tool: AnnotationTool): View {
        val isPen = tool == AnnotationTool.PEN
        val panel = panelBase()
        addHeader(
            panel,
            if (isPen) R.drawable.ic_annotation_tune else R.drawable.ic_annotation_highlight,
            if (isPen) "Pen style" else "Highlighter style",
            "${(if (isPen) penSettings.width else highlighterSettings.width).roundToInt()} px"
        )
        val settings = if (isPen) penSettings else highlighterSettings
        panel.addView(paletteRows(settings.color) {
            updateDrawing(tool, settings.copy(color = it))
            refreshSettingsPanel()
        })
        panel.addView(label("Thickness"))
        panel.addView(slider(
            if (isPen) 2f else 6f,
            if (isPen) 24f else 42f,
            settings.width,
            Color.rgb(255, 200, 87)
        ) {
            updateDrawing(tool, currentDrawing(tool).copy(width = it))
        })
        panel.addView(label("Opacity"))
        panel.addView(slider(0.1f, 1f, settings.opacity, Color.rgb(99, 230, 190)) {
            updateDrawing(tool, currentDrawing(tool).copy(opacity = it))
        })
        panel.addView(description("Choose a color, then tune the stroke feel for the active tool."))
        return panel
    }

    private fun addHeader(parent: LinearLayout, icon: Int, title: String, value: String) {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(ImageView(context).apply {
            setImageResource(icon)
            layoutParams = LinearLayout.LayoutParams(dp(19f), dp(19f))
        })
        row.addView(TextView(context).apply {
            text = title
            textSize = 14f
            setTextColor(Color.WHITE)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(dp(8f), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(TextView(context).apply {
            text = value
            textSize = 11f
            setTextColor(Color.WHITE.withAlpha(0.6f))
        })
        parent.addView(row)
    }

    private fun paletteRows(selected: Int, onSelected: (Int) -> Unit): View {
        val scroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
        }
        val rows = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        annotationPalette.chunked(22).forEach { colors ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    dp(30f)
                )
            }
            colors.forEach { color -> row.addView(colorChip(color, color == selected, onSelected)) }
            rows.addView(row)
        }
        scroll.addView(rows)
        return scroll
    }

    private fun colorChip(color: Int, selected: Boolean, onClick: (Int) -> Unit): View =
        View(context).apply {
            background = rounded(color, dp(12.5f), if (selected) 2 else 0, if (selected) Color.WHITE else color)
            layoutParams = LinearLayout.LayoutParams(dp(25f), dp(25f)).apply {
                marginEnd = dp(5f)
                bottomMargin = dp(5f)
            }
            setOnClickListener { onClick(color) }
        }

    private fun textButton(textValue: String, description: String, action: () -> Unit): TextView =
        TextView(context).apply {
            text = textValue
            contentDescription = description
            textSize = 11f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(9f), dp(7f), dp(9f), dp(7f))
            background = rounded(Color.argb(20, 255, 255, 255), dp(10f), 0)
            setOnClickListener { action() }
        }

    private fun togglePill(textValue: String, selected: Boolean, action: () -> Unit): TextView =
        textButton(textValue, textValue, action).apply {
            setTextColor(if (selected) Color.rgb(255, 155, 165) else Color.WHITE.withAlpha(0.68f))
            background = rounded(
                if (selected) Color.argb(61, 255, 82, 100) else Color.argb(20, 255, 255, 255),
                dp(9f),
                0
            )
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(30f)
            ).apply { marginEnd = dp(7f) }
        }

    private fun label(textValue: String) = TextView(context).apply {
        text = textValue
        textSize = 11f
        setTextColor(Color.WHITE.withAlpha(0.58f))
        setPadding(0, dp(8f), 0, 0)
    }

    private fun description(textValue: String) = TextView(context).apply {
        text = textValue
        textSize = 10f
        setTextColor(Color.WHITE.withAlpha(0.46f))
        setPadding(0, dp(8f), 0, 0)
    }

    private fun slider(min: Float, max: Float, value: Float, tint: Int, onChange: (Float) -> Unit): SeekBar =
        SeekBar(context).apply {
            this.max = 1000
            progress = (((value - min) / (max - min)) * 1000f).roundToInt().coerceIn(0, 1000)
            progressTintList = android.content.res.ColorStateList.valueOf(tint)
            thumbTintList = android.content.res.ColorStateList.valueOf(tint)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) onChange(min + (max - min) * progress / 1000f)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: SeekBar?) = Unit
            })
        }

    private fun updateDrawing(tool: AnnotationTool, settings: DrawingSettings) {
        if (tool == AnnotationTool.PEN) {
            penSettings = settings
            saveDrawingSettings("pen", settings)
        } else {
            highlighterSettings = settings
            saveDrawingSettings("highlighter", settings)
        }
        updateStylus()
    }

    private fun currentDrawing(tool: AnnotationTool): DrawingSettings =
        if (tool == AnnotationTool.PEN) penSettings else highlighterSettings

    private fun updateStylus() {
        stylusView.selectedTool = selectedTool
        stylusView.laserSettings = laserSettings
        stylusView.penSettings = penSettings
        stylusView.highlighterSettings = highlighterSettings
        stylusView.dropperArmed = dropperArmed
    }

    private fun toggleVideoPlayback() {
        webView.evaluateJavascript(
            "(function(){var v=document.querySelector('video');if(v){if(v.paused){v.play();return true;}v.pause();return false;}return null;})()"
        ) { result ->
            context.runOnUiThreadCompat {
                isPlaying = result?.trim() != "false"
                toolbar?.findViewWithTag<ImageButton>(PLAY_TAG)?.setImageResource(
                    if (isPlaying) R.drawable.ic_annotation_pause else R.drawable.ic_annotation_play
                )
            }
        }
    }

    private fun sampleColor(x: Float, y: Float): Int? {
        val width = root.width
        val height = root.height
        if (width <= 0 || height <= 0) return null
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        return try {
            root.draw(Canvas(bitmap))
            bitmap.getPixel(x.roundToInt().coerceIn(0, width - 1), y.roundToInt().coerceIn(0, height - 1))
        } finally {
            bitmap.recycle()
        }
    }

    private fun captureScreenshot() {
        if (webView.width <= 0 || webView.height <= 0) {
            Toast.makeText(context, "Screenshot unavailable", Toast.LENGTH_SHORT).show()
            return
        }
        val bitmap = Bitmap.createBitmap(webView.width, webView.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        webView.draw(canvas)
        val location = IntArray(2)
        stylusView.getLocationOnScreen(location)
        val webLocation = IntArray(2)
        webView.getLocationOnScreen(webLocation)
        canvas.save()
        canvas.translate((location[0] - webLocation[0]).toFloat(), (location[1] - webLocation[1]).toFloat())
        stylusView.draw(canvas)
        canvas.restore()
        val name = "PW_Annotation_${System.currentTimeMillis()}.png"
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/PW")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                requireNotNull(uri)
                context.contentResolver.openOutputStream(uri).use { stream ->
                    requireNotNull(stream)
                    require(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream))
                }
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                context.contentResolver.update(uri, values, null, null)
            } else {
                val dir = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.cacheDir
                dir.mkdirs()
                dir.resolve(name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            Toast.makeText(context, "Screenshot saved to Pictures/PW", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            Toast.makeText(context, "Could not save screenshot", Toast.LENGTH_SHORT).show()
        } finally {
            bitmap.recycle()
        }
    }

    private fun loadLaserSettings(): LaserSettings {
        val defaults = LaserSettings()
        return LaserSettings(
            color = prefs.getInt("laser_color", defaults.color),
            size = prefs.getFloat("laser_size", defaults.size).coerceIn(4f, 34f),
            opacity = prefs.getFloat("laser_opacity", defaults.opacity).coerceIn(0.1f, 1f),
            tail = prefs.getBoolean("laser_tail", defaults.tail),
            mode = if (prefs.getString("laser_mode", defaults.mode.name) == LaserMode.DOT.name) LaserMode.DOT else LaserMode.TRAIL,
            fadeDelayMs = prefs.getLong("laser_fade_ms", defaults.fadeDelayMs).coerceIn(250L, 5_000L),
            clearOnNewStroke = prefs.getBoolean("laser_clear_on_new_stroke", defaults.clearOnNewStroke)
        )
    }

    private fun saveLaserSettings() {
        prefs.edit()
            .putInt("laser_color", laserSettings.color)
            .putFloat("laser_size", laserSettings.size)
            .putFloat("laser_opacity", laserSettings.opacity)
            .putBoolean("laser_tail", laserSettings.tail)
            .putString("laser_mode", laserSettings.mode.name)
            .putLong("laser_fade_ms", laserSettings.fadeDelayMs)
            .putBoolean("laser_clear_on_new_stroke", laserSettings.clearOnNewStroke)
            .apply()
        updateStylus()
    }

    private fun loadDrawingSettings(prefix: String, defaults: DrawingSettings): DrawingSettings =
        DrawingSettings(
            color = prefs.getInt("${prefix}_color", defaults.color),
            width = prefs.getFloat("${prefix}_width", defaults.width).coerceIn(2f, 42f),
            opacity = prefs.getFloat("${prefix}_opacity", defaults.opacity).coerceIn(0.1f, 1f)
        )

    private fun saveDrawingSettings(prefix: String, settings: DrawingSettings) {
        prefs.edit()
            .putInt("${prefix}_color", settings.color)
            .putFloat("${prefix}_width", settings.width)
            .putFloat("${prefix}_opacity", settings.opacity)
            .apply()
    }

    private fun loadFastColors(): List<Int> =
        prefs.getString("laser_fast_colors", null)
            ?.split(',')
            ?.mapNotNull { it.toIntOrNull() }
            ?.take(8)
            .orEmpty()
            .ifEmpty { listOf(Color.parseColor("#FF2638"), Color.parseColor("#00E676"), Color.parseColor("#2979FF")) }

    private fun saveFastColors() {
        prefs.edit().putString("laser_fast_colors", fastLaserColors.joinToString(",")).apply()
    }

    private fun parseHexColor(value: String?): Int? {
        val clean = value?.trim()?.removePrefix("#") ?: return null
        return try {
            if (clean.length == 6 || clean.length == 8) Color.parseColor("#$clean") else null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun rounded(color: Int, radius: Int, strokeWidth: Int, strokeColor: Int = color): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(color)
            cornerRadius = radius.toFloat()
            if (strokeWidth > 0) setStroke(strokeWidth, strokeColor)
        }

    private fun Int.withAlpha(alpha: Float): Int =
        Color.argb((alpha * 255f).roundToInt(), Color.red(this), Color.green(this), Color.blue(this))

    private fun Context.runOnUiThreadCompat(action: () -> Unit) {
        if (this is android.app.Activity) runOnUiThread(action) else action()
    }

    companion object {
        private const val PREFS = "pw_video_annotation_settings"
        private const val STATUS_TAG = "annotation_status_chip"
        private const val PLAY_TAG = "annotation_play_button"
    }
}
package com.pwlive.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.InputType
import android.view.Gravity
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import kotlin.math.cos
import kotlin.math.sin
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
    private val webView: WebView?,
    private val externalHost: AnnotationOverlayHost? = null
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val legacyPrefs = context.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
    private val overlay = object : FrameLayout(context) {
        private var consumingOutsideFingerGesture = false

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (consumingOutsideFingerGesture) {
                if (event.actionMasked == MotionEvent.ACTION_UP ||
                    event.actionMasked == MotionEvent.ACTION_CANCEL
                ) {
                    consumingOutsideFingerGesture = false
                }
                return true
            }

            if (settingsPanel != null &&
                event.actionMasked == MotionEvent.ACTION_DOWN &&
                event.getToolType(event.actionIndex) == MotionEvent.TOOL_TYPE_FINGER
            ) {
                val panelBounds = Rect()
                settingsPanel?.getHitRect(panelBounds)
                val laserPillBounds = Rect()
                val tappedLaserLengthPill = laserLengthPill
                    ?.takeIf { it.visibility == View.VISIBLE }
                    ?.let { pill ->
                        this@AnnotationOverlayController.overlay
                            .offsetDescendantRectToMyCoords(pill, laserPillBounds)
                        laserPillBounds.contains(event.x.toInt(), event.y.toInt())
                    } == true
                if (!panelBounds.contains(event.x.toInt(), event.y.toInt()) &&
                    !tappedLaserLengthPill
                ) {
                    consumingOutsideFingerGesture = true
                    this@AnnotationOverlayController.closeSettingsPanel()
                    return true
                }
            }
            return super.dispatchTouchEvent(event)
        }
    }.apply {
        setBackgroundColor(Color.TRANSPARENT)
        clipChildren = false
        clipToPadding = false
    }
    private val stylusView = StylusAnnotationView(context)
    private val density = context.resources.displayMetrics.density
    private val dp: (Float) -> Int = { (it * density + 0.5f).toInt() }

    private var videoDetected = false
    // Keep existing behavior for installs that predate this opt-out setting.
    private var annotationFeatureEnabled = booleanPref(PREF_ANNOTATION_ENABLED, true)
    val isAnnotationFeatureEnabled: Boolean
        get() = annotationFeatureEnabled
    // Optional mode for showing the same annotation control without waiting for
    // the page's video detector. Disabled by default for the existing flow.
    private var annotationAlwaysVisible = booleanPref(PREF_ANNOTATION_ALWAYS_VISIBLE, false)
    val isAnnotationAlwaysVisible: Boolean
        get() = annotationAlwaysVisible
    private var toolbarExpanded = false
    private var toolbarRotated = false
    private var floatingIcon: ImageView? = null
    private var toolbar: LinearLayout? = null
    private var eyeButton: ImageButton? = null
    private var calculatorButton: ImageButton? = null
    private var toolbarRotateButton: ImageButton? = null
    private var toolbarStatusChip: TextView? = null
    private var laserToolSlot: FrameLayout? = null
    private var laserToolIconButton: ImageButton? = null
    private var laserLengthPill: TextView? = null
    private var latestLaserLengthDp = 0
    private var settingsPanel: View? = null
    private var calculatorPanel: FloatingCalculatorView? = null
    private var calculatorMaximized = false
    private var calculatorRestoreWidth = 0
    private var calculatorRestoreX = 0f
    private var calculatorRestoreY = 0f
    private var calculatorRestoreScale = 1f
    private var selectedTool = AnnotationTool.LASER
    private var annotationVisible = true
    private var stylusIndicator = StylusIndicator.WAITING
    private var laserSettings = loadLaserSettings()
    private var penSettings = loadDrawingSettings("pen", DrawingSettings())
    private var highlighterSettings = loadDrawingSettings(
        "highlighter",
        DrawingSettings(color = 0xFFFFD54F.toInt(), width = 14f, opacity = 0.42f)
    )
    private var eraserSettings = loadEraserSettings()
    private var fastLaserColors = loadFastColors()
    private var dropperArmed = false
    private var dropperSampleRequestId = 0L
    private var isPlaying = true
    private var showFadeSlider = false
    private val playbackHandler = Handler(Looper.getMainLooper())
    private val toolbarGestureHandler = Handler(Looper.getMainLooper())
    private var pendingToolbarClose: Runnable? = null
    private val playbackPoll = object : Runnable {
        override fun run() {
            if (!toolbarExpanded || !videoDetected || !annotationFeatureEnabled) return
            syncPlaybackState()
            playbackHandler.postDelayed(this, PLAYBACK_POLL_MS)
        }
    }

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
        stylusView.onLaserLengthChanged = {
            latestLaserLengthDp = it.coerceAtLeast(0)
            updateLaserLengthButton()
        }
        stylusView.onAnnotationHistoryTrimmed = {
            Toast.makeText(
                context,
                "Oldest annotations were removed to keep drawing responsive",
                Toast.LENGTH_LONG
            ).show()
        }
        stylusView.onDropperSampleRequested = { x, y ->
            val toolAtTap = selectedTool
            sampleColor(x, y) { sampledColor ->
                applyToolColor(toolAtTap, sampledColor)
                refreshSettingsPanel()
            }
        }
        // Apply restored preferences before the first stylus event.
        updateStylus()
        overlay.visibility = View.GONE
    }

    fun setVideoDetected(detected: Boolean) {
        if (videoDetected == detected) return
        videoDetected = detected
        context.runOnUiThreadCompat {
            // In always-show mode, video detection must not remove the one
            // shared annotation control. Keep the existing reset behavior for
            // the original video-detected-only mode.
            if (!detected && !annotationAlwaysVisible) resetAnnotationUi()
            updateOverlayAvailability()
        }
    }

    fun setAnnotationFeatureEnabled(enabled: Boolean) {
        if (annotationFeatureEnabled == enabled) return
        annotationFeatureEnabled = enabled
        prefs.edit().putBoolean(PREF_ANNOTATION_ENABLED, enabled).apply()
        context.runOnUiThreadCompat {
            if (!enabled && !annotationAlwaysVisible) resetAnnotationUi()
            updateOverlayAvailability()
        }
    }

    fun setAnnotationAlwaysVisible(enabled: Boolean) {
        if (annotationAlwaysVisible == enabled) return
        annotationAlwaysVisible = enabled
        prefs.edit().putBoolean(PREF_ANNOTATION_ALWAYS_VISIBLE, enabled).apply()
        context.runOnUiThreadCompat {
            if (!enabled && !isAnnotationAvailable()) resetAnnotationUi()
            updateOverlayAvailability()
        }
    }

    fun dispose() {
        dropperSampleRequestId++
        playbackHandler.removeCallbacks(playbackPoll)
        cancelPendingToolbarTap()
        toolbarGestureHandler.removeCallbacksAndMessages(null)
        closeCalculatorPanel()
        root.removeView(overlay)
    }

    fun showGlobalOverlay() {
        if (externalHost == null) return
        context.runOnUiThreadCompat {
            annotationFeatureEnabled = true
            annotationAlwaysVisible = true
            updateOverlayAvailability()
        }
    }

    private fun createFloatingIcon() {
        val icon = ImageView(context).apply {
            contentDescription =
                if (annotationVisible) "Open annotation tools"
                else "Enable annotation tools"
            setImageResource(
                if (annotationVisible) R.drawable.annotation_pencil
                else R.drawable.ic_annotation_visibility_off
            )
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = FrameLayout.LayoutParams(
                if (annotationVisible) dp(82f) else dp(52f),
                if (annotationVisible) dp(82f) else dp(52f)
            ).apply {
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
                        if (annotationVisible) {
                            openToolbar()
                        } else {
                            setAnnotationVisible(true)
                            openToolbar()
                        }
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

    private fun updateOverlayAvailability() {
        if (!isAnnotationAvailable()) {
            // GONE removes the full-screen touch layer so stylus input follows
            // the same WebView path it used before annotation was added.
            stylusView.annotationEnabled = false
            stylusView.inkVisible = false
            externalHost?.setInputEnabled(false, Rect())
            externalHost?.setFloatingIconVisible(false, false) {}
            floatingIcon?.visibility = View.GONE
            overlay.visibility = View.GONE
            return
        }

        if (externalHost == null) {
            if (floatingIcon == null) createFloatingIcon()
        } else {
            floatingIcon?.visibility = View.GONE
            notifyExternalFloatingIcon()
        }
        overlay.visibility = View.VISIBLE
        if (externalHost == null) {
            floatingIcon?.visibility = if (toolbarExpanded) View.GONE else View.VISIBLE
            stylusView.annotationEnabled = annotationVisible
            stylusView.inkVisible = annotationVisible
        } else {
            stylusView.annotationEnabled = annotationVisible
            stylusView.inkVisible = annotationVisible
        }
        updateStylus()
        overlay.bringToFront()
        notifyExternalInputRegion()
        if (webView != null && toolbarExpanded && videoDetected && annotationFeatureEnabled) {
            playbackHandler.removeCallbacks(playbackPoll)
            playbackHandler.postDelayed(playbackPoll, PLAYBACK_POLL_MS)
        }
    }

    private fun isAnnotationAvailable(): Boolean =
        externalHost != null || annotationAlwaysVisible || (annotationFeatureEnabled && videoDetected)

    private fun resetAnnotationUi() {
        toolbarExpanded = false
        playbackHandler.removeCallbacks(playbackPoll)
        settingsPanel?.let { overlay.removeView(it) }
        settingsPanel = null
        closeCalculatorPanel()
        toolbar?.let { overlay.removeView(it) }
        toolbar = null
        eyeButton = null
        calculatorButton = null
        toolbarRotateButton = null
        toolbarStatusChip = null
        toolbarRotated = false
        floatingIcon?.visibility = View.GONE
        stylusView.annotationEnabled = false
        stylusView.inkVisible = false
        stylusView.dropperArmed = false
        stylusView.clearAnnotations()
        floatingIcon?.translationX = 0f
        floatingIcon?.translationY = 0f
        selectedTool = AnnotationTool.LASER
        annotationVisible = true
        updateFloatingIcon()
        dropperArmed = false
        stylusIndicator = StylusIndicator.WAITING
        showFadeSlider = false
        isPlaying = true
    }

    private fun openToolbar() {
        toolbarExpanded = true
        floatingIcon?.visibility = View.GONE
        notifyExternalFloatingIcon()
        if (toolbar == null) createToolbar()
        toolbar?.visibility = View.VISIBLE
        toolbar?.bringToFront()
        stylusView.annotationEnabled = isAnnotationAvailable() && annotationVisible
        stylusView.inkVisible = annotationVisible
        syncPlaybackState()
        if (webView != null) {
            playbackHandler.removeCallbacks(playbackPoll)
            playbackHandler.postDelayed(playbackPoll, PLAYBACK_POLL_MS)
        }
        notifyExternalInputRegion()
    }

    private fun closeToolbar() {
        toolbarExpanded = false
        playbackHandler.removeCallbacks(playbackPoll)
        dropperArmed = false
        stylusView.dropperArmed = false
        settingsPanel?.let { overlay.removeView(it) }
        settingsPanel = null
        closeCalculatorPanel()
        toolbar?.visibility = View.GONE
        floatingIcon?.visibility =
            if (isAnnotationAvailable()) View.VISIBLE else View.GONE
        cancelPendingToolbarTap()
        notifyExternalFloatingIcon()
        stylusView.annotationEnabled = isAnnotationAvailable() && annotationVisible
        stylusView.inkVisible = annotationVisible
        notifyExternalInputRegion()
        externalHost?.closeOverlay()
    }

    private fun createToolbar() {
        val row = DraggableToolbarLayout(context).apply {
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

        val laserIcon = toolButton(R.drawable.laser_pointer, "Laser pointer") {
            val wasSelected = selectedTool == AnnotationTool.LASER
            selectedTool = AnnotationTool.LASER
            updateStylus()
            toggleToolSettings(AnnotationTool.LASER, wasSelected)
            updateToolbarSelection()
        }
        laserToolIconButton = laserIcon
        val laserSlot = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(80f), dp(39f)).apply {
                marginStart = dp(1.5f)
                marginEnd = dp(1.5f)
            }
            addView(
                laserIcon,
                FrameLayout.LayoutParams(dp(39f), dp(39f), Gravity.CENTER)
            )
        }
        val laserLength = TextView(context).apply {
            textSize = 10f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(5f), 0, dp(5f), 0)
            background = rounded(Color.argb(46, 99, 230, 190), dp(16f), 0)
            layoutParams = FrameLayout.LayoutParams(
                dp(78f),
                dp(31f),
                Gravity.CENTER
            )
            visibility = View.GONE
            setOnClickListener { captureDetectedLaserLength() }
        }
        laserSlot.addView(laserLength)
        laserToolSlot = laserSlot
        laserLengthPill = laserLength
        row.addView(laserSlot)
        updateLaserLengthButton()
        row.addView(toolButton(R.drawable.annotation_pencil, "Pen") {
            val wasSelected = selectedTool == AnnotationTool.PEN
            selectedTool = AnnotationTool.PEN
            updateStylus()
            toggleToolSettings(AnnotationTool.PEN, wasSelected)
            updateToolbarSelection()
        })
        row.addView(toolButton(R.drawable.ic_annotation_highlight, "Highlighter") {
            val wasSelected = selectedTool == AnnotationTool.HIGHLIGHTER
            selectedTool = AnnotationTool.HIGHLIGHTER
            updateStylus()
            toggleToolSettings(AnnotationTool.HIGHLIGHTER, wasSelected)
            updateToolbarSelection()
        })
        row.addView(toolButton(R.drawable.ic_annotation_eraser, "Eraser") {
            val wasSelected = selectedTool == AnnotationTool.ERASER
            selectedTool = AnnotationTool.ERASER
            updateStylus()
            toggleToolSettings(AnnotationTool.ERASER, wasSelected)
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
        val calculator = toolButton(
            R.drawable.ic_quick_calculator,
            "Calculator"
        ) {
            toggleCalculatorPanel()
        }
        row.addView(calculator)
        val eye = toolButton(
            if (annotationVisible) R.drawable.ic_annotation_visibility
            else R.drawable.ic_annotation_visibility_off,
            "Toggle annotation visibility"
        ) {
            setAnnotationVisible(!annotationVisible)
        }
        row.addView(eye)
        val status = statusChip()
        row.addView(status)
        val rotateClose = toolButton(
            R.drawable.ic_annotation_rotate_close,
            "Close annotation tools"
        ) {
            handleRotateCloseTap()
        }
        row.addView(rotateClose)
        toolbar = row
        eyeButton = eye
        calculatorButton = calculator
        toolbarRotateButton = rotateClose
        toolbarStatusChip = status
        overlay.addView(row)
        updateToolbarSelection()
        updateEyeButton()
        updateCalculatorButtonState()
        applyToolbarOrientation()
        notifyExternalInputRegion()
        row.post { notifyExternalInputRegion() }
    }

    private fun handleRotateCloseTap() {
        if (pendingToolbarClose != null) {
            cancelPendingToolbarTap()
            toolbarRotated = !toolbarRotated
            applyToolbarOrientation()
            return
        }

        val close = Runnable {
            pendingToolbarClose = null
            closeToolbar()
        }
        pendingToolbarClose = close
        toolbarGestureHandler.postDelayed(
            close,
            ViewConfiguration.getDoubleTapTimeout().toLong()
        )
    }

    private fun cancelPendingToolbarTap() {
        pendingToolbarClose?.let { toolbarGestureHandler.removeCallbacks(it) }
        pendingToolbarClose = null
    }

    private fun applyToolbarOrientation() {
        val row = toolbar ?: return
        row.post {
            val axis = toolbarRotateButton
            if (axis == null || row.width <= 0 || row.height <= 0) {
                return@post
            }

            if (toolbarRotated) {
                // Keep the combined rotate/close button fixed as the pivot.
                row.pivotX = axis.left + axis.width / 2f
                row.pivotY = axis.top + axis.height / 2f
                row.rotation = 90f
                for (index in 0 until row.childCount) {
                    val child = row.getChildAt(index)
                    child.rotation = if (child is ImageButton) -90f else 0f
                }
            } else {
                row.rotation = 0f
                row.pivotX = row.width / 2f
                row.pivotY = row.height / 2f
                for (index in 0 until row.childCount) {
                    row.getChildAt(index).rotation = 0f
                }
            }
            row.requestLayout()
            notifyExternalInputRegion()
        }
    }

    /**
     * Return translation limits that keep the transformed toolbar within the
     * full overlay, rather than restricting it to the initial bottom strip.
     * This also accounts for the toolbar's off-center pivot in vertical mode.
     */
    private fun toolbarTranslationLimits(view: View): FloatArray {
        if (view.width <= 0 || view.height <= 0 || root.width <= 0 || root.height <= 0) {
            return floatArrayOf(
                Float.NEGATIVE_INFINITY,
                Float.POSITIVE_INFINITY,
                Float.NEGATIVE_INFINITY,
                Float.POSITIVE_INFINITY
            )
        }

        val angle = Math.toRadians(view.rotation.toDouble())
        val cosAngle = cos(angle)
        val sinAngle = sin(angle)
        val pivotX = view.pivotX
        val pivotY = view.pivotY
        val corners = arrayOf(
            floatArrayOf(0f, 0f),
            floatArrayOf(view.width.toFloat(), 0f),
            floatArrayOf(view.width.toFloat(), view.height.toFloat()),
            floatArrayOf(0f, view.height.toFloat())
        )
        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        corners.forEach { corner ->
            val dx = corner[0] - pivotX
            val dy = corner[1] - pivotY
            val rotatedX = (view.left + pivotX + dx * cosAngle - dy * sinAngle).toFloat()
            val rotatedY = (view.top + pivotY + dx * sinAngle + dy * cosAngle).toFloat()
            minX = minX.coerceAtMost(rotatedX)
            maxX = maxX.coerceAtLeast(rotatedX)
            minY = minY.coerceAtMost(rotatedY)
            maxY = maxY.coerceAtLeast(rotatedY)
        }

        val minTranslationX = -minX
        val maxTranslationX = root.width - maxX
        val minTranslationY = -minY
        val maxTranslationY = root.height - maxY
        return floatArrayOf(
            minTranslationX.coerceAtMost(maxTranslationX),
            maxTranslationX.coerceAtLeast(minTranslationX),
            minTranslationY.coerceAtMost(maxTranslationY),
            maxTranslationY.coerceAtLeast(minTranslationY)
        )
    }

    /**
     * Keep child buttons clickable while allowing a drag that starts anywhere
     * in the toolbar to move the complete row, matching the reference surface
     * gesture behavior.
     */
    private inner class DraggableToolbarLayout(context: Context) : LinearLayout(context) {
        private var downRawX = 0f
        private var downRawY = 0f
        private var startX = 0f
        private var startY = 0f
        private var dragging = false

        override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = translationX
                    startY = translationY
                    dragging = false
                    return false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!dragging && (dx * dx + dy * dy) > dp(6f).toFloat().let { it * it }) {
                        dragging = true
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragging = false
            }
            return false
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = translationX
                    startY = translationY
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val limits = toolbarTranslationLimits(this)
                    translationX = (startX + event.rawX - downRawX).coerceIn(
                        limits[0],
                        limits[1]
                    )
                    translationY = (startY + event.rawY - downRawY).coerceIn(
                        limits[2],
                        limits[3]
                    )
                    notifyExternalInputRegion()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    return true
                }
            }
            return true
        }
    }

    private fun toolButton(icon: Int, description: String, action: () -> Unit): ImageButton {
        return ImageButton(context).apply {
            contentDescription = description
            if (description == "Pause or resume video") tag = PLAY_TAG
            setImageResource(icon)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            val iconSize = when (description) {
                "Laser pointer" -> 32f
                "Pen" -> 29f
                "Highlighter" -> 22f
                "Eraser" -> 21f
                "Pause or resume video", "Take screenshot", "Clear annotations" -> 21f
                "Undo annotation", "Redo annotation" -> 20f
                "Toggle annotation visibility" -> 21f
                "Calculator" -> 25f
                "Close annotation tools" -> 24f
                else -> 21f
            }
            val buttonSize = if (description == "Close annotation tools") 34f else 39f
            val inset = ((buttonSize - iconSize) / 2f).coerceAtLeast(0f)
            setPadding(dp(inset), dp(inset), dp(inset), dp(inset))
            background = rounded(Color.TRANSPARENT, dp(12f), 0)
            if (description == "Highlighter") {
                setColorFilter(Color.rgb(255, 213, 79))
            }
            layoutParams = LinearLayout.LayoutParams(dp(buttonSize), dp(buttonSize)).apply {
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
        toolbarStatusChip?.let { setStatusText(it) }
    }

    private fun setStatusText(view: TextView) {
        val active = stylusIndicator != StylusIndicator.WAITING
        view.text = when (stylusIndicator) {
            StylusIndicator.DETECTED -> "Detected"
            StylusIndicator.HOVERING -> "Hovering"
            StylusIndicator.WAITING -> "Waiting"
        }
        val dot = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(
                if (stylusIndicator == StylusIndicator.DETECTED) {
                    Color.rgb(99, 230, 190)
                } else {
                    Color.rgb(255, 200, 87)
                }
            )
            setBounds(0, 0, dp(6f), dp(6f))
        }
        view.setCompoundDrawables(dot, null, null, null)
        view.compoundDrawablePadding = dp(5f)
        view.background = rounded(
            if (active) Color.argb(33, 99, 230, 190) else Color.argb(20, 255, 255, 255),
            dp(12f),
            0
        )
        view.setTextColor(Color.WHITE.withAlpha(0.78f))
    }

    private fun updateToolbarSelection() {
        toolbar?.let { row ->
            val selectedColor = Color.argb(66, 255, 82, 100)
            for (index in 0 until minOf(4, row.childCount)) {
                val child = row.getChildAt(index)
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

    private fun updateLaserLengthButton() {
        val detectingGlowLength = laserSettings.lengthDetectionEnabled &&
            laserSettings.tail &&
            !laserSettings.dashedLine
        laserToolIconButton?.visibility = if (detectingGlowLength) View.GONE else View.VISIBLE
        laserLengthPill?.let { pill ->
            pill.visibility = if (detectingGlowLength) View.VISIBLE else View.GONE
            if (detectingGlowLength) {
                pill.text = String.format(Locale.US, "%,d dp", latestLaserLengthDp)
                pill.contentDescription =
                    "Detected laser length $latestLaserLengthDp dp. Tap to set the Fix length start."
            }
        }
        laserToolSlot?.contentDescription =
            if (detectingGlowLength) "Laser length detector" else "Laser pointer"
    }

    private fun captureDetectedLaserLength() {
        if (latestLaserLengthDp <= 0) {
            Toast.makeText(context, "Draw a laser trail first to detect its length", Toast.LENGTH_SHORT).show()
            return
        }
        val start = latestLaserLengthDp.coerceIn(1, MAX_FIXED_LENGTH_START_DP)
        val end = start + FIXED_LENGTH_RANGE_OFFSET_DP
        laserSettings = laserSettings.copy(
            fixedLengthEnabled = true,
            fixedLengthStartDp = start,
            fixedLengthEndDp = end,
            fixedLengthDp = start
        )
        saveLaserSettings()
        selectedTool = AnnotationTool.LASER
        updateStylus()
        updateToolbarSelection()
        showSettingsPanel(AnnotationTool.LASER)
    }

    private fun updateEyeButton() {
        eyeButton?.let {
            it.setImageResource(
                if (annotationVisible) {
                    R.drawable.ic_annotation_visibility
                } else {
                    R.drawable.ic_annotation_visibility_off
                }
            )
            it.contentDescription =
                if (annotationVisible) "Hide annotation and use the app"
                else "Show annotation tools on the screen"
            it.background = rounded(
                if (annotationVisible) Color.argb(25, 99, 230, 190)
                else Color.argb(51, 255, 200, 87),
                dp(12f),
                0
            )
        }
    }

    private fun updateCalculatorButtonState() {
        calculatorButton?.let { button ->
            val visible = calculatorPanel != null
            button.setImageResource(R.drawable.ic_quick_calculator)
            button.contentDescription = if (visible) {
                "Hide calculator"
            } else {
                "Open calculator"
            }
            button.background = rounded(
                if (visible) Color.argb(74, 99, 230, 190) else Color.TRANSPARENT,
                dp(12f),
                if (visible) dp(1f) else 0,
                if (visible) Color.rgb(99, 230, 190) else Color.TRANSPARENT
            )
        }
    }

    private fun toggleCalculatorPanel() {
        if (calculatorPanel == null) {
            openCalculatorPanel()
        } else {
            closeCalculatorPanel()
        }
    }

    /**
     * Opens the existing calculator surface directly from the annotation
     * toolbar. This deliberately does not use the separate launcher service:
     * the shared annotation window can then route both finger and stylus
     * events to the calculator while it is visible.
     */
    private fun openCalculatorPanel() {
        if (calculatorPanel != null) return

        val availableWidth = overlay.width.takeIf { it > 0 }
            ?: context.resources.displayMetrics.widthPixels
        val width = (availableWidth - dp(24f))
            .coerceAtLeast(dp(320f))
            .coerceAtMost(dp(560f))
        val calculator = FloatingCalculatorView(
            context = context,
            onClose = { closeCalculatorPanel() },
            onMinimize = { closeCalculatorPanel() },
            onMaximize = { toggleCalculatorMaximize() },
            onDrag = { dx, dy -> moveCalculator(dx, dy) },
            onResize = { dx, dy -> resizeCalculator(dx, dy) }
        )
        val params = FrameLayout.LayoutParams(
            width,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ).apply {
            topMargin = dp(26f)
        }
        overlay.addView(calculator, params)
        calculatorPanel = calculator
        calculatorMaximized = false
        calculator.pivotX = 0f
        calculator.pivotY = 0f
        calculator.bringToFront()
        updateCalculatorButtonState()
        notifyExternalInputRegion()

        // Keep the last calculator size used by the existing floating panel.
        calculator.post {
            val scale = context.getSharedPreferences(
                MainActivity.PREFS_NAME,
                Context.MODE_PRIVATE
            ).getFloat(MainActivity.PREF_FLOATING_CALCULATOR_SCALE, 1f)
                .takeIf { it.isFinite() && it > 0f }
                ?: 1f
            calculator.scaleX = scale
            calculator.scaleY = scale
            calculatorRestoreScale = scale
        }
    }

    private fun moveCalculator(dx: Float, dy: Float) {
        val calculator = calculatorPanel ?: return
        calculator.translationX += dx
        calculator.translationY += dy
    }

    private fun resizeCalculator(dx: Float, dy: Float) {
        val calculator = calculatorPanel ?: return
        if (calculator.width <= 0 || overlay.width <= 0) return
        calculator.pivotX = 0f
        calculator.pivotY = 0f
        val delta = ((dx + dy) / 2f) / calculator.width.toFloat()
        val scale = (calculator.scaleX + delta).coerceAtLeast(0.05f)
        calculator.scaleX = scale
        calculator.scaleY = scale
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putFloat(MainActivity.PREF_FLOATING_CALCULATOR_SCALE, scale)
            .apply()
    }

    private fun toggleCalculatorMaximize() {
        val calculator = calculatorPanel ?: return
        if (!calculatorMaximized) {
            calculatorRestoreWidth = calculator.layoutParams.width
            calculatorRestoreX = calculator.translationX
            calculatorRestoreY = calculator.translationY
            calculatorRestoreScale = calculator.scaleX
            calculator.layoutParams = calculator.layoutParams.apply {
                width = (overlay.width - dp(16f)).coerceAtLeast(dp(320f))
            }
            calculator.translationX = 0f
            calculator.translationY = 0f
            calculator.scaleX = 1f
            calculator.scaleY = 1f
            calculator.requestLayout()
            calculatorMaximized = true
        } else {
            calculator.layoutParams = calculator.layoutParams.apply {
                width = calculatorRestoreWidth
            }
            calculator.translationX = calculatorRestoreX
            calculator.translationY = calculatorRestoreY
            calculator.scaleX = calculatorRestoreScale
            calculator.scaleY = calculatorRestoreScale
            calculator.requestLayout()
            calculatorMaximized = false
        }
    }

    private fun closeCalculatorPanel() {
        calculatorPanel?.let { overlay.removeView(it) }
        calculatorPanel = null
        calculatorMaximized = false
        updateCalculatorButtonState()
        toolbar?.bringToFront()
        notifyExternalInputRegion()
    }

    private fun notifyExternalFloatingIcon() {
        val host = externalHost ?: return
        host.setFloatingIconVisible(
            visible = isAnnotationAvailable() && !toolbarExpanded,
            disabled = !annotationVisible
        ) {
            if (!annotationVisible) setAnnotationVisible(true)
            openToolbar()
        }
    }

    private fun setAnnotationVisible(visible: Boolean) {
        annotationVisible = visible
        if (!visible) {
            closeSettingsPanel()
            dropperArmed = false
            stylusView.dropperArmed = false
            // The disabled state is represented by the floating eye icon, not
            // by an untouchable full-screen layer. This keeps the icon usable.
            if (toolbarExpanded) closeToolbar()
        }
        stylusView.annotationEnabled = isAnnotationAvailable() && visible
        stylusView.inkVisible = visible
        updateEyeButton()
        updateFloatingIcon()
        if (externalHost != null) notifyExternalFloatingIcon()
        notifyExternalInputRegion()
    }

    private fun updateFloatingIcon() {
        floatingIcon?.let {
            it.setImageResource(
                if (annotationVisible) {
                    R.drawable.annotation_pencil
                } else {
                    R.drawable.annotation_visibility_off_transparent
                }
            )
            it.contentDescription =
                if (annotationVisible) "Open annotation tools"
                else "Enable annotation tools"
            val size = if (annotationVisible) dp(82f) else dp(52f)
            it.layoutParams = FrameLayout.LayoutParams(size, size).apply {
                leftMargin = dp(26f)
                topMargin = dp(180f)
            }
            it.requestLayout()
        }
    }

    private fun notifyExternalInputRegion() {
        val host = externalHost ?: return
        val bar = toolbar
        if (!toolbarExpanded) {
            host.setInputEnabled(annotationVisible, Rect())
            return
        }
        if (bar == null) {
            host.setInputEnabled(false, Rect())
            return
        }
        if (root.width <= 0 || root.height <= 0 || !bar.isLaidOut) {
            root.post { notifyExternalInputRegion() }
            return
        }
        val bounds = Rect()
        val rootLocation = IntArray(2)
        root.getLocationOnScreen(rootLocation)
        bar.getGlobalVisibleRect(bounds)
        bounds.offset(-rootLocation[0], -rootLocation[1])
        host.setInputEnabled(annotationVisible, bounds)
    }

    private fun toggleToolSettings(tool: AnnotationTool, wasSelected: Boolean) {
        val panelWasOpen = settingsPanel != null
        closeSettingsPanel()
        if (wasSelected && !panelWasOpen) showSettingsPanel(tool)
    }

    private fun showSettingsPanel(tool: AnnotationTool) {
        closeSettingsPanel()
        val panel = when (tool) {
            AnnotationTool.LASER -> buildLaserPanel()
            AnnotationTool.PEN, AnnotationTool.HIGHLIGHTER -> buildDrawingPanel(tool)
            AnnotationTool.ERASER -> buildEraserPanel()
        }
        val scrollablePanel = SafeScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            isFillViewport = false
            clipToPadding = false
            setBackgroundColor(Color.TRANSPARENT)
            addView(
                panel,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        settingsPanel = scrollablePanel
        val availableHeight = (root.height - dp(190f)).coerceAtLeast(dp(150f))
        overlay.addView(
            scrollablePanel,
            FrameLayout.LayoutParams(
                minOf(dp(390f), context.resources.displayMetrics.widthPixels - dp(16f)),
                minOf(dp(540f), availableHeight),
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply { bottomMargin = dp(142f) }
        )
        // The reference composes the popover before the toolbar, keeping the
        // toolbar above it when their shadows overlap.
        scrollablePanel.bringToFront()
        toolbar?.bringToFront()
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
            selectedTool == AnnotationTool.ERASER && settingsPanel != null -> AnnotationTool.ERASER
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
        fastLaserColors.forEachIndexed { index, color ->
            fastRow.addView(colorChip(color, color == laserSettings.color) {
                laserSettings = laserSettings.copy(color = color)
                saveLaserSettings()
                refreshSettingsPanel()
            }.also { chip ->
                chip.setOnDoubleTapAction {
                    fastLaserColors = fastLaserColors.filterIndexed { colorIndex, _ ->
                        colorIndex != index
                    }
                    saveFastColors()
                    refreshSettingsPanel()
                }
            })
        }
        if (fastLaserColors.size < 8) {
            fastRow.addView(textButton("", "Save fast color", action = {
                fastLaserColors = (fastLaserColors + laserSettings.color).take(8)
                saveFastColors()
                refreshSettingsPanel()
            }, icon = R.drawable.ic_annotation_add))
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

        panel.addView(colorControls(laserSettings.color) { color ->
            laserSettings = laserSettings.copy(color = color)
            saveLaserSettings()
            refreshSettingsPanel()
        })

        panel.addView(label("Size"))
        val sizeValue = panel.findViewWithTag<TextView>("annotation_laser_value")
        panel.addView(slider(
            4f, 34f, laserSettings.size,
            Color.rgb(255, 82, 100)
        ) {
            laserSettings = laserSettings.copy(size = it)
            saveLaserSettings()
            stylusView.laserSettings = laserSettings
            sizeValue?.text = "${laserSettings.size.roundToInt()} px"
        })

        panel.addView(label("Opacity"))
        val opacityValue = TextView(context).apply {
            text = "${(laserSettings.opacity * 100).roundToInt()}%"
            textSize = 10f
            setTextColor(Color.WHITE.withAlpha(0.55f))
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        panel.addView(opacityValue)
        panel.addView(slider(0.1f, 1f, laserSettings.opacity, Color.rgb(255, 82, 100)) {
            laserSettings = laserSettings.copy(opacity = it)
            saveLaserSettings()
            opacityValue.text = "${(laserSettings.opacity * 100).roundToInt()}%"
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
            laserSettings = laserSettings.copy(
                tail = false,
                dashedLine = false,
                mode = LaserMode.DOT
            )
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
        panel.addView(togglePill("Dashed line · no glow", laserSettings.dashedLine) {
            laserSettings = laserSettings.copy(
                dashedLine = !laserSettings.dashedLine,
                tail = true,
                mode = LaserMode.TRAIL
            )
            saveLaserSettings()
            refreshSettingsPanel()
        })
        if (laserSettings.tail && !laserSettings.dashedLine) {
            panel.addView(togglePill("Length Detect", laserSettings.lengthDetectionEnabled) {
                laserSettings = laserSettings.copy(
                    lengthDetectionEnabled = !laserSettings.lengthDetectionEnabled
                )
                saveLaserSettings()
                updateLaserLengthButton()
                refreshSettingsPanel()
            })
            panel.addView(togglePill("Fix length", laserSettings.fixedLengthEnabled) {
                laserSettings = laserSettings.copy(
                    fixedLengthEnabled = !laserSettings.fixedLengthEnabled
                )
                saveLaserSettings()
                refreshSettingsPanel()
            })
            if (laserSettings.fixedLengthEnabled) {
                panel.addView(description("Slider range values are in dp."))
                val boundsRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                boundsRow.addView(TextView(context).apply {
                    text = "Start"
                    textSize = 10f
                    setTextColor(Color.WHITE.withAlpha(0.58f))
                })
                val startInput = lengthBoundInput(
                    laserSettings.fixedLengthStartDp,
                    "Slider start length in dp"
                )
                boundsRow.addView(startInput)
                boundsRow.addView(TextView(context).apply {
                    text = "End"
                    textSize = 10f
                    setTextColor(Color.WHITE.withAlpha(0.58f))
                })
                val endInput = lengthBoundInput(
                    laserSettings.fixedLengthEndDp,
                    "Slider end length in dp"
                )
                boundsRow.addView(endInput)
                val saveBounds = {
                    val requestedStart = startInput.text.toString().toIntOrNull()
                        ?: laserSettings.fixedLengthStartDp
                    val requestedEnd = endInput.text.toString().toIntOrNull()
                        ?: laserSettings.fixedLengthEndDp
                    val safeStart = requestedStart.coerceIn(1, MAX_FIXED_LENGTH_START_DP)
                    val safeEnd = requestedEnd.coerceIn(safeStart, Int.MAX_VALUE)
                    val rangeSteps = (safeEnd - safeStart) / FIXED_LENGTH_STEP_DP
                    val selectedStep = (
                        (
                            laserSettings.fixedLengthDp.toLong() - safeStart +
                                FIXED_LENGTH_STEP_DP / 2
                            ) / FIXED_LENGTH_STEP_DP
                        ).coerceIn(0L, rangeSteps.toLong()).toInt()
                    laserSettings = laserSettings.copy(
                        fixedLengthStartDp = safeStart,
                        fixedLengthEndDp = safeEnd,
                        fixedLengthDp = safeStart + selectedStep * FIXED_LENGTH_STEP_DP
                    )
                    saveLaserSettings()
                    refreshSettingsPanel()
                }
                boundsRow.addView(textButton(
                    "Set",
                    "Save the fixed-length slider start and end",
                    action = saveBounds
                ))
                panel.addView(boundsRow)

                val lengthRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                lengthRow.addView(TextView(context).apply {
                    text = "Length"
                    textSize = 11f
                    setTextColor(Color.WHITE.withAlpha(0.58f))
                    layoutParams = LinearLayout.LayoutParams(dp(48f), ViewGroup.LayoutParams.WRAP_CONTENT)
                })
                val lengthValue = TextView(context).apply {
                    text = "${laserSettings.fixedLengthDp} dp"
                    textSize = 11f
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(dp(48f), ViewGroup.LayoutParams.WRAP_CONTENT)
                }
                val sliderStart = laserSettings.fixedLengthStartDp
                    .coerceIn(1, MAX_FIXED_LENGTH_START_DP)
                val sliderEnd = laserSettings.fixedLengthEndDp
                    .coerceIn(sliderStart, Int.MAX_VALUE)
                val sliderSteps =
                    ((sliderEnd - sliderStart) / FIXED_LENGTH_STEP_DP).coerceAtLeast(0)
                lengthRow.addView(SeekBar(context).apply {
                    max = sliderSteps
                    progress = (
                        (
                            laserSettings.fixedLengthDp.toLong() - sliderStart +
                                FIXED_LENGTH_STEP_DP / 2
                            ) / FIXED_LENGTH_STEP_DP
                        ).coerceIn(0L, sliderSteps.toLong()).toInt()
                    val tint = Color.rgb(255, 82, 100)
                    progressTintList = android.content.res.ColorStateList.valueOf(tint)
                    thumbTintList = android.content.res.ColorStateList.valueOf(tint)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                            if (!fromUser) return
                            val selectedLength =
                                sliderStart +
                                    progress.coerceIn(0, sliderSteps) * FIXED_LENGTH_STEP_DP
                            laserSettings = laserSettings.copy(fixedLengthDp = selectedLength)
                            saveLaserSettings()
                            lengthValue.text = "$selectedLength dp"
                        }

                        override fun onStartTrackingTouch(bar: SeekBar?) = Unit
                        override fun onStopTrackingTouch(bar: SeekBar?) = Unit
                    })
                })
                lengthRow.addView(lengthValue)
                panel.addView(lengthRow)
                panel.addView(description(
                    "Length Detect shows the live trail length in the toolbar. Tap it to set Start to that length and End to 25,000 dp above it. The slider moves in 50 dp steps."
                ))
            }
        }
        if (showFadeSlider) {
            val fadeRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            fadeRow.addView(TextView(context).apply {
                text = "Fade"
                textSize = 11f
                setTextColor(Color.WHITE.withAlpha(0.58f))
                layoutParams = LinearLayout.LayoutParams(dp(42f), ViewGroup.LayoutParams.WRAP_CONTENT)
            })
            val fadeValue = TextView(context).apply {
                text = formatFade(laserSettings.fadeDelayMs)
                textSize = 11f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(35f), ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            fadeRow.addView(slider(
                250f, 5_000f, laserSettings.fadeDelayMs.toFloat(), Color.rgb(255, 82, 100)
            ) {
                laserSettings = laserSettings.copy(fadeDelayMs = it.roundToInt().toLong())
                saveLaserSettings()
                stylusView.laserSettings = laserSettings
                fadeValue.text = formatFade(laserSettings.fadeDelayMs)
                fadePill.text = "${formatFade(laserSettings.fadeDelayMs)} fade"
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            fadeRow.addView(fadeValue)
            panel.addView(fadeRow)
        }
        panel.addView(description(
            "No tail keeps up to 300 recent samples while drawing, then clears on lift. Glow Tail keeps the full active stroke unless Fix length is on. Glow trails fade after the selected idle delay and keep at most 12 trails."
        ))
        return panel
    }

    private fun colorControls(color: Int, onColorSelected: (Int) -> Unit): View {
        val controls = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8f); bottomMargin = dp(6f) }
        }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val dropperButton = textButton(
            if (dropperArmed) "Dropper on" else "Dropper",
            "Turn the color dropper on or off",
            action = {
                dropperArmed = !dropperArmed
                stylusView.dropperArmed = dropperArmed
                refreshSettingsPanel()
            },
            icon = R.drawable.ic_annotation_colorize
        ).apply {
            if (dropperArmed) {
                setTextColor(Color.rgb(99, 230, 190))
                background = rounded(Color.argb(51, 99, 230, 190), dp(10f), 0)
                compoundDrawables.firstOrNull()?.setTint(Color.rgb(99, 230, 190))
            }
        }
        row.addView(dropperButton)

        val current = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(9f), dp(4f), dp(4f), dp(4f))
            background = rounded(Color.argb(20, 255, 255, 255), dp(14f), 1)
            layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f
            ).apply { marginStart = dp(6f) }
        }
        current.addView(View(context).apply {
            contentDescription = "Selected color"
            background = rounded(color, dp(11f), 1, Color.WHITE.withAlpha(0.45f))
            layoutParams = LinearLayout.LayoutParams(dp(21f), dp(21f))
        })
        current.addView(TextView(context).apply {
            text = "Current color\n${annotationColorToHex(color)}"
            textSize = 10.5f
            setTextColor(Color.WHITE)
            setPadding(dp(7f), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f
            )
        })
        current.addView(textButton("", "Paste HEX color", action = {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val value = clipboard.primaryClip
                ?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)
                ?.coerceToText(context)
                ?.toString()
            val pastedColor = parseHexColor(value)
            if (pastedColor == null) {
                Toast.makeText(context, "Clipboard doesn't contain a HEX color", Toast.LENGTH_SHORT).show()
            } else {
                onColorSelected(pastedColor)
            }
        }, icon = R.drawable.ic_annotation_content_paste))
        row.addView(current)
        controls.addView(row)

        controls.addView(textButton(
            "Custom color",
            "Open the full RGB color picker",
            action = { showCustomColorDialog(color, onColorSelected) },
            icon = R.drawable.ic_annotation_tune
        ).apply {
            textSize = 11f
            setTextColor(Color.WHITE)
            background = rounded(Color.argb(42, 124, 111, 247), dp(10f), 1, Color.argb(85, 168, 156, 248))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(7f) }
        })
        controls.addView(description(
            if (dropperArmed) {
                "Dropper stays on. Tap the video with your stylus to sample; turn it off before drawing."
            } else {
                "Turn on Dropper and tap the video with your stylus to sample a color."
            }
        ))
        return controls
    }

    private fun showCustomColorDialog(initialColor: Int, onColorSelected: (Int) -> Unit) {
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(18f), dp(18f), dp(10f))
            background = rounded(Color.rgb(21, 25, 34), dp(22f), 1, Color.argb(60, 255, 255, 255))
        }
        content.addView(TextView(context).apply {
            text = "Create a custom color"
            textSize = 17f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        })
        content.addView(TextView(context).apply {
            text = "Choose any 24-bit RGB color, or enter its HEX value."
            textSize = 11f
            setTextColor(Color.WHITE.withAlpha(0.58f))
            setPadding(0, dp(3f), 0, dp(14f))
        })

        val swatch = View(context)
        val hexOutput = TextView(context)
        val rgbOutput = TextView(context)
        val hexInput = android.widget.EditText(context).apply {
            hint = "#RRGGBB"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            setTextColor(Color.WHITE)
            setHintTextColor(Color.WHITE.withAlpha(0.4f))
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = rounded(Color.rgb(13, 16, 23), dp(11f), 1, Color.argb(70, 255, 255, 255))
        }
        val sliders = mutableListOf<SeekBar>()
        val channelValues = mutableListOf<TextView>()
        var syncingInputs = false

        fun colorFromSliders(): Int = Color.rgb(
            sliders.getOrNull(0)?.progress ?: Color.red(initialColor),
            sliders.getOrNull(1)?.progress ?: Color.green(initialColor),
            sliders.getOrNull(2)?.progress ?: Color.blue(initialColor)
        )

        fun renderPreview(color: Int, syncInputs: Boolean) {
            swatch.background = rounded(color, dp(17f), 1, Color.WHITE.withAlpha(0.45f))
            hexOutput.text = annotationColorToHex(color)
            rgbOutput.text = "R ${Color.red(color)}   G ${Color.green(color)}   B ${Color.blue(color)}"
            listOf(Color.red(color), Color.green(color), Color.blue(color)).forEachIndexed { index, value ->
                channelValues.getOrNull(index)?.text = value.toString()
            }
            if (syncInputs) {
                syncingInputs = true
                if (sliders.size == 3) {
                    sliders[0].progress = Color.red(color)
                    sliders[1].progress = Color.green(color)
                    sliders[2].progress = Color.blue(color)
                }
                val hex = annotationColorToHex(color)
                if (hexInput.text.toString() != hex) {
                    hexInput.setText(hex)
                    hexInput.setSelection(hexInput.text.length)
                }
                syncingInputs = false
            }
        }

        val previewRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(11f), dp(10f), dp(11f), dp(10f))
            background = rounded(Color.argb(30, 255, 255, 255), dp(16f), 1, Color.argb(35, 255, 255, 255))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12f) }
        }
        swatch.layoutParams = LinearLayout.LayoutParams(dp(58f), dp(58f))
        previewRow.addView(swatch)
        previewRow.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f
            )
            addView(TextView(context).apply {
                text = "LIVE PREVIEW"
                textSize = 9f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE.withAlpha(0.48f))
            })
            hexOutput.textSize = 19f
            hexOutput.typeface = android.graphics.Typeface.MONOSPACE
            hexOutput.setTextColor(Color.WHITE)
            addView(hexOutput)
            rgbOutput.textSize = 10f
            rgbOutput.setTextColor(Color.WHITE.withAlpha(0.64f))
            addView(rgbOutput)
        })
        content.addView(previewRow)

        content.addView(TextView(context).apply {
            text = "HEX"
            textSize = 10f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE.withAlpha(0.68f))
            setPadding(0, 0, 0, dp(5f))
        })
        content.addView(hexInput)

        val channels = listOf(
            Triple("Red", Color.rgb(255, 87, 87), Color.red(initialColor)),
            Triple("Green", Color.rgb(66, 211, 142), Color.green(initialColor)),
            Triple("Blue", Color.rgb(91, 157, 255), Color.blue(initialColor))
        )
        channels.forEachIndexed { index, (name, tint, initialValue) ->
            val channelRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(7f) }
            }
            channelRow.addView(TextView(context).apply {
                text = name
                textSize = 11f
                setTextColor(Color.WHITE.withAlpha(0.7f))
                layoutParams = LinearLayout.LayoutParams(dp(48f), ViewGroup.LayoutParams.WRAP_CONTENT)
            })
            val seekBar = SeekBar(context).apply {
                max = 255
                progress = initialValue
                progressTintList = android.content.res.ColorStateList.valueOf(tint)
                thumbTintList = android.content.res.ColorStateList.valueOf(tint)
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    1f
                )
            }
            sliders += seekBar
            val channelValue = TextView(context).apply {
                text = initialValue.toString()
                textSize = 10f
                typeface = android.graphics.Typeface.MONOSPACE
                setTextColor(Color.WHITE)
                gravity = Gravity.END
                layoutParams = LinearLayout.LayoutParams(dp(34f), ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            channelValues += channelValue
            seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser && !syncingInputs) renderPreview(colorFromSliders(), syncInputs = true)
                }
                override fun onStartTrackingTouch(bar: SeekBar?) = Unit
                override fun onStopTrackingTouch(bar: SeekBar?) = Unit
            })
            channelRow.addView(seekBar)
            channelRow.addView(channelValue)
            content.addView(channelRow)
        }
        hexInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(text: android.text.Editable?) {
                if (syncingInputs) return
                val parsed = parseHexColor(text?.toString()) ?: return
                renderPreview(
                    Color.rgb(Color.red(parsed), Color.green(parsed), Color.blue(parsed)),
                    syncInputs = true
                )
            }
        })
        renderPreview(
            Color.rgb(Color.red(initialColor), Color.green(initialColor), Color.blue(initialColor)),
            syncInputs = true
        )

        val dialog = AlertDialog.Builder(context)
            .setView(content)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Apply", null)
            .create()
        dialog.show()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.window?.setLayout(
            context.resources.displayMetrics.widthPixels.times(0.9f).roundToInt().coerceAtMost(dp(480f)),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).apply {
            setTextColor(Color.rgb(168, 156, 248))
            setOnClickListener {
                val parsed = parseHexColor(hexInput.text.toString())
                if (parsed == null) {
                    hexInput.error = "Enter a valid #RRGGBB color"
                } else {
                    onColorSelected(Color.rgb(Color.red(parsed), Color.green(parsed), Color.blue(parsed)))
                    dialog.dismiss()
                }
            }
        }
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Color.WHITE.withAlpha(0.68f))
    }

    private fun buildDrawingPanel(tool: AnnotationTool): View {
        val isPen = tool == AnnotationTool.PEN
        val panel = panelBase()
        val headerValue = addHeader(
            panel,
            if (isPen) R.drawable.ic_annotation_brush else R.drawable.ic_annotation_highlight,
            if (isPen) "Pen style" else "Highlighter style",
            "${(if (isPen) penSettings.width else highlighterSettings.width).roundToInt()} px  " +
                "${((if (isPen) penSettings.opacity else highlighterSettings.opacity) * 100).roundToInt()}%"
        )
        val settings = if (isPen) penSettings else highlighterSettings
        panel.addView(colorControls(settings.color) { color ->
            updateDrawing(tool, currentDrawing(tool).copy(color = color))
            refreshSettingsPanel()
        })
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
            headerValue.text = drawingHeaderValue(currentDrawing(tool))
        })
        panel.addView(label("Opacity"))
        panel.addView(slider(0.1f, 1f, settings.opacity, Color.rgb(99, 230, 190)) {
            updateDrawing(tool, currentDrawing(tool).copy(opacity = it))
            headerValue.text = drawingHeaderValue(currentDrawing(tool))
        })
        val shapeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8f), 0, 0)
        }
        shapeRow.addView(TextView(context).apply {
            text = "Shape"
            textSize = 11f
            setTextColor(Color.WHITE.withAlpha(0.72f))
            layoutParams = LinearLayout.LayoutParams(dp(46f), ViewGroup.LayoutParams.WRAP_CONTENT)
        })
        val shapeScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                0,
                dp(34f),
                1f
            )
        }
        val shapeChoices = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        listOf(
            DrawingShape.LINE to "—",
            DrawingShape.RECTANGLE to "□",
            DrawingShape.CIRCLE to "○",
            DrawingShape.ARROW to "➜",
            DrawingShape.TRIANGLE to "△",
            DrawingShape.STAR to "★"
        ).forEach { (shape, symbol) ->
            shapeChoices.addView(
                togglePill(symbol, settings.shape == shape) {
                    val current = currentDrawing(tool)
                    updateDrawing(
                        tool,
                        current.copy(
                            shape = if (current.shape == shape) {
                                DrawingShape.FREEHAND
                            } else {
                                shape
                            }
                        )
                    )
                    closeSettingsPanel()
                }.apply {
                    textSize = 16f
                    minWidth = dp(34f)
                    contentDescription = when (shape) {
                        DrawingShape.LINE -> "Line shape"
                        DrawingShape.RECTANGLE -> "Rectangle shape"
                        DrawingShape.CIRCLE -> "Circle shape"
                        DrawingShape.ARROW -> "Arrow shape"
                        DrawingShape.TRIANGLE -> "Triangle shape"
                        DrawingShape.STAR -> "Star shape"
                        DrawingShape.FREEHAND -> "Freehand"
                    }
                }
            )
        }
        shapeScroll.addView(shapeChoices)
        shapeRow.addView(shapeScroll)
        panel.addView(shapeRow)
        panel.addView(description("Tap a shape to draw it repeatedly. Tap the selected shape again for freehand mode."))
        return panel
    }

    private fun buildEraserPanel(): View {
        val panel = panelBase()
        val sizeValue = addHeader(
            panel,
            R.drawable.ic_annotation_eraser,
            "Eraser",
            "${eraserSettings.size.roundToInt()} px"
        )
        panel.addView(label("Erase mode"))
        val modeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4f), 0, 0)
        }
        modeRow.addView(togglePill("Stroke", eraserSettings.mode == EraserMode.STROKE) {
            updateEraser(eraserSettings.copy(mode = EraserMode.STROKE))
            refreshSettingsPanel()
        })
        modeRow.addView(togglePill("Partial", eraserSettings.mode == EraserMode.PARTIAL) {
            updateEraser(eraserSettings.copy(mode = EraserMode.PARTIAL))
            refreshSettingsPanel()
        })
        panel.addView(modeRow)
        panel.addView(label("Eraser size"))
        panel.addView(slider(6f, 80f, eraserSettings.size, Color.rgb(255, 200, 87)) {
            eraserSettings = eraserSettings.copy(size = it)
            saveEraserSettings()
            updateStylus()
            sizeValue.text = "${eraserSettings.size.roundToInt()} px"
        })
        panel.addView(
            description(
                if (eraserSettings.mode == EraserMode.STROKE) {
                    "Stroke removes a complete annotation when the eraser touches it."
                } else {
                    "Partial removes only the portions of annotation beneath the eraser."
                }
            )
        )
        return panel
    }

    private fun addHeader(parent: LinearLayout, icon: Int, title: String, value: String): TextView {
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
        val valueView = TextView(context).apply {
            tag = "annotation_laser_value"
            text = value
            textSize = 11f
            setTextColor(Color.WHITE.withAlpha(0.6f))
        }
        row.addView(valueView)
        parent.addView(row)
        return valueView
    }

    private fun drawingHeaderValue(settings: DrawingSettings): String =
        "${settings.width.roundToInt()} px  ${(settings.opacity * 100).roundToInt()}%"

    private fun formatFade(delayMs: Long): String =
        "${"%.1f".format(Locale.US, delayMs / 1000f)}s"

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

    private fun colorChip(
        color: Int,
        selected: Boolean,
        onClick: (Int) -> Unit
    ): ColorChipView =
        ColorChipView(context).apply {
            background = rounded(
                color,
                dp(12.5f),
                if (selected) 2 else 0,
                if (selected) Color.WHITE else color
            )
            layoutParams = LinearLayout.LayoutParams(dp(25f), dp(25f)).apply {
                marginEnd = dp(5f)
                bottomMargin = dp(5f)
            }
            contentDescription = "Color"
            setOnClickListener { onClick(color) }
        }

    private inner class ColorChipView(
        context: Context
    ) : View(context) {
        private var doubleTapAction: (() -> Unit)? = null
        private var gestureDetector: GestureDetector? = null

        fun setOnDoubleTapAction(action: () -> Unit) {
            doubleTapAction = action
            contentDescription = "Saved laser color. Double-tap to remove."
            gestureDetector = GestureDetector(this.context, object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(event: MotionEvent): Boolean = true

                override fun onSingleTapConfirmed(event: MotionEvent): Boolean {
                    performClick()
                    return true
                }

                override fun onDoubleTap(event: MotionEvent): Boolean {
                    doubleTapAction?.invoke()
                    return true
                }
            })
            setOnTouchListener { _, event ->
                gestureDetector?.onTouchEvent(event)
                true
            }
        }

        override fun performClick(): Boolean {
            super.performClick()
            return true
        }
    }

    private fun textButton(
        textValue: String,
        description: String,
        action: () -> Unit,
        icon: Int? = null
    ): TextView =
        TextView(context).apply {
            text = textValue
            contentDescription = description
            textSize = 11f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(9f), dp(7f), dp(9f), dp(7f))
            background = rounded(Color.argb(20, 255, 255, 255), dp(10f), 0)
            icon?.let {
                setCompoundDrawablesWithIntrinsicBounds(it, 0, 0, 0)
                compoundDrawablePadding = dp(5f)
            }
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

    private fun lengthBoundInput(value: Int, description: String): EditText =
        EditText(context).apply {
            setText(value.toString())
            textSize = 10f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            inputType = InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
            setSelectAllOnFocus(true)
            contentDescription = description
            background = rounded(Color.argb(28, 255, 255, 255), dp(9f), 0)
            layoutParams = LinearLayout.LayoutParams(dp(66f), dp(34f)).apply {
                marginStart = dp(4f)
                marginEnd = dp(8f)
            }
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

    private fun updateEraser(settings: EraserSettings) {
        eraserSettings = settings
        saveEraserSettings()
        updateStylus()
    }

    private fun applyToolColor(tool: AnnotationTool, color: Int) {
        when (tool) {
            AnnotationTool.LASER -> {
                laserSettings = laserSettings.copy(color = color)
                saveLaserSettings()
            }
            AnnotationTool.PEN, AnnotationTool.HIGHLIGHTER ->
                updateDrawing(tool, currentDrawing(tool).copy(color = color))
            AnnotationTool.ERASER -> Unit
        }
    }

    private fun currentDrawing(tool: AnnotationTool): DrawingSettings =
        if (tool == AnnotationTool.PEN) penSettings else highlighterSettings

    private fun updateStylus() {
        stylusView.selectedTool = selectedTool
        stylusView.laserSettings = laserSettings
        stylusView.penSettings = penSettings
        stylusView.highlighterSettings = highlighterSettings
        stylusView.eraserSettings = eraserSettings
        stylusView.dropperArmed = dropperArmed
    }

    private fun toggleVideoPlayback() {
        externalHost?.let { host ->
            host.togglePlayback { playing ->
                playing?.let(::setPlaybackState)
            }
            return
        }
        val page = webView ?: return
        page.evaluateJavascript(
            """
            (function(){
              var vs=Array.prototype.slice.call(document.querySelectorAll('video'));
              var v=vs.filter(function(x){return !x.paused&&!x.ended;})[0]||vs[0];
              if(!v)return null;
              if(v.paused){v.play();return true;}
              v.pause();return false;
            })()
            """.trimIndent()
        ) { result ->
            context.runOnUiThreadCompat {
                isPlaying = when (result?.trim()) {
                    "true" -> true
                    "false" -> false
                    else -> isPlaying
                }
                toolbar?.findViewWithTag<ImageButton>(PLAY_TAG)?.setImageResource(
                    if (isPlaying) R.drawable.ic_annotation_pause else R.drawable.ic_annotation_play
                )
                playbackHandler.postDelayed({ syncPlaybackState() }, 120L)
            }
        }
    }

    private fun syncPlaybackState() {
        externalHost?.let { host ->
            host.syncPlaybackState(::setPlaybackState)
            return
        }
        val page = webView ?: return
        page.evaluateJavascript(
            """
            (function(){
              var vs=Array.prototype.slice.call(document.querySelectorAll('video'));
              var v=vs.filter(function(x){return !x.paused&&!x.ended;})[0]||vs[0];
              return !!v && !v.paused && !v.ended;
            })()
            """.trimIndent()
        ) { result ->
            context.runOnUiThreadCompat {
                when (result?.trim()) {
                    "true" -> isPlaying = true
                    "false" -> isPlaying = false
                    else -> return@runOnUiThreadCompat
                }
                toolbar?.findViewWithTag<ImageButton>(PLAY_TAG)?.setImageResource(
                    if (isPlaying) R.drawable.ic_annotation_pause else R.drawable.ic_annotation_play
                )
            }
        }
    }

    /**
     * Called by the page bridge for native video play/pause events. Polling
     * remains as a fallback for players that do not dispatch normal media
     * events, but event updates keep the toolbar icon responsive.
     */
    fun setPlaybackState(playing: Boolean) {
        context.runOnUiThreadCompat {
            isPlaying = playing
            toolbar?.findViewWithTag<ImageButton>(PLAY_TAG)?.setImageResource(
                if (playing) R.drawable.ic_annotation_pause else R.drawable.ic_annotation_play
            )
        }
    }

    private fun sampleColor(x: Float, y: Float, onSampled: (Int) -> Unit) {
        val requestId = ++dropperSampleRequestId
        fun deliver(color: Int?) {
            if (requestId != dropperSampleRequestId) return
            if (color != null) {
                onSampled(color)
            } else {
                Toast.makeText(context, "Could not sample this pixel", Toast.LENGTH_SHORT).show()
            }
        }

        externalHost?.sampleColor(x, y) { sampled ->
            deliver(sampled)
        }
        if (externalHost != null) return

        val activity = context as? Activity
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && activity != null) {
            val viewLocation = IntArray(2)
            stylusView.getLocationInWindow(viewLocation)
            val decor = activity.window.decorView
            val px = viewLocation[0] + x.roundToInt()
            val py = viewLocation[1] + y.roundToInt()
            val source = Rect(px, py, px + 1, py + 1)
            val windowBounds = Rect(0, 0, decor.width, decor.height)
            if (windowBounds.contains(source)) {
                val pixel = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
                try {
                    PixelCopy.request(
                        activity.window,
                        source,
                        pixel,
                        { result ->
                            val sampled = try {
                                if (result == PixelCopy.SUCCESS) {
                                    pixel.getPixel(0, 0)
                                } else {
                                    sampleColorFromView(x, y)
                                }
                            } catch (_: RuntimeException) {
                                sampleColorFromView(x, y)
                            } finally {
                                pixel.recycle()
                            }
                            deliver(sampled)
                        },
                        Handler(Looper.getMainLooper())
                    )
                    return
                } catch (_: RuntimeException) {
                    pixel.recycle()
                }
            }
        }
        deliver(sampleColorFromView(x, y))
    }

    private fun sampleColorFromView(x: Float, y: Float): Int? {
        val width = root.width
        val height = root.height
        if (width <= 0 || height <= 0) return null
        val stylusLocation = IntArray(2)
        val rootLocation = IntArray(2)
        stylusView.getLocationOnScreen(stylusLocation)
        root.getLocationOnScreen(rootLocation)
        val sampleX = (stylusLocation[0] - rootLocation[0] + x.roundToInt()).coerceIn(0, width - 1)
        val sampleY = (stylusLocation[1] - rootLocation[1] + y.roundToInt()).coerceIn(0, height - 1)
        val pixel = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        return try {
            val canvas = Canvas(pixel)
            canvas.translate(-sampleX.toFloat(), -sampleY.toFloat())
            root.draw(canvas)
            pixel.getPixel(0, 0)
        } catch (_: RuntimeException) {
            null
        } finally {
            pixel.recycle()
        }
    }

    private fun captureScreenshot() {
        externalHost?.let {
            it.captureScreenshot()
            return
        }
        val activity = context as? Activity
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || activity == null) {
            Toast.makeText(
                context,
                "Screen capture requires Android 8.0 or later",
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        val decor = activity.window.decorView
        if (decor.width <= 0 || decor.height <= 0) {
            Toast.makeText(context, "Screenshot unavailable", Toast.LENGTH_SHORT).show()
            return
        }
        val bitmap = Bitmap.createBitmap(
            decor.width,
            decor.height,
            Bitmap.Config.ARGB_8888
        )

        // Copy the composed app window so the screenshot includes the video,
        // page, native annotation layer, toolbar, and other visible controls.
        // No WebView or annotation view is manually redrawn.
        try {
            PixelCopy.request(
                activity.window,
                bitmap,
                { result ->
                    if (result == PixelCopy.SUCCESS) {
                        saveScreenshot(bitmap)
                    } else {
                        bitmap.recycle()
                        Toast.makeText(context, "Could not capture screen", Toast.LENGTH_SHORT).show()
                    }
                },
                Handler(Looper.getMainLooper())
            )
        } catch (_: RuntimeException) {
            bitmap.recycle()
            Toast.makeText(context, "Could not capture screen", Toast.LENGTH_SHORT).show()
        }
    }

    private fun saveScreenshot(bitmap: Bitmap) {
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
        val startDp = intPref("laser_fixed_length_start_dp", defaults.fixedLengthStartDp)
            .coerceIn(1, MAX_FIXED_LENGTH_START_DP)
        val endDp = intPref("laser_fixed_length_end_dp", defaults.fixedLengthEndDp)
            .coerceIn(startDp, Int.MAX_VALUE)
        val selectableSteps = (endDp - startDp) / FIXED_LENGTH_STEP_DP
        val savedLengthDp = intPref("laser_fixed_length_dp", defaults.fixedLengthDp)
        val selectedLengthDp = startDp +
            (
                (
                    savedLengthDp.toLong() - startDp +
                        FIXED_LENGTH_STEP_DP / 2
                    ) / FIXED_LENGTH_STEP_DP
                ).coerceIn(0L, selectableSteps.toLong()).toInt() * FIXED_LENGTH_STEP_DP
        return LaserSettings(
            color = intPref("laser_color", defaults.color),
            size = floatPref("laser_size", defaults.size).coerceIn(4f, 34f),
            opacity = floatPref("laser_opacity", defaults.opacity).coerceIn(0.1f, 1f),
            tail = booleanPref("laser_tail", defaults.tail),
            dashedLine = booleanPref(
                "laser_dashed_line",
                booleanPref("laser_dotted_line", defaults.dashedLine)
            ),
            mode = if (stringPref("laser_mode", defaults.mode.name) == LaserMode.DOT.name) LaserMode.DOT else LaserMode.TRAIL,
            fadeDelayMs = longPref("laser_fade_ms", defaults.fadeDelayMs).coerceIn(250L, 5_000L),
            clearOnNewStroke = booleanPref("laser_clear_on_new_stroke", defaults.clearOnNewStroke),
            fixedLengthEnabled = booleanPref(
                "laser_fixed_length_enabled",
                defaults.fixedLengthEnabled
            ),
            fixedLengthStartDp = startDp,
            fixedLengthEndDp = endDp,
            fixedLengthDp = selectedLengthDp,
            lengthDetectionEnabled = booleanPref(
                "laser_length_detection_enabled",
                defaults.lengthDetectionEnabled
            )
        )
    }

    private fun saveLaserSettings() {
        val startDp = laserSettings.fixedLengthStartDp.coerceIn(1, MAX_FIXED_LENGTH_START_DP)
        val endDp = laserSettings.fixedLengthEndDp.coerceIn(startDp, Int.MAX_VALUE)
        prefs.edit()
            .putInt("laser_color", laserSettings.color)
            .putFloat("laser_size", laserSettings.size)
            .putFloat("laser_opacity", laserSettings.opacity)
            .putBoolean("laser_tail", laserSettings.tail)
            .putBoolean("laser_dashed_line", laserSettings.dashedLine)
            .putString("laser_mode", laserSettings.mode.name)
            .putLong("laser_fade_ms", laserSettings.fadeDelayMs)
            .putBoolean("laser_clear_on_new_stroke", laserSettings.clearOnNewStroke)
            .putBoolean("laser_fixed_length_enabled", laserSettings.fixedLengthEnabled)
            .putInt("laser_fixed_length_start_dp", startDp)
            .putInt("laser_fixed_length_end_dp", endDp)
            .putInt(
                "laser_fixed_length_dp",
                laserSettings.fixedLengthDp.coerceIn(startDp, endDp)
            )
            .putBoolean("laser_length_detection_enabled", laserSettings.lengthDetectionEnabled)
            .apply()
        updateStylus()
        updateLaserLengthButton()
    }

    private fun loadDrawingSettings(prefix: String, defaults: DrawingSettings): DrawingSettings =
        DrawingSettings(
            color = intPref("${prefix}_color", defaults.color),
            width = floatPref("${prefix}_width", defaults.width).coerceIn(2f, 42f),
            opacity = floatPref("${prefix}_opacity", defaults.opacity).coerceIn(0.1f, 1f),
            shape = stringPref("${prefix}_shape", null)?.let { saved ->
                runCatching { DrawingShape.valueOf(saved) }.getOrNull()
            } ?: if (booleanPref("${prefix}_straight_line", false)) {
                DrawingShape.LINE
            } else {
                defaults.shape
            }
        )

    private fun saveDrawingSettings(prefix: String, settings: DrawingSettings) {
        prefs.edit()
            .putInt("${prefix}_color", settings.color)
            .putFloat("${prefix}_width", settings.width)
            .putFloat("${prefix}_opacity", settings.opacity)
            .putString("${prefix}_shape", settings.shape.name)
            // Preserve the old preference for older builds and migrate an
            // existing straight-line selection without changing freehand mode.
            .putBoolean("${prefix}_straight_line", settings.shape == DrawingShape.LINE)
            .apply()
    }

    private fun loadEraserSettings(): EraserSettings {
        val defaults = EraserSettings()
        return EraserSettings(
            mode = if (stringPref("eraser_mode", defaults.mode.name) == EraserMode.PARTIAL.name) {
                EraserMode.PARTIAL
            } else {
                EraserMode.STROKE
            },
            size = floatPref("eraser_size", defaults.size).coerceIn(6f, 80f)
        )
    }

    private fun saveEraserSettings() {
        prefs.edit()
            .putString("eraser_mode", eraserSettings.mode.name)
            .putFloat("eraser_size", eraserSettings.size)
            .apply()
    }

    private fun loadFastColors(): List<Int> {
        val savedColors = stringPref("laser_fast_colors", null)
            ?: return listOf(
                Color.parseColor("#FF2638"),
                Color.parseColor("#00E676"),
                Color.parseColor("#2979FF")
            )
        return savedColors
            .split(',')
            .mapNotNull { it.toIntOrNull() }
            .take(8)
    }

    private fun intPref(key: String, default: Int): Int =
        if (prefs.contains(key)) prefs.getInt(key, default) else legacyPrefs.getInt(key, default)

    private fun floatPref(key: String, default: Float): Float =
        if (prefs.contains(key)) prefs.getFloat(key, default) else legacyPrefs.getFloat(key, default)

    private fun longPref(key: String, default: Long): Long =
        if (prefs.contains(key)) prefs.getLong(key, default) else legacyPrefs.getLong(key, default)

    private fun booleanPref(key: String, default: Boolean): Boolean =
        if (prefs.contains(key)) prefs.getBoolean(key, default) else legacyPrefs.getBoolean(key, default)

    private fun stringPref(key: String, default: String?): String? =
        if (prefs.contains(key)) prefs.getString(key, default) else legacyPrefs.getString(key, default)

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
        private const val PREFS = "video_annotation_settings"
        private const val LEGACY_PREFS = "pw_video_annotation_settings"
        private const val PREF_ANNOTATION_ENABLED = "annotation_feature_enabled"
        private const val PREF_ANNOTATION_ALWAYS_VISIBLE = "annotation_always_visible"
        private const val STATUS_TAG = "annotation_status_chip"
        private const val PLAY_TAG = "annotation_play_button"
        private const val PLAYBACK_POLL_MS = 2_000L
        private const val FIXED_LENGTH_RANGE_OFFSET_DP = 25_000
        private const val FIXED_LENGTH_STEP_DP = 50
        private const val MAX_FIXED_LENGTH_START_DP =
            Int.MAX_VALUE - FIXED_LENGTH_RANGE_OFFSET_DP
    }
}
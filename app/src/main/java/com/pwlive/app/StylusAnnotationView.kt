package com.pwlive.app

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot
import kotlin.math.max

/**
 * Native ink layer copied from the reference player behavior.
 *
 * This view deliberately consumes only stylus events. Returning false for
 * fingers keeps the WebView's normal video gestures and controls intact.
 */
internal class StylusAnnotationView(context: Context) : View(context) {
    var annotationEnabled: Boolean = false
        set(value) {
            field = value
            if (!value) {
                activeStroke.clear()
                laserDot = null
                invalidate()
            }
        }

    var selectedTool: AnnotationTool = AnnotationTool.LASER
        set(value) {
            field = value
            invalidate()
        }
    var laserSettings: LaserSettings = LaserSettings()
        set(value) {
            field = value
            invalidate()
        }
    var penSettings: DrawingSettings = DrawingSettings()
        set(value) {
            field = value
            invalidate()
        }
    var highlighterSettings: DrawingSettings = DrawingSettings(
        color = 0xFFFFD54F.toInt(),
        width = 14f,
        opacity = 0.42f
    )
        set(value) {
            field = value
            invalidate()
        }
    var dropperArmed: Boolean = false
    var onStylusIndicatorChanged: ((StylusIndicator) -> Unit)? = null
    var onDropperSampleRequested: ((Float, Float) -> Unit)? = null

    private data class InkPoint(
        val x: Float,
        val y: Float,
        val pressure: Float,
        val eventTimeMs: Long
    )

    private data class NativeStroke(
        val points: MutableList<InkPoint>,
        val color: Int,
        val width: Float,
        val alpha: Int,
        val tool: AnnotationTool,
        val createdAt: Long,
        val temporary: Boolean,
        val fadeDelayMs: Long
    )

    private val strokes = mutableListOf<NativeStroke>()
    private val redoStrokes = mutableListOf<NativeStroke>()
    private val activeStroke = mutableListOf<InkPoint>()
    private var laserDot: PointF? = null
    private var dropperSamplingThisStroke = false
    private var stylusContact = false
    private var lastStylusIndicatorEventAt = 0L
    private var stylusDetectedForLaser = false
    private var laserIdleSince = 0L
    private val waitingRunnable = Runnable {
        val now = System.currentTimeMillis()
        if (now - lastStylusIndicatorEventAt >= STYLUS_IDLE_TIMEOUT_MS) {
            stylusContact = false
            updateLaserActivity(StylusIndicator.WAITING, now)
            onStylusIndicatorChanged?.invoke(StylusIndicator.WAITING)
        }
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        isDither = true
    }

    init {
        setBackgroundColor(android.graphics.Color.TRANSPARENT)
        setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        isClickable = true
        isFocusable = false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val pointerIndex = event.actionIndex.coerceIn(0, (event.pointerCount - 1).coerceAtLeast(0))
        val toolType = event.getToolType(pointerIndex)
        val hasStylusPointer = (0 until event.pointerCount).any {
            event.getToolType(it) == MotionEvent.TOOL_TYPE_STYLUS
        }

        // A stylus hover can leave stylusContact=true for the indicator
        // timeout. That must not make a later, finger-only WebView gesture
        // look like part of the stylus stream. Only mixed events that still
        // contain a real stylus pointer belong to this overlay.
        if (!hasStylusPointer && toolType != MotionEvent.TOOL_TYPE_STYLUS) {
            return false
        }

        val stylusStream = stylusContact || hasStylusPointer
        if (!stylusStream || !annotationEnabled) return false

        markStylusActivity(StylusIndicator.DETECTED)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (toolType == MotionEvent.TOOL_TYPE_STYLUS) {
                    beginStroke(
                        InkPoint(
                            event.getX(pointerIndex),
                            event.getY(pointerIndex),
                            normalizedPressure(event.getPressure(pointerIndex)),
                            event.eventTime
                        )
                    )
                }
            }
            MotionEvent.ACTION_MOVE -> {
                for (index in 0 until event.pointerCount) {
                    if (event.getToolType(index) == MotionEvent.TOOL_TYPE_STYLUS) {
                        addMotionSamples(event, index)
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (toolType == MotionEvent.TOOL_TYPE_STYLUS ||
                    event.actionMasked == MotionEvent.ACTION_CANCEL
                ) {
                    finishStroke()
                    stylusContact = false
                    updateLaserActivity(StylusIndicator.WAITING, System.currentTimeMillis())
                    onStylusIndicatorChanged?.invoke(StylusIndicator.WAITING)
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (toolType == MotionEvent.TOOL_TYPE_STYLUS) {
                    addPoint(
                        InkPoint(
                            event.getX(pointerIndex),
                            event.getY(pointerIndex),
                            normalizedPressure(event.getPressure(pointerIndex)),
                            event.eventTime
                        )
                    )
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (toolType == MotionEvent.TOOL_TYPE_STYLUS) {
                    finishStroke()
                    stylusContact = false
                    updateLaserActivity(StylusIndicator.WAITING, System.currentTimeMillis())
                    onStylusIndicatorChanged?.invoke(StylusIndicator.WAITING)
                }
            }
        }
        invalidate()
        return true
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        val pointerIndex = event.actionIndex.coerceIn(0, (event.pointerCount - 1).coerceAtLeast(0))
        if (event.getToolType(pointerIndex) != MotionEvent.TOOL_TYPE_STYLUS) return false
        if (!annotationEnabled) return false
        markStylusActivity(StylusIndicator.HOVERING)
        if (event.actionMasked == MotionEvent.ACTION_HOVER_EXIT) {
            stylusContact = false
            updateLaserActivity(StylusIndicator.WAITING, System.currentTimeMillis())
            onStylusIndicatorChanged?.invoke(StylusIndicator.WAITING)
        }
        return true
    }

    private fun addMotionSamples(event: MotionEvent, pointerIndex: Int) {
        for (historyIndex in 0 until event.historySize) {
            addPoint(
                InkPoint(
                    event.getHistoricalX(pointerIndex, historyIndex),
                    event.getHistoricalY(pointerIndex, historyIndex),
                    normalizedPressure(event.getHistoricalPressure(pointerIndex, historyIndex)),
                    event.getHistoricalEventTime(historyIndex)
                )
            )
        }
        addPoint(
            InkPoint(
                event.getX(pointerIndex),
                event.getY(pointerIndex),
                normalizedPressure(event.getPressure(pointerIndex)),
                event.eventTime
            )
        )
    }

    private fun beginStroke(point: InkPoint) {
        activeStroke.clear()
        laserDot = null
        dropperSamplingThisStroke = false
        if (dropperArmed) {
            dropperSamplingThisStroke = true
            onDropperSampleRequested?.invoke(point.x, point.y)
            return
        }
        when {
            selectedTool == AnnotationTool.ERASER -> eraseAt(point)
            selectedTool == AnnotationTool.LASER && !laserSettings.tail ->
                laserDot = PointF(point.x, point.y)
            else -> activeStroke += point
        }
    }

    private fun addPoint(point: InkPoint) {
        if (dropperSamplingThisStroke) return
        if (dropperArmed) {
            dropperSamplingThisStroke = true
            onDropperSampleRequested?.invoke(point.x, point.y)
            return
        }
        when {
            selectedTool == AnnotationTool.ERASER -> eraseAt(point)
            selectedTool == AnnotationTool.LASER && !laserSettings.tail ->
                laserDot = PointF(point.x, point.y)
            else -> {
                activeStroke += point
            }
        }
    }

    private fun finishStroke() {
        if (dropperSamplingThisStroke) {
            dropperSamplingThisStroke = false
            activeStroke.clear()
            laserDot = null
            return
        }
        if (selectedTool != AnnotationTool.ERASER && activeStroke.isNotEmpty()) {
            val isLaser = selectedTool == AnnotationTool.LASER
            val drawingSettings = when (selectedTool) {
                AnnotationTool.PEN -> penSettings
                AnnotationTool.HIGHLIGHTER -> highlighterSettings
                else -> DrawingSettings()
            }
            val color = if (isLaser) laserSettings.color else drawingSettings.color
            val width = if (isLaser) laserSettings.size else drawingSettings.width
            val alpha = if (isLaser) {
                (laserSettings.opacity * 255f).toInt().coerceIn(0, 255)
            } else {
                (drawingSettings.opacity * 255f).toInt().coerceIn(0, 255)
            }
            strokes += NativeStroke(
                activeStroke.toMutableList(),
                color,
                width,
                alpha,
                selectedTool,
                System.currentTimeMillis(),
                isLaser,
                laserSettings.fadeDelayMs
            )
            redoStrokes.clear()
        }
        activeStroke.clear()
        laserDot = null
    }

    private fun eraseAt(point: InkPoint) {
        val radius = laserSettings.size * 2.4f
        strokes.removeAll { stroke ->
            stroke.points.any {
                hypot((it.x - point.x).toDouble(), (it.y - point.y).toDouble()) <= radius
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = System.currentTimeMillis()
        val iterator = strokes.iterator()
        while (iterator.hasNext()) {
            val stroke = iterator.next()
            val fadeDelay = stroke.fadeDelayMs.coerceAtLeast(1L)
            val idleSince = max(stroke.createdAt, laserIdleSince)
            val idleAge = if (stylusDetectedForLaser) {
                0L
            } else {
                (now - idleSince).coerceAtLeast(0L)
            }
            val fadeAge = (idleAge - fadeDelay).coerceAtLeast(0L)
            if (stroke.temporary && fadeAge >= fadeDelay) {
                iterator.remove()
                continue
            }
            val fade = if (stroke.temporary) {
                (1f - fadeAge.toFloat() / fadeDelay).coerceIn(0f, 1f)
            } else {
                1f
            }
            drawStroke(canvas, stroke.points, stroke.color, (stroke.alpha * fade).toInt(), stroke.width, stroke.tool)
        }
        if (activeStroke.isNotEmpty()) {
            val drawingSettings = when (selectedTool) {
                AnnotationTool.PEN -> penSettings
                AnnotationTool.HIGHLIGHTER -> highlighterSettings
                else -> DrawingSettings()
            }
            val renderPoints = predictedStrokePoints(activeStroke)
            drawStroke(
                canvas,
                renderPoints,
                if (selectedTool == AnnotationTool.LASER) laserSettings.color else drawingSettings.color,
                if (selectedTool == AnnotationTool.LASER) (laserSettings.opacity * 255f).toInt()
                else (drawingSettings.opacity * 255f).toInt(),
                if (selectedTool == AnnotationTool.LASER) laserSettings.size else drawingSettings.width,
                selectedTool
            )
        }
        laserDot?.let {
            drawNeonDot(
                canvas,
                it,
                laserSettings.color,
                (laserSettings.opacity * 255f).toInt().coerceIn(0, 255),
                laserSettings.size
            )
        }
        if (strokes.any { it.temporary } || activeStroke.isNotEmpty() || laserDot != null) {
            postInvalidateOnAnimation()
        }
    }

    private fun drawStroke(
        canvas: Canvas,
        points: List<InkPoint>,
        color: Int,
        alpha: Int,
        width: Float,
        tool: AnnotationTool
    ) {
        if (points.isEmpty()) return
        if (tool == AnnotationTool.LASER) {
            drawNeonStroke(canvas, points, color, alpha, width)
            return
        }
        paint.style = Paint.Style.STROKE
        paint.color = color
        paint.alpha = alpha.coerceIn(0, 255)
        val baseWidth = if (tool == AnnotationTool.HIGHLIGHTER) width * 2.6f else width
        if (points.size == 1) {
            paint.style = Paint.Style.FILL
            paint.strokeWidth = pressureAdjustedWidth(baseWidth, points.first().pressure)
            canvas.drawCircle(points.first().x, points.first().y, paint.strokeWidth / 2f, paint)
            paint.style = Paint.Style.STROKE
            return
        }
        forEachSmoothSegment(points) { path, pressure ->
            paint.strokeWidth = pressureAdjustedWidth(baseWidth, pressure)
            canvas.drawPath(path, paint)
        }
    }

    private fun drawNeonStroke(canvas: Canvas, points: List<InkPoint>, color: Int, alpha: Int, width: Float) {
        if (points.isEmpty()) return
        val path = buildSmoothPath(points)
        val safeWidth = width.coerceAtLeast(2f)
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        paint.color = color
        paint.alpha = (alpha * 0.34f).toInt().coerceIn(0, 255)
        paint.strokeWidth = safeWidth * 4.8f
        paint.maskFilter = BlurMaskFilter(safeWidth * 3.4f, BlurMaskFilter.Blur.NORMAL)
        canvas.drawPath(path, paint)
        paint.alpha = (alpha * 0.72f).toInt().coerceIn(0, 255)
        paint.strokeWidth = safeWidth * 2.35f
        paint.maskFilter = BlurMaskFilter(safeWidth * 1.15f, BlurMaskFilter.Blur.NORMAL)
        canvas.drawPath(path, paint)
        paint.maskFilter = null
        paint.alpha = alpha.coerceIn(0, 255)
        paint.strokeWidth = safeWidth
        canvas.drawPath(path, paint)
        paint.color = android.graphics.Color.WHITE
        paint.alpha = (alpha * 0.84f).toInt().coerceIn(0, 255)
        paint.strokeWidth = max(1f, safeWidth * 0.26f)
        canvas.drawPath(path, paint)
        paint.maskFilter = null
    }

    private fun buildSmoothPath(points: List<InkPoint>): Path {
        val path = Path()
        val first = points.first()
        path.moveTo(first.x, first.y)
        if (points.size == 1) return path
        if (points.size == 2) {
            val last = points.last()
            path.quadTo(last.x, last.y, last.x, last.y)
            return path
        }
        path.lineTo(midpoint(points[0].x, points[1].x), midpoint(points[0].y, points[1].y))
        for (index in 1 until points.lastIndex) {
            path.quadTo(
                points[index].x,
                points[index].y,
                midpoint(points[index].x, points[index + 1].x),
                midpoint(points[index].y, points[index + 1].y)
            )
        }
        val last = points.last()
        path.quadTo(last.x, last.y, last.x, last.y)
        return path
    }

    private inline fun forEachSmoothSegment(points: List<InkPoint>, block: (Path, Float) -> Unit) {
        if (points.size == 2) {
            block(
                Path().apply {
                    moveTo(points[0].x, points[0].y)
                    quadTo(points[1].x, points[1].y, points[1].x, points[1].y)
                },
                averagePressure(points[0], points[1])
            )
            return
        }
        var previousMidX = midpoint(points[0].x, points[1].x)
        var previousMidY = midpoint(points[0].y, points[1].y)
        block(
            Path().apply {
                moveTo(points[0].x, points[0].y)
                lineTo(previousMidX, previousMidY)
            },
            averagePressure(points[0], points[1])
        )
        for (index in 1 until points.lastIndex) {
            val nextMidX = midpoint(points[index].x, points[index + 1].x)
            val nextMidY = midpoint(points[index].y, points[index + 1].y)
            block(
                Path().apply {
                    moveTo(previousMidX, previousMidY)
                    quadTo(points[index].x, points[index].y, nextMidX, nextMidY)
                },
                averagePressure(points[index - 1], points[index + 1])
            )
            previousMidX = nextMidX
            previousMidY = nextMidY
        }
        val last = points.last()
        block(
            Path().apply {
                moveTo(previousMidX, previousMidY)
                quadTo(last.x, last.y, last.x, last.y)
            },
            averagePressure(points[points.lastIndex - 1], last)
        )
    }

    private fun predictedStrokePoints(points: List<InkPoint>): List<InkPoint> {
        val predicted = predictNextPoint(points) ?: return points
        return points + predicted
    }

    private fun predictNextPoint(points: List<InkPoint>): InkPoint? {
        if (points.size < 2) return null
        val previous = points[points.lastIndex - 1]
        val last = points.last()
        val elapsedMs = (last.eventTimeMs - previous.eventTimeMs).coerceAtLeast(1L)
        val velocityX = (last.x - previous.x) / elapsedMs
        val velocityY = (last.y - previous.y) / elapsedMs
        val velocityMagnitude = hypot(velocityX.toDouble(), velocityY.toDouble()).toFloat()
        if (velocityMagnitude < 0.02f) return null
        val predictionMs = 14f
        val predictedX = last.x + velocityX * predictionMs
        val predictedY = last.y + velocityY * predictionMs
        val deltaX = predictedX - last.x
        val deltaY = predictedY - last.y
        val distance = hypot(deltaX.toDouble(), deltaY.toDouble()).toFloat()
        val scale = if (distance > 42f) 42f / distance else 1f
        return InkPoint(
            last.x + deltaX * scale,
            last.y + deltaY * scale,
            last.pressure,
            last.eventTimeMs + predictionMs.toLong()
        )
    }

    private fun pressureAdjustedWidth(baseWidth: Float, pressure: Float): Float =
        baseWidth * (0.72f + pressure.coerceIn(0f, 1f) * 0.56f)

    private fun averagePressure(first: InkPoint, second: InkPoint): Float =
        (first.pressure + second.pressure) * 0.5f

    private fun normalizedPressure(value: Float): Float =
        if (value.isFinite() && value > 0f) value.coerceIn(0f, 1f) else 0.5f

    private fun midpoint(first: Float, second: Float): Float = (first + second) * 0.5f

    private fun drawNeonDot(canvas: Canvas, point: PointF, color: Int, alpha: Int, width: Float) {
        val radius = width.coerceAtLeast(8f)
        paint.style = Paint.Style.FILL
        paint.color = color
        paint.alpha = (alpha * 0.34f).toInt().coerceIn(0, 255)
        paint.maskFilter = BlurMaskFilter(radius * 3.2f, BlurMaskFilter.Blur.NORMAL)
        canvas.drawCircle(point.x, point.y, radius * 2.2f, paint)
        paint.maskFilter = null
        paint.alpha = alpha.coerceIn(0, 255)
        canvas.drawCircle(point.x, point.y, radius, paint)
        paint.color = android.graphics.Color.WHITE
        paint.alpha = (alpha * 0.9f).toInt().coerceIn(0, 255)
        canvas.drawCircle(point.x, point.y, max(2f, radius * 0.27f), paint)
        paint.style = Paint.Style.STROKE
    }

    fun undo() {
        finishStroke()
        strokes.removeLastOrNull()?.let { redoStrokes += it }
        invalidate()
    }

    fun redo() {
        redoStrokes.removeLastOrNull()?.let { strokes += it }
        invalidate()
    }

    fun clearAnnotations() {
        activeStroke.clear()
        laserDot = null
        redoStrokes.clear()
        strokes.clear()
        invalidate()
    }

    private fun markStylusActivity(indicator: StylusIndicator) {
        val now = System.currentTimeMillis()
        stylusContact = true
        lastStylusIndicatorEventAt = now
        updateLaserActivity(indicator, now)
        onStylusIndicatorChanged?.invoke(indicator)
        removeCallbacks(waitingRunnable)
        postDelayed(waitingRunnable, STYLUS_IDLE_TIMEOUT_MS)
    }

    private fun updateLaserActivity(indicator: StylusIndicator, eventAt: Long) {
        if (indicator == StylusIndicator.DETECTED) {
            stylusDetectedForLaser = true
        } else if (stylusDetectedForLaser) {
            stylusDetectedForLaser = false
            laserIdleSince = eventAt
        }
    }

    companion object {
        private const val STYLUS_IDLE_TIMEOUT_MS = 2_000L
    }
}
package com.pwlive.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.PorterDuff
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
            if (field == value) return
            field = value
            if (!value) {
                activeStroke.clear()
                cachedActiveSegmentCount = 0
                laserDot = null
                annotationBitmapDirty = true
                invalidate()
            }
        }

    var selectedTool: AnnotationTool = AnnotationTool.LASER
        set(value) {
            if (field == value) return
            field = value
            annotationBitmapDirty = true
            invalidate()
        }
    var laserSettings: LaserSettings = LaserSettings()
        set(value) {
            if (field == value) return
            field = value
            annotationBitmapDirty = true
            invalidate()
        }
    var penSettings: DrawingSettings = DrawingSettings()
        set(value) {
            if (field == value) return
            field = value
            annotationBitmapDirty = true
            invalidate()
        }
    var highlighterSettings: DrawingSettings = DrawingSettings(
        color = 0xFFFFD54F.toInt(),
        width = 14f,
        opacity = 0.42f
    )
        set(value) {
            if (field == value) return
            field = value
            annotationBitmapDirty = true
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
    private var annotationBitmap: Bitmap? = null
    private var annotationCanvas: Canvas? = null
    private var annotationBitmapDirty = true
    private var cachedActiveSegmentCount = 0
    private val annotationBitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var laserDot: PointF? = null
    private var stylusContact = false
    private var lastStylusEventAt = 0L
    private val waitingRunnable = Runnable {
        if (System.currentTimeMillis() - lastStylusEventAt >= STYLUS_IDLE_TIMEOUT_MS) {
            stylusContact = false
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
        if (activeStroke.isNotEmpty()) annotationBitmapDirty = true
        activeStroke.clear()
        cachedActiveSegmentCount = 0
        laserDot = null
        if (dropperArmed) {
            onDropperSampleRequested?.invoke(point.x, point.y)
            dropperArmed = false
            return
        }
        when {
            selectedTool == AnnotationTool.ERASER -> eraseAt(point)
            selectedTool == AnnotationTool.LASER && !laserSettings.tail ->
                laserDot = PointF(point.x, point.y)
            else -> activeStroke += point
        }
        if (selectedTool == AnnotationTool.PEN || selectedTool == AnnotationTool.HIGHLIGHTER) {
            cacheStableActiveSegments()
        }
    }

    private fun addPoint(point: InkPoint) {
        if (dropperArmed) {
            onDropperSampleRequested?.invoke(point.x, point.y)
            dropperArmed = false
            return
        }
        when {
            selectedTool == AnnotationTool.ERASER -> eraseAt(point)
            selectedTool == AnnotationTool.LASER && !laserSettings.tail ->
                laserDot = PointF(point.x, point.y)
            else -> {
                activeStroke += point
                if (selectedTool == AnnotationTool.PEN || selectedTool == AnnotationTool.HIGHLIGHTER) {
                    cacheStableActiveSegments()
                }
            }
        }
    }

    private fun finishStroke() {
        if (selectedTool != AnnotationTool.ERASER && activeStroke.isNotEmpty()) {
            val isLaser = selectedTool == AnnotationTool.LASER
            if (!isLaser) {
                ensureAnnotationBitmap()?.let { drawActiveStrokeTail(it, activeStroke) }
            }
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
        cachedActiveSegmentCount = 0
        laserDot = null
    }

    private fun eraseAt(point: InkPoint) {
        val radius = laserSettings.size * 2.4f
        val originalCount = strokes.size
        strokes.removeAll { stroke ->
            stroke.points.any {
                hypot((it.x - point.x).toDouble(), (it.y - point.y).toDouble()) <= radius
            }
        }
        if (strokes.size != originalCount) annotationBitmapDirty = true
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        if (width != oldWidth || height != oldHeight) annotationBitmapDirty = true
    }

    private fun ensureAnnotationBitmap(): Canvas? {
        if (width <= 0 || height <= 0) return null
        if (annotationBitmap?.width != width || annotationBitmap?.height != height) {
            annotationBitmap?.recycle()
            annotationBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            annotationCanvas = Canvas(annotationBitmap!!)
            annotationBitmapDirty = true
        }
        val target = annotationCanvas ?: return null
        if (annotationBitmapDirty) {
            target.drawColor(android.graphics.Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            strokes.forEach { stroke ->
                if (!stroke.temporary) {
                    drawStroke(target, stroke.points, stroke.color, stroke.alpha, stroke.width, stroke.tool)
                }
            }
            cachedActiveSegmentCount = 0
            if (activeStroke.isNotEmpty() && isPersistentDrawingTool()) {
                appendStableActiveSegments(target)
            }
            annotationBitmapDirty = false
        }
        return target
    }

    private fun cacheStableActiveSegments() {
        if (activeStroke.size < 3 || !isPersistentDrawingTool()) return
        ensureAnnotationBitmap()?.let(::appendStableActiveSegments)
    }

    /**
     * Midpoint smoothing only changes the final curve segment when a new point
     * arrives. Cache all earlier segments into the bitmap and leave just the
     * moving tip for onDraw, rather than rebuilding the entire growing stroke.
     */
    private fun appendStableActiveSegments(target: Canvas) {
        if (activeStroke.size < 3 || !isPersistentDrawingTool()) return
        val points = activeStroke
        val stableSegmentCount = points.size - 1
        while (cachedActiveSegmentCount < stableSegmentCount) {
            if (cachedActiveSegmentCount == 0) {
                val first = points[0]
                val second = points[1]
                val path = Path().apply {
                    moveTo(first.x, first.y)
                    lineTo(midpoint(first.x, second.x), midpoint(first.y, second.y))
                }
                drawActivePathSegment(target, path, averagePressure(first, second))
            } else {
                val index = cachedActiveSegmentCount
                val previous = points[index - 1]
                val current = points[index]
                val next = points[index + 1]
                val path = Path().apply {
                    moveTo(midpoint(previous.x, current.x), midpoint(previous.y, current.y))
                    quadTo(
                        current.x,
                        current.y,
                        midpoint(current.x, next.x),
                        midpoint(current.y, next.y)
                    )
                }
                drawActivePathSegment(target, path, averagePressure(previous, next))
            }
            cachedActiveSegmentCount++
        }
    }

    private fun drawActiveStrokePreview(canvas: Canvas) {
        if (activeStroke.isEmpty() || selectedTool == AnnotationTool.ERASER) return
        if (selectedTool == AnnotationTool.LASER) {
            drawStroke(
                canvas,
                predictedStrokePoints(activeStroke),
                laserSettings.color,
                (laserSettings.opacity * 255f).toInt(),
                laserSettings.size,
                selectedTool
            )
            return
        }

        val settings = activeDrawingSettings()
        if (activeStroke.size < 3) {
            drawStroke(
                canvas,
                predictedStrokePoints(activeStroke),
                settings.color,
                (settings.opacity * 255f).toInt(),
                settings.width,
                selectedTool
            )
            return
        }

        val prediction = predictNextPoint(activeStroke)
        if (prediction == null) {
            drawActiveStrokeTail(canvas, activeStroke)
            return
        }
        val previous = activeStroke[activeStroke.lastIndex - 1]
        val last = activeStroke.last()
        val actualMidX = midpoint(previous.x, last.x)
        val actualMidY = midpoint(previous.y, last.y)
        val predictedMidX = midpoint(last.x, prediction.x)
        val predictedMidY = midpoint(last.y, prediction.y)
        drawActivePathSegment(
            canvas,
            Path().apply {
                moveTo(actualMidX, actualMidY)
                quadTo(last.x, last.y, predictedMidX, predictedMidY)
            },
            averagePressure(previous, prediction)
        )
        drawActivePathSegment(
            canvas,
            Path().apply {
                moveTo(predictedMidX, predictedMidY)
                quadTo(prediction.x, prediction.y, prediction.x, prediction.y)
            },
            averagePressure(last, prediction)
        )
    }

    private fun drawActiveStrokeTail(canvas: Canvas, points: List<InkPoint>) {
        if (points.isEmpty() || selectedTool == AnnotationTool.LASER) return
        if (points.size == 1) {
            val settings = activeDrawingSettings()
            paint.style = Paint.Style.FILL
            paint.color = settings.color
            paint.alpha = (settings.opacity * 255f).toInt().coerceIn(0, 255)
            paint.maskFilter = null
            val baseWidth = if (selectedTool == AnnotationTool.HIGHLIGHTER) settings.width * 2.6f
            else settings.width
            paint.strokeWidth = pressureAdjustedWidth(baseWidth, points[0].pressure)
            canvas.drawCircle(
                points[0].x,
                points[0].y,
                paint.strokeWidth / 2f,
                paint
            )
            paint.style = Paint.Style.STROKE
            return
        }
        if (points.size == 2) {
            val first = points[0]
            val last = points[1]
            val path = Path().apply {
                moveTo(first.x, first.y)
                quadTo(last.x, last.y, last.x, last.y)
            }
            drawActivePathSegment(canvas, path, averagePressure(first, last))
            return
        }

        val previous = points[points.lastIndex - 1]
        val last = points.last()
        val path = Path().apply {
            moveTo(midpoint(previous.x, last.x), midpoint(previous.y, last.y))
            quadTo(last.x, last.y, last.x, last.y)
        }
        drawActivePathSegment(canvas, path, averagePressure(previous, last))
    }

    private fun drawActivePathSegment(canvas: Canvas, path: Path, pressure: Float) {
        val settings = activeDrawingSettings()
        paint.style = Paint.Style.STROKE
        paint.color = settings.color
        paint.alpha = (settings.opacity * 255f).toInt().coerceIn(0, 255)
        paint.maskFilter = null
        val baseWidth = if (selectedTool == AnnotationTool.HIGHLIGHTER) settings.width * 2.6f
        else settings.width
        paint.strokeWidth = pressureAdjustedWidth(baseWidth, pressure)
        canvas.drawPath(path, paint)
    }

    private fun activeDrawingSettings(): DrawingSettings =
        if (selectedTool == AnnotationTool.HIGHLIGHTER) highlighterSettings else penSettings

    private fun isPersistentDrawingTool(): Boolean =
        selectedTool == AnnotationTool.PEN || selectedTool == AnnotationTool.HIGHLIGHTER

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        ensureAnnotationBitmap()
        annotationBitmap?.let { canvas.drawBitmap(it, 0f, 0f, annotationBitmapPaint) }

        val now = System.currentTimeMillis()
        val iterator = strokes.iterator()
        while (iterator.hasNext()) {
            val stroke = iterator.next()
            if (!stroke.temporary) continue
            val fadeDelay = stroke.fadeDelayMs.coerceAtLeast(1L)
            val activityAt = if (lastStylusEventAt > stroke.createdAt) {
                lastStylusEventAt
            } else {
                stroke.createdAt
            }
            val idleAge = (now - activityAt).coerceAtLeast(0L)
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
        drawActiveStrokePreview(canvas)
        laserDot?.let {
            drawNeonDot(
                canvas,
                it,
                laserSettings.color,
                (laserSettings.opacity * 255f).toInt().coerceIn(0, 255),
                laserSettings.size
            )
        }
        // The persistent ink is cached and updated by each stylus sample.
        // Only temporary laser strokes need animation frames for their fade.
        if (strokes.any { it.temporary }) {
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
        strokes.removeLastOrNull()?.let {
            redoStrokes += it
            annotationBitmapDirty = true
        }
        invalidate()
    }

    fun redo() {
        redoStrokes.removeLastOrNull()?.let {
            strokes += it
            annotationBitmapDirty = true
        }
        invalidate()
    }

    fun clearAnnotations() {
        activeStroke.clear()
        cachedActiveSegmentCount = 0
        laserDot = null
        redoStrokes.clear()
        strokes.clear()
        annotationBitmap?.eraseColor(android.graphics.Color.TRANSPARENT)
        annotationBitmapDirty = annotationBitmap == null
        invalidate()
    }

    private fun markStylusActivity(indicator: StylusIndicator) {
        stylusContact = true
        lastStylusEventAt = System.currentTimeMillis()
        onStylusIndicatorChanged?.invoke(indicator)
        removeCallbacks(waitingRunnable)
        postDelayed(waitingRunnable, STYLUS_IDLE_TIMEOUT_MS)
    }

    companion object {
        private const val STYLUS_IDLE_TIMEOUT_MS = 2_000L
    }
}
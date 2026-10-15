package com.pwlive.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import java.util.ArrayDeque
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.cos
import kotlin.math.PI
import kotlin.math.sqrt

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
                clearActiveLaserStroke()
                eraserCursor = null
                invalidate()
            }
        }

    var inkVisible: Boolean = true
        set(value) {
            field = value
            invalidate()
        }

    var selectedTool: AnnotationTool = AnnotationTool.LASER
        set(value) {
            field = value
            if (value != AnnotationTool.ERASER) {
                eraserCursor = null
            }
            invalidate()
        }
    var laserSettings: LaserSettings = LaserSettings()
        set(value) {
            field = value
            laserDashEffect = DashPathEffect(
                floatArrayOf(max(8f, value.size * 2.2f), max(4f, value.size * 1.1f)),
                0f
            )
            trimActiveLaserSamples()
            publishLaserLengthIfEnabled()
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
    var eraserSettings: EraserSettings = EraserSettings()
        set(value) {
            field = value
            invalidate()
        }
    var dropperArmed: Boolean = false
    var onStylusIndicatorChanged: ((StylusIndicator) -> Unit)? = null
    var onLaserLengthChanged: ((Int) -> Unit)? = null
    var onDropperSampleRequested: ((Float, Float) -> Unit)? = null
    var onAnnotationHistoryTrimmed: (() -> Unit)? = null
    private var laserDashEffect = DashPathEffect(floatArrayOf(8f, 5f), 0f)

    private data class InkPoint(
        val x: Float,
        val y: Float,
        val pressure: Float,
        val eventTimeMs: Long
    )

    private class NativeStroke(
        val paths: MutableList<MutableList<InkPoint>>,
        val color: Int,
        val width: Float,
        val alpha: Int,
        val tool: AnnotationTool,
        val shape: DrawingShape,
        val dashed: Boolean,
        val createdAt: Long,
        val temporary: Boolean,
        val fadeDelayMs: Long
    ) {
        data class RenderData(
            val path: Path,
            val averagePressure: Float
        )

        private var cachedRenderData: List<RenderData>? = null
        private var minX = Float.POSITIVE_INFINITY
        private var minY = Float.POSITIVE_INFINITY
        private var maxX = Float.NEGATIVE_INFINITY
        private var maxY = Float.NEGATIVE_INFINITY

        init {
            rebuildBounds()
        }

        fun cachedRenderData(): List<RenderData>? = cachedRenderData

        fun cacheRenderData(data: List<RenderData>) {
            cachedRenderData = data
        }

        fun replacePaths(replacement: List<MutableList<InkPoint>>) {
            paths.clear()
            paths.addAll(replacement)
            cachedRenderData = null
            rebuildBounds()
        }

        fun mayTouch(x: Float, y: Float, radius: Float): Boolean =
            paths.isNotEmpty() &&
                x >= minX - radius &&
                x <= maxX + radius &&
                y >= minY - radius &&
                y <= maxY + radius

        private fun rebuildBounds() {
            minX = Float.POSITIVE_INFINITY
            minY = Float.POSITIVE_INFINITY
            maxX = Float.NEGATIVE_INFINITY
            maxY = Float.NEGATIVE_INFINITY
            paths.forEach { path ->
                path.forEach { point ->
                    minX = minOf(minX, point.x)
                    minY = minOf(minY, point.y)
                    maxX = maxOf(maxX, point.x)
                    maxY = maxOf(maxY, point.y)
                }
            }
        }
    }

    private val strokes = mutableListOf<NativeStroke>()
    private val redoStrokes = mutableListOf<NativeStroke>()
    private val activeStroke = mutableListOf<InkPoint>()
    private val activeLaserSamples = ArrayDeque<InkPoint>()
    private var activeLaserPath: Path? = null
    private var activeLaserPathDirty = false
    private var activeLaserLengthPx = 0f
    private var activeLaserTotalLengthPx = 0f
    private var lastReportedLaserLengthDp = -1
    private var retainedPointCount = 0
    private var historyLimitNoticeShown = false
    private var laserDot: PointF? = null
    private var eraserCursor: PointF? = null
    private var previousEraserPoint: InkPoint? = null
    private var dropperSamplingThisStroke = false
    private var stylusContact = false
    private var lastStylusIndicatorEventAt = 0L
    private var stylusDetectedForLaser = false
    private var laserIdleSince = 0L
    private var lastNotifiedIndicator: StylusIndicator? = null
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
        // Keep this transparent overlay on the parent's hardware-accelerated
        // canvas instead of rasterizing the entire screen-sized view in software.
        setLayerType(View.LAYER_TYPE_NONE, null)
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
        if (selectedTool == AnnotationTool.ERASER &&
            event.actionMasked != MotionEvent.ACTION_HOVER_EXIT
        ) {
            updateEraserCursor(event.getX(pointerIndex), event.getY(pointerIndex))
        }
        markStylusActivity(StylusIndicator.HOVERING)
        if (event.actionMasked == MotionEvent.ACTION_HOVER_EXIT) {
            stylusContact = false
            eraserCursor = null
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
        clearActiveLaserStroke()
        if (selectedTool == AnnotationTool.ERASER) {
            updateEraserCursor(point.x, point.y)
        }
        dropperSamplingThisStroke = false
        if (dropperArmed) {
            dropperSamplingThisStroke = true
            onDropperSampleRequested?.invoke(point.x, point.y)
            return
        }
        when {
            selectedTool == AnnotationTool.ERASER -> {
                previousEraserPoint = point
                eraseAt(point)
            }
            selectedTool == AnnotationTool.LASER -> {
                activeLaserTotalLengthPx = 0f
                lastReportedLaserLengthDp = -1
                publishLaserLengthIfEnabled()
                appendLaserPoint(point)
            }
            else -> appendActivePoint(point)
        }
    }

    private fun addPoint(point: InkPoint) {
        if (dropperSamplingThisStroke) return
        if (selectedTool == AnnotationTool.ERASER) {
            updateEraserCursor(point.x, point.y)
        }
        if (dropperArmed) {
            dropperSamplingThisStroke = true
            onDropperSampleRequested?.invoke(point.x, point.y)
            return
        }
        when {
            selectedTool == AnnotationTool.ERASER -> {
                eraseBetween(previousEraserPoint, point)
                previousEraserPoint = point
            }
            selectedTool == AnnotationTool.LASER -> appendLaserPoint(point)
            else -> appendActivePoint(point)
        }
    }

    private fun appendLaserPoint(point: InkPoint) {
        val previous = activeLaserSamples.peekLast()
        if (previous != null && distanceSquared(previous, point) < MIN_POINT_DISTANCE_SQUARED) {
            updateLaserDot(point)
            return
        }
        if (previous != null) {
            val segmentLength = distanceBetween(previous, point)
            activeLaserLengthPx += segmentLength
            activeLaserTotalLengthPx += segmentLength
        }
        val canExtendCachedPath = activeLaserPath != null && !activeLaserPathDirty
        activeLaserSamples.addLast(point)
        if (canExtendCachedPath) {
            activeLaserPath?.lineTo(point.x, point.y)
        } else {
            activeLaserPathDirty = true
        }
        updateLaserDot(point)
        publishLaserLengthIfEnabled()
        trimActiveLaserSamples()
    }

    private fun trimActiveLaserSamples() {
        var trimmed = false
        while (!laserSettings.tail && activeLaserSamples.size > MAX_NO_TAIL_SAMPLES) {
            val first = activeLaserSamples.removeFirst()
            activeLaserSamples.peekFirst()?.let { next ->
                activeLaserLengthPx -= distanceBetween(first, next)
            }
            trimmed = true
        }

        if (laserSettings.tail && !laserSettings.dashedLine && laserSettings.fixedLengthEnabled) {
            val maxLengthPx = laserSettings.fixedLengthDp * resources.displayMetrics.density
            while (activeLaserSamples.size > 1 && activeLaserLengthPx > maxLengthPx) {
                val iterator = activeLaserSamples.iterator()
                val first = iterator.next()
                val second = iterator.next()
                val firstSegmentLength = distanceBetween(first, second)
                val excessLength = activeLaserLengthPx - maxLengthPx
                if (firstSegmentLength <= excessLength || firstSegmentLength <= 0.0001f) {
                    activeLaserSamples.removeFirst()
                    activeLaserLengthPx -= firstSegmentLength
                } else {
                    val fraction = (excessLength / firstSegmentLength).coerceIn(0f, 1f)
                    activeLaserSamples.removeFirst()
                    activeLaserSamples.addFirst(interpolatePoint(first, second, fraction))
                    activeLaserLengthPx = maxLengthPx
                }
                trimmed = true
            }
        }

        activeLaserLengthPx = activeLaserLengthPx.coerceAtLeast(0f)
        if (trimmed) activeLaserPathDirty = true
    }

    private fun activeLaserRenderPath(): Path? {
        if (activeLaserSamples.isEmpty()) return null
        if (activeLaserPath == null || activeLaserPathDirty) {
            activeLaserPath = buildSmoothPath(activeLaserSamples.toList())
            activeLaserPathDirty = false
        }
        return activeLaserPath
    }

    private fun clearActiveLaserStroke() {
        activeLaserSamples.clear()
        activeLaserLengthPx = 0f
        activeLaserPath = null
        activeLaserPathDirty = false
        laserDot = null
    }

    private fun publishLaserLengthIfEnabled() {
        if (!laserSettings.lengthDetectionEnabled ||
            !laserSettings.tail ||
            laserSettings.dashedLine
        ) return
        val density = resources.displayMetrics.density.coerceAtLeast(0.01f)
        val lengthDp = (activeLaserTotalLengthPx / density + 0.5f).toInt().coerceAtLeast(0)
        if (lengthDp != lastReportedLaserLengthDp) {
            lastReportedLaserLengthDp = lengthDp
            onLaserLengthChanged?.invoke(lengthDp)
        }
    }

    private fun resetLaserLengthMeasurement() {
        activeLaserTotalLengthPx = 0f
        lastReportedLaserLengthDp = -1
        publishLaserLengthIfEnabled()
    }

    private fun updateLaserDot(point: InkPoint) {
        val dot = laserDot ?: PointF().also { laserDot = it }
        dot.set(point.x, point.y)
    }

    private fun distanceBetween(first: InkPoint, second: InkPoint): Float =
        hypot((second.x - first.x).toDouble(), (second.y - first.y).toDouble()).toFloat()

    private fun interpolatePoint(first: InkPoint, second: InkPoint, fraction: Float): InkPoint =
        InkPoint(
            x = first.x + (second.x - first.x) * fraction,
            y = first.y + (second.y - first.y) * fraction,
            pressure = first.pressure + (second.pressure - first.pressure) * fraction,
            eventTimeMs = first.eventTimeMs +
                ((second.eventTimeMs - first.eventTimeMs) * fraction).toLong()
        )

    private fun appendActivePoint(point: InkPoint) {
        val previous = activeStroke.lastOrNull()
        if (previous != null) {
            val dx = point.x - previous.x
            val dy = point.y - previous.y
            if (dx * dx + dy * dy < MIN_POINT_DISTANCE_SQUARED) {
                activeStroke[activeStroke.lastIndex] = point
                return
            }
        }

        activeStroke += point
        if (activeStroke.size > MAX_ACTIVE_NON_LASER_STROKE_POINTS) {
            // Compact in place at the hard bound; repeated ArrayList.removeAt()
            // here would shift thousands of points and create an eraser-like lag.
            val lastPoint = activeStroke.last()
            val originalSize = activeStroke.size
            var writeIndex = 1
            var readIndex = 2
            while (readIndex < originalSize - 1) {
                activeStroke[writeIndex++] = activeStroke[readIndex]
                readIndex += 2
            }
            activeStroke[writeIndex] = lastPoint
            while (activeStroke.size > writeIndex + 1) {
                activeStroke.removeAt(activeStroke.lastIndex)
            }
        }
    }

    private fun finishStroke() {
        if (dropperSamplingThisStroke) {
            dropperSamplingThisStroke = false
            activeStroke.clear()
            clearActiveLaserStroke()
            previousEraserPoint = null
            return
        }
        val isLaser = selectedTool == AnnotationTool.LASER
        val strokePoints = if (isLaser) activeLaserSamples.toList() else activeStroke
        if (selectedTool != AnnotationTool.ERASER &&
            strokePoints.isNotEmpty() &&
            (!isLaser || laserSettings.tail)
        ) {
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
            val shape = if (isLaser) DrawingShape.FREEHAND else drawingSettings.shape
            val savedPoints = if (shape != DrawingShape.FREEHAND && strokePoints.size > 1) {
                mutableListOf(strokePoints.first(), strokePoints.last())
            } else {
                strokePoints.toMutableList()
            }
            val savedStroke = NativeStroke(
                paths = mutableListOf(savedPoints),
                color = color,
                width = width,
                alpha = alpha,
                tool = selectedTool,
                shape = shape,
                dashed = isLaser && laserSettings.dashedLine,
                createdAt = System.currentTimeMillis(),
                temporary = isLaser,
                fadeDelayMs = laserSettings.fadeDelayMs
            )
            if (isLaser) {
                val cachedPath = Path(activeLaserRenderPath() ?: buildSmoothPath(savedPoints))
                savedStroke.cacheRenderData(
                    listOf(NativeStroke.RenderData(cachedPath, 0.5f))
                )
            }
            strokes += savedStroke
            retainedPointCount += savedPoints.size
            clearRedoHistory()
            trimStoredHistory()
            if (isLaser) trimTemporaryLaserTrails()
        }
        activeStroke.clear()
        clearActiveLaserStroke()
        previousEraserPoint = null
    }

    private fun trimTemporaryLaserTrails() {
        var trailCount = strokes.count { it.temporary }
        while (trailCount > MAX_TEMPORARY_LASER_STROKES) {
            val index = strokes.indexOfFirst { it.temporary }
            if (index < 0) break
            val removed = strokes.removeAt(index)
            retainedPointCount -= pointCount(removed)
            trailCount--
        }
        retainedPointCount = retainedPointCount.coerceAtLeast(0)
    }

    private fun pointCount(stroke: NativeStroke): Int =
        stroke.paths.sumOf { it.size }

    private fun clearRedoHistory() {
        redoStrokes.forEach { retainedPointCount -= pointCount(it) }
        redoStrokes.clear()
        retainedPointCount = retainedPointCount.coerceAtLeast(0)
    }

    private fun trimStoredHistory() {
        var strokeCount = strokes.size + redoStrokes.size
        var trimmed = false
        while (strokeCount > MAX_STORED_STROKES ||
            retainedPointCount > MAX_STORED_ANNOTATION_POINTS
        ) {
            val oldestStroke = strokes.firstOrNull()
            val oldestRedo = redoStrokes.firstOrNull()
            if (oldestStroke == null && oldestRedo == null) break
            val removeFromStrokes = when {
                oldestStroke == null -> false
                oldestRedo == null -> true
                else -> oldestStroke.createdAt <= oldestRedo.createdAt
            }
            val removed = if (removeFromStrokes) {
                strokes.removeAt(0)
            } else {
                redoStrokes.removeAt(0)
            }
            retainedPointCount -= pointCount(removed)
            strokeCount--
            trimmed = true
        }
        retainedPointCount = retainedPointCount.coerceAtLeast(0)
        if (trimmed && !historyLimitNoticeShown) {
            historyLimitNoticeShown = true
            onAnnotationHistoryTrimmed?.invoke()
        }
    }

    private fun eraseAt(point: InkPoint) {
        val eraserRadius = eraserSettings.size.coerceAtLeast(1f) / 2f
        val iterator = strokes.iterator()
        while (iterator.hasNext()) {
            val stroke = iterator.next()
            val radius = eraserRadius + visibleStrokeHalfWidth(stroke)
            if (!stroke.mayTouch(point.x, point.y, radius)) continue

            if (eraserSettings.mode == EraserMode.STROKE) {
                if (stroke.paths.any { path -> pathTouchesPoint(path, point, radius) }) {
                    retainedPointCount -= pointCount(stroke)
                    iterator.remove()
                }
                continue
            }

            // Do not replace every path on every stylus sample. The previous
            // implementation copied/rebuilt untouched paths, which made
            // partial erasing progressively slower as annotations accumulated.
            var changed = false
            val remainingPaths = mutableListOf<MutableList<InkPoint>>()
            stroke.paths.forEach { path ->
                val result = eraseCircleFromPath(path, point, radius)
                if (result.changed) {
                    changed = true
                    remainingPaths.addAll(result.paths)
                } else {
                    remainingPaths += path
                }
            }
            if (changed) {
                val previousPointCount = pointCount(stroke)
                stroke.replacePaths(remainingPaths)
                retainedPointCount -= previousPointCount - pointCount(stroke)
                if (stroke.paths.isEmpty()) iterator.remove()
            }
        }
    }

    private fun eraseBetween(start: InkPoint?, end: InkPoint) {
        if (start == null) {
            eraseAt(end)
            return
        }
        val dx = end.x - start.x
        val dy = end.y - start.y
        val distance = hypot(dx.toDouble(), dy.toDouble()).toFloat()
        val spacing = (eraserSettings.size * 0.4f).coerceAtLeast(4f)
        val steps = (distance / spacing).toInt().coerceIn(1, MAX_ERASER_STEPS_PER_SAMPLE)
        for (step in 1..steps) {
            val fraction = step.toFloat() / steps
            eraseAt(
                InkPoint(
                    start.x + dx * fraction,
                    start.y + dy * fraction,
                    end.pressure,
                    end.eventTimeMs
                )
            )
        }
    }

    private fun pathTouchesPoint(path: List<InkPoint>, point: InkPoint, radius: Float): Boolean {
        if (path.isEmpty()) return false
        val radiusSquared = radius * radius
        if (path.size == 1) return distanceSquared(path.first(), point) <= radiusSquared
        for (index in 0 until path.lastIndex) {
            if (distanceToSegmentSquared(point.x, point.y, path[index], path[index + 1]) <= radiusSquared) {
                return true
            }
        }
        return false
    }

    private data class PathEraseResult(
        val changed: Boolean,
        val paths: List<MutableList<InkPoint>>
    )

    private fun eraseCircleFromPath(
        path: MutableList<InkPoint>,
        center: InkPoint,
        radius: Float
    ): PathEraseResult {
        if (path.isEmpty()) return PathEraseResult(true, emptyList())
        val radiusSquared = radius * radius
        if (path.size == 1) {
            return if (distanceSquared(path.first(), center) <= radiusSquared) {
                PathEraseResult(true, emptyList())
            } else {
                PathEraseResult(false, listOf(path))
            }
        }

        val result = mutableListOf<MutableList<InkPoint>>()
        var fragment = mutableListOf<InkPoint>()
        var changed = false

        fun flushFragment() {
            if (fragment.isNotEmpty()) result += fragment
            fragment = mutableListOf()
        }

        fun pointAt(start: InkPoint, end: InkPoint, fraction: Float): InkPoint =
            InkPoint(
                start.x + (end.x - start.x) * fraction,
                start.y + (end.y - start.y) * fraction,
                start.pressure + (end.pressure - start.pressure) * fraction,
                (start.eventTimeMs + (end.eventTimeMs - start.eventTimeMs) * fraction).toLong()
            )

        for (segmentIndex in 0 until path.lastIndex) {
            val start = path[segmentIndex]
            val end = path[segmentIndex + 1]
            val dx = end.x - start.x
            val dy = end.y - start.y
            val lengthSquared = dx * dx + dy * dy
            if (lengthSquared <= 0.0001f) {
                if (distanceSquared(start, center) <= radiusSquared) {
                    changed = true
                    flushFragment()
                } else {
                    if (fragment.isEmpty()) fragment += start
                    fragment += end
                }
                continue
            }

            val segmentMayTouchCircle =
                max(start.x, end.x) >= center.x - radius &&
                    min(start.x, end.x) <= center.x + radius &&
                    max(start.y, end.y) >= center.y - radius &&
                    min(start.y, end.y) <= center.y + radius
            if (!segmentMayTouchCircle ||
                distanceToSegmentSquared(center.x, center.y, start, end) > radiusSquared
            ) {
                if (fragment.isEmpty()) {
                    fragment += start
                } else if (distanceSquared(fragment.last(), start) > 0.01f) {
                    flushFragment()
                    fragment += start
                }
                fragment += end
                continue
            }

            val offsetX = start.x - center.x
            val offsetY = start.y - center.y
            val projection = 2f * (offsetX * dx + offsetY * dy)
            val constant = offsetX * offsetX + offsetY * offsetY - radiusSquared
            val discriminant = projection * projection - 4f * lengthSquared * constant
            val breakpoints = mutableListOf(0f, 1f)
            if (discriminant >= 0f) {
                val root = sqrt(discriminant)
                val firstRoot = (-projection - root) / (2f * lengthSquared)
                val secondRoot = (-projection + root) / (2f * lengthSquared)
                if (firstRoot > 0f && firstRoot < 1f) breakpoints += firstRoot
                if (secondRoot > 0f && secondRoot < 1f) breakpoints += secondRoot
            }
            val sortedBreakpoints = breakpoints.distinct().sorted()
            for (index in 0 until sortedBreakpoints.lastIndex) {
                val from = sortedBreakpoints[index]
                val to = sortedBreakpoints[index + 1]
                val middle = pointAt(start, end, (from + to) * 0.5f)
                val outsideCircle = distanceSquared(middle, center) > radiusSquared
                if (!outsideCircle) {
                    changed = true
                    flushFragment()
                    continue
                }
                if (from > 0.0001f) flushFragment()
                val fragmentStart = pointAt(start, end, from)
                val fragmentEnd = pointAt(start, end, to)
                if (fragment.isEmpty()) {
                    fragment += fragmentStart
                } else if (distanceSquared(fragment.last(), fragmentStart) > 0.01f) {
                    flushFragment()
                    fragment += fragmentStart
                }
                fragment += fragmentEnd
                if (to < 0.9999f) flushFragment()
            }
        }
        flushFragment()
        return if (changed) {
            PathEraseResult(true, result)
        } else {
            PathEraseResult(false, listOf(path))
        }
    }

    private fun visibleStrokeHalfWidth(stroke: NativeStroke): Float =
        when (stroke.tool) {
            AnnotationTool.HIGHLIGHTER -> stroke.width * 1.3f
            AnnotationTool.LASER -> stroke.width * 2.4f
            else -> stroke.width / 2f
        }

    private fun distanceSquared(first: InkPoint, second: InkPoint): Float {
        val dx = first.x - second.x
        val dy = first.y - second.y
        return dx * dx + dy * dy
    }

    private fun distanceToSegmentSquared(
        x: Float,
        y: Float,
        start: InkPoint,
        end: InkPoint
    ): Float {
        val dx = end.x - start.x
        val dy = end.y - start.y
        val lengthSquared = dx * dx + dy * dy
        if (lengthSquared <= 0.0001f) {
            val px = x - start.x
            val py = y - start.y
            return px * px + py * py
        }
        val fraction = (((x - start.x) * dx + (y - start.y) * dy) / lengthSquared)
            .coerceIn(0f, 1f)
        val px = start.x + dx * fraction
        val py = start.y + dy * fraction
        val offsetX = x - px
        val offsetY = y - py
        return offsetX * offsetX + offsetY * offsetY
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!inkVisible) return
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
                retainedPointCount -= pointCount(stroke)
                iterator.remove()
                continue
            }
            val fade = if (stroke.temporary) {
                (1f - fadeAge.toFloat() / fadeDelay).coerceIn(0f, 1f)
            } else {
                1f
            }
            val renderData = stroke.cachedRenderData() ?: stroke.paths.map { path ->
                NativeStroke.RenderData(
                    buildShapePath(path, stroke.shape),
                    averagePressure(path)
                )
            }.also(stroke::cacheRenderData)
            stroke.paths.forEachIndexed { pathIndex, path ->
                val cached = renderData.getOrNull(pathIndex)
                drawStroke(
                    canvas,
                    path,
                    stroke.color,
                    (stroke.alpha * fade).toInt(),
                    stroke.width,
                    stroke.tool,
                    stroke.shape,
                    cached?.path,
                    cached?.averagePressure,
                    stroke.dashed
                )
            }
        }
        if (selectedTool == AnnotationTool.LASER && activeLaserSamples.isNotEmpty()) {
            drawStroke(
                canvas,
                emptyList(),
                laserSettings.color,
                (laserSettings.opacity * 255f).toInt(),
                laserSettings.size,
                AnnotationTool.LASER,
                cachedPath = activeLaserRenderPath(),
                laserDashed = laserSettings.dashedLine
            )
        } else if (activeStroke.isNotEmpty()) {
            val drawingSettings = when (selectedTool) {
                AnnotationTool.PEN -> penSettings
                AnnotationTool.HIGHLIGHTER -> highlighterSettings
                else -> DrawingSettings()
            }
            val shape = drawingSettings.shape
            val renderPoints = if (shape != DrawingShape.FREEHAND && activeStroke.size > 1) {
                listOf(activeStroke.first(), activeStroke.last())
            } else {
                predictedStrokePoints(activeStroke)
            }
            drawStroke(
                canvas,
                renderPoints,
                drawingSettings.color,
                (drawingSettings.opacity * 255f).toInt(),
                drawingSettings.width,
                selectedTool,
                shape
            )
        }
        laserDot?.takeIf { selectedTool == AnnotationTool.LASER && !laserSettings.tail }?.let {
            drawNeonDot(
                canvas,
                it,
                laserSettings.color,
                (laserSettings.opacity * 255f).toInt().coerceIn(0, 255),
                laserSettings.size
            )
        }
        eraserCursor?.let {
            if (selectedTool == AnnotationTool.ERASER) {
                drawEraserCursor(canvas, it, eraserSettings.size)
            }
        }
        if (strokes.any { it.temporary }) {
            // Fade animation is intentionally capped at ~30 fps; stylus events
            // still invalidate immediately so input drawing remains responsive.
            postInvalidateDelayed(LASER_FADE_FRAME_INTERVAL_MS)
        }
    }

    private fun drawStroke(
        canvas: Canvas,
        points: List<InkPoint>,
        color: Int,
        alpha: Int,
        width: Float,
        tool: AnnotationTool,
        shape: DrawingShape = DrawingShape.FREEHAND,
        cachedPath: Path? = null,
        cachedAveragePressure: Float? = null,
        laserDashed: Boolean = false
    ) {
        if (tool == AnnotationTool.LASER) {
            val path = cachedPath ?: if (points.isNotEmpty()) buildSmoothPath(points) else return
            drawNeonStroke(
                canvas,
                path,
                color,
                alpha,
                width,
                laserDashed
            )
            return
        }
        if (points.isEmpty()) return
        paint.style = Paint.Style.STROKE
        paint.color = color
        paint.alpha = alpha.coerceIn(0, 255)
        val baseWidth = if (tool == AnnotationTool.HIGHLIGHTER) width * 2.6f else width
        val strokeWidth = pressureAdjustedWidth(
            baseWidth,
            cachedAveragePressure ?: averagePressure(points)
        )
        if (points.size == 1) {
            paint.style = Paint.Style.FILL
            paint.strokeWidth = strokeWidth
            canvas.drawCircle(points.first().x, points.first().y, paint.strokeWidth / 2f, paint)
            paint.style = Paint.Style.STROKE
            return
        }
        // Draw each stroke as one path. Rendering separately capped segments
        // repeatedly overdraws their joins, creating bead-like blobs—especially
        // with the translucent highlighter.
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = strokeWidth
        canvas.drawPath(
            cachedPath ?: buildShapePath(points, shape),
            paint
        )
    }

    private fun buildShapePath(points: List<InkPoint>, shape: DrawingShape): Path {
        if (points.isEmpty() || shape == DrawingShape.FREEHAND) {
            return buildSmoothPath(points)
        }
        val first = points.first()
        val last = points.last()
        val left = min(first.x, last.x)
        val right = max(first.x, last.x)
        val top = min(first.y, last.y)
        val bottom = max(first.y, last.y)
        val path = Path()

        when (shape) {
            DrawingShape.LINE -> {
                path.moveTo(first.x, first.y)
                path.lineTo(last.x, last.y)
            }
            DrawingShape.RECTANGLE -> {
                path.addRect(left, top, right, bottom, Path.Direction.CW)
            }
            DrawingShape.CIRCLE -> {
                path.addOval(RectF(left, top, right, bottom), Path.Direction.CW)
            }
            DrawingShape.ARROW -> {
                path.moveTo(first.x, first.y)
                path.lineTo(last.x, last.y)
                val angle = kotlin.math.atan2(last.y - first.y, last.x - first.x)
                val headLength = max(12f, hypot(last.x - first.x, last.y - first.y) * 0.18f)
                val spread = PI.toFloat() / 6f
                path.moveTo(last.x, last.y)
                path.lineTo(
                    last.x - headLength * cos(angle - spread),
                    last.y - headLength * sin(angle - spread)
                )
                path.moveTo(last.x, last.y)
                path.lineTo(
                    last.x - headLength * cos(angle + spread),
                    last.y - headLength * sin(angle + spread)
                )
            }
            DrawingShape.TRIANGLE -> {
                val centerX = (left + right) / 2f
                path.moveTo(centerX, top)
                path.lineTo(right, bottom)
                path.lineTo(left, bottom)
                path.close()
            }
            DrawingShape.STAR -> {
                val centerX = (left + right) / 2f
                val centerY = (top + bottom) / 2f
                val outerRadius = min(right - left, bottom - top) / 2f
                val innerRadius = outerRadius * 0.42f
                for (index in 0 until 10) {
                    val angle = -PI.toFloat() / 2f + index * PI.toFloat() / 5f
                    val radius = if (index % 2 == 0) outerRadius else innerRadius
                    val x = centerX + cos(angle) * radius
                    val y = centerY + sin(angle) * radius
                    if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
            }
            DrawingShape.FREEHAND -> return buildSmoothPath(points)
        }
        return path
    }

    private fun drawNeonStroke(
        canvas: Canvas,
        path: Path,
        color: Int,
        alpha: Int,
        width: Float,
        dashed: Boolean
    ) {
        val safeWidth = width.coerceAtLeast(2f)
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        paint.color = color
        paint.maskFilter = null
        if (dashed) {
            paint.pathEffect = laserDashEffect
            paint.alpha = alpha.coerceIn(0, 255)
            paint.strokeWidth = safeWidth
            canvas.drawPath(path, paint)
            paint.pathEffect = null
            return
        }

        // A soft-looking halo made from translucent solid strokes. BlurMaskFilter
        // forced this full-screen view into software rendering and stalled video.
        paint.pathEffect = null
        paint.alpha = (alpha * 0.18f).toInt().coerceIn(0, 255)
        paint.strokeWidth = safeWidth * 2.8f
        canvas.drawPath(path, paint)
        paint.alpha = alpha.coerceIn(0, 255)
        paint.strokeWidth = safeWidth
        canvas.drawPath(path, paint)
        paint.color = android.graphics.Color.WHITE
        paint.alpha = (alpha * 0.72f).toInt().coerceIn(0, 255)
        paint.strokeWidth = max(1f, safeWidth * 0.22f)
        canvas.drawPath(path, paint)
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

    private fun averagePressure(points: List<InkPoint>): Float =
        points.fold(0f) { total, point -> total + point.pressure } /
            points.size.coerceAtLeast(1)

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

    private fun normalizedPressure(value: Float): Float =
        if (value.isFinite() && value > 0f) value.coerceIn(0f, 1f) else 0.5f

    private fun midpoint(first: Float, second: Float): Float = (first + second) * 0.5f

    private fun drawNeonDot(canvas: Canvas, point: PointF, color: Int, alpha: Int, width: Float) {
        val radius = width.coerceAtLeast(8f)
        paint.style = Paint.Style.FILL
        paint.color = color
        paint.maskFilter = null
        paint.alpha = (alpha * 0.2f).toInt().coerceIn(0, 255)
        canvas.drawCircle(point.x, point.y, radius * 1.8f, paint)
        paint.alpha = alpha.coerceIn(0, 255)
        canvas.drawCircle(point.x, point.y, radius, paint)
        paint.color = android.graphics.Color.WHITE
        paint.alpha = (alpha * 0.9f).toInt().coerceIn(0, 255)
        canvas.drawCircle(point.x, point.y, max(2f, radius * 0.27f), paint)
        paint.style = Paint.Style.STROKE
    }

    private fun drawEraserCursor(canvas: Canvas, point: PointF, size: Float) {
        // Keep this cursor cheap: no blur, path allocation, or child view.
        val radius = (size.coerceIn(6f, 80f) / 2f).coerceAtLeast(4f)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3f
        paint.color = android.graphics.Color.BLACK
        paint.alpha = 185
        canvas.drawCircle(point.x, point.y, radius + 1.5f, paint)
        paint.strokeWidth = 1.5f
        paint.color = android.graphics.Color.WHITE
        paint.alpha = 235
        canvas.drawCircle(point.x, point.y, radius, paint)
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
        clearActiveLaserStroke()
        resetLaserLengthMeasurement()
        previousEraserPoint = null
        redoStrokes.clear()
        strokes.clear()
        retainedPointCount = 0
        historyLimitNoticeShown = false
        invalidate()
    }

    private fun markStylusActivity(indicator: StylusIndicator) {
        val now = System.currentTimeMillis()
        stylusContact = true
        lastStylusIndicatorEventAt = now
        updateLaserActivity(indicator, now)
        if (lastNotifiedIndicator != indicator) {
            lastNotifiedIndicator = indicator
            onStylusIndicatorChanged?.invoke(indicator)
        }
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

    private fun updateEraserCursor(x: Float, y: Float) {
        val cursor = eraserCursor ?: PointF().also { eraserCursor = it }
        cursor.set(x, y)
        invalidate()
    }

    companion object {
        private const val STYLUS_IDLE_TIMEOUT_MS = 2_000L
        private const val MAX_NO_TAIL_SAMPLES = 300
        private const val MAX_TEMPORARY_LASER_STROKES = 12
        private const val MAX_ACTIVE_NON_LASER_STROKE_POINTS = 4_096
        private const val MAX_STORED_STROKES = 1_000
        private const val MAX_STORED_ANNOTATION_POINTS = 100_000
        private const val MAX_ERASER_STEPS_PER_SAMPLE = 48
        private const val LASER_FADE_FRAME_INTERVAL_MS = 33L
        private const val MIN_POINT_DISTANCE_SQUARED = 0.64f
    }
}
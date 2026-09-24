package dev.sumanth.spd.ui.component

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Colorize
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Highlight
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Redo
import androidx.compose.material.icons.filled.Screenshot
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.sumanth.spd.R
import kotlin.math.roundToInt

internal enum class AnnotationTool {
    LASER,
    PEN,
    HIGHLIGHTER,
    ERASER
}

internal enum class LaserMode {
    DOT,
    TRAIL
}

internal enum class StylusIndicator {
    WAITING,
    HOVERING,
    DETECTED
}

internal data class LaserSettings(
    val color: Color = Color(0xFFFF2638),
    val size: Float = 10f,
    val opacity: Float = 0.96f,
    val tail: Boolean = true,
    val mode: LaserMode = LaserMode.TRAIL,
    val fadeDelayMs: Long = 1_500L,
    val clearOnNewStroke: Boolean = false
)

internal data class DrawingSettings(
    val color: Color = Color.White,
    val width: Float = 5f,
    val opacity: Float = 0.9f
)

internal data class AnnotationStroke(
    val points: List<androidx.compose.ui.geometry.Offset>,
    val color: Color,
    val width: Float,
    val alpha: Float,
    val tool: AnnotationTool,
    val createdAt: Long,
    val temporary: Boolean,
    val fadeDelayMs: Long = 1_500L
)

internal val annotationPalette: List<Color> = listOf(
    "#FF2638", "#FF5252", "#FF1744", "#D50000", "#FF6D00", "#FF9100", "#FFC400", "#FFD600",
    "#FFFF00", "#C6FF00", "#76FF03", "#00E676", "#00C853", "#00BFA5", "#00B8D4", "#00B0FF",
    "#2979FF", "#304FFE", "#651FFF", "#7C4DFF", "#AA00FF", "#D500F9", "#F50057", "#FF4081",
    "#F8BBD0", "#FFCDD2", "#FFCCBC", "#FFE0B2", "#FFF9C4", "#F0F4C3", "#DCEDC8", "#C8E6C9",
    "#B2DFDB", "#B2EBF2", "#B3E5FC", "#BBDEFB", "#C5CAE9", "#D1C4E9", "#E1BEE7", "#F8BBD0",
    "#FFFFFF", "#F5F5F5", "#E0E0E0", "#BDBDBD", "#9E9E9E", "#757575", "#616161", "#424242",
    "#212121", "#000000", "#795548", "#8D6E63", "#A1887F", "#FFAB91", "#80CBC4", "#80DEEA",
    "#81D4FA", "#90CAF9", "#9FA8DA", "#B39DDB", "#CE93D8", "#F48FB1"
).map(::colorFromHex)

private fun colorFromHex(value: String): Color {
    return Color(android.graphics.Color.parseColor(value))
}

@Composable
internal fun AnnotationCanvas(
    strokes: List<AnnotationStroke>,
    activePoints: List<androidx.compose.ui.geometry.Offset>,
    activeTool: AnnotationTool,
    activeColor: Color,
    activeWidth: Float,
    activeAlpha: Float,
    laserDot: androidx.compose.ui.geometry.Offset?,
    nowMs: Long
) {
    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
        strokes.forEach { stroke ->
            if (!stroke.temporary || nowMs - stroke.createdAt < 2_000L) {
                drawAnnotationStroke(stroke, nowMs)
            }
        }
        if (activePoints.isNotEmpty() && activeTool != AnnotationTool.ERASER) {
            drawPoints(
                activePoints,
                activeColor,
                activeWidth,
                activeAlpha,
                activeTool == AnnotationTool.HIGHLIGHTER
            )
        }
        laserDot?.let {
            drawCircle(
                color = activeColor.copy(alpha = activeAlpha),
                radius = activeWidth.coerceAtLeast(8f),
                center = it
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.9f),
                radius = (activeWidth * 0.27f).coerceAtLeast(2f),
                center = it
            )
        }
    }
}

private fun DrawScope.drawAnnotationStroke(stroke: AnnotationStroke, nowMs: Long) {
    val age = (nowMs - stroke.createdAt).coerceAtLeast(0L)
    val fade = if (stroke.temporary) (1f - age / stroke.fadeDelayMs.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f) else 1f
    drawPoints(stroke.points, stroke.color, stroke.width, stroke.alpha * fade, stroke.tool == AnnotationTool.HIGHLIGHTER)
}

private fun DrawScope.drawPoints(
    points: List<androidx.compose.ui.geometry.Offset>,
    color: Color,
    width: Float,
    alpha: Float,
    highlighter: Boolean
) {
    if (points.size == 1) {
        drawCircle(color.copy(alpha = alpha), width / 2f, points.first())
        return
    }
    val path = Path().apply {
        moveTo(points.first().x, points.first().y)
        if (points.size == 2) {
            val last = points.last()
            quadraticTo(last.x, last.y, last.x, last.y)
        } else {
            val firstMidpoint = Offset(
                (points[0].x + points[1].x) * 0.5f,
                (points[0].y + points[1].y) * 0.5f
            )
            lineTo(firstMidpoint.x, firstMidpoint.y)
            for (index in 1 until points.lastIndex) {
                val nextMidpoint = Offset(
                    (points[index].x + points[index + 1].x) * 0.5f,
                    (points[index].y + points[index + 1].y) * 0.5f
                )
                quadraticTo(
                    points[index].x,
                    points[index].y,
                    nextMidpoint.x,
                    nextMidpoint.y
                )
            }
            val last = points.last()
            quadraticTo(last.x, last.y, last.x, last.y)
        }
    }
    drawPath(
        path = path,
        color = color.copy(alpha = alpha),
        style = Stroke(
            width = if (highlighter) width * 2.6f else width,
            cap = StrokeCap.Round
        )
    )
}

@Composable
internal fun AnnotationOverlayUi(
    floatingVisible: Boolean,
    toolbarExpanded: Boolean,
    floatingX: Float,
    floatingY: Float,
    onFloatingPositionChange: (Float, Float) -> Unit,
    onFloatingTap: () -> Unit,
    toolbarX: Float,
    toolbarY: Float,
    onToolbarPositionChange: (Float, Float) -> Unit,
    onClose: () -> Unit,
    onPanelBoundsChange: (Rect?) -> Unit,
    stylusIndicator: StylusIndicator,
    selectedTool: AnnotationTool,
    onToolSelected: (AnnotationTool) -> Unit,
    laserSettings: LaserSettings,
    onLaserSettingsChange: (LaserSettings) -> Unit,
    penSettings: DrawingSettings,
    onPenSettingsChange: (DrawingSettings) -> Unit,
    highlighterSettings: DrawingSettings,
    onHighlighterSettingsChange: (DrawingSettings) -> Unit,
    fastColors: List<Color>,
    onFastColorsChange: (List<Color>) -> Unit,
    dropperArmed: Boolean,
    onDropperToggle: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onClear: () -> Unit,
    onPauseResume: () -> Unit,
    isPlaying: Boolean,
    onScreenshot: () -> Unit
) {
    if (!floatingVisible) return

    var showLaserMenu by remember { mutableStateOf(false) }
    var showDrawingMenu by remember { mutableStateOf<AnnotationTool?>(null) }

    LaunchedEffect(floatingVisible, toolbarExpanded, showLaserMenu, showDrawingMenu) {
        if (!floatingVisible || !toolbarExpanded || (!showLaserMenu && showDrawingMenu == null)) {
            onPanelBoundsChange(null)
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val availableWidthPx = with(density) { maxWidth.toPx() }
        val availableHeightPx = with(density) { maxHeight.toPx() }

        if (!toolbarExpanded) {
            DraggablePencil(
                x = floatingX,
                y = floatingY,
                onPositionChange = onFloatingPositionChange,
                onTap = onFloatingTap
            )
        } else {
            if (showLaserMenu) {
                LaserPopover(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 142.dp)
                        .onGloballyPositioned { coordinates ->
                            onPanelBoundsChange(coordinates.boundsInRoot())
                        },
                    settings = laserSettings,
                    onSettingsChange = onLaserSettingsChange,
                    fastColors = fastColors,
                    onFastColorsChange = onFastColorsChange,
                    dropperArmed = dropperArmed,
                    onDropperToggle = onDropperToggle
                )
            }
            if (showDrawingMenu != null) {
                DrawingStylePopover(
                    tool = showDrawingMenu!!,
                    penSettings = penSettings,
                    onPenSettingsChange = onPenSettingsChange,
                    highlighterSettings = highlighterSettings,
                    onHighlighterSettingsChange = onHighlighterSettingsChange,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 142.dp)
                        .onGloballyPositioned { coordinates ->
                            onPanelBoundsChange(coordinates.boundsInRoot())
                        }
                )
            }

            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 76.dp)
                    .offset { IntOffset(toolbarX.roundToInt(), toolbarY.roundToInt()) }
                    .pointerInput(Unit) {
                        var currentToolbarX = toolbarX
                        var currentToolbarY = toolbarY
                        detectDragGestures {
                                change, dragAmount ->
                            change.consume()
                            currentToolbarX = (currentToolbarX + dragAmount.x)
                                .coerceIn(-availableWidthPx / 2f, availableWidthPx / 2f)
                            currentToolbarY = (currentToolbarY + dragAmount.y)
                                .coerceIn(-(availableHeightPx - 112f), 0f)
                            onToolbarPositionChange(currentToolbarX, currentToolbarY)
                        }
                    },
                shape = RoundedCornerShape(24.dp),
                color = Color(0xFF11141B).copy(alpha = 0.94f),
                shadowElevation = 14.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    AnnotationToolButton(
                        selected = selectedTool == AnnotationTool.LASER,
                        contentDescription = "Laser pointer",
                        onClick = {
                            val wasSelected = selectedTool == AnnotationTool.LASER
                            onToolSelected(AnnotationTool.LASER)
                            showDrawingMenu = null
                            showLaserMenu = if (wasSelected) !showLaserMenu else false
                        }
                    ) {
                        Image(
                            painter = androidx.compose.ui.res.painterResource(R.drawable.laser_pointer),
                            contentDescription = null,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                    AnnotationToolButton(
                        selected = selectedTool == AnnotationTool.PEN,
                        contentDescription = "Pen",
                        onClick = {
                            val wasSelected = selectedTool == AnnotationTool.PEN
                            onToolSelected(AnnotationTool.PEN)
                            showLaserMenu = false
                            showDrawingMenu = if (wasSelected) {
                                if (showDrawingMenu == AnnotationTool.PEN) null else AnnotationTool.PEN
                            } else {
                                null
                            }
                        }
                    ) {
                        Image(
                            painter = androidx.compose.ui.res.painterResource(R.drawable.annotation_pencil),
                            contentDescription = null,
                            modifier = Modifier.size(29.dp)
                        )
                    }
                    AnnotationToolButton(
                        selected = selectedTool == AnnotationTool.HIGHLIGHTER,
                        contentDescription = "Highlighter",
                        onClick = {
                            val wasSelected = selectedTool == AnnotationTool.HIGHLIGHTER
                            onToolSelected(AnnotationTool.HIGHLIGHTER)
                            showLaserMenu = false
                            showDrawingMenu = if (wasSelected) {
                                if (showDrawingMenu == AnnotationTool.HIGHLIGHTER) null else AnnotationTool.HIGHLIGHTER
                            } else {
                                null
                            }
                        }
                    ) {
                        Icon(Icons.Default.Highlight, null, tint = Color(0xFFFFD54F), modifier = Modifier.size(22.dp))
                    }
                    AnnotationToolButton(
                        selected = selectedTool == AnnotationTool.ERASER,
                        contentDescription = "Eraser",
                        onClick = {
                            onToolSelected(AnnotationTool.ERASER)
                            showLaserMenu = false
                            showDrawingMenu = null
                        }
                    ) {
                        Icon(Icons.Default.AutoFixHigh, null, tint = Color.White, modifier = Modifier.size(21.dp))
                    }
                    AnnotationDivider()
                    AnnotationToolButton(false, "Pause or resume video", onPauseResume) {
                        Icon(
                            if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            null,
                            tint = Color.White,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    AnnotationToolButton(false, "Take screenshot", onScreenshot) {
                        Icon(Icons.Default.Screenshot, null, tint = Color.White, modifier = Modifier.size(21.dp))
                    }
                    AnnotationDivider()
                    AnnotationToolButton(false, "Undo annotation", onUndo) {
                        Icon(Icons.Default.Undo, null, tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                    AnnotationToolButton(false, "Redo annotation", onRedo) {
                        Icon(Icons.Default.Redo, null, tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                    AnnotationToolButton(false, "Clear annotations", onClear) {
                        Icon(Icons.Default.DeleteSweep, null, tint = Color(0xFFFF7D88), modifier = Modifier.size(21.dp))
                    }
                    StylusStatusChip(stylusIndicator)
                    IconButton(onClick = onClose, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.Clear, "Close annotation tools", tint = Color.White.copy(alpha = 0.72f))
                    }
                }
            }
        }
    }
}

@Composable
private fun DraggablePencil(
    x: Float,
    y: Float,
    onPositionChange: (Float, Float) -> Unit,
    onTap: () -> Unit
) {
    val latestX = rememberUpdatedState(x)
    val latestY = rememberUpdatedState(y)
    val latestOnPositionChange = rememberUpdatedState(onPositionChange)
    val latestOnTap = rememberUpdatedState(onTap)

    Box(
        modifier = Modifier
            .offset { IntOffset(x.roundToInt(), y.roundToInt()) }
            .size(82.dp)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    var moved = false
                    var last = down.position
                    var totalDrag = Offset.Zero
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            if (!moved) latestOnTap.value()
                            break
                        }
                        val delta = change.position - last
                        totalDrag += delta
                        if (!moved && totalDrag.getDistance() > 6f) moved = true
                        if (moved) {
                            latestOnPositionChange.value(
                                latestX.value + totalDrag.x,
                                latestY.value + totalDrag.y
                            )
                            change.consume()
                        }
                        last = change.position
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Image(
            painter = androidx.compose.ui.res.painterResource(R.drawable.annotation_pencil),
            contentDescription = "Open annotation tools",
            modifier = Modifier.fillMaxSize()
        )
    }
}

@Composable
private fun LaserPopover(
    modifier: Modifier,
    settings: LaserSettings,
    onSettingsChange: (LaserSettings) -> Unit,
    fastColors: List<Color>,
    onFastColorsChange: (List<Color>) -> Unit,
    dropperArmed: Boolean,
    onDropperToggle: () -> Unit
) {
    var showFadeSlider by remember { mutableStateOf(false) }
    val clipboardManager = LocalClipboardManager.current

    Surface(
        modifier = modifier.width(390.dp),
        shape = RoundedCornerShape(22.dp),
        color = Color(0xFF151922).copy(alpha = 0.97f),
        shadowElevation = 18.dp
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Tune, null, tint = Color(0xFFFF5060), modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(8.dp))
                Text("Laser pointer", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Spacer(Modifier.weight(1f))
                Text("${settings.size.roundToInt()} px", color = Color.White.copy(alpha = 0.6f), fontSize = 11.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                fastColors.forEach { color ->
                    ColorChip(color, selected = color == settings.color) {
                        onSettingsChange(settings.copy(color = color))
                    }
                }
                if (fastColors.size < 8) {
                    Box(
                        Modifier
                            .size(25.dp)
                            .clip(CircleShape)
                            .border(1.dp, Color.White.copy(alpha = 0.35f), CircleShape)
                            .clickable { onFastColorsChange((fastColors + settings.color).take(8)) },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Add, "Save fast color", tint = Color.White, modifier = Modifier.size(15.dp))
                    }
                }
                Spacer(Modifier.weight(1f))
                Text("${if (fastColors.size < 8) "Save" else "8/8"} fast", color = Color.White.copy(alpha = 0.45f), fontSize = 10.sp)
            }
            PaletteRows(settings.color) { color ->
                onSettingsChange(settings.copy(color = color))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (dropperArmed) Color(0xFF63E6BE).copy(alpha = 0.2f) else Color.White.copy(alpha = 0.08f),
                    modifier = Modifier.clickable(onClick = onDropperToggle)
                ) {
                    Row(Modifier.padding(horizontal = 9.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Colorize, null, tint = if (dropperArmed) Color(0xFF63E6BE) else Color.White, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(if (dropperArmed) "Tap video" else "Dropper", color = Color.White, fontSize = 11.sp)
                    }
                }
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(14.dp)),
                    shape = RoundedCornerShape(14.dp),
                    color = Color.White.copy(alpha = 0.08f)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(21.dp)
                                .clip(CircleShape)
                                .background(settings.color)
                                .border(1.dp, Color.White.copy(alpha = 0.6f), CircleShape)
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Current color", color = Color.White.copy(alpha = 0.48f), fontSize = 9.sp)
                            Text(
                                settings.color.toHexString(),
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp
                            )
                        }
                        IconButton(
                            onClick = {
                                clipboardManager.getText()?.text
                                    ?.let(::parseHexColor)
                                    ?.let { onSettingsChange(settings.copy(color = it)) }
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(Icons.Default.ContentPaste, "Paste HEX color", tint = Color.White)
                        }
                    }
                }
            }
            Text("Size", color = Color.White.copy(alpha = 0.58f), fontSize = 11.sp)
            Slider(
                value = settings.size,
                onValueChange = { onSettingsChange(settings.copy(size = it)) },
                valueRange = 4f..34f,
                colors = SliderDefaults.colors(
                    thumbColor = Color(0xFFFF5264),
                    activeTrackColor = Color(0xFFFF5264),
                    inactiveTrackColor = Color.White.copy(alpha = 0.22f)
                )
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                TogglePill(
                    label = "Tail",
                    selected = settings.tail,
                    onClick = {
                        onSettingsChange(settings.copy(tail = true, mode = LaserMode.TRAIL))
                    }
                )
                TogglePill(
                    label = "No tail",
                    selected = !settings.tail,
                    onClick = {
                        onSettingsChange(settings.copy(tail = false, mode = LaserMode.DOT))
                    }
                )
                TogglePill(
                    label = "${(settings.fadeDelayMs / 1000f).let { "%.1f".format(it) }}s fade",
                    selected = settings.fadeDelayMs <= 1_500L,
                    onClick = {
                        onSettingsChange(settings.copy(fadeDelayMs = if (settings.fadeDelayMs <= 1_500L) 2_000L else 1_500L))
                    },
                    onLongClick = { showFadeSlider = !showFadeSlider }
                )
                Spacer(Modifier.weight(1f))
                Text("64 colors", color = Color.White.copy(alpha = 0.42f), fontSize = 10.sp)
            }
            if (showFadeSlider) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Fade", color = Color.White.copy(alpha = 0.58f), fontSize = 11.sp, modifier = Modifier.width(42.dp))
                    Slider(
                        value = settings.fadeDelayMs.toFloat(),
                        onValueChange = { onSettingsChange(settings.copy(fadeDelayMs = it.roundToInt().toLong())) },
                        valueRange = 250f..5_000f,
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFFFF5264),
                            activeTrackColor = Color(0xFFFF5264),
                            inactiveTrackColor = Color.White.copy(alpha = 0.22f)
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    Text("${(settings.fadeDelayMs / 1000f).let { "%.1f".format(it) }}s", color = Color.White, fontSize = 11.sp)
                }
            }
            Text(
                "Laser tails stay visible while the stylus is active, then fade after the selected idle time. Pen and highlighter strokes stay until cleared.",
                color = Color.White.copy(alpha = 0.46f),
                fontSize = 10.sp
            )
        }
    }
}

@Composable
private fun PaletteRows(selectedColor: Color, onColorSelected: (Color) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        annotationPalette.chunked(22).forEach { rowColors ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                rowColors.forEach { color ->
                    ColorChip(color, selected = color == selectedColor) {
                        onColorSelected(color)
                    }
                }
            }
        }
    }
}

@Composable
private fun DrawingStylePopover(
    tool: AnnotationTool,
    penSettings: DrawingSettings,
    onPenSettingsChange: (DrawingSettings) -> Unit,
    highlighterSettings: DrawingSettings,
    onHighlighterSettingsChange: (DrawingSettings) -> Unit,
    modifier: Modifier
) {
    val isPen = tool == AnnotationTool.PEN
    val settings = if (isPen) penSettings else highlighterSettings
    val updateSettings = if (isPen) onPenSettingsChange else onHighlighterSettingsChange

    Surface(
        modifier = modifier.width(390.dp),
        shape = RoundedCornerShape(22.dp),
        color = Color(0xFF151922).copy(alpha = 0.98f),
        shadowElevation = 18.dp
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (isPen) Icons.Default.Brush else Icons.Default.Highlight,
                    null,
                    tint = if (isPen) Color(0xFFFFC857) else Color(0xFFFFD54F),
                    modifier = Modifier.size(19.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    if (isPen) "Pen style" else "Highlighter style",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )
                Spacer(Modifier.weight(1f))
                Text(
                    "${settings.width.roundToInt()} px  ${(settings.opacity * 100).roundToInt()}%",
                    color = Color.White.copy(alpha = 0.6f),
                    fontSize = 11.sp
                )
            }
            PaletteRows(settings.color) { color ->
                updateSettings(settings.copy(color = color))
            }
            Text("Thickness", color = Color.White.copy(alpha = 0.58f), fontSize = 11.sp)
            Slider(
                value = settings.width,
                onValueChange = { updateSettings(settings.copy(width = it)) },
                valueRange = if (isPen) 2f..24f else 6f..42f,
                colors = SliderDefaults.colors(
                    thumbColor = Color(0xFFFFC857),
                    activeTrackColor = Color(0xFFFFC857),
                    inactiveTrackColor = Color.White.copy(alpha = 0.22f)
                )
            )
            Text("Opacity", color = Color.White.copy(alpha = 0.58f), fontSize = 11.sp)
            Slider(
                value = settings.opacity,
                onValueChange = { updateSettings(settings.copy(opacity = it)) },
                valueRange = 0.1f..1f,
                colors = SliderDefaults.colors(
                    thumbColor = Color(0xFF63E6BE),
                    activeTrackColor = Color(0xFF63E6BE),
                    inactiveTrackColor = Color.White.copy(alpha = 0.22f)
                )
            )
            Text(
                "Choose a color, then tune the stroke feel for the active tool.",
                color = Color.White.copy(alpha = 0.46f),
                fontSize = 10.sp
            )
        }
    }
}

@Composable
private fun TogglePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {}
) {
    Surface(
        shape = RoundedCornerShape(9.dp),
        color = if (selected) Color(0xFFFF5264).copy(alpha = 0.24f) else Color.White.copy(alpha = 0.08f),
        modifier = Modifier.combinedClickable(
            onClick = onClick,
            onLongClick = onLongClick
        )
    ) {
        Text(label, color = if (selected) Color(0xFFFF9BA5) else Color.White.copy(alpha = 0.68f), fontSize = 10.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp))
    }
}

@Composable
private fun ColorChip(color: Color, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(25.dp)
            .clip(CircleShape)
            .background(color)
            .then(if (selected) Modifier.border(2.dp, Color.White, CircleShape) else Modifier)
            .clickable(onClick = onClick)
    )
}

@Composable
private fun AnnotationToolButton(
    selected: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .size(39.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) Color(0xFFFF5264).copy(alpha = 0.26f) else Color.Transparent)
    ) {
        content()
    }
}

@Composable
private fun AnnotationDivider() {
    Spacer(
        Modifier
            .height(24.dp)
            .width(1.dp)
            .background(Color.White.copy(alpha = 0.14f))
    )
}

@Composable
private fun StylusStatusChip(indicator: StylusIndicator) {
    val active = indicator != StylusIndicator.WAITING
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (active) Color(0xFF63E6BE).copy(alpha = 0.13f) else Color.White.copy(alpha = 0.08f)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(if (indicator == StylusIndicator.DETECTED) Color(0xFF63E6BE) else Color(0xFFFFC857)))
            Text(
                when (indicator) {
                    StylusIndicator.DETECTED -> "Stylus detected"
                    StylusIndicator.HOVERING -> "Stylus hovering"
                    StylusIndicator.WAITING -> "Waiting for stylus"
                },
                color = Color.White.copy(alpha = 0.78f),
                fontSize = 10.sp
            )
        }
    }
}

private fun Color.toHexString(): String {
    val r = (red * 255).roundToInt().coerceIn(0, 255)
    val g = (green * 255).roundToInt().coerceIn(0, 255)
    val b = (blue * 255).roundToInt().coerceIn(0, 255)
    return "#%02X%02X%02X".format(r, g, b)
}

private fun parseHexColor(value: String): Color? {
    val clean = value.trim().removePrefix("#")
    return try {
        when (clean.length) {
            6 -> Color(android.graphics.Color.parseColor("#$clean"))
            8 -> Color(android.graphics.Color.parseColor("#$clean"))
            else -> null
        }
    } catch (_: IllegalArgumentException) {
        null
    }
}

private fun Color.hue(): Float {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(toArgb(), hsv)
    return hsv[0]
}

private fun Color.saturation(): Float {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(toArgb(), hsv)
    return hsv[1]
}

private fun Color.brightness(): Float {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(toArgb(), hsv)
    return hsv[2]
}

private fun Color.toArgb(): Int {
    return android.graphics.Color.argb(
        (alpha * 255).roundToInt(),
        (red * 255).roundToInt(),
        (green * 255).roundToInt(),
        (blue * 255).roundToInt()
    )
}

internal fun captureAnnotationScreenshot(
    context: Context,
    playerView: View?,
    annotationView: View?
) {
    if (playerView == null || annotationView == null || playerView.width <= 0 || playerView.height <= 0) {
        Toast.makeText(context, "Screenshot unavailable", Toast.LENGTH_SHORT).show()
        return
    }

    val videoSurface = (playerView as? androidx.media3.ui.PlayerView)?.videoSurfaceView
    val bitmap = Bitmap.createBitmap(playerView.width, playerView.height, Bitmap.Config.ARGB_8888)

    fun drawAnnotations(target: Bitmap) {
        val playerLocation = IntArray(2)
        val annotationLocation = IntArray(2)
        playerView.getLocationOnScreen(playerLocation)
        annotationView.getLocationOnScreen(annotationLocation)

        val canvas = AndroidCanvas(target)
        canvas.save()
        canvas.translate(
            (annotationLocation[0] - playerLocation[0]).toFloat(),
            (annotationLocation[1] - playerLocation[1]).toFloat()
        )
        annotationView.draw(canvas)
        canvas.restore()
    }

    fun finishCapture(videoFrame: Bitmap?) {
        val canvas = AndroidCanvas(bitmap)
        canvas.drawColor(android.graphics.Color.BLACK)
        if (videoFrame != null) {
            val playerLocation = IntArray(2)
            val surfaceLocation = IntArray(2)
            playerView.getLocationOnScreen(playerLocation)
            videoSurface?.getLocationOnScreen(surfaceLocation)
            canvas.drawBitmap(
                videoFrame,
                (surfaceLocation[0] - playerLocation[0]).toFloat(),
                (surfaceLocation[1] - playerLocation[1]).toFloat(),
                null
            )
            videoFrame.recycle()
        } else {
            // PlayerView has no controller enabled. This fallback preserves the
            // video frame on devices where the surface is temporarily unavailable.
            playerView.draw(canvas)
        }
        drawAnnotations(bitmap)
        saveAnnotationBitmap(context, bitmap)
    }

    when (videoSurface) {
        is TextureView -> {
            val frame = videoSurface.bitmap
            if (frame != null) finishCapture(frame) else finishCapture(null)
        }
        is SurfaceView -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
                videoSurface.width > 0 &&
                videoSurface.height > 0
            ) {
                val frame = Bitmap.createBitmap(
                    videoSurface.width,
                    videoSurface.height,
                    Bitmap.Config.ARGB_8888
                )
                PixelCopy.request(
                    videoSurface,
                    frame,
                    { result ->
                        if (result == PixelCopy.SUCCESS) finishCapture(frame)
                        else {
                            frame.recycle()
                            finishCapture(null)
                        }
                    },
                    Handler(Looper.getMainLooper())
                )
            } else {
                finishCapture(null)
            }
        }
        else -> finishCapture(null)
    }
}

private fun saveAnnotationBitmap(context: Context, bitmap: Bitmap) {
    val name = "SPD_Annotation_${System.currentTimeMillis()}.png"
    try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/SPD")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            if (uri == null) error("Could not create image")
            context.contentResolver.openOutputStream(uri).use { stream ->
                checkNotNull(stream) { "Could not open image" }
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                    "Could not encode image"
                }
            }
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            context.contentResolver.update(uri, values, null, null)
        } else {
            val directory = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.cacheDir
            directory.mkdirs()
            directory.resolve(name).outputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        Toast.makeText(context, "Screenshot saved to Pictures/SPD", Toast.LENGTH_SHORT).show()
    } catch (_: Exception) {
        Toast.makeText(context, "Could not save screenshot", Toast.LENGTH_SHORT).show()
    } finally {
        bitmap.recycle()
    }
}

internal fun sampleAnnotationColor(
    view: android.view.View,
    point: androidx.compose.ui.geometry.Offset
): Color? {
    val root = view.rootView
    if (root.width <= 0 || root.height <= 0) return null
    val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
    return try {
        root.draw(AndroidCanvas(bitmap))
        val x = point.x.roundToInt().coerceIn(0, bitmap.width - 1)
        val y = point.y.roundToInt().coerceIn(0, bitmap.height - 1)
        Color(bitmap.getPixel(x, y))
    } finally {
        bitmap.recycle()
    }
}
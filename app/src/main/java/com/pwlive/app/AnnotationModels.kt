package com.pwlive.app

import android.graphics.Color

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

internal enum class EraserMode {
    STROKE,
    PARTIAL
}

internal enum class DrawingShape {
    FREEHAND,
    LINE,
    RECTANGLE,
    CIRCLE,
    ARROW,
    TRIANGLE,
    STAR
}

internal enum class StylusIndicator {
    WAITING,
    HOVERING,
    DETECTED
}

internal data class LaserSettings(
    val color: Int = Color.rgb(255, 38, 56),
    val size: Float = 10f,
    val opacity: Float = 0.96f,
    val tail: Boolean = true,
    val dashedLine: Boolean = false,
    val mode: LaserMode = LaserMode.TRAIL,
    val fadeDelayMs: Long = 1_500L,
    val clearOnNewStroke: Boolean = false,
    val fixedLengthEnabled: Boolean = false,
    val fixedLengthStartDp: Int = 400,
    val fixedLengthEndDp: Int = 25_000,
    val fixedLengthDp: Int = 400,
    val lengthDetectionEnabled: Boolean = false
)

internal data class DrawingSettings(
    val color: Int = Color.WHITE,
    val width: Float = 5f,
    val opacity: Float = 0.9f,
    val shape: DrawingShape = DrawingShape.FREEHAND
)

internal data class EraserSettings(
    val mode: EraserMode = EraserMode.STROKE,
    val size: Float = 24f
)

internal val annotationPalette: List<Int> = listOf(
    "#FF2638", "#FF5252", "#FF1744", "#D50000", "#FF6D00", "#FF9100", "#FFC400", "#FFD600",
    "#FFFF00", "#C6FF00", "#76FF03", "#00E676", "#00C853", "#00BFA5", "#00B8D4", "#00B0FF",
    "#2979FF", "#304FFE", "#651FFF", "#7C4DFF", "#AA00FF", "#D500F9", "#F50057", "#FF4081",
    "#F8BBD0", "#FFCDD2", "#FFCCBC", "#FFE0B2", "#FFF9C4", "#F0F4C3", "#DCEDC8", "#C8E6C9",
    "#B2DFDB", "#B2EBF2", "#B3E5FC", "#BBDEFB", "#C5CAE9", "#D1C4E9", "#E1BEE7", "#F8BBD0",
    "#FFFFFF", "#F5F5F5", "#E0E0E0", "#BDBDBD", "#9E9E9E", "#757575", "#616161", "#424242",
    "#212121", "#000000", "#795548", "#8D6E63", "#A1887F", "#FFAB91", "#80CBC4", "#80DEEA",
    "#81D4FA", "#90CAF9", "#9FA8DA", "#B39DDB", "#CE93D8", "#F48FB1"
).map(Color::parseColor)

internal fun annotationColorToHex(color: Int): String =
    "#%02X%02X%02X".format(Color.red(color), Color.green(color), Color.blue(color))
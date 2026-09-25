package com.appforge.builder.util

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.Base64
import java.io.ByteArrayOutputStream

object IconUtils {

    /**
     * Decode raw bytes into a Bitmap (supports PNG, JPEG, GIF, WebP).
     * Returns null if bytes can't be decoded.
     */
    fun decodeBytes(bytes: ByteArray): Bitmap? {
        return try { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) } catch (e: Exception) { null }
    }

    /**
     * Generate a letter icon matching the web app's fallback:
     * - 256×256 canvas
     * - Purple→Blue linear gradient (#7C3AED → #2563EB)
     * - Rounded-square clip (radius 52)
     * - White bold 130px letter centered at (128, 136)
     */
    fun generateLetterIcon(letter: Char): Bitmap {
        val size = 256
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // Gradient background
        val gradientPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        gradientPaint.shader = LinearGradient(
            0f, 0f, size.toFloat(), size.toFloat(),
            intArrayOf(0xFF7C3AED.toInt(), 0xFF2563EB.toInt()),
            null,
            Shader.TileMode.CLAMP
        )

        // Rounded-square clip path (radius 52)
        val clipPath = Path().apply {
            val radius = 52f
            addRoundRect(RectF(0f, 0f, size.toFloat(), size.toFloat()), radius, radius, Path.Direction.CW)
        }
        canvas.clipPath(clipPath)
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), gradientPaint)

        // White bold letter
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = 130f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(letter.uppercase(), size / 2f, 136f + (textPaint.textSize / 3f), textPaint)

        return bitmap
    }

    /**
     * Resize bitmap to [size]×[size].
     *
     * Favicon mode retains the builder's original white/rounded launcher
     * treatment. Uploaded transparent artwork uses preserveTransparency=true,
     * which leaves the canvas transparent and does not add a square or circle
     * boundary. Android's launcher can apply its own adaptive mask later.
     */
    fun resizeToBase64(
        source: Bitmap,
        size: Int,
        round: Boolean,
        preserveTransparency: Boolean = false
    ): String {
        val result = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)

        if (!preserveTransparency) {
            // Keep the established favicon behavior.
            val bgPaint = Paint().apply { color = 0xFFFFFFFF.toInt() }
            canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), bgPaint)
        }

        // Scale source to fit
        val src = Bitmap.createScaledBitmap(source, size, size, true)

        if (!preserveTransparency) {
            if (round) {
                // Circular mask
                val path = Path().apply {
                    addCircle(size / 2f, size / 2f, size / 2f, Path.Direction.CW)
                }
                canvas.clipPath(path)
            } else {
                // Rounded corners at 20% of size
                val radius = size * 0.20f
                val path = Path().apply {
                    addRoundRect(RectF(0f, 0f, size.toFloat(), size.toFloat()), radius, radius, Path.Direction.CW)
                }
                canvas.clipPath(path)
            }
        }

        canvas.drawBitmap(src, 0f, 0f, null)
        // createScaledBitmap may return the original object when dimensions already match.
        // Recycling it here would corrupt every subsequent density iteration.
        if (src !== source) src.recycle()

        val out = ByteArrayOutputStream()
        result.compress(Bitmap.CompressFormat.PNG, 100, out)
        result.recycle()
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    /**
     * Generate all 10 icon base64 strings (5 densities × square+round).
     * Returns a map of file path → base64 PNG content.
     */
    fun generateAllIcons(
        source: Bitmap,
        preserveTransparency: Boolean = false
    ): Map<String, String> {
        val result = mutableMapOf<String, String>()
        for ((path, size) in PatchUtils.ICON_PATHS) {
            val isRound = PatchUtils.isRoundIcon(path)
            result[path] = resizeToBase64(source, size, isRound, preserveTransparency)
        }
        return result
    }

    /**
     * Decode bytes and generate all icons, or use letter fallback.
     */
    fun generateAllIconsFromBytes(
        bytes: ByteArray?,
        appNameFirstChar: Char,
        preserveTransparency: Boolean = false
    ): Map<String, String> {
        val bitmap = bytes?.let { decodeBytes(it) } ?: generateLetterIcon(appNameFirstChar)
        return generateAllIcons(bitmap, preserveTransparency).also { bitmap.recycle() }
    }
}

package com.pwlive.app

import android.content.Context
import android.graphics.Canvas
import android.util.AttributeSet
import android.widget.ScrollView

/**
 * A ScrollView that guards against a framework-level NullPointerException on
 * certain Android devices where the internal ScrollBarDrawable is null at draw
 * time.
 *
 * Root cause: android.view.View.onDrawScrollBars() calls
 *   ScrollBarDrawable.mutate() on a drawable that the OS failed to initialise,
 *   crashing with:
 *   "Attempt to invoke virtual method 'android.widget.ScrollBarDrawable
 *    android.widget.ScrollBarDrawable.mutate()' on a null object reference"
 *
 * Fix: catch the NPE in draw() so the frame is skipped silently instead of
 * killing the process.
 */
class SafeScrollView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : ScrollView(context, attrs, defStyleAttr) {

    override fun draw(canvas: Canvas) {
        try {
            super.draw(canvas)
        } catch (e: NullPointerException) {
            // Swallow the OS-level NPE from ScrollBarDrawable.mutate() on
            // affected devices. The frame is dropped; rendering continues on
            // the next Choreographer tick.
        }
    }

    override fun onDraw(canvas: Canvas) {
        try {
            super.onDraw(canvas)
        } catch (e: NullPointerException) {
            // Same guard for onDraw path.
        }
    }
}

package com.pwlive.app

import android.graphics.Rect

/**
 * Operations that are different between the in-app WebView overlay and the
 * system-wide overlay service.
 */
internal interface AnnotationOverlayHost {
    fun togglePlayback(onStateChanged: (Boolean?) -> Unit)
    fun syncPlaybackState(onStateChanged: (Boolean) -> Unit)
    fun sampleColor(x: Float, y: Float, onSampled: (Int) -> Unit)
    fun captureScreenshot()
    /**
     * Collapse the global toolbar back to its floating icon. The host remains
     * active so the icon follows the same open/close flow as the in-app mode.
     */
    fun closeOverlay()

    /**
     * Shows the small global collapsed control in its own touchable window.
     * The annotation canvas can remain click-through while this control stays
     * draggable and tappable.
     */
    fun setFloatingIconVisible(
        visible: Boolean,
        disabled: Boolean,
        onClick: () -> Unit
    )

    /**
     * Controls whether the full-screen global canvas window receives input.
     * The collapsed control is hosted separately so the rest of the screen
     * remains click-through.
     */
    fun setInputEnabled(enabled: Boolean, toolbarBounds: Rect)
}
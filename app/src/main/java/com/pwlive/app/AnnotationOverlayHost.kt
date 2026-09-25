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
    fun closeOverlay()

    /**
     * When disabled, the global window exposes only the toolbar region. That
     * lets normal touches reach the app below while the eye button remains
     * usable.
     */
    fun setInputEnabled(enabled: Boolean, toolbarBounds: Rect)
}
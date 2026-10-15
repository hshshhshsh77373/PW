package com.pwlive.app

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioManager
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * Owns the system-wide annotation window. The same controller and native ink
 * renderer used by MainActivity are hosted here, so settings and tool behavior
 * stay identical in both modes.
 */
class AnnotationOverlayService : Service() {
    private enum class CaptureRequest {
        NONE,
        SAMPLE,
        SCREENSHOT
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var windowManager: WindowManager
    private lateinit var overlayRoot: FrameLayout
    private lateinit var windowParams: WindowManager.LayoutParams
    private var overlayAttached = false
    private var floatingIconRoot: FrameLayout? = null
    private var floatingIconView: ImageView? = null
    private var floatingIconParams: WindowManager.LayoutParams? = null
    private var floatingIconAttached = false
    private var floatingIconClick: (() -> Unit)? = null
    private var floatingIconDisabled = false
    private var floatingIconLongPress: Runnable? = null
    private var floatingIconLongPressed = false
    private var controller: AnnotationOverlayController? = null
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureRequest = CaptureRequest.NONE
    private var pendingSampleX = 0
    private var pendingSampleY = 0
    private var pendingSample: ((Int) -> Unit)? = null
    private val captureExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "pw-screen-capture").apply { isDaemon = true }
    }
    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            releaseCaptureResources(stopProjection = false)
            showToast("Screen capture stopped")
        }
    }

    private val annotationHost = object : AnnotationOverlayHost {
        override fun togglePlayback(onStateChanged: (Boolean?) -> Unit) {
            dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            onStateChanged(null)
        }

        override fun syncPlaybackState(onStateChanged: (Boolean) -> Unit) {
            // There is no reliable universal playback-state API for arbitrary
            // apps. Media-session play/pause remains available as a best effort.
        }

        override fun sampleColor(x: Float, y: Float, onSampled: (Int) -> Unit) {
            val location = IntArray(2)
            overlayRoot.getLocationOnScreen(location)
            requestScreenCapture(
                CaptureRequest.SAMPLE,
                location[0] + x.toInt(),
                location[1] + y.toInt(),
                onSampled
            )
        }

        override fun captureScreenshot() {
            requestScreenCapture(CaptureRequest.SCREENSHOT, 0, 0, null)
        }

        override fun closeOverlay() {
            // AnnotationOverlayController has already collapsed the toolbar.
            // The separate floating-control window is restored through the
            // setFloatingIconVisible callback.
        }

        override fun setFloatingIconVisible(
            visible: Boolean,
            disabled: Boolean,
            onClick: () -> Unit
        ) {
            updateFloatingIconWindow(visible, disabled, onClick)
        }

        override fun setInputEnabled(enabled: Boolean, toolbarBounds: Rect) {
            setOverlayInputMode(enabled || !toolbarBounds.isEmpty)
        }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
        startForegroundCompat()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action ?: ACTION_START) {
            ACTION_START -> ensureOverlay()
            ACTION_SET_PROJECTION -> {
                val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                    ?: Activity.RESULT_CANCELED
                @Suppress("DEPRECATION")
                val data = intent?.getParcelableExtra<Intent>(EXTRA_PROJECTION_DATA)
                if (resultCode == Activity.RESULT_OK && data != null) {
                    try {
                        startProjection(resultCode, data)
                    } catch (_: Exception) {
                        releaseCaptureResources(stopProjection = true)
                        showToast("Screen capture could not start")
                    }
                } else {
                    captureRequest = CaptureRequest.NONE
                    pendingSample = null
                    showToast("Screen capture permission was not granted")
                }
            }
            ACTION_STOP -> stopSelf()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        controller?.dispose()
        controller = null
        removeFloatingIconWindow()
        overlayRootOrNull()?.let { root ->
            if (overlayAttached) {
                try {
                    windowManager.removeView(root)
                } catch (_: Exception) {
                }
                overlayAttached = false
            }
        }
        releaseCaptureResources(stopProjection = true)
        captureExecutor.shutdown()
        mainHandler.removeCallbacksAndMessages(null)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        super.onDestroy()
    }

    private fun ensureOverlay() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
            !Settings.canDrawOverlays(this)
        ) {
            showToast("Allow Display over other apps for PW")
            stopSelf()
            return
        }
        if (controller != null) return

        overlayRoot = FrameLayout(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
        }
        windowParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            },
            baseWindowFlags(),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = android.view.Gravity.TOP or android.view.Gravity.START
            x = 0
            y = 0
        }
        windowManager.addView(overlayRoot, windowParams)
        overlayAttached = true
        controller = AnnotationOverlayController(
            this,
            overlayRoot,
            null,
            annotationHost
        )
        controller?.showGlobalOverlay()
    }

    private fun baseWindowFlags(): Int =
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN

    private fun setOverlayInputMode(interactive: Boolean) {
        if (!::overlayRoot.isInitialized || !::windowParams.isInitialized) return
        if (!interactive) {
            // Remove the full-screen system window while annotation is off.
            // Some Android apps, especially file managers and their dialogs,
            // can still lose touch delivery when an attached window merely
            // carries FLAG_NOT_TOUCHABLE.
            if (overlayAttached) {
                try {
                    windowManager.removeView(overlayRoot)
                } catch (_: Exception) {
                }
                overlayAttached = false
            }
            windowParams.flags = windowParams.flags or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            return
        }

        windowParams.flags =
            windowParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        if (!overlayAttached) {
            try {
                windowManager.addView(overlayRoot, windowParams)
                overlayAttached = true
            } catch (_: Exception) {
            }
        } else {
            try {
                windowManager.updateViewLayout(overlayRoot, windowParams)
            } catch (_: Exception) {
            }
        }
    }

    private fun updateFloatingIconWindow(
        visible: Boolean,
        disabled: Boolean,
        onClick: () -> Unit
    ) {
        if (!::windowManager.isInitialized) return
        mainHandler.post {
            if (!visible) {
                floatingIconClick = null
                floatingIconDisabled = false
                cancelFloatingIconLongPress()
                removeFloatingIconWindow()
                return@post
            }

            ensureFloatingIconWindow()
            floatingIconClick = onClick
            floatingIconDisabled = disabled
            floatingIconView?.let { icon ->
                icon.setImageResource(
                    if (disabled) {
                        R.drawable.annotation_visibility_off_transparent
                    } else {
                        R.drawable.annotation_pencil
                    }
                )
                icon.contentDescription =
                    if (disabled) "Enable annotation tools"
                    else "Open annotation tools"
                styleFloatingIcon(icon)
            }

            val root = floatingIconRoot ?: return@post
            val desiredSize = dp(if (disabled) 52f else 82f)
            floatingIconParams?.let { params ->
                if (params.width != desiredSize || params.height != desiredSize) {
                    params.width = desiredSize
                    params.height = desiredSize
                    if (floatingIconAttached) {
                        try {
                            windowManager.updateViewLayout(root, params)
                        } catch (_: Exception) {
                        }
                    }
                }
            }
            if (!floatingIconAttached) {
                try {
                    windowManager.addView(root, floatingIconParams)
                    floatingIconAttached = true
                } catch (_: Exception) {
                }
            } else {
                root.visibility = android.view.View.VISIBLE
            }
        }
    }

    private fun ensureFloatingIconWindow() {
        if (floatingIconRoot != null) return

        val size = dp(82f)
        val iconRoot = FrameLayout(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
        }
        val icon = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        iconRoot.addView(icon)

        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        icon.setOnTouchListener { view, event ->
            val params = floatingIconParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    moved = false
                    floatingIconLongPressed = false
                    cancelFloatingIconLongPress()
                    if (floatingIconDisabled) {
                        floatingIconLongPress = Runnable {
                            if (!moved && floatingIconDisabled) {
                                floatingIconLongPressed = true
                                openMainActivityTools()
                            }
                        }
                        mainHandler.postDelayed(
                            floatingIconLongPress!!,
                            ViewConfiguration.getLongPressTimeout().toLong()
                        )
                    }
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!moved && (dx * dx + dy * dy) > dp(6f).toFloat().let { it * it }) {
                        moved = true
                        cancelFloatingIconLongPress()
                    }
                    if (moved) {
                        val maxX = resources.displayMetrics.widthPixels - params.width
                        val maxY = resources.displayMetrics.heightPixels - params.height
                        params.x = (startX + dx.roundToInt()).coerceIn(0, maxX.coerceAtLeast(0))
                        params.y = (startY + dy.roundToInt()).coerceIn(0, maxY.coerceAtLeast(0))
                        try {
                            windowManager.updateViewLayout(iconRoot, params)
                        } catch (_: Exception) {
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    cancelFloatingIconLongPress()
                    if (!moved) {
                        view.performClick()
                        if (!floatingIconLongPressed) {
                            floatingIconClick?.invoke()
                        }
                    }
                    floatingIconLongPressed = false
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    cancelFloatingIconLongPress()
                    floatingIconLongPressed = false
                    true
                }
                else -> false
            }
        }

        floatingIconRoot = iconRoot
        floatingIconView = icon
        floatingIconParams = WindowManager.LayoutParams(
            size,
            size,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            },
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = android.view.Gravity.TOP or android.view.Gravity.START
            x = dp(26f)
            y = dp(180f)
        }
    }

    private fun styleFloatingIcon(icon: ImageView) {
        // Both active pencil and disabled-eye controls are transparent image
        // assets. Their small touch windows provide the interaction target;
        // no visual boundary or background is added.
        icon.setPadding(0, 0, 0, 0)
        icon.background = null
        icon.scaleType = ImageView.ScaleType.FIT_CENTER
    }

    private fun cancelFloatingIconLongPress() {
        floatingIconLongPress?.let { mainHandler.removeCallbacks(it) }
        floatingIconLongPress = null
    }

    private fun openMainActivityTools() {
        try {
            startActivity(
                Intent(this, MainActivity::class.java).apply {
                    action = MainActivity.ACTION_OPEN_FLOATING_TOOLS
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP
                    )
                }
            )
        } catch (_: Exception) {
            showToast("Could not open PW settings")
        }
    }

    private fun removeFloatingIconWindow() {
        val root = floatingIconRoot ?: return
        if (floatingIconAttached) {
            try {
                windowManager.removeView(root)
            } catch (_: Exception) {
            }
            floatingIconAttached = false
        }
    }

    private fun dp(value: Float): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun dispatchMediaKey(keyCode: Int) {
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }

    private fun requestScreenCapture(
        request: CaptureRequest,
        x: Int,
        y: Int,
        onSampled: ((Int) -> Unit)?
    ) {
        captureRequest = request
        pendingSampleX = x
        pendingSampleY = y
        pendingSample = onSampled
        if (mediaProjection == null) {
            try {
                startActivity(
                    Intent(this, GlobalAnnotationCapturePermissionActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Exception) {
                captureRequest = CaptureRequest.NONE
                pendingSample = null
                showToast("Screen capture permission is unavailable")
            }
            return
        }
        try {
            attachCaptureSurface()
        } catch (_: RuntimeException) {
            finishCaptureRequest()
            showToast("Screen capture is unavailable")
        }
    }

    private fun startProjection(resultCode: Int, data: Intent) {
        if (mediaProjection != null) {
            try {
                attachCaptureSurface()
            } catch (_: RuntimeException) {
                finishCaptureRequest()
                showToast("Screen capture is unavailable")
            }
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                buildNotification(),
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                buildNotification(),
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        }
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjection = manager.getMediaProjection(resultCode, data)
        mediaProjection?.registerCallback(projectionCallback, mainHandler)
        attachCaptureSurface()
    }

    private fun attachCaptureSurface() {
        val projection = mediaProjection ?: return
        val metrics = resources.displayMetrics
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        val reader = imageReader ?: ImageReader.newInstance(
            width,
            height,
            PixelFormat.RGBA_8888,
            2
        ).also { imageReader = it }
        reader.setOnImageAvailableListener({ availableReader ->
            val image = availableReader.acquireLatestImage() ?: return@setOnImageAvailableListener
            val request = captureRequest
            var closeImageHere = true
            try {
                when (request) {
                    CaptureRequest.NONE -> Unit
                    CaptureRequest.SAMPLE -> {
                        val color = sampleImagePixel(image, pendingSampleX, pendingSampleY)
                        val callback = pendingSample
                        finishCaptureRequest()
                        if (color != null) {
                            callback?.invoke(color)
                        } else {
                            showToast("Could not sample this pixel")
                        }
                    }
                    CaptureRequest.SCREENSHOT -> {
                        finishCaptureRequest()
                        try {
                            captureExecutor.execute {
                                var bitmap: Bitmap? = null
                                var imageClosed = false
                                try {
                                    val capturedBitmap = imageToBitmap(image)
                                    bitmap = capturedBitmap
                                    image.close()
                                    imageClosed = true
                                    mainHandler.post { releaseIdleImageReader() }
                                    saveScreenshot(capturedBitmap)
                                } catch (_: OutOfMemoryError) {
                                    mainHandler.post { showToast("Not enough memory to capture screen") }
                                } catch (_: Exception) {
                                    mainHandler.post { showToast("Could not capture screen") }
                                } finally {
                                    bitmap?.let { if (!it.isRecycled) it.recycle() }
                                    if (!imageClosed) image.close()
                                }
                            }
                            closeImageHere = false
                        } catch (error: Exception) {
                            throw error
                        }
                    }
                }
            } catch (_: Exception) {
                finishCaptureRequest()
                showToast("Could not capture screen")
            } finally {
                if (closeImageHere) {
                    image.close()
                    if (captureRequest == CaptureRequest.NONE) {
                        releaseIdleImageReader()
                    }
                }
            }
        }, mainHandler)
        val display = virtualDisplay
        if (display == null) {
            virtualDisplay = projection.createVirtualDisplay(
                "PW annotation capture",
                width,
                height,
                metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                mainHandler
            )
        } else {
            display.resize(width, height, metrics.densityDpi)
            display.setSurface(reader.surface)
        }
    }

    private fun releaseIdleImageReader() {
        if (captureRequest != CaptureRequest.NONE) return
        try {
            virtualDisplay?.setSurface(null)
        } catch (_: RuntimeException) {
        }
        try {
            imageReader?.setOnImageAvailableListener(null, null)
            imageReader?.close()
        } catch (_: RuntimeException) {
        } finally {
            imageReader = null
        }
    }

    private fun finishCaptureRequest() {
        captureRequest = CaptureRequest.NONE
        pendingSample = null
        // Keep the projection permission reusable, but detach the full-screen
        // buffer surface while idle so it does not capture every video frame.
        try {
            virtualDisplay?.setSurface(null)
        } catch (_: RuntimeException) {
        }
    }

    private fun releaseCaptureResources(stopProjection: Boolean) {
        captureRequest = CaptureRequest.NONE
        pendingSample = null
        try {
            virtualDisplay?.setSurface(null)
        } catch (_: RuntimeException) {
        }
        try {
            virtualDisplay?.release()
        } catch (_: RuntimeException) {
        }
        virtualDisplay = null
        try {
            imageReader?.setOnImageAvailableListener(null, null)
            imageReader?.close()
        } catch (_: RuntimeException) {
        }
        imageReader = null
        val projection = mediaProjection
        mediaProjection = null
        if (stopProjection) {
            projection?.unregisterCallback(projectionCallback)
            projection?.stop()
        }
    }

    private fun sampleImagePixel(image: Image, x: Int, y: Int): Int? {
        val plane = image.planes.firstOrNull() ?: return null
        val sampleX = x.coerceIn(0, image.width - 1)
        val sampleY = y.coerceIn(0, image.height - 1)
        val buffer = plane.buffer.duplicate()
        val offset = sampleY * plane.rowStride + sampleX * plane.pixelStride
        if (offset < 0 || offset + 3 >= buffer.limit()) return null
        val red = buffer.get(offset).toInt() and 0xFF
        val green = buffer.get(offset + 1).toInt() and 0xFF
        val blue = buffer.get(offset + 2).toInt() and 0xFF
        val alpha = buffer.get(offset + 3).toInt() and 0xFF
        return Color.argb(alpha, red, green, blue)
    }

    private fun imageToBitmap(image: Image): Bitmap {
        val plane = image.planes[0]
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * image.width
        val paddedWidth = image.width + rowPadding / pixelStride
        val buffer: ByteBuffer = plane.buffer
        val padded = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
        buffer.rewind()
        padded.copyPixelsFromBuffer(buffer)
        if (paddedWidth == image.width) return padded
        val cropped = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
        padded.recycle()
        return cropped
    }

    private fun saveScreenshot(bitmap: Bitmap) {
        val name = "PW_Annotation_${System.currentTimeMillis()}.png"
        try {
            val values = android.content.ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(
                        MediaStore.Images.Media.RELATIVE_PATH,
                        "${android.os.Environment.DIRECTORY_PICTURES}/PW"
                    )
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("MediaStore insert failed")
            contentResolver.openOutputStream(uri).use { stream ->
                requireNotNull(stream)
                require(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream))
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                contentResolver.update(uri, values, null, null)
            }
            mainHandler.post { showToast("Screenshot saved to Pictures/PW") }
        } catch (_: Exception) {
            mainHandler.post { showToast("Could not save screenshot") }
        } finally {
            bitmap.recycle()
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Global annotation",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Controls the PW annotation overlay"
                setSound(null, null)
                enableVibration(false)
            }
            )
    }

    private fun startForegroundCompat() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            7001,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_annotation_visibility)
            .setContentTitle("PW annotation is active")
            .setContentText("The annotation toolbar is available over other apps")
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openIntent)
            .build()
        return notification
    }

    private fun overlayRootOrNull(): FrameLayout? =
        if (::overlayRoot.isInitialized) overlayRoot else null

    private fun showToast(message: String) {
        mainHandler.post {
            Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        const val ACTION_START = "com.pwlive.app.action.ANNOTATION_OVERLAY_START"
        const val ACTION_STOP = "com.pwlive.app.action.ANNOTATION_OVERLAY_STOP"
        const val ACTION_SET_PROJECTION = "com.pwlive.app.action.ANNOTATION_SET_PROJECTION"
        const val EXTRA_RESULT_CODE = "projection_result_code"
        const val EXTRA_PROJECTION_DATA = "projection_data"
        private const val CHANNEL_ID = "pw_global_annotation"
        private const val NOTIFICATION_ID = 9201
    }
}

class GlobalAnnotationCapturePermissionActivity : Activity() {
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            val manager =
                getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_CAPTURE)
        }
    }

    @Deprecated("Use activity result APIs when this flow moves into the main activity.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_CAPTURE) {
            val intent = Intent(this, AnnotationOverlayService::class.java).apply {
                action = AnnotationOverlayService.ACTION_SET_PROJECTION
                putExtra(AnnotationOverlayService.EXTRA_RESULT_CODE, resultCode)
                putExtra(AnnotationOverlayService.EXTRA_PROJECTION_DATA, data)
            }
            ContextCompat.startForegroundService(this, intent)
            finish()
        }
    }

    companion object {
        private const val REQUEST_CAPTURE = 7002
    }
}
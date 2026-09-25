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
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.nio.ByteBuffer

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
    private var controller: AnnotationOverlayController? = null
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureRequest = CaptureRequest.NONE
    private var pendingSampleX = 0
    private var pendingSampleY = 0
    private var pendingSample: ((Int) -> Unit)? = null
    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            virtualDisplay?.release()
            virtualDisplay = null
            imageReader?.close()
            imageReader = null
            mediaProjection = null
            captureRequest = CaptureRequest.NONE
            pendingSample = null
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
            // AnnotationOverlayController has already collapsed the toolbar and
            // restored the floating icon. Keep the global host alive so X has
            // the same meaning as it does in the in-app annotation flow.
        }

        override fun setInputEnabled(enabled: Boolean, toolbarBounds: Rect) {
            setOverlayInputMode(enabled)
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
                    startProjection(resultCode, data)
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
        overlayRootOrNull()?.let { root ->
            try {
                windowManager.removeView(root)
            } catch (_: Exception) {
            }
        }
        imageReader?.close()
        imageReader = null
        virtualDisplay?.release()
        virtualDisplay = null
        mediaProjection?.unregisterCallback(projectionCallback)
        mediaProjection?.stop()
        mediaProjection = null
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

    private fun setOverlayInputMode(enabled: Boolean) {
        if (!::overlayRoot.isInitialized || !::windowParams.isInitialized) return
        // WindowManager.LayoutParams does not expose arbitrary touch regions
        // through the public SDK. Keep the whole annotation window interactive
        // while annotations are enabled, and make it click-through otherwise
        // so the app below receives normal touches.
        windowParams.flags = if (enabled) {
            windowParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        } else {
            windowParams.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        try {
            windowManager.updateViewLayout(overlayRoot, windowParams)
        } catch (_: Exception) {
        }
    }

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
        captureNextFrame()
    }

    private fun startProjection(resultCode: Int, data: Intent) {
        if (mediaProjection != null) {
            captureNextFrame()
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
        val metrics = resources.displayMetrics
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        imageReader?.setOnImageAvailableListener({ reader ->
            if (captureRequest == CaptureRequest.NONE) {
                reader.acquireLatestImage()?.close()
                return@setOnImageAvailableListener
            }
            val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
            val bitmap = try {
                imageToBitmap(image)
            } finally {
                image.close()
            }
            handleCapturedFrame(bitmap)
        }, mainHandler)
        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "PW annotation capture",
            width,
            height,
            metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            mainHandler
        )
        captureNextFrame()
    }

    private fun captureNextFrame() {
        if (imageReader == null) return
        mainHandler.postDelayed({
            imageReader?.acquireLatestImage()?.close()
        }, 80L)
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

    private fun handleCapturedFrame(bitmap: Bitmap) {
        when (captureRequest) {
            CaptureRequest.SAMPLE -> {
                val x = pendingSampleX.coerceIn(0, bitmap.width - 1)
                val y = pendingSampleY.coerceIn(0, bitmap.height - 1)
                pendingSample?.invoke(bitmap.getPixel(x, y))
                bitmap.recycle()
            }
            CaptureRequest.SCREENSHOT -> saveScreenshot(bitmap)
            CaptureRequest.NONE -> bitmap.recycle()
        }
        captureRequest = CaptureRequest.NONE
        pendingSample = null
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
            showToast("Screenshot saved to Pictures/PW")
        } catch (_: Exception) {
            showToast("Could not save screenshot")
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
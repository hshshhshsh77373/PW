package com.pwlive.app

import android.app.*
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.*
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.*
import java.io.*
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Full structured error report surfaced to the activity's interactive error dialog
 * when a download fails while the app is in the foreground.
 * Falls back to an error notification when the activity is in the background.
 */
data class ErrorReport(
    val fileName: String,
    val url: String,
    val error: String,
    val httpCode: Int = -1,
    val isBlob: Boolean = false,
    val timestampMs: Long = System.currentTimeMillis()
)

class DownloadService : Service() {

    companion object {
        const val CHANNEL_ID    = "pw_downloads"
        const val FOREGROUND_ID = 9000          // one sticky foreground slot for the service

        const val ACTION_START  = "com.pwlive.app.action.DOWNLOAD_START"
        const val ACTION_PAUSE  = "com.pwlive.app.action.DOWNLOAD_PAUSE"
        const val ACTION_RESUME = "com.pwlive.app.action.DOWNLOAD_RESUME"
        const val ACTION_CANCEL = "com.pwlive.app.action.DOWNLOAD_CANCEL"

        const val EXTRA_DOWNLOAD_ID = "dl_id"
        const val EXTRA_URL         = "dl_url"
        const val EXTRA_FILE_NAME   = "dl_file_name"
        const val EXTRA_MIME_TYPE   = "dl_mime_type"
        const val EXTRA_COOKIES     = "dl_cookies"
        const val EXTRA_USER_AGENT  = "dl_user_agent"
        const val EXTRA_IS_BLOB     = "dl_is_blob"

        private var idCounter = 5000
        @Synchronized fun nextId() = idCounter++

        /**
         * Set by MainActivity while it is in the foreground.
         * Invoked on the MAIN thread when a download fails so the activity can show
         * an interactive error dialog directly. Cleared when the activity pauses.
         */
        @Volatile var errorCallback: ((ErrorReport) -> Unit)? = null

        /** PendingIntent for a notification action button → DownloadReceiver */
        fun actionPi(ctx: Context, action: String, id: Int): PendingIntent {
            val i = Intent(ctx, DownloadReceiver::class.java).apply {
                this.action = action
                putExtra(EXTRA_DOWNLOAD_ID, id)
            }
            val req = id * 10 + when (action) {
                ACTION_PAUSE  -> 1; ACTION_RESUME -> 2; ACTION_CANCEL -> 3; else -> 0
            }
            return PendingIntent.getBroadcast(ctx, req, i,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
    }

    // ── Internal state for one download ─────────────────────────────────────

    private data class DLState(
        val id: Int,
        val fileName: String,
        val url: String,        // http/https URL  OR  absolute path to blob cache file
        val isBlob: Boolean,
        val mimeType: String,
        val cookies: String,
        val userAgent: String,
        val downloaded: AtomicLong = AtomicLong(0),
        @Volatile var total: Long = -1L,
        @Volatile var paused: Boolean = false,
        @Volatile var cancelled: Boolean = false,
        @Volatile var job: Job? = null
    )

    private val scope  = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val active = ConcurrentHashMap<Int, DLState>()
    private lateinit var nm: NotificationManager
    private var foregroundStarted = false

    // ── Lifecycle ────────────────────────────────────────────────────────────

    override fun onCreate() {
        super.onCreate()
        nm = getSystemService(NotificationManager::class.java)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: return START_NOT_STICKY
        val id     = intent.getIntExtra(EXTRA_DOWNLOAD_ID, -1)

        when (action) {
            ACTION_START  -> handleStart(intent, id)
            ACTION_PAUSE  -> handlePause(id)
            ACTION_RESUME -> handleResume(id)
            ACTION_CANCEL -> handleCancel(id)
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?) = null

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    // ── Toast helper (safe from any thread) ─────────────────────────────────

    private fun showToast(msg: String) {
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show()
        }
    }

    // ── Action handlers ──────────────────────────────────────────────────────

    private fun handleStart(intent: Intent, id: Int) {
        val state = DLState(
            id         = id,
            fileName   = intent.getStringExtra(EXTRA_FILE_NAME)  ?: "download",
            url        = intent.getStringExtra(EXTRA_URL)        ?: return,
            isBlob     = intent.getBooleanExtra(EXTRA_IS_BLOB, false),
            mimeType   = intent.getStringExtra(EXTRA_MIME_TYPE)  ?: "application/octet-stream",
            cookies    = intent.getStringExtra(EXTRA_COOKIES)    ?: "",
            userAgent  = intent.getStringExtra(EXTRA_USER_AGENT) ?: ""
        )
        active[id] = state
        showToast("Downloading: ${state.fileName}")

        ensureForeground(state)

        state.job = scope.launch {
            try {
                if (state.isBlob) runBlob(state) else runHttp(state)
            } catch (_: CancellationException) {
                // paused or cancelled — already handled
            } catch (e: Exception) {
                reportError(state, e)
                finish(id)
            }
        }
    }

    private fun handlePause(id: Int) {
        val s = active[id] ?: return
        s.paused = true
        s.job?.cancel()
        nm.notify(id, pausedNotif(s))
        showToast("Download paused")
    }

    private fun handleResume(id: Int) {
        val s = active[id] ?: return
        s.paused    = false
        s.cancelled = false
        showToast("Download resumed")
        ensureForeground(s)
        nm.notify(s.id, progressNotif(s, pct(s), s.total < 0))
        s.job = scope.launch {
            try { runHttp(s) }
            catch (_: CancellationException) { }
            catch (e: Exception) {
                reportError(s, e)
                finish(s.id)
            }
        }
    }

    private fun handleCancel(id: Int) {
        val s = active[id] ?: return
        s.cancelled = true
        s.job?.cancel()
        // Delete any partial download
        File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            s.fileName).delete()
        if (s.isBlob) File(s.url).delete() // blob cache file
        nm.cancel(id)
        showToast("Download cancelled")
        finish(id)
    }

    // ── Download target (local file vs SAF) ─────────────────────────────────

    private sealed class DownloadTarget {
        data class LocalFile(val file: File) : DownloadTarget()
        data class Saf(val uri: Uri, val displayName: String) : DownloadTarget()
    }

    private fun resolveTarget(fileName: String, mimeType: String): DownloadTarget {
        val uriStr = getSharedPreferences(MainActivity.PREFS_NAME, MODE_PRIVATE)
            .getString(MainActivity.PREF_DOWNLOAD_URI, null)
        if (uriStr != null) {
            try {
                val treeUri = Uri.parse(uriStr)
                val dir = DocumentFile.fromTreeUri(this, treeUri)
                if (dir != null && dir.canWrite()) {
                    dir.findFile(fileName)?.delete()        // overwrite if exists
                    val doc = dir.createFile(
                        mimeType.ifEmpty { "application/octet-stream" }, fileName)
                    if (doc != null) return DownloadTarget.Saf(doc.uri, fileName)
                }
            } catch (_: Exception) { /* fall through to default */ }
        }
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        dir.mkdirs()
        return DownloadTarget.LocalFile(File(dir, fileName))
    }

    // ── Download runners ─────────────────────────────────────────────────────

    private suspend fun runHttp(state: DLState) {
        val target     = resolveTarget(state.fileName, state.mimeType)
        // Resume is only supported for local-file targets
        val resumeFrom = if (target is DownloadTarget.LocalFile) state.downloaded.get() else 0L

        val conn = (URL(state.url).openConnection() as HttpURLConnection).apply {
            setRequestProperty("User-Agent",  state.userAgent)
            setRequestProperty("Cookie",      state.cookies)
            setRequestProperty("Referer",     "https://Photext--photext.replit.app
https/")
            setRequestProperty("Accept",      "*/*")
            if (resumeFrom > 0) setRequestProperty("Range", "bytes=$resumeFrom-")
            connectTimeout = 15_000
            readTimeout    = 30_000
            connect()
        }

        val httpCode = conn.responseCode
        if (httpCode >= 400) {
            conn.disconnect()
            throw java.io.IOException("Server returned HTTP $httpCode: ${conn.responseMessage.orEmpty()}")
        }

        val reported = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N)
            conn.contentLengthLong else conn.contentLength.toLong()
        if (state.total <= 0 && reported > 0) state.total = reported + resumeFrom

        var lastNotifyMs = 0L
        val ctx = currentCoroutineContext()

        conn.inputStream.use { input ->
            val output: OutputStream = when (target) {
                is DownloadTarget.LocalFile ->
                    if (resumeFrom > 0) FileOutputStream(target.file, true)
                    else FileOutputStream(target.file)
                is DownloadTarget.Saf ->
                    contentResolver.openOutputStream(target.uri)
                        ?: throw IOException("Cannot open SAF output stream")
            }
            output.use { out ->
                val buf = ByteArray(16_384)
                var n: Int
                while (input.read(buf).also { n = it } != -1) {
                    ctx.ensureActive()
                    out.write(buf, 0, n)
                    state.downloaded.addAndGet(n.toLong())
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastNotifyMs >= 400) {
                        lastNotifyMs = now
                        val p = pct(state)
                        nm.notify(state.id, progressNotif(state, p, p < 0))
                    }
                }
            }
        }
        conn.disconnect()

        when (target) {
            is DownloadTarget.LocalFile -> {
                withContext(Dispatchers.Main) {
                    MediaScannerConnection.scanFile(
                        this@DownloadService, arrayOf(target.file.absolutePath), null, null)
                    Toast.makeText(applicationContext, "Downloaded: ${state.fileName}", Toast.LENGTH_SHORT).show()
                }
                nm.notify(state.id, completeNotif(state, target.file))
            }
            is DownloadTarget.Saf -> {
                showToast("Downloaded: ${state.fileName}")
                nm.notify(state.id, completeNotifUri(state, target.uri))
            }
        }
        finish(state.id)
    }

    private suspend fun runBlob(state: DLState) {
        nm.notify(state.id, progressNotif(state, -1, true))
        val target = resolveTarget(state.fileName, state.mimeType)
        withContext(Dispatchers.IO) {
            val src = File(state.url)
            when (target) {
                is DownloadTarget.LocalFile -> {
                    src.copyTo(target.file, overwrite = true)
                }
                is DownloadTarget.Saf -> {
                    src.inputStream().use { input ->
                        (contentResolver.openOutputStream(target.uri)
                            ?: throw IOException("Cannot open SAF output stream"))
                            .use { output -> input.copyTo(output) }
                    }
                }
            }
            src.delete()
        }
        when (target) {
            is DownloadTarget.LocalFile -> {
                withContext(Dispatchers.Main) {
                    MediaScannerConnection.scanFile(
                        this@DownloadService, arrayOf(target.file.absolutePath), null, null)
                    Toast.makeText(applicationContext, "Downloaded: ${state.fileName}", Toast.LENGTH_SHORT).show()
                }
                nm.notify(state.id, completeNotif(state, target.file))
            }
            is DownloadTarget.Saf -> {
                showToast("Downloaded: ${state.fileName}")
                nm.notify(state.id, completeNotifUri(state, target.uri))
            }
        }
        finish(state.id)
    }

    // ── Error reporting ──────────────────────────────────────────────────────

    /**
     * Routes the error to the activity's interactive dialog (if in foreground)
     * or to a persistent notification (if in background).
     * Always called from a coroutine — switches to Main only for the callback.
     */
    private suspend fun reportError(state: DLState, e: Exception) {
        val report = ErrorReport(
            fileName    = state.fileName,
            url         = if (state.isBlob) "[blob data]" else state.url,
            error       = buildErrorDetail(e),
            isBlob      = state.isBlob,
            timestampMs = System.currentTimeMillis()
        )
        val cb = errorCallback
        if (cb != null) {
            withContext(Dispatchers.Main) { cb(report) }
        } else {
            nm.notify(state.id, errorNotif(state, e.message ?: "Unknown error"))
        }
    }

    private fun buildErrorDetail(e: Exception): String = buildString {
        appendLine(e.javaClass.simpleName + ": " + (e.message ?: "no message"))
        e.cause?.let { appendLine("Caused by: ${it.javaClass.simpleName}: ${it.message}") }
        val relevant = e.stackTrace
            .filter { it.className.startsWith("com.pwlive") || it.className.startsWith("java.net") }
            .take(6)
        if (relevant.isNotEmpty()) {
            appendLine("Stack (relevant frames):")
            relevant.forEach { appendLine("  at ${it.className}.${it.methodName}:${it.lineNumber}") }
        }
    }

    // ── Foreground + cleanup ─────────────────────────────────────────────────

    private fun ensureForeground(s: DLState) {
        if (!foregroundStarted) {
            foregroundStarted = true
            startForeground(FOREGROUND_ID, progressNotif(s, 0, true))
        }
    }

    private fun finish(id: Int) {
        active.remove(id)
        if (active.isEmpty()) {
            @Suppress("DEPRECATION")
            stopForeground(true)
            foregroundStarted = false
            stopSelf()
        }
    }

    // ── Notification builders ─────────────────────────────────────────────────

    private fun pct(s: DLState): Int =
        if (s.total > 0) (s.downloaded.get() * 100 / s.total).toInt().coerceIn(0, 100) else -1

    private fun sizeLabel(s: DLState): String {
        val dl = fmtBytes(s.downloaded.get())
        return if (s.total > 0) "$dl / ${fmtBytes(s.total)}" else dl
    }

    private fun progressNotif(s: DLState, pct: Int, indeterminate: Boolean): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(s.fileName)
            .setContentText(
                if (pct >= 0) "$pct%  ·  ${sizeLabel(s)}" else "Downloading…"
            )
            .setProgress(100, pct.coerceAtLeast(0), indeterminate || pct < 0)
            .addAction(0, "⏸  Pause",  actionPi(this, ACTION_PAUSE,  s.id))
            .addAction(0, "✕  Cancel", actionPi(this, ACTION_CANCEL, s.id))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

    private fun pausedNotif(s: DLState): Notification {
        val p = pct(s)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(s.fileName)
            .setContentText("Paused${if (p >= 0) "  ·  $p%" else ""}  ·  ${sizeLabel(s)}")
            .setProgress(100, p.coerceAtLeast(0), false)
            .addAction(0, "▶  Resume", actionPi(this, ACTION_RESUME, s.id))
            .addAction(0, "✕  Cancel", actionPi(this, ACTION_CANCEL, s.id))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun completeNotif(s: DLState, file: File): Notification {
        val openPi = openFilePi(s, file)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("✅  Download complete")
            .setContentText(s.fileName)
            .setSubText("Saved to Downloads  ·  ${fmtBytes(file.length())}")
            .setContentIntent(openPi)
            .addAction(0, "📂  Open", openPi)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
    }

    private fun completeNotifUri(s: DLState, uri: Uri): Notification {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, s.mimeType.ifEmpty { "application/octet-stream" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val openPi = PendingIntent.getActivity(this, s.id * 10 + 9, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("✅  Download complete")
            .setContentText(s.fileName)
            .setSubText("Saved to custom folder")
            .setContentIntent(openPi)
            .addAction(0, "📂  Open", openPi)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
    }

    private fun errorNotif(s: DLState, msg: String): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("Download failed")
            .setContentText(s.fileName)
            .setSubText(msg)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

    private fun openFilePi(s: DLState, file: File): PendingIntent {
        val uri: Uri = try {
            FileProvider.getUriForFile(this, "${packageName}.fileprovider", file)
        } catch (_: Exception) {
            Uri.fromFile(file)
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, s.mimeType.ifEmpty { "application/octet-stream" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return PendingIntent.getActivity(this, s.id * 10 + 9, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel(CHANNEL_ID, "Downloads", NotificationManager.IMPORTANCE_LOW).apply {
                description = "File download progress"
                setSound(null, null)
                enableVibration(false)
                nm.createNotificationChannel(this)
            }
        }
    }

    private fun fmtBytes(bytes: Long): String = when {
        bytes < 1_024               -> "$bytes B"
        bytes < 1_048_576           -> "%.1f KB".format(bytes / 1_024.0)
        bytes < 1_073_741_824       -> "%.1f MB".format(bytes / 1_048_576.0)
        else                        -> "%.2f GB".format(bytes / 1_073_741_824.0)
    }
}

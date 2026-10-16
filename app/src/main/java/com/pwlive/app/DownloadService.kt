package com.pwlive.app

import android.app.*
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.*
import android.provider.MediaStore
import android.util.Base64
import android.util.Base64InputStream
import android.widget.Toast
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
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
    val isData: Boolean = false,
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

        private var idCounter = 5000
        @Synchronized fun nextId() = idCounter++

        fun dataUrlMimeType(url: String): String {
            if (!url.regionMatches(0, "data:", 0, 5, ignoreCase = true)) {
                return "application/octet-stream"
            }
            val comma = url.indexOf(',', startIndex = 5)
            if (comma < 0) return "application/octet-stream"
            val declaredType = url.substring(5, comma).substringBefore(';').trim()
            return declaredType
                .takeIf { type -> type.contains('/') && type.none { it.isWhitespace() } }
                ?: "text/plain"
        }

        private data class PendingDownload(
            val url: String,
            val fileName: String,
            val mimeType: String,
            val userAgent: String,
            val referer: String,
            val isBlob: Boolean,
            val isData: Boolean
        )

        private val pendingDownloads = ConcurrentHashMap<Int, PendingDownload>()

        /**
         * Keep potentially large URLs and headers in this process instead of
         * putting them in an Intent, which Android must copy through Binder.
         */
        fun enqueueDownload(
            context: Context,
            id: Int,
            url: String,
            fileName: String,
            mimeType: String,
            userAgent: String = "",
            referer: String = "",
            isBlob: Boolean = false,
            isData: Boolean = false
        ) {
            pendingDownloads[id] = PendingDownload(
                url = url,
                fileName = fileName,
                mimeType = mimeType,
                userAgent = userAgent,
                referer = referer,
                isBlob = isBlob,
                isData = isData
            )
            val intent = Intent(context, DownloadService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_DOWNLOAD_ID, id)
            }
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (error: Exception) {
                pendingDownloads.remove(id)
                throw error
            }
        }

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
        var fileName: String,
        val url: String,        // http/https URL, data URL, or absolute path to blob cache file
        val isBlob: Boolean,
        val isData: Boolean,
        var mimeType: String,
        val userAgent: String,
        val referer: String,
        val downloaded: AtomicLong = AtomicLong(0),
        @Volatile var total: Long = -1L,
        @Volatile var httpCode: Int = -1,
        @Volatile var paused: Boolean = false,
        @Volatile var cancelled: Boolean = false,
        @Volatile var job: Job? = null,
        @Volatile var target: DownloadTarget? = null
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
            ACTION_START  -> handleStart(id)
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

    private fun handleStart(id: Int) {
        val request = pendingDownloads.remove(id)
        if (request == null) {
            android.util.Log.e("DownloadService", "Download request $id was not found in the in-process queue")
            val failed = DLState(
                id = id,
                fileName = "download",
                url = "",
                isBlob = false,
                isData = false,
                mimeType = "application/octet-stream",
                userAgent = "",
                referer = ""
            )
            ensureForeground(failed)
            nm.notify(id, errorNotif(failed, "Download request expired"))
            finish(id)
            return
        }
        val state = DLState(
            id = id,
            fileName = request.fileName,
            url = request.url,
            isBlob = request.isBlob,
            isData = request.isData,
            mimeType = request.mimeType,
            userAgent = request.userAgent,
            referer = request.referer
        )
        active[id] = state
        showToast("Downloading: ${state.fileName}")

        ensureForeground(state)

        state.job = scope.launch {
            try {
                when {
                    state.isBlob -> runBlob(state)
                    state.isData -> runData(state)
                    else -> runHttp(state)
                }
            } catch (_: CancellationException) {
                // paused or cancelled — already handled
            } catch (e: Exception) {
                cleanupTarget(state)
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
            try {
                when {
                    s.isBlob -> runBlob(s)
                    s.isData -> runData(s)
                    else -> runHttp(s)
                }
            }
            catch (_: CancellationException) { }
            catch (e: Exception) {
                cleanupTarget(s)
                reportError(s, e)
                finish(s.id)
            }
        }
    }

    private fun handleCancel(id: Int) {
        val s = active[id] ?: return
        s.cancelled = true
        s.job?.cancel()
        cleanupTarget(s)
        if (s.isBlob) File(s.url).delete() // blob cache file
        nm.cancel(id)
        showToast("Download cancelled")
        finish(id)
    }

    // ── Download target (local file vs SAF) ─────────────────────────────────

    private sealed class DownloadTarget {
        data class LocalFile(val file: File) : DownloadTarget()
        data class Saf(val uri: Uri, val displayName: String) : DownloadTarget()
        data class MediaStoreFile(val uri: Uri, val displayName: String) : DownloadTarget()
    }

    private fun resolveTarget(fileName: String, mimeType: String): DownloadTarget {
        val safeFileName = sanitizeFileName(fileName)
        val safeMimeType = mimeType.ifBlank { "application/octet-stream" }
        val uriStr = getSharedPreferences(MainActivity.PREFS_NAME, MODE_PRIVATE)
            .getString(MainActivity.PREF_DOWNLOAD_URI, null)
        if (uriStr != null) {
            try {
                val treeUri = Uri.parse(uriStr)
                val dir = DocumentFile.fromTreeUri(this, treeUri)
                if (dir != null && dir.canWrite()) {
                    val uniqueName = uniqueFileName(safeFileName) { dir.findFile(it) != null }
                    val doc = dir.createFile(safeMimeType, uniqueName)
                    if (doc != null) return DownloadTarget.Saf(doc.uri, uniqueName)
                }
            } catch (_: Exception) { /* fall through to default */ }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, safeFileName)
                put(MediaStore.MediaColumns.MIME_TYPE, safeMimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("Android could not create the file in Downloads")
            return DownloadTarget.MediaStoreFile(uri, safeFileName)
        }
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        dir.mkdirs()
        val uniqueName = uniqueFileName(safeFileName) { File(dir, it).exists() }
        return DownloadTarget.LocalFile(File(dir, uniqueName))
    }

    private fun uniqueFileName(fileName: String, exists: (String) -> Boolean): String {
        if (!exists(fileName)) return fileName
        val dot = fileName.lastIndexOf('.').takeIf { it > 0 } ?: fileName.length
        val stem = fileName.substring(0, dot)
        val extension = fileName.substring(dot)
        var suffix = 1
        var candidate: String
        do {
            candidate = "$stem ($suffix)$extension"
            suffix++
        } while (exists(candidate))
        return candidate
    }

    private fun cleanupTarget(state: DLState) {
        when (val target = state.target) {
            is DownloadTarget.LocalFile -> target.file.delete()
            is DownloadTarget.Saf ->
                runCatching { contentResolver.delete(target.uri, null, null) }
            is DownloadTarget.MediaStoreFile ->
                runCatching { contentResolver.delete(target.uri, null, null) }
            null -> Unit
        }
        state.target = null
    }

    // ── Download runners ─────────────────────────────────────────────────────

    private suspend fun runHttp(state: DLState) {
        var target = state.target
        var resumeFrom = if (target is DownloadTarget.LocalFile) state.downloaded.get() else 0L
        if (resumeFrom == 0L && state.downloaded.get() > 0L) {
            // SAF and MediaStore streams restart from byte zero after a pause.
            state.downloaded.set(0)
            state.total = -1L
        }
        var conn = openDownloadConnection(state, resumeFrom)
        var httpCode = conn.responseCode
        state.httpCode = httpCode
        // Some servers ignore Range. Restart from byte zero rather than appending
        // a complete response to the partial file.
        if (resumeFrom > 0 && httpCode == HttpURLConnection.HTTP_OK) {
            conn.disconnect()
            (target as? DownloadTarget.LocalFile)?.file?.outputStream()?.use { }
            state.downloaded.set(0)
            state.total = -1L
            resumeFrom = 0
            conn = openDownloadConnection(state, 0)
            httpCode = conn.responseCode
            state.httpCode = httpCode
        }
        if (httpCode >= 400) {
            conn.disconnect()
            throw java.io.IOException("Server returned HTTP $httpCode: ${conn.responseMessage.orEmpty()}")
        }
        if (resumeFrom > 0 && httpCode != HttpURLConnection.HTTP_PARTIAL) {
            conn.disconnect()
            throw IOException("Server did not accept the download resume request (HTTP $httpCode)")
        }
        if (target == null) {
            adoptResponseMetadata(state, conn)
            target = resolveTarget(state.fileName, state.mimeType).also {
                state.target = it
                state.fileName = when (it) {
                    is DownloadTarget.LocalFile -> it.file.name
                    is DownloadTarget.Saf -> it.displayName
                    is DownloadTarget.MediaStoreFile -> it.displayName
                }
            }
        }
        val downloadTarget = target ?: throw IOException("Could not create a download destination")

        val reported = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N)
            conn.contentLengthLong else conn.contentLength.toLong()
        if (state.total <= 0 && reported > 0) state.total = reported + resumeFrom

        var lastNotifyMs = 0L
        val ctx = currentCoroutineContext()

        try {
            conn.inputStream.use { input ->
                val output: OutputStream = when (downloadTarget) {
                    is DownloadTarget.LocalFile ->
                        if (resumeFrom > 0) FileOutputStream(downloadTarget.file, true)
                        else FileOutputStream(downloadTarget.file)
                    is DownloadTarget.Saf ->
                        contentResolver.openOutputStream(downloadTarget.uri, "wt")
                            ?: throw IOException("Cannot open the selected download folder")
                    is DownloadTarget.MediaStoreFile ->
                        contentResolver.openOutputStream(
                            downloadTarget.uri,
                            if (resumeFrom > 0) "wa" else "wt"
                        ) ?: throw IOException("Cannot open Android Downloads storage")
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
        } finally {
            conn.disconnect()
        }

        when (downloadTarget) {
            is DownloadTarget.LocalFile -> {
                withContext(Dispatchers.Main) {
                    MediaScannerConnection.scanFile(
                        this@DownloadService, arrayOf(downloadTarget.file.absolutePath), null, null)
                    Toast.makeText(applicationContext, "Downloaded: ${state.fileName}", Toast.LENGTH_SHORT).show()
                }
                nm.notify(state.id, completeNotif(state, downloadTarget.file))
            }
            is DownloadTarget.Saf -> {
                showToast("Downloaded: ${state.fileName}")
                nm.notify(state.id, completeNotifUri(state, downloadTarget.uri))
            }
            is DownloadTarget.MediaStoreFile -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val published = ContentValues().apply {
                        put(MediaStore.MediaColumns.IS_PENDING, 0)
                    }
                    if (contentResolver.update(downloadTarget.uri, published, null, null) == 0) {
                        throw IOException("Downloaded file could not be published in Downloads")
                    }
                }
                showToast("Downloaded: ${state.fileName}")
                nm.notify(state.id, completeNotifUri(state, downloadTarget.uri))
            }
        }
        finish(state.id)
    }

    private fun adoptResponseMetadata(state: DLState, conn: HttpURLConnection) {
        val responseMime = conn.contentType
            ?.substringBefore(';')
            ?.trim()
            ?.takeIf { it.contains('/') }
        if (!responseMime.isNullOrBlank() &&
            (state.mimeType.isBlank() || state.mimeType == "application/octet-stream")
        ) {
            state.mimeType = responseMime
        }

        val disposition = conn.getHeaderField("Content-Disposition")
        val needsBetterName = disposition.isNullOrBlank().not() ||
            state.fileName == "download" ||
            state.fileName.substringAfterLast('.', "").isBlank()
        if (needsBetterName) {
            state.fileName = sanitizeFileName(
                URLUtil.guessFileName(conn.url.toString(), disposition, responseMime ?: state.mimeType)
            )
        }
        if (state.fileName.substringAfterLast('.', "").isBlank()) {
            MimeTypeMap.getSingleton().getExtensionFromMimeType(state.mimeType)
                ?.takeIf { it.isNotBlank() }
                ?.let { state.fileName = "${state.fileName}.$it" }
        }
    }

    private fun sanitizeFileName(name: String): String =
        name.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[\\u0000-\\u001F\\u007F]"), "_")
            .trim()
            .trim('.')
            .take(240)
            .ifBlank { "download" }

    private fun openDownloadConnection(state: DLState, resumeFrom: Long): HttpURLConnection {
        var currentUrl = state.url
        repeat(11) { redirectCount ->
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 20_000
                readTimeout = 60_000
                setRequestProperty("User-Agent", state.userAgent.ifBlank { "Mozilla/5.0" })
                setRequestProperty("Accept", "*/*")
                val currentCookies = runCatching {
                    CookieManager.getInstance().getCookie(currentUrl)
                }.getOrNull()
                if (!currentCookies.isNullOrBlank()) setRequestProperty("Cookie", currentCookies)
                if (state.referer.isNotBlank()) setRequestProperty("Referer", state.referer)
                if (resumeFrom > 0) setRequestProperty("Range", "bytes=$resumeFrom-")
            }
            val code = conn.responseCode
            if (code in 300..399 && code != HttpURLConnection.HTTP_NOT_MODIFIED) {
                val location = conn.getHeaderField("Location")
                if (location.isNullOrBlank()) {
                    conn.disconnect()
                    throw IOException("The server returned HTTP $code without a redirect location")
                }
                if (redirectCount == 10) {
                    conn.disconnect()
                    throw IOException("The download exceeded the redirect limit")
                }
                currentUrl = URL(URL(currentUrl), location).toString()
                conn.disconnect()
            } else {
                return conn
            }
        }
        throw IOException("Could not resolve the download URL")
    }

    private suspend fun runBlob(state: DLState) {
        nm.notify(state.id, progressNotif(state, -1, true))
        val target = state.target ?: resolveTarget(state.fileName, state.mimeType).also {
            state.target = it
            state.fileName = when (it) {
                is DownloadTarget.LocalFile -> it.file.name
                is DownloadTarget.Saf -> it.displayName
                is DownloadTarget.MediaStoreFile -> it.displayName
            }
        }
        val src = File(state.url)
        state.downloaded.set(0)
        state.total = src.length()
        var lastNotifyMs = 0L
        withContext(Dispatchers.IO) {
            val output: OutputStream = when (target) {
                is DownloadTarget.LocalFile -> FileOutputStream(target.file, false)
                is DownloadTarget.Saf ->
                    contentResolver.openOutputStream(target.uri, "wt")
                        ?: throw IOException("Cannot open the selected download folder")
                is DownloadTarget.MediaStoreFile ->
                    contentResolver.openOutputStream(target.uri, "wt")
                        ?: throw IOException("Cannot open Android Downloads storage")
            }
            val ctx = currentCoroutineContext()
            src.inputStream().use { input ->
                output.use { out ->
                    val buffer = ByteArray(16_384)
                    var count: Int
                    while (input.read(buffer).also { count = it } != -1) {
                        ctx.ensureActive()
                        out.write(buffer, 0, count)
                        state.downloaded.addAndGet(count.toLong())
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastNotifyMs >= 400) {
                            lastNotifyMs = now
                            nm.notify(state.id, progressNotif(state, pct(state), false))
                        }
                    }
                }
            }
            if (target is DownloadTarget.MediaStoreFile && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val published = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                if (contentResolver.update(target.uri, published, null, null) == 0) {
                    throw IOException("Downloaded file could not be published in Downloads")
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
            is DownloadTarget.MediaStoreFile -> {
                showToast("Downloaded: ${state.fileName}")
                nm.notify(state.id, completeNotifUri(state, target.uri))
            }
        }
        finish(state.id)
    }

    private data class DataUrlPayload(
        val mimeType: String,
        val isBase64: Boolean,
        val sourceUrl: String,
        val payloadStart: Int
    )

    private fun parseDataUrl(url: String): DataUrlPayload {
        if (!url.regionMatches(0, "data:", 0, 5, ignoreCase = true)) {
            throw IOException("Invalid data URL")
        }
        val comma = url.indexOf(',', startIndex = 5)
        if (comma < 0) throw IOException("Malformed data URL: missing payload separator")
        val metadata = url.substring(5, comma)
        val isBase64 = metadata.split(';').any { it.equals("base64", ignoreCase = true) }
        return DataUrlPayload(
            mimeType = dataUrlMimeType(url),
            isBase64 = isBase64,
            sourceUrl = url,
            payloadStart = comma + 1
        )
    }

    /**
     * Decode data URLs locally. They are not network URLs and must never be
     * passed to URL/HttpURLConnection. Decode incrementally to avoid another
     * payload-sized byte array in memory.
     */
    private suspend fun runData(state: DLState) {
        val payload = parseDataUrl(state.url)
        state.mimeType = payload.mimeType
        if (state.fileName.substringAfterLast('.', "").isBlank()) {
            MimeTypeMap.getSingleton().getExtensionFromMimeType(payload.mimeType)
                ?.takeIf { it.isNotBlank() }
                ?.let { state.fileName = "${state.fileName}.$it" }
        }

        val target = state.target ?: resolveTarget(state.fileName, state.mimeType).also {
            state.target = it
            state.fileName = when (it) {
                is DownloadTarget.LocalFile -> it.file.name
                is DownloadTarget.Saf -> it.displayName
                is DownloadTarget.MediaStoreFile -> it.displayName
            }
        }
        state.downloaded.set(0)
        state.total = if (payload.isBase64) {
            var encodedLength = 0L
            for (index in payload.payloadStart until payload.sourceUrl.length) {
                if (!payload.sourceUrl[index].isWhitespace()) encodedLength++
            }
            var lastNonWhitespace = payload.sourceUrl.length - 1
            while (lastNonWhitespace >= payload.payloadStart &&
                payload.sourceUrl[lastNonWhitespace].isWhitespace()
            ) {
                lastNonWhitespace--
            }
            var padding = 0
            while (lastNonWhitespace >= payload.payloadStart &&
                payload.sourceUrl[lastNonWhitespace] == '=' && padding < 2
            ) {
                padding++
                lastNonWhitespace--
            }
            ((encodedLength / 4) * 3 - padding).coerceAtLeast(0)
        } else {
            -1L
        }
        nm.notify(state.id, progressNotif(state, pct(state), state.total <= 0))

        val input: InputStream = if (payload.isBase64) {
            Base64InputStream(
                AsciiStringInputStream(payload.sourceUrl, payload.payloadStart),
                Base64.DEFAULT
            )
        } else {
            PercentDecodedInputStream(payload.sourceUrl, payload.payloadStart)
        }
        val output: OutputStream = when (target) {
            is DownloadTarget.LocalFile -> FileOutputStream(target.file, false)
            is DownloadTarget.Saf ->
                contentResolver.openOutputStream(target.uri, "wt")
                    ?: throw IOException("Cannot open the selected download folder")
            is DownloadTarget.MediaStoreFile ->
                contentResolver.openOutputStream(target.uri, "wt")
                    ?: throw IOException("Cannot open Android Downloads storage")
        }

        var lastNotifyMs = 0L
        val ctx = currentCoroutineContext()
        input.use { source ->
            output.use { destination ->
                val buffer = ByteArray(16_384)
                var count: Int
                while (source.read(buffer).also { count = it } != -1) {
                    ctx.ensureActive()
                    destination.write(buffer, 0, count)
                    state.downloaded.addAndGet(count.toLong())
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastNotifyMs >= 400) {
                        lastNotifyMs = now
                        val progress = pct(state)
                        nm.notify(state.id, progressNotif(state, progress, progress < 0))
                    }
                }
            }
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
            is DownloadTarget.MediaStoreFile -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val published = ContentValues().apply {
                        put(MediaStore.MediaColumns.IS_PENDING, 0)
                    }
                    if (contentResolver.update(target.uri, published, null, null) == 0) {
                        throw IOException("Downloaded file could not be published in Downloads")
                    }
                }
                showToast("Downloaded: ${state.fileName}")
                nm.notify(state.id, completeNotifUri(state, target.uri))
            }
        }
        finish(state.id)
    }

    private class PercentDecodedInputStream(
        private val source: String,
        startIndex: Int
    ) : InputStream() {
        private var index = startIndex
        private var pendingBytes = ByteArray(0)
        private var pendingIndex = 0

        override fun read(): Int {
            if (pendingIndex < pendingBytes.size) {
                return pendingBytes[pendingIndex++].toInt() and 0xff
            }
            if (index >= source.length) return -1

            val charStart = index
            val value = source[index++]
            if (value == '%') {
                if (index + 1 >= source.length) {
                    throw IOException("Malformed percent escape in data URL")
                }
                val highDigit = Character.digit(source[index++], 16)
                val lowDigit = Character.digit(source[index++], 16)
                if (highDigit < 0 || lowDigit < 0) {
                    throw IOException("Malformed percent escape in data URL")
                }
                return (highDigit shl 4) or lowDigit
            }
            if (value.code < 128) return value.code

            val codePoint = Character.codePointAt(source, charStart)
            index = charStart + Character.charCount(codePoint)
            pendingBytes = String(Character.toChars(codePoint)).toByteArray(Charsets.UTF_8)
            pendingIndex = 1
            return pendingBytes[0].toInt() and 0xff
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            val first = read()
            if (first < 0) return -1
            buffer[offset] = first.toByte()
            var count = 1
            while (count < length) {
                val next = read()
                if (next < 0) break
                buffer[offset + count] = next.toByte()
                count++
            }
            return count
        }

        override fun close() = Unit
    }

    private class AsciiStringInputStream(
        private val source: String,
        startIndex: Int
    ) : InputStream() {
        private var index = startIndex

        override fun read(): Int {
            if (index >= source.length) return -1
            val value = source[index++]
            if (value.code > 127) throw IOException("Invalid non-ASCII character in base64 data URL")
            return value.code
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            if (index >= source.length) return -1
            var count = 0
            while (count < length && index < source.length) {
                buffer[offset + count] = read().toByte()
                count++
            }
            return count
        }

        override fun close() = Unit
    }

    // ── Error reporting ──────────────────────────────────────────────────────

    /** Always replaces the progress notification; foreground activities also get details. */
    private suspend fun reportError(state: DLState, e: Exception) {
        val report = ErrorReport(
            fileName    = state.fileName,
            url         = when {
                state.isBlob -> "[blob data]"
                state.isData -> "[data URL — embedded content]"
                else -> state.url
            },
            error       = buildErrorDetail(e),
            httpCode    = state.httpCode,
            isBlob      = state.isBlob,
            isData      = state.isData,
            timestampMs = System.currentTimeMillis()
        )
        nm.notify(state.id, errorNotif(state, notificationErrorSummary(e)))
        val cb = errorCallback
        if (cb != null) {
            withContext(Dispatchers.Main) { cb(report) }
        }
    }

    private fun buildErrorDetail(e: Exception): String = buildString {
        appendLine(e.javaClass.simpleName + ": " + (e.message ?: "no message").take(2000))
        e.cause?.let {
            appendLine("Caused by: ${it.javaClass.simpleName}: ${(it.message ?: "no message").take(1000)}")
        }
        val relevant = e.stackTrace
            .filter { it.className.startsWith("com.pwlive") || it.className.startsWith("java.net") }
            .take(6)
        if (relevant.isNotEmpty()) {
            appendLine("Stack (relevant frames):")
            relevant.forEach { appendLine("  at ${it.className}.${it.methodName}:${it.lineNumber}") }
        }
    }

    private fun notificationErrorSummary(e: Exception): String =
        (e.message ?: e.javaClass.simpleName)
            .take(320)
            .replace(Regex("\\s+"), " ")
            .take(160)
            .ifBlank { "Download request failed" }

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

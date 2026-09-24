package dev.sumanth.spd.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import dev.sumanth.spd.MainActivity
import dev.sumanth.spd.R
import dev.sumanth.spd.utils.YoutubeDownloadManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

class YoutubeDownloadService : Service() {

    private val scope              = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs         = mutableMapOf<String, Job>()
    private val activeRequests     = mutableMapOf<String, DownloadRequest>()
    private val pausedRequests     = mutableMapOf<String, DownloadRequest>()
    private val progressMap        = mutableMapOf<String, Int>()          // path -> pct
    private var notificationManager: NotificationManager? = null

    companion object {
        const val ACTION_DOWNLOAD         = "dev.sumanth.spd.YT_DOWNLOAD"
        const val ACTION_CANCEL_DOWNLOAD  = "dev.sumanth.spd.YT_CANCEL"
        const val ACTION_CANCEL_ALL       = "dev.sumanth.spd.YT_CANCEL_ALL"
        const val ACTION_PAUSE_ALL        = "dev.sumanth.spd.YT_PAUSE_ALL"
        const val ACTION_RESUME_ALL       = "dev.sumanth.spd.YT_RESUME_ALL"
        const val ACTION_DOWNLOAD_COMPLETE = "dev.sumanth.spd.YT_DOWNLOAD_COMPLETE"
        const val ACTION_DOWNLOAD_FAILED  = "dev.sumanth.spd.YT_DOWNLOAD_FAILED"
        const val ACTION_DOWNLOAD_PAUSED  = "dev.sumanth.spd.YT_DOWNLOAD_PAUSED"
        const val ACTION_DOWNLOAD_PROGRESS = "dev.sumanth.spd.YT_DOWNLOAD_PROGRESS"
        const val ACTION_ALL_PAUSED        = "dev.sumanth.spd.YT_ALL_PAUSED"
        const val ACTION_ALL_RESUMED       = "dev.sumanth.spd.YT_ALL_RESUMED"

        const val EXTRA_STREAM_URL    = "stream_url"
        const val EXTRA_AUDIO_URL     = "audio_url"
        const val EXTRA_TITLE         = "title"
        const val EXTRA_CHANNEL       = "channel"
        const val EXTRA_THUMBNAIL_URL = "thumbnail_url"
        const val EXTRA_OUTPUT_PATH   = "output_path"
        const val EXTRA_IS_AUDIO_ONLY = "is_audio_only"
        const val EXTRA_NEEDS_MUX     = "needs_mux"
        const val EXTRA_PROGRESS      = "progress"
        const val EXTRA_ERROR         = "error"
        const val EXTRA_SAVED_PATH    = "saved_path"
        const val EXTRA_SPEED_BPS     = "speed_bps"
        const val EXTRA_BYTES_DONE    = "bytes_done"
        const val EXTRA_BYTES_TOTAL   = "bytes_total"

        private const val CHANNEL_ID = "youtube_downloads"
        private const val NOTIF_ID   = 3001
        private const val REQ_CANCEL = 10
        private const val REQ_PAUSE  = 11
        private const val REQ_RESUME = 12
    }

    data class DownloadRequest(
        val streamUrl: String,
        val audioUrl: String?,
        val title: String,
        val channel: String,
        val thumbnailUrl: String?,
        val outputPath: String,
        val isAudioOnly: Boolean,
        val needsMux: Boolean
    )

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        createNotificationChannel()
        startForeground(NOTIF_ID, buildNotification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {

            ACTION_DOWNLOAD -> {
                val req = DownloadRequest(
                    streamUrl   = intent.getStringExtra(EXTRA_STREAM_URL) ?: "",
                    audioUrl    = intent.getStringExtra(EXTRA_AUDIO_URL),
                    title       = intent.getStringExtra(EXTRA_TITLE) ?: "Unknown",
                    channel     = intent.getStringExtra(EXTRA_CHANNEL) ?: "",
                    thumbnailUrl = intent.getStringExtra(EXTRA_THUMBNAIL_URL),
                    outputPath  = intent.getStringExtra(EXTRA_OUTPUT_PATH) ?: "",
                    isAudioOnly = intent.getBooleanExtra(EXTRA_IS_AUDIO_ONLY, false),
                    needsMux    = intent.getBooleanExtra(EXTRA_NEEDS_MUX, false)
                )
                launchDownload(req)
            }

            ACTION_CANCEL_DOWNLOAD -> {
                val path = intent.getStringExtra(EXTRA_OUTPUT_PATH) ?: return START_STICKY
                cancelPath(path)
            }

            ACTION_CANCEL_ALL -> {
                val paths = activeJobs.keys.toList() + pausedRequests.keys.toList()
                paths.forEach { cancelPath(it) }
                if (activeJobs.isEmpty() && pausedRequests.isEmpty()) stopSelf()
            }

            ACTION_PAUSE_ALL -> {
                val reqs = activeRequests.values.toList()
                val paths = activeJobs.keys.toList()
                paths.forEach { path ->
                    activeJobs[path]?.cancel()
                    activeJobs.remove(path)
                    progressMap.remove(path)
                }
                activeRequests.clear()
                reqs.forEach { req ->
                    pausedRequests[req.outputPath] = req
                    broadcastPaused(req.outputPath)
                }
                broadcastAllPaused()
                refreshNotification()
            }

            ACTION_RESUME_ALL -> {
                val toResume = pausedRequests.values.toList()
                pausedRequests.clear()
                toResume.forEach { req -> launchDownload(req) }
                broadcastAllResumed()
                refreshNotification()
            }
        }
        return START_STICKY
    }

    // ── Launch a single download coroutine ────────────────────────────────────

    private fun launchDownload(req: DownloadRequest) {
        val job = scope.launch { processDownload(req) }
        synchronized(this) {
            activeJobs[req.outputPath]     = job
            activeRequests[req.outputPath] = req
            progressMap[req.outputPath]    = 0
        }
        job.invokeOnCompletion {
            synchronized(this) {
                activeJobs.remove(req.outputPath)
                activeRequests.remove(req.outputPath)
                progressMap.remove(req.outputPath)
            }
            refreshNotification()
            if (activeJobs.isEmpty() && pausedRequests.isEmpty()) stopSelf()
        }
        refreshNotification()
    }

    private fun cancelPath(path: String) {
        synchronized(this) {
            activeJobs[path]?.cancel()
            activeJobs.remove(path)
            activeRequests.remove(path)
            progressMap.remove(path)
            pausedRequests.remove(path)
        }
        broadcastFailed(path, "Cancelled")
        refreshNotification()
    }

    // ── Download logic ────────────────────────────────────────────────────────

    private suspend fun processDownload(req: DownloadRequest) {
        try {
            when {
                req.isAudioOnly -> {
                    val tmpPath = req.outputPath.replace(".mp3", "_tmp.m4a")
                    val tracker = SpeedTracker()
                    YoutubeDownloadManager.downloadStream(req.streamUrl, tmpPath) { done, total ->
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt()
                            updateProgress(req.outputPath, pct)
                            broadcastProgress(pct, req.outputPath, done, total, tracker.speed(done))
                        }
                    }
                    updateProgress(req.outputPath, 95)
                    broadcastProgress(95, req.outputPath, 0, 0, 0L)
                    YoutubeDownloadManager.convertToMp3(
                        tmpPath,
                        req.outputPath,
                        req.title,
                        req.channel,
                        req.thumbnailUrl
                    )
                }

                req.needsMux -> {
                    val videoTmp = req.outputPath.replace(".mp4", "_video.tmp")
                    val audioTmp = req.outputPath.replace(".mp4", "_audio.tmp")
                    val tracker1 = SpeedTracker()
                    YoutubeDownloadManager.downloadStream(req.streamUrl, videoTmp) { done, total ->
                        if (total > 0) {
                            val pct = (done * 60 / total).toInt()
                            updateProgress(req.outputPath, pct)
                            broadcastProgress(pct, req.outputPath, done, total, tracker1.speed(done))
                        }
                    }
                    val tracker2 = SpeedTracker()
                    YoutubeDownloadManager.downloadStream(req.audioUrl ?: "", audioTmp) { done, total ->
                        if (total > 0) {
                            val pct = 60 + (done * 30 / total).toInt()
                            updateProgress(req.outputPath, pct)
                            broadcastProgress(pct, req.outputPath, done, total, tracker2.speed(done))
                        }
                    }
                    updateProgress(req.outputPath, 95)
                    broadcastProgress(95, req.outputPath, 0, 0, 0L)
                    File(req.outputPath).parentFile?.mkdirs()
                    YoutubeDownloadManager.muxVideoAudio(videoTmp, audioTmp, req.outputPath)
                }

                else -> {
                    File(req.outputPath).parentFile?.mkdirs()
                    val tracker = SpeedTracker()
                    YoutubeDownloadManager.downloadStream(req.streamUrl, req.outputPath) { done, total ->
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt()
                            updateProgress(req.outputPath, pct)
                            broadcastProgress(pct, req.outputPath, done, total, tracker.speed(done))
                        }
                    }
                }
            }

            broadcastComplete(req.outputPath, req.isAudioOnly)

        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            broadcastFailed(req.outputPath, e.message ?: "Unknown error")
        }
    }

    private fun updateProgress(path: String, pct: Int) {
        progressMap[path] = pct
        refreshNotification()
    }

    // ── Notification ──────────────────────────────────────────────────────────

    private fun refreshNotification() {
        notificationManager?.notify(NOTIF_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val activeCount = activeJobs.size
        val pausedCount = pausedRequests.size
        val hasPaused   = pausedCount > 0
        val hasActive   = activeCount > 0

        // Determine title and subtitle
        val title = when {
            hasActive && hasPaused -> "$activeCount downloading, $pausedCount paused"
            hasActive && activeCount == 1 -> activeRequests.values.firstOrNull()?.title ?: "Downloading…"
            hasActive -> "$activeCount downloads active"
            hasPaused -> "$pausedCount paused"
            else -> "Downloads complete"
        }
        val subtitle = when {
            hasActive && activeCount == 1 -> {
                val avg = progressMap.values.firstOrNull() ?: 0
                "$avg%"
            }
            hasActive -> {
                val avg = if (progressMap.isEmpty()) 0 else progressMap.values.average().toInt()
                "Average: $avg%"
            }
            else -> ""
        }

        // Average progress for bar
        val avgProgress = if (progressMap.isEmpty()) 0 else progressMap.values.average().toInt()
        val showDeterminate = hasActive && progressMap.values.all { it in 1..99 }

        val openPi = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )

        val cancelAllPi = PendingIntent.getService(
            this, REQ_CANCEL,
            Intent(this, YoutubeDownloadService::class.java).apply { action = ACTION_CANCEL_ALL },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val pauseResumePi = if (hasPaused && !hasActive) {
            PendingIntent.getService(
                this, REQ_RESUME,
                Intent(this, YoutubeDownloadService::class.java).apply { action = ACTION_RESUME_ALL },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        } else {
            PendingIntent.getService(
                this, REQ_PAUSE,
                Intent(this, YoutubeDownloadService::class.java).apply { action = ACTION_PAUSE_ALL },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.spd_icon)
            .setContentTitle(title)
            .setContentText(subtitle.ifBlank { null })
            .setContentIntent(openPi)
            .setOngoing(hasActive || hasPaused)
            .setSilent(true)
            .apply {
                when {
                    showDeterminate -> setProgress(100, avgProgress, false)
                    hasActive       -> setProgress(0, 0, true)
                    else            -> setProgress(0, 0, false)
                }
                if (hasActive || hasPaused) {
                    addAction(
                        android.R.drawable.ic_media_pause,
                        if (hasPaused && !hasActive) "Resume All" else "Pause All",
                        pauseResumePi
                    )
                    addAction(
                        android.R.drawable.ic_menu_close_clear_cancel,
                        "Cancel All",
                        cancelAllPi
                    )
                }
            }
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "YouTube Downloads",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows YouTube download progress"
                setSound(null, null)
            }
            notificationManager?.createNotificationChannel(ch)
        }
    }

    // ── Broadcast helpers ─────────────────────────────────────────────────────

    private fun broadcastProgress(pct: Int, path: String, bytesDone: Long, bytesTotal: Long, speedBps: Long) {
        sendBroadcast(Intent(ACTION_DOWNLOAD_PROGRESS).apply {
            putExtra(EXTRA_PROGRESS,    pct)
            putExtra(EXTRA_SAVED_PATH,  path)
            putExtra(EXTRA_BYTES_DONE,  bytesDone)
            putExtra(EXTRA_BYTES_TOTAL, bytesTotal)
            if (speedBps >= 0L) putExtra(EXTRA_SPEED_BPS, speedBps)
            setPackage(packageName)
        })
    }

    private fun broadcastComplete(path: String, isAudioOnly: Boolean) {
        sendBroadcast(Intent(ACTION_DOWNLOAD_COMPLETE).apply {
            putExtra(EXTRA_SAVED_PATH,    path)
            putExtra(EXTRA_IS_AUDIO_ONLY, isAudioOnly)
            setPackage(packageName)
        })
    }

    private fun broadcastFailed(path: String, error: String) {
        sendBroadcast(Intent(ACTION_DOWNLOAD_FAILED).apply {
            putExtra(EXTRA_SAVED_PATH, path)
            putExtra(EXTRA_ERROR,      error)
            setPackage(packageName)
        })
    }

    private fun broadcastPaused(path: String) {
        sendBroadcast(Intent(ACTION_DOWNLOAD_PAUSED).apply {
            putExtra(EXTRA_SAVED_PATH, path)
            setPackage(packageName)
        })
    }

    private fun broadcastAllPaused() {
        sendBroadcast(Intent(ACTION_ALL_PAUSED).apply { setPackage(packageName) })
    }

    private fun broadcastAllResumed() {
        sendBroadcast(Intent(ACTION_ALL_RESUMED).apply { setPackage(packageName) })
    }

    // ── Speed tracker ─────────────────────────────────────────────────────────

    private class SpeedTracker {
        private var lastMs    = System.currentTimeMillis()
        private var lastBytes = 0L
        fun speed(currentBytes: Long): Long {
            val now     = System.currentTimeMillis()
            val elapsed = now - lastMs
            if (elapsed < 300L) return -1L
            val bps = if (elapsed > 0) (currentBytes - lastBytes) * 1000L / elapsed else 0L
            lastMs    = now
            lastBytes = currentBytes
            return bps.coerceAtLeast(0L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        synchronized(this) {
            activeJobs.values.forEach { it.cancel() }
            activeJobs.clear()
            activeRequests.clear()
            pausedRequests.clear()
            progressMap.clear()
        }
        super.onDestroy()
    }
}

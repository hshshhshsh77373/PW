package dev.sumanth.spd.ui.viewmodel

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import dev.sumanth.spd.MainActivity
import dev.sumanth.spd.R
import dev.sumanth.spd.service.SpotifyDownloadControlReceiver
import kotlinx.coroutines.delay
import dev.sumanth.spd.model.DownloadHistoryItem
import dev.sumanth.spd.model.DownloadStatus
import dev.sumanth.spd.model.LocalPlaybackItem
import dev.sumanth.spd.model.Track
import dev.sumanth.spd.service.MusicPlayerService
import dev.sumanth.spd.service.MusicPlayerWidgetProvider
import dev.sumanth.spd.service.WidgetSongListFactory
import dev.sumanth.spd.utils.ApiHealthChecker
import dev.sumanth.spd.utils.DownloadHistoryManager
import dev.sumanth.spd.utils.DownloadManager
import dev.sumanth.spd.utils.HealthResult
import dev.sumanth.spd.utils.HealthStatus
import dev.sumanth.spd.utils.SharedPref
import dev.sumanth.spd.utils.YoutubeDownloadManager
import dev.sumanth.spd.utils.YoutubeSearchResult
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray

enum class Status {
    IDLE,
    SCRAPING,
    SCRAPED,
    DOWNLOADING,
    RETRYING,
    COMPLETED,
}

enum class RepeatMode {
    NONE, ONE, ALL
}

class HomeScreenViewModel(application: Application) : AndroidViewModel(application) {

    var fileProgress by mutableFloatStateOf(0f)
    var totalProgress by mutableFloatStateOf(0f)
    var scrapingProgress by mutableFloatStateOf(0f)
    var fileName by mutableStateOf("")
    var spotifyLink by mutableStateOf("")
    var convertToMp3 by mutableStateOf(false)
    private val sharedPref = SharedPref(application)
    private val historyManager = DownloadHistoryManager(application)
    private var downloadJob: Job? = null

    var downloadHistory by mutableStateOf(listOf<DownloadHistoryItem>())
    var currentDownload by mutableStateOf<DownloadHistoryItem?>(null)

    var selectedSongs by mutableStateOf(setOf<Int>())
    var isSelectionMode by mutableStateOf(false)
    var showDownloadDialog by mutableStateOf(false)
    var showPlayer by mutableStateOf(false)
    var currentPlayingIndex by mutableStateOf(-1)
    var isShuffleMode by mutableStateOf(false)
    var isPlaying by mutableStateOf(false)
    var isPlayerLoading by mutableStateOf(false)

    var currentTime by mutableFloatStateOf(0f)
    var duration by mutableFloatStateOf(0f)
    private var _volume by mutableFloatStateOf(1f)
    val volume: Float get() = _volume
    var repeatMode by mutableStateOf(RepeatMode.NONE)
    var isPlayerCollapsed by mutableStateOf(false)
    var isFullPlayerVisible by mutableStateOf(false)
    var playerOffsetX by mutableFloatStateOf(0f)
    var playerOffsetY by mutableFloatStateOf(0f)
    var isFavorite by mutableStateOf(false)
    var playbackSpeed by mutableFloatStateOf(1f)
        private set
    private val speedCycle = floatArrayOf(1f, 1.25f, 1.5f, 2f, 0.75f)
    private var speedCycleIndex = 0

    var isLocalPlayback by mutableStateOf(false)
        private set
    // SnapshotStateList so Compose automatically recomposes when items are added/removed.
    private val localPlaybackList = mutableStateListOf<LocalPlaybackItem>()
    var currentLocalIndex by mutableStateOf(-1)
        private set

    var sleepTimerRemainingSeconds by mutableStateOf(0L)
        private set
    var showSleepTimerDialog by mutableStateOf(false)
    private var appSleepTimerJob: Job? = null

    // Service playback state for unified notifications
    var isServicePlaying by mutableStateOf(false)
    var isServiceNotificationActive by mutableStateOf(false)
    var serviceTitle by mutableStateOf("")
    var serviceArtist by mutableStateOf("")
    var serviceCurrentTime by mutableFloatStateOf(0f)
    var serviceDuration by mutableFloatStateOf(0f)
    var serviceIsLoading by mutableStateOf(false)
    var serviceIsShuffle by mutableStateOf(false)
    var serviceRepeatMode by mutableStateOf(0)
    var serviceIsFavorite by mutableStateOf(false)
    var serviceSpeed by mutableFloatStateOf(1f)
    var serviceVolume by mutableFloatStateOf(1f)
    var serviceSongPosition by mutableStateOf(-1)
    var serviceSongTotal by mutableStateOf(0)

    var navigateToHistory by mutableStateOf(false)
    var downloadSpeedBps by mutableStateOf(0L)
    private var speedLastBytes = 0L
    private var speedLastTime = 0L

    val currentLocalFilePath: String?
        get() = if (isLocalPlayback && currentLocalIndex in localPlaybackList.indices)
            localPlaybackList[currentLocalIndex].filePath
        else null

    // Unified display state — always read these in the UI instead of the raw fields.
    // When MusicPlayerService owns playback, the live state comes from the service broadcasts.
    val displayCurrentTime: Float
        get() = if (isServiceNotificationActive) serviceCurrentTime else currentTime

    val displayDuration: Float
        get() = if (isServiceNotificationActive) serviceDuration else duration

    val displayIsShuffleMode: Boolean
        get() = if (isServiceNotificationActive) serviceIsShuffle else isShuffleMode

    val displayRepeatMode: RepeatMode
        get() = if (isServiceNotificationActive) {
            when (serviceRepeatMode) {
                1 -> RepeatMode.ONE
                2 -> RepeatMode.ALL
                else -> RepeatMode.NONE
            }
        } else repeatMode

    val displayIsFavorite: Boolean
        get() = if (isServiceNotificationActive) serviceIsFavorite else isFavorite

    val displayPlaybackSpeed: Float
        get() = if (isServiceNotificationActive) serviceSpeed else playbackSpeed

    private var mediaPlayer: android.media.MediaPlayer? = null
    private var playbackJob: Job? = null

    var isDownloadPaused by mutableStateOf(false)
        private set

    private val notifMgr: NotificationManager by lazy {
        getApplication<Application>().getSystemService(NotificationManager::class.java)
    }

    val failedTracks = mutableListOf<Track>()
    var appStatus by mutableStateOf(Status.IDLE)
    var spotifyList by mutableStateOf(JSONArray())

    // Health check state
    var healthResult by mutableStateOf<HealthResult?>(null)
    var isHealthChecking by mutableStateOf(false)
    var showHealthBanner by mutableStateOf(false)

    // YouTube direct-download mode
    var isYoutubeMode by mutableStateOf(false)
        private set
    private val youtubeTracks = mutableListOf<YoutubeSearchResult>()
    val isYoutubeInput: Boolean
        get() = isYoutubeLink(spotifyLink.trim())

    // Broadcast receiver for notification button actions
    private val notificationActionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                MusicPlayerService.ACTION_PLAY_PAUSE -> togglePlayPause()
                MusicPlayerService.ACTION_NEXT -> nextSong()
                MusicPlayerService.ACTION_PREV -> previousSong()
                MusicPlayerService.ACTION_SHUFFLE -> toggleShuffle()
                MusicPlayerService.ACTION_REPEAT -> toggleRepeatMode()
                // Directly flip the service-side favorite state instead of calling
                // toggleFavorite(), which would re-send to the service and create an
                // infinite broadcast loop: UI → service → dispatchAction → ViewModel →
                // toggleFavorite() → service → dispatchAction → ViewModel → …
                MusicPlayerService.ACTION_TOGGLE_FAVORITE -> serviceIsFavorite = !serviceIsFavorite
                MusicPlayerService.ACTION_SEEK_BACKWARD -> seekBy(-10f)
                MusicPlayerService.ACTION_SEEK_FORWARD -> seekBy(10f)
                MusicPlayerService.ACTION_SEEK_TO -> {
                    val pos = intent?.getFloatExtra(MusicPlayerService.EXTRA_SEEK_POSITION, 0f) ?: 0f
                    seekTo(pos)
                }
                MusicPlayerService.ACTION_CLOSE -> closePlayer()
                MusicPlayerService.ACTION_STOP_APP_PLAYER -> stopAppPlayback()
                MusicPlayerService.ACTION_PLAY_SONG_INDEX -> {
                    val idx = intent?.getIntExtra(MusicPlayerService.EXTRA_SONG_INDEX, -1) ?: -1
                    val handledByService = intent?.getBooleanExtra(MusicPlayerService.EXTRA_HANDLED_BY_SERVICE, false) ?: false
                    if (idx >= 0 && !handledByService) playLocalSongFromWidget(idx)
                }
                MusicPlayerService.ACTION_SPEED_CHANGE -> cyclePlaybackSpeed()
                MusicPlayerService.ACTION_VOLUME_UP -> adjustVolume(0.1f)
                MusicPlayerService.ACTION_VOLUME_DOWN -> adjustVolume(-0.1f)
                MusicPlayerService.ACTION_EQUALIZER -> openEqualizerIntent()
                MusicPlayerService.ACTION_UPDATE_NOTIFICATION -> {
                    // Only let the service take over the notification if the app's own
                    // MediaPlayer is NOT actively playing. This prevents race conditions
                    // where a stale service broadcast corrupts the app-player notification.
                    val appPlayerActive = mediaPlayer != null && (isPlaying || isPlayerLoading)
                    if (!appPlayerActive) {
                        val isPlaying = intent?.getBooleanExtra(MusicPlayerService.EXTRA_IS_PLAYING, false) ?: false
                        val currentTime = intent?.getFloatExtra(MusicPlayerService.EXTRA_CURRENT_TIME, 0f) ?: 0f
                        val duration = intent?.getFloatExtra(MusicPlayerService.EXTRA_DURATION, 0f) ?: 0f
                        val isLoading = intent?.getBooleanExtra(MusicPlayerService.EXTRA_IS_LOADING, false) ?: false
                        val title = intent?.getStringExtra(MusicPlayerService.EXTRA_TITLE) ?: ""
                        val artist = intent?.getStringExtra(MusicPlayerService.EXTRA_ARTIST) ?: ""
                        val isShuffle = intent?.getBooleanExtra(MusicPlayerService.EXTRA_IS_SHUFFLE, false) ?: false
                        val repeatMode = intent?.getIntExtra(MusicPlayerService.EXTRA_REPEAT_MODE, 0) ?: 0
                        val isFavorite = intent?.getBooleanExtra(MusicPlayerService.EXTRA_IS_FAVORITE, false) ?: false
                        val speed = intent?.getFloatExtra(MusicPlayerService.EXTRA_SPEED, 1f) ?: 1f
                        val volume = intent?.getFloatExtra(MusicPlayerService.EXTRA_VOLUME, 1f) ?: 1f
                        val songPosition = intent?.getIntExtra(MusicPlayerService.EXTRA_SONG_POSITION, -1) ?: -1
                        val songTotal = intent?.getIntExtra(MusicPlayerService.EXTRA_SONG_TOTAL, 0) ?: 0
                        updateNotificationFromService(
                            isPlaying,
                            currentTime,
                            duration,
                            isLoading,
                            title,
                            artist,
                            isShuffle,
                            repeatMode,
                            isFavorite,
                            speed,
                            volume,
                            songPosition,
                            songTotal
                        )
                    }
                }
            }
        }
    }

    init {
        loadHistory()
        registerNotificationReceiver()
        checkAndExecutePendingAction()
        SpotifyDownloadControlReceiver.cancelCallback = { cancelDownload() }
        SpotifyDownloadControlReceiver.pauseCallback  = { pauseDownload() }
        SpotifyDownloadControlReceiver.resumeCallback = { resumeDownload() }
    }

    fun checkHealthIfNeeded() {
        val ctx = getApplication<Application>()
        if (ApiHealthChecker.shouldRunCheck(ctx) || ApiHealthChecker.shouldRunCheckFromFailures(ctx)) {
            runHealthCheck()
        } else {
            val saved = ApiHealthChecker.getSavedResult(ctx)
            if (saved != null && saved.status != HealthStatus.OK) {
                healthResult = saved
                showHealthBanner = true
            }
        }
    }

    fun runHealthCheck() {
        if (isHealthChecking) return
        isHealthChecking = true
        showHealthBanner = true
        viewModelScope.launch {
            val result = ApiHealthChecker.runFullCheck(getApplication())
            healthResult = result
            isHealthChecking = false
            if (result.status == HealthStatus.OK) {
                kotlinx.coroutines.delay(2500)
                showHealthBanner = false
            }
        }
    }

    fun dismissHealthBanner() {
        showHealthBanner = false
    }

    fun checkAndExecutePendingAction() {
        val action = MusicPlayerService.consumePendingAction(getApplication())
        if (action != null && action != MusicPlayerService.ACTION_PLAY_SONG_INDEX) {
            viewModelScope.launch {
                kotlinx.coroutines.delay(300)
                when (action) {
                    MusicPlayerService.ACTION_PLAY_PAUSE -> togglePlayPause()
                    MusicPlayerService.ACTION_NEXT -> nextSong()
                    MusicPlayerService.ACTION_PREV -> previousSong()
                    MusicPlayerService.ACTION_SHUFFLE -> toggleShuffle()
                    MusicPlayerService.ACTION_REPEAT -> toggleRepeatMode()
                    MusicPlayerService.ACTION_TOGGLE_FAVORITE -> serviceIsFavorite = !serviceIsFavorite
                    MusicPlayerService.ACTION_SEEK_BACKWARD -> seekBy(-10f)
                    MusicPlayerService.ACTION_SEEK_FORWARD -> seekBy(10f)
                    MusicPlayerService.ACTION_SEEK_TO -> {
                        // Seek pending action is not handled here; seek updates come through notification broadcasts.
                    }
                    MusicPlayerService.ACTION_SPEED_CHANGE -> cyclePlaybackSpeed()
                    MusicPlayerService.ACTION_VOLUME_UP -> adjustVolume(0.1f)
                    MusicPlayerService.ACTION_VOLUME_DOWN -> adjustVolume(-0.1f)
                }
            }
        }
    }

    private fun registerNotificationReceiver() {
        val filter = IntentFilter().apply {
            addAction(MusicPlayerService.ACTION_PLAY_PAUSE)
            addAction(MusicPlayerService.ACTION_NEXT)
            addAction(MusicPlayerService.ACTION_PREV)
            addAction(MusicPlayerService.ACTION_SHUFFLE)
            addAction(MusicPlayerService.ACTION_REPEAT)
            addAction(MusicPlayerService.ACTION_TOGGLE_FAVORITE)
            addAction(MusicPlayerService.ACTION_SEEK_BACKWARD)
            addAction(MusicPlayerService.ACTION_SEEK_FORWARD)
            addAction(MusicPlayerService.ACTION_SEEK_TO)
            addAction(MusicPlayerService.ACTION_CLOSE)
            addAction(MusicPlayerService.ACTION_PLAY_SONG_INDEX)
            addAction(MusicPlayerService.ACTION_SPEED_CHANGE)
            addAction(MusicPlayerService.ACTION_VOLUME_UP)
            addAction(MusicPlayerService.ACTION_VOLUME_DOWN)
            addAction(MusicPlayerService.ACTION_EQUALIZER)
            addAction(MusicPlayerService.ACTION_STOP_APP_PLAYER)
            addAction(MusicPlayerService.ACTION_UPDATE_NOTIFICATION)
        }
        LocalBroadcastManager.getInstance(getApplication()).registerReceiver(notificationActionReceiver, filter)
    }

    private fun playLocalSongFromWidget(index: Int) {
        val prefs = getApplication<Application>().getSharedPreferences(
            WidgetSongListFactory.PREFS_NAME, Context.MODE_PRIVATE
        )
        val jsonStr = prefs.getString(WidgetSongListFactory.KEY_SONGS_JSON, null) ?: return
        try {
            val arr = org.json.JSONArray(jsonStr)
            val songs = (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                LocalPlaybackItem(
                    title = obj.optString("title", "Unknown"),
                    artist = obj.optString("artist", ""),
                    filePath = obj.optString("filePath", "")
                )
            }.filter { it.filePath.isNotBlank() }
            if (index in songs.indices) {
                playLocalPlaylist(songs, index)
            }
        } catch (_: Exception) {}
    }

    private fun sendActionToService(action: String, configure: Intent.() -> Unit = {}) {
        val intent = Intent(getApplication(), MusicPlayerService::class.java).apply {
            this.action = action
            configure()
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            getApplication<Application>().startForegroundService(intent)
        } else {
            getApplication<Application>().startService(intent)
        }
    }

    private fun updateMusicNotification() {
        val title: String
        val artist: String
        val isPlaying: Boolean
        val currentTime: Float
        val duration: Float
        val isLoading: Boolean

        if (isServiceNotificationActive) {
            // Use service state for unified notification
            title = serviceTitle
            artist = serviceArtist
            isPlaying = this.isServicePlaying
            currentTime = serviceCurrentTime
            duration = serviceDuration
            isLoading = serviceIsLoading
        } else {
            // Use ViewModel state
            val song = getCurrentSong() ?: return
            title = song.title
            artist = song.artist
            isPlaying = this.isPlaying
            currentTime = this.currentTime
            duration = this.duration
            isLoading = this.isPlayerLoading
        }

        val songPos = if (isServiceNotificationActive) serviceSongPosition else if (isLocalPlayback) currentLocalIndex else -1
        val songTotal = if (isServiceNotificationActive) serviceSongTotal else if (isLocalPlayback) localPlaybackList.size else 0
        val isShuffle = if (isServiceNotificationActive) serviceIsShuffle else isShuffleMode
        val repeatModeOrdinal = if (isServiceNotificationActive) serviceRepeatMode else repeatMode.ordinal
        val favorite = if (isServiceNotificationActive) serviceIsFavorite else isFavorite
        val speed = if (isServiceNotificationActive) serviceSpeed else playbackSpeed
        val volume = if (isServiceNotificationActive) serviceVolume else _volume
        val intent = MusicPlayerService.buildUpdateIntent(
            getApplication(),
            title,
            artist,
            isPlaying,
            currentTime,
            duration,
            isLoading,
            isShuffle,
            repeatModeOrdinal,
            favorite,
            speed = speed,
            volume = volume,
            songPosition = songPos,
            songTotal = songTotal
        )
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            getApplication<Application>().startForegroundService(intent)
        } else {
            getApplication<Application>().startService(intent)
        }
        persistPlayerWidgetState(title, artist)
        MusicPlayerWidgetProvider.updatePlaybackStateAllWidgets(getApplication())
    }

    private fun updateNotificationFromService(
        isPlaying: Boolean,
        currentTime: Float,
        duration: Float,
        isLoading: Boolean,
        title: String,
        artist: String,
        isShuffle: Boolean,
        repeatMode: Int,
        isFavorite: Boolean,
        speed: Float,
        volume: Float,
        songPosition: Int,
        songTotal: Int
    ) {
        isServiceNotificationActive = true
        showPlayer = true
        isServicePlaying = isPlaying
        this.isPlaying = isPlaying
        serviceTitle = title
        serviceArtist = artist
        serviceCurrentTime = currentTime
        serviceDuration = duration
        serviceIsLoading = isLoading
        serviceIsShuffle = isShuffle
        serviceRepeatMode = repeatMode
        serviceIsFavorite = isFavorite
        serviceSpeed = speed
        serviceVolume = volume
        serviceSongPosition = songPosition
        serviceSongTotal = songTotal
        updateMusicNotification()
    }

    private fun persistPlayerWidgetState(title: String, artist: String) {
        val prefs = getApplication<Application>().getSharedPreferences("player_widget_prefs", Context.MODE_PRIVATE)
        val songPos = if (isLocalPlayback) currentLocalIndex else -1
        val songTotal = if (isLocalPlayback) localPlaybackList.size else 0
        prefs.edit()
            .putString("title", title)
            .putString("artist", artist)
            .putFloat("current_time", currentTime)
            .putFloat("duration", duration)
            .putBoolean("is_playing", isPlaying)
            .putBoolean("is_loading", isPlayerLoading)
            .putBoolean("is_shuffle", isShuffleMode)
            .putInt("repeat_mode", repeatMode.ordinal)
            .putBoolean("is_favorite", isFavorite)
            .putFloat("speed", playbackSpeed)
            .putFloat("volume", _volume)
            .putInt("song_position", songPos)
            .putInt("song_total", songTotal)
            .apply()
        val songIndex = if (isLocalPlayback) currentLocalIndex else -1
        WidgetSongListFactory.saveCurrentIndex(getApplication(), songIndex)
    }

    private fun cyclePlaybackSpeed() {
        speedCycleIndex = (speedCycleIndex + 1) % speedCycle.size
        playbackSpeed = speedCycle[speedCycleIndex]
        try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                mediaPlayer?.playbackParams = mediaPlayer?.playbackParams?.setSpeed(playbackSpeed)
                    ?: android.media.PlaybackParams().setSpeed(playbackSpeed)
            }
        } catch (_: Exception) {}
        updateMusicNotification()
    }

    fun updatePlaybackSpeed(speed: Float) {
        playbackSpeed = speed
        speedCycleIndex = speedCycle.indexOfFirst { it == speed }.takeIf { it >= 0 } ?: speedCycleIndex
        if (isServiceNotificationActive) {
            serviceSpeed = speed
            sendActionToService(MusicPlayerService.ACTION_SPEED_CHANGE) {
                putExtra(MusicPlayerService.EXTRA_SPEED, speed)
            }
            return
        }
        try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                mediaPlayer?.playbackParams = mediaPlayer?.playbackParams?.setSpeed(speed)
                    ?: android.media.PlaybackParams().setSpeed(speed)
            }
        } catch (_: Exception) {}
        updateMusicNotification()
    }

    private fun adjustVolume(delta: Float) {
        _volume = (_volume + delta).coerceIn(0f, 1f)
        try {
            mediaPlayer?.setVolume(_volume, _volume)
        } catch (_: Exception) {}
        updateMusicNotification()
    }

    private fun openEqualizerIntent() {
        try {
            val sessionId = mediaPlayer?.audioSessionId ?: 0
            val eqIntent = Intent(android.media.audiofx.AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL).apply {
                putExtra(android.media.audiofx.AudioEffect.EXTRA_AUDIO_SESSION, sessionId)
                putExtra(android.media.audiofx.AudioEffect.EXTRA_CONTENT_TYPE,
                    android.media.audiofx.AudioEffect.CONTENT_TYPE_MUSIC)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            if (eqIntent.resolveActivity(getApplication<Application>().packageManager) != null) {
                getApplication<Application>().startActivity(eqIntent)
            }
        } catch (_: Exception) {}
    }

    private fun stopMusicService() {
        try {
            getApplication<Application>().stopService(
                Intent(getApplication(), MusicPlayerService::class.java)
            )
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun sanitizeFilename(name: String): String {
        return name.replace(Regex("[\\\\/:*?\"<>|]"), "_")
    }

    fun loadHistory() {
        downloadHistory = historyManager.getHistory()
    }

    fun pasteFromClipboard() {
        try {
            val clipboard = getApplication<Application>().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = clipboard.primaryClip
            if (clip != null && clip.itemCount > 0) {
                val text = clip.getItemAt(0).text.toString()
                val normalizedUrl = normalizeSpotifyLink(text)
                if (!normalizedUrl.isNullOrBlank()) {
                    spotifyLink = normalizedUrl
                    Toast.makeText(getApplication(), "Pasted Spotify link", Toast.LENGTH_SHORT).show()
                } else if (isYoutubeLink(text)) {
                    spotifyLink = text.trim()
                    Toast.makeText(getApplication(), "Pasted YouTube link", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(getApplication(), "Not a valid Spotify or YouTube link", Toast.LENGTH_SHORT).show()
                }
            }
        } catch (e: Exception) {
            Toast.makeText(getApplication(), "Failed to paste: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun isYoutubeLink(url: String): Boolean {
        return url.contains("youtube.com/") || url.contains("youtu.be/")
    }

    private fun normalizeSpotifyLink(rawLink: String): String? {
        val link = rawLink.trim()
        if (link.startsWith("intent://")) {
            val fallback = Regex("S\\.browser_fallback_url=([^;]+)").find(link)?.groups?.get(1)?.value
            if (!fallback.isNullOrEmpty()) {
                return Uri.decode(fallback)
            }
        }
        if (link.startsWith("spotify:")) {
            val path = link.removePrefix("spotify:").replace(":", "/")
            return "https://open.spotify.com/$path"
        }
        if (link.contains("open.spotify.com") || link.contains("spotify.com")) {
            return link
        }
        return null
    }

    fun startScraping() {
        if (spotifyLink.isBlank()) return Toast.makeText(getApplication(), "Enter a Spotify or YouTube link.", Toast.LENGTH_SHORT).show()
        val trimmed = spotifyLink.trim()
        // YouTube URL → skip WebView, load directly
        if (isYoutubeLink(trimmed)) {
            isYoutubeMode = true
            youtubeTracks.clear()
            selectedSongs = emptySet()
            isSelectionMode = false
            startYoutubeLoad(trimmed)
            return
        }
        // Spotify / search flow — unchanged
        isYoutubeMode = false
        if (!trimmed.startsWith("http") && !trimmed.startsWith("spotify:")) {
            val encoded = java.net.URLEncoder.encode(trimmed, "UTF-8").replace("+", "%20")
            spotifyLink = "https://open.spotify.com/search/results/$encoded"
        }
        appStatus = Status.SCRAPING
        scrapingProgress = 0f
    }

    private fun startYoutubeLoad(url: String) {
        appStatus = Status.SCRAPING
        viewModelScope.launch {
            try {
                val urlType = withContext(Dispatchers.IO) {
                    YoutubeDownloadManager.detectUrlType(url)
                }
                val newArr = org.json.JSONArray()
                when (urlType) {
                    YoutubeDownloadManager.UrlType.VIDEO -> {
                        val info = withContext(Dispatchers.IO) {
                            YoutubeDownloadManager.getVideoInfo(url)
                        }
                        youtubeTracks.add(
                            YoutubeSearchResult(
                                url = info.url,
                                title = info.title,
                                channelName = info.channelName,
                                thumbnailUrl = info.thumbnailUrl,
                                durationSec = info.durationSec
                            )
                        )
                        newArr.put(org.json.JSONObject().apply {
                            put("title", info.title)
                            put("artist", info.channelName)
                        })
                    }
                    YoutubeDownloadManager.UrlType.PLAYLIST -> {
                        val info = withContext(Dispatchers.IO) {
                            YoutubeDownloadManager.getPlaylistInfo(url)
                        }
                        info.videos.forEach { video ->
                            youtubeTracks.add(video)
                            newArr.put(org.json.JSONObject().apply {
                                put("title", video.title)
                                put("artist", video.channelName)
                            })
                        }
                    }
                    else -> {
                        isYoutubeMode = false
                        appStatus = Status.IDLE
                        Toast.makeText(getApplication(), "Not a valid YouTube video or playlist URL.", Toast.LENGTH_LONG).show()
                        return@launch
                    }
                }
                spotifyList = newArr
                appStatus = Status.SCRAPED
            } catch (e: Exception) {
                e.printStackTrace()
                isYoutubeMode = false
                appStatus = Status.IDLE
                Toast.makeText(getApplication(), "Failed to load YouTube: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun downloadPlaylist() {
        if (isYoutubeMode) {
            downloadYoutubePlaylist()
            return
        }
        if (spotifyList.length() == 0) return Toast.makeText(getApplication(), "Playlist is empty.", Toast.LENGTH_SHORT).show()
        downloadJob = viewModelScope.launch {
            appStatus = Status.DOWNLOADING
            navigateToHistory = true
            failedTracks.clear()
            createSpotifyChannel()
            try {
                val downloadPath = sharedPref.getDownloadPath()

                currentDownload = DownloadHistoryItem(
                    spotifyUrl = spotifyLink,
                    title = "Downloading...",
                    artist = "Multiple songs",
                    totalTracks = spotifyList.length(),
                    filePath = downloadPath,
                    convertedToMp3 = convertToMp3,
                    status = DownloadStatus.DOWNLOADING
                )

                var successCount = 0
                for (i in 0 until spotifyList.length()) {
                    while (isDownloadPaused) { delay(200) }
                    val track = spotifyList.getJSONObject(i)
                    val trackName = track.getString("title")
                    val artist = track.getString("artist")
                    showSpotifyNotif(trackName, i, spotifyList.length())
                    resetSpeedTracker()
                    try {
                        val fileMeta = withContext(Dispatchers.IO) {
                            DownloadManager.getFileMeta(trackName, artist)
                        }
                        fileName = "Downloading $trackName"
                        val path = "$downloadPath/${sanitizeFilename(trackName)}"
                        withContext(Dispatchers.IO) {
                            DownloadManager.downloadFile(fileMeta.url, "$path.${fileMeta.extention}") { b, c ->
                                fileProgress = (b * 100 / c).toFloat() / 100
                                updateSpeed(b)
                            }
                            if (convertToMp3) {
                                DownloadManager.convertToMp3(path, fileMeta.extention, trackName, artist, fileMeta.thumbnailUrl)
                            } else {
                                DownloadManager.tagFile(path, fileMeta.extention, trackName, artist, fileMeta.thumbnailUrl)
                            }
                        }
                        totalProgress = (i + 1).toFloat() / spotifyList.length()
                        successCount++
                    } catch (e: Exception) {
                        e.printStackTrace()
                        failedTracks.add(Track(trackName, artist))
                        ApiHealthChecker.recordDownloadFailure(getApplication())
                    }
                }

                currentDownload?.let { download ->
                    historyManager.addHistory(
                        download.copy(
                            status = if (failedTracks.isEmpty()) DownloadStatus.COMPLETED else DownloadStatus.PARTIAL,
                            successfulTracks = successCount,
                            failedTracks = failedTracks.size
                        )
                    )
                }
                if (failedTracks.isEmpty()) ApiHealthChecker.recordDownloadSuccess(getApplication())
                if (ApiHealthChecker.shouldRunCheckFromFailures(getApplication())) runHealthCheck()
                loadHistory()
                cancelSpotifyNotif()
                downloadSpeedBps = 0L
                appStatus = Status.COMPLETED
            } catch (e: Exception) {
                cancelSpotifyNotif()
                downloadSpeedBps = 0L
                appStatus = Status.IDLE
                fileName = "Error: ${e.message}"
            }
        }
    }

    private fun downloadYoutubePlaylist() {
        if (youtubeTracks.isEmpty()) return Toast.makeText(getApplication(), "No YouTube tracks loaded.", Toast.LENGTH_SHORT).show()
        downloadJob = viewModelScope.launch {
            appStatus = Status.DOWNLOADING
            failedTracks.clear()
            try {
                val downloadPath = sharedPref.getDownloadPath()
                currentDownload = DownloadHistoryItem(
                    spotifyUrl = spotifyLink,
                    title = if (youtubeTracks.size == 1) youtubeTracks[0].title else "YouTube Playlist",
                    artist = if (youtubeTracks.size == 1) youtubeTracks[0].channelName else "Multiple",
                    totalTracks = youtubeTracks.size,
                    filePath = downloadPath,
                    convertedToMp3 = true,
                    status = DownloadStatus.DOWNLOADING
                )
                var successCount = 0
                youtubeTracks.forEachIndexed { i, track ->
                    try {
                        fileName = "Downloading ${track.title}"
                        withContext(Dispatchers.IO) {
                            val info = YoutubeDownloadManager.getVideoInfo(track.url)
                            val audioOption = info.qualities.find { it.isAudioOnly }
                                ?: throw java.io.IOException("No audio stream for: ${track.title}")
                            val sanitized = sanitizeFilename(track.title)
                            val tempPath = "$downloadPath/${sanitized}.m4a"
                            val mp3Path = "$downloadPath/${sanitized}.mp3"
                            YoutubeDownloadManager.downloadStream(audioOption.streamUrl, tempPath) { b, c ->
                                fileProgress = if (c > 0) (b * 100 / c).toFloat() / 100f else 0f
                            }
                            YoutubeDownloadManager.convertToMp3(
                                tempPath,
                                mp3Path,
                                track.title,
                                track.channelName,
                                info.thumbnailUrl
                            )
                        }
                        totalProgress = (i + 1).toFloat() / youtubeTracks.size
                        successCount++
                    } catch (e: Exception) {
                        e.printStackTrace()
                        failedTracks.add(Track(track.title, track.channelName))
                    }
                }
                currentDownload?.let { download ->
                    historyManager.addHistory(
                        download.copy(
                            status = if (failedTracks.isEmpty()) DownloadStatus.COMPLETED else DownloadStatus.PARTIAL,
                            successfulTracks = successCount,
                            failedTracks = failedTracks.size
                        )
                    )
                }
                loadHistory()
                appStatus = Status.COMPLETED
            } catch (e: Exception) {
                appStatus = Status.IDLE
                fileName = "Error: ${e.message}"
            }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        appStatus = Status.SCRAPED
        fileName = "Download cancelled"
        totalProgress = 0f
        isDownloadPaused = false
        downloadSpeedBps = 0L
        cancelSpotifyNotif()
    }

    fun pauseDownload() {
        isDownloadPaused = true
        downloadSpeedBps = 0L
        refreshSpotifyNotif()
    }

    fun resumeDownload() {
        isDownloadPaused = false
        resetSpeedTracker()
        refreshSpotifyNotif()
    }

    private fun resetSpeedTracker() {
        speedLastBytes = 0L
        speedLastTime = System.currentTimeMillis()
        downloadSpeedBps = 0L
    }

    private fun updateSpeed(bytesDownloaded: Long) {
        val now = System.currentTimeMillis()
        val elapsed = now - speedLastTime
        if (elapsed >= 500L && elapsed > 0L) {
            downloadSpeedBps = (bytesDownloaded - speedLastBytes) * 1000L / elapsed
            speedLastBytes = bytesDownloaded
            speedLastTime = now
        }
    }

    private fun createSpotifyChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                SPOTIFY_CHANNEL_ID, "Spotify Downloads", NotificationManager.IMPORTANCE_LOW
            ).apply { setSound(null, null) }
            notifMgr.createNotificationChannel(ch)
        }
    }

    private fun buildSpotifyNotif(songName: String, done: Int, total: Int): Notification {
        val ctx = getApplication<Application>()
        val openPi = PendingIntent.getActivity(
            ctx, 0,
            Intent(ctx, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val cancelPi = PendingIntent.getBroadcast(
            ctx, 9901,
            Intent(SpotifyDownloadControlReceiver.ACTION_CANCEL).apply { setPackage(ctx.packageName) },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val pauseResumePi = if (isDownloadPaused) {
            PendingIntent.getBroadcast(
                ctx, 9902,
                Intent(SpotifyDownloadControlReceiver.ACTION_RESUME).apply { setPackage(ctx.packageName) },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        } else {
            PendingIntent.getBroadcast(
                ctx, 9902,
                Intent(SpotifyDownloadControlReceiver.ACTION_PAUSE).apply { setPackage(ctx.packageName) },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        }
        val maxProg = total.coerceAtLeast(1)
        return NotificationCompat.Builder(ctx, SPOTIFY_CHANNEL_ID)
            .setSmallIcon(R.drawable.spd_icon)
            .setContentTitle(if (isDownloadPaused) "Spotify Download Paused" else songName)
            .setContentText(if (total > 1) "$done / $total" else "")
            .setContentIntent(openPi)
            .setOngoing(!isDownloadPaused)
            .setSilent(true)
            .setProgress(maxProg, done.coerceAtMost(maxProg), false)
            .addAction(0, if (isDownloadPaused) "▶ Resume" else "⏸ Pause", pauseResumePi)
            .addAction(0, "✕ Cancel", cancelPi)
            .build()
    }

    private fun showSpotifyNotif(songName: String, done: Int, total: Int) {
        notifMgr.notify(SPOTIFY_NOTIF_ID, buildSpotifyNotif(songName, done, total))
    }

    private fun refreshSpotifyNotif() {
        notifMgr.notify(SPOTIFY_NOTIF_ID, buildSpotifyNotif(fileName, 0, spotifyList.length()))
    }

    private fun cancelSpotifyNotif() {
        notifMgr.cancel(SPOTIFY_NOTIF_ID)
    }

    companion object {
        private const val SPOTIFY_NOTIF_ID = 9901
        private const val SPOTIFY_CHANNEL_ID = "spotify_dl_channel"
    }

    fun retryFailedDownloads() {
        downloadJob = viewModelScope.launch {
            appStatus = Status.DOWNLOADING
            val tracksToRetry = failedTracks.toList()
            failedTracks.clear()
            try {
                val downloadPath = sharedPref.getDownloadPath()
                tracksToRetry.forEachIndexed { index, item ->
                    try {
                        val fileMeta = withContext(Dispatchers.IO) {
                            DownloadManager.getFileMeta(item.title, item.artist)
                        }
                        fileName = "Downloading ${item.title}"
                        val path = "$downloadPath/${sanitizeFilename(item.title)}"

                        withContext(Dispatchers.IO) {
                            DownloadManager.downloadFile(fileMeta.url, "$path.${fileMeta.extention}") { b, c ->
                                fileProgress = (b * 100 / c).toFloat() / 100
                            }
                            if (convertToMp3) {
                                DownloadManager.convertToMp3(path, fileMeta.extention, item.title, item.artist, fileMeta.thumbnailUrl)
                            } else {
                                DownloadManager.tagFile(path, fileMeta.extention, item.title, item.artist, fileMeta.thumbnailUrl)
                            }
                        }
                        totalProgress = (index + 1).toFloat() / tracksToRetry.size
                    } catch (e: Exception) {
                        e.printStackTrace()
                        failedTracks.add(item)
                    }
                }
                fileName = "Download completed"
            } catch (e: Exception) {
                fileName = "Error: ${e.message}"
            }
        }
    }

    fun getFailedDownloadsCount(): Int = failedTracks.size

    fun deleteHistoryItem(id: String) {
        historyManager.deleteHistory(id)
        loadHistory()
    }

    fun clearHistory() {
        historyManager.clearAllHistory()
        loadHistory()
    }

    fun toggleSongSelection(index: Int) {
        if (isSelectionMode) {
            selectedSongs = if (selectedSongs.contains(index)) {
                selectedSongs - index
            } else {
                selectedSongs + index
            }
            if (selectedSongs.isEmpty()) {
                isSelectionMode = false
            }
        } else {
            isSelectionMode = true
            selectedSongs = setOf(index)
        }
    }

    fun selectAllSongs() {
        selectedSongs = (0 until spotifyList.length()).toSet()
        isSelectionMode = true
    }

    fun clearSelection() {
        selectedSongs = emptySet()
        isSelectionMode = false
    }

    fun enterSelectionMode() {
        isSelectionMode = true
    }

    fun downloadSelectedSongs() {
        if (selectedSongs.isNotEmpty()) {
            showDownloadDialog = true
        }
    }

    fun downloadSelectedSongsAsZip() {
        if (selectedSongs.isEmpty()) return

        viewModelScope.launch {
            try {
                appStatus = Status.DOWNLOADING
                navigateToHistory = true
                createSpotifyChannel()
                val downloadPath = sharedPref.getDownloadPath()
                val tempDir = File("$downloadPath/temp_zip_${System.currentTimeMillis()}")
                tempDir.mkdirs()

                val downloadedFiles = mutableListOf<File>()
                var successfulDownloads = 0
                var failedDownloads = 0

                selectedSongs.sorted().forEachIndexed { index, songIndex ->
                    if (songIndex in 0 until spotifyList.length()) {
                        val track = spotifyList.getJSONObject(songIndex)
                        val trackName = track.getString("title")
                        val artist = track.getString("artist")

                        try {
                            showSpotifyNotif(trackName, index, selectedSongs.size)
                            resetSpeedTracker()
                            fileName = "Downloading ${index + 1}/${selectedSongs.size}: $trackName"
                            totalProgress = (index.toFloat() / selectedSongs.size) * 0.9f

                            val fileMeta = withContext(Dispatchers.IO) {
                                DownloadManager.getFileMeta(trackName, artist)
                            }

                            val sanitizedName = sanitizeFilename(trackName)
                            val tempPath = "${tempDir.absolutePath}/$sanitizedName"

                            withContext(Dispatchers.IO) {
                                DownloadManager.downloadFile(fileMeta.url, "$tempPath.${fileMeta.extention}") { b, c ->
                                    fileProgress = (b * 100 / c).toFloat() / 100
                                    updateSpeed(b)
                                }

                                if (convertToMp3) {
                                    DownloadManager.convertToMp3(tempPath, fileMeta.extention, trackName, artist, fileMeta.thumbnailUrl)
                                    downloadedFiles.add(File("$tempPath.mp3"))
                                } else {
                                    DownloadManager.tagFile(tempPath, fileMeta.extention, trackName, artist, fileMeta.thumbnailUrl)
                                    downloadedFiles.add(File("$tempPath.${fileMeta.extention}"))
                                }
                            }

                            successfulDownloads++
                        } catch (e: Exception) {
                            failedDownloads++
                            e.printStackTrace()
                        }
                    }
                }

                fileName = "Creating ZIP archive..."
                totalProgress = 0.95f

                val zipFileName = "Spotify_Download_${System.currentTimeMillis()}.zip"
                val zipPath = "$downloadPath/$zipFileName"

                withContext(Dispatchers.IO) {
                    DownloadManager.createZipFile(downloadedFiles, zipPath)
                }

                tempDir.deleteRecursively()

                val historyItem = DownloadHistoryItem(
                    spotifyUrl = spotifyLink,
                    title = "ZIP Archive: ${selectedSongs.size} songs",
                    artist = "",
                    totalTracks = selectedSongs.size,
                    successfulTracks = successfulDownloads,
                    failedTracks = failedDownloads,
                    filePath = zipPath,
                    convertedToMp3 = convertToMp3,
                    status = if (failedDownloads == 0) DownloadStatus.COMPLETED else DownloadStatus.PARTIAL
                )
                historyManager.addHistory(historyItem)
                loadHistory()

                totalProgress = 1f
                cancelSpotifyNotif()
                downloadSpeedBps = 0L
                appStatus = Status.SCRAPED

                clearSelection()
                showDownloadDialog = false

                Toast.makeText(getApplication(), "ZIP created: $zipFileName", Toast.LENGTH_LONG).show()

            } catch (e: Exception) {
                e.printStackTrace()
                cancelSpotifyNotif()
                downloadSpeedBps = 0L
                appStatus = Status.SCRAPED
                Toast.makeText(getApplication(), "ZIP creation failed: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun downloadSelectedSongsIndividually() {
        if (isYoutubeMode) {
            downloadSelectedYoutubeIndividually()
            return
        }
        if (selectedSongs.isEmpty()) return

        viewModelScope.launch {
            try {
                appStatus = Status.DOWNLOADING
                navigateToHistory = true
                failedTracks.clear()
                createSpotifyChannel()
                val downloadPath = sharedPref.getDownloadPath()

                currentDownload = DownloadHistoryItem(
                    spotifyUrl = spotifyLink,
                    title = "Downloading selected songs",
                    artist = "Multiple songs",
                    totalTracks = selectedSongs.size,
                    filePath = downloadPath,
                    convertedToMp3 = convertToMp3,
                    status = DownloadStatus.DOWNLOADING
                )

                var successCount = 0

                selectedSongs.sorted().forEachIndexed { index, songIndex ->
                    if (songIndex in 0 until spotifyList.length()) {
                        val track = spotifyList.getJSONObject(songIndex)
                        val trackName = track.getString("title")
                        val artist = track.getString("artist")
                        showSpotifyNotif(trackName, index, selectedSongs.size)
                        resetSpeedTracker()
                        try {
                            val fileMeta = withContext(Dispatchers.IO) {
                                DownloadManager.getFileMeta(trackName, artist)
                            }
                            fileName = "Downloading ${index + 1}/${selectedSongs.size}: $trackName"
                            val path = "$downloadPath/${sanitizeFilename(trackName)}"

                            withContext(Dispatchers.IO) {
                                DownloadManager.downloadFile(fileMeta.url, "$path.${fileMeta.extention}") { b, c ->
                                    fileProgress = (b * 100 / c).toFloat() / 100
                                    updateSpeed(b)
                                }
                                if (convertToMp3) {
                                    DownloadManager.convertToMp3(path, fileMeta.extention, trackName, artist, fileMeta.thumbnailUrl)
                                } else {
                                    DownloadManager.tagFile(path, fileMeta.extention, trackName, artist, fileMeta.thumbnailUrl)
                                }
                            }

                            totalProgress = (index + 1).toFloat() / selectedSongs.size
                            successCount++
                        } catch (e: Exception) {
                            failedTracks.add(Track(trackName, artist))
                            e.printStackTrace()
                            ApiHealthChecker.recordDownloadFailure(getApplication())
                        }
                    }
                }

                currentDownload?.let { download ->
                    historyManager.addHistory(
                        download.copy(
                            status = if (failedTracks.isEmpty()) DownloadStatus.COMPLETED else DownloadStatus.PARTIAL,
                            successfulTracks = successCount,
                            failedTracks = failedTracks.size
                        )
                    )
                }

                if (failedTracks.isEmpty()) ApiHealthChecker.recordDownloadSuccess(getApplication())
                if (ApiHealthChecker.shouldRunCheckFromFailures(getApplication())) runHealthCheck()
                loadHistory()
                cancelSpotifyNotif()
                downloadSpeedBps = 0L
                appStatus = Status.COMPLETED
                clearSelection()
                showDownloadDialog = false
                Toast.makeText(getApplication(), "Downloaded ${successCount} selected songs", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                e.printStackTrace()
                cancelSpotifyNotif()
                downloadSpeedBps = 0L
                appStatus = Status.SCRAPED
                Toast.makeText(getApplication(), "Download failed: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun downloadSelectedYoutubeIndividually() {
        if (selectedSongs.isEmpty()) return
        showDownloadDialog = false
        viewModelScope.launch {
            appStatus = Status.DOWNLOADING
            failedTracks.clear()
            val downloadPath = sharedPref.getDownloadPath()
            var successCount = 0
            val sorted = selectedSongs.sorted()
            sorted.forEachIndexed { listIndex, trackIndex ->
                if (trackIndex in youtubeTracks.indices) {
                    val track = youtubeTracks[trackIndex]
                    try {
                        fileName = "Downloading ${listIndex + 1}/${sorted.size}: ${track.title}"
                        withContext(Dispatchers.IO) {
                            val info = YoutubeDownloadManager.getVideoInfo(track.url)
                            val audioOption = info.qualities.find { it.isAudioOnly }
                                ?: throw java.io.IOException("No audio stream for: ${track.title}")
                            val sanitized = sanitizeFilename(track.title)
                            val tempPath = "$downloadPath/${sanitized}.m4a"
                            val mp3Path = "$downloadPath/${sanitized}.mp3"
                            YoutubeDownloadManager.downloadStream(audioOption.streamUrl, tempPath) { b, c ->
                                fileProgress = if (c > 0) (b * 100 / c).toFloat() / 100f else 0f
                            }
                            YoutubeDownloadManager.convertToMp3(
                                tempPath,
                                mp3Path,
                                track.title,
                                track.channelName,
                                info.thumbnailUrl
                            )
                        }
                        totalProgress = (listIndex + 1).toFloat() / sorted.size
                        successCount++
                    } catch (e: Exception) {
                        e.printStackTrace()
                        failedTracks.add(Track(track.title, track.channelName))
                    }
                }
            }
            historyManager.addHistory(
                DownloadHistoryItem(
                    spotifyUrl = spotifyLink,
                    title = "YouTube Selected (${sorted.size} songs)",
                    artist = "Multiple",
                    totalTracks = sorted.size,
                    successfulTracks = successCount,
                    failedTracks = failedTracks.size,
                    filePath = downloadPath,
                    convertedToMp3 = true,
                    status = if (failedTracks.isEmpty()) DownloadStatus.COMPLETED else DownloadStatus.PARTIAL
                )
            )
            loadHistory()
            appStatus = Status.COMPLETED
            clearSelection()
        }
    }

    fun downloadSongAtIndex(index: Int) {
        if (isYoutubeMode && index in youtubeTracks.indices) {
            downloadYoutubeSongAtIndex(index)
            return
        }
        if (index in 0 until spotifyList.length()) {
            val track = spotifyList.getJSONObject(index)
            val trackName = track.getString("title")
            val artist = track.getString("artist")

            appStatus = Status.DOWNLOADING
            navigateToHistory = true
            createSpotifyChannel()
            showSpotifyNotif(trackName, 0, 1)
            resetSpeedTracker()

            viewModelScope.launch {
                try {
                    val downloadPath = sharedPref.getDownloadPath()
                    val fileMeta = withContext(Dispatchers.IO) {
                        DownloadManager.getFileMeta(trackName, artist)
                    }
                    fileName = "Downloading $trackName"
                    val path = "$downloadPath/${sanitizeFilename(trackName)}"

                    withContext(Dispatchers.IO) {
                        DownloadManager.downloadFile(fileMeta.url, "$path.${fileMeta.extention}") { b, c ->
                            fileProgress = (b * 100 / c).toFloat() / 100
                            updateSpeed(b)
                        }
                        if (convertToMp3) {
                            DownloadManager.convertToMp3(path, fileMeta.extention, trackName, artist, fileMeta.thumbnailUrl)
                        } else {
                            DownloadManager.tagFile(path, fileMeta.extention, trackName, artist, fileMeta.thumbnailUrl)
                        }
                    }

                    val historyItem = DownloadHistoryItem(
                        spotifyUrl = spotifyLink,
                        title = trackName,
                        artist = artist,
                        totalTracks = 1,
                        successfulTracks = 1,
                        failedTracks = 0,
                        filePath = downloadPath,
                        convertedToMp3 = convertToMp3,
                        status = DownloadStatus.COMPLETED
                    )
                    historyManager.addHistory(historyItem)
                    loadHistory()
                    cancelSpotifyNotif()
                    downloadSpeedBps = 0L
                    appStatus = Status.SCRAPED
                    Toast.makeText(getApplication(), "Downloaded: $trackName", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    cancelSpotifyNotif()
                    downloadSpeedBps = 0L
                    appStatus = Status.SCRAPED
                    Toast.makeText(getApplication(), "Download failed: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun downloadYoutubeSongAtIndex(index: Int) {
        val track = youtubeTracks[index]
        viewModelScope.launch {
            try {
                val downloadPath = sharedPref.getDownloadPath()
                fileName = "Downloading ${track.title}"
                withContext(Dispatchers.IO) {
                    val info = YoutubeDownloadManager.getVideoInfo(track.url)
                    val audioOption = info.qualities.find { it.isAudioOnly }
                        ?: throw java.io.IOException("No audio stream for: ${track.title}")
                    val sanitized = sanitizeFilename(track.title)
                    val tempPath = "$downloadPath/${sanitized}.m4a"
                    val mp3Path = "$downloadPath/${sanitized}.mp3"
                    YoutubeDownloadManager.downloadStream(audioOption.streamUrl, tempPath) { b, c ->
                        fileProgress = if (c > 0) (b * 100 / c).toFloat() / 100f else 0f
                    }
                    YoutubeDownloadManager.convertToMp3(
                        tempPath,
                        mp3Path,
                        track.title,
                        track.channelName,
                        info.thumbnailUrl
                    )
                }
                historyManager.addHistory(
                    DownloadHistoryItem(
                        spotifyUrl = spotifyLink,
                        title = track.title,
                        artist = track.channelName,
                        totalTracks = 1,
                        successfulTracks = 1,
                        failedTracks = 0,
                        filePath = sharedPref.getDownloadPath(),
                        convertedToMp3 = true,
                        status = DownloadStatus.COMPLETED
                    )
                )
                loadHistory()
                Toast.makeText(getApplication(), "Downloaded: ${track.title}", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(getApplication(), "Download failed: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun playLocalPlaylist(songs: List<LocalPlaybackItem>, startIndex: Int) {
        if (songs.isEmpty() || startIndex !in songs.indices) return

        // Release any ViewModel-owned MediaPlayer (Spotify streaming)
        try {
            if (mediaPlayer?.isPlaying == true) mediaPlayer?.pause()
            mediaPlayer?.release()
        } catch (_: Exception) {}
        mediaPlayer = null
        playbackJob?.cancel()
        isPlaying = false
        isPlayerLoading = false

        showPlayer = true
        isLocalPlayback = false
        isServiceNotificationActive = false

        // Stash the full list locally so album art + metadata can be looked up by
        // serviceSongPosition when the service broadcasts state updates.
        localPlaybackList.clear()
        localPlaybackList.addAll(songs)

        // Save songs to widget prefs so MusicPlayerService can read them via loadLocalPlaybackList()
        val songsJson = JSONArray().apply {
            songs.forEach { song ->
                put(org.json.JSONObject().apply {
                    put("title", song.title)
                    put("artist", song.artist)
                    put("filePath", song.filePath)
                    put("duration", 0L)
                })
            }
        }
        WidgetSongListFactory.saveSongsToPrefs(getApplication(), songsJson.toString())
        WidgetSongListFactory.saveCurrentIndex(getApplication(), startIndex)

        // Hand off to MusicPlayerService exactly like the Audio button in VideoPlayerScreen
        sendActionToService(MusicPlayerService.ACTION_PLAY_SONG_INDEX) {
            putExtra(MusicPlayerService.EXTRA_SONG_INDEX, startIndex)
        }
    }

    private fun stopServicePlayback() {
        // Use stopService() directly to avoid triggering ACTION_CLOSE broadcast loop
        try {
            getApplication<Application>().stopService(
                Intent(getApplication(), MusicPlayerService::class.java)
            )
        } catch (_: Exception) {}
    }


    fun playSongAtIndex(index: Int) {
        if (index !in 0 until spotifyList.length()) return
        if (!isLocalPlayback && currentPlayingIndex == index && mediaPlayer != null) {
            togglePlayPause()
            return
        }

        stopServicePlayback()
        isServiceNotificationActive = false
        isLocalPlayback = false
        currentLocalIndex = -1
        currentPlayingIndex = index
        showPlayer = true
        isPlaying = false
        isPlayerLoading = true
        currentTime = 0f
        duration = 0f

        playbackJob?.cancel()
        viewModelScope.launch {
            try {
                val track = spotifyList.getJSONObject(index)
                val trackName = track.getString("title")
                val artist = track.getString("artist")

                val fileMeta = withContext(Dispatchers.IO) {
                    DownloadManager.getFileMeta(trackName, artist)
                }

                withContext(Dispatchers.Main) {
                    mediaPlayer?.release()
                    mediaPlayer = android.media.MediaPlayer().apply {
                        setAudioAttributes(android.media.AudioAttributes.Builder()
                            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                            .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                            .build())
                        setDataSource(fileMeta.url)
                        setVolume(volume, volume)
                        setOnPreparedListener { mp ->
                            this@HomeScreenViewModel.duration = mp.duration / 1000f
                            this@HomeScreenViewModel.currentTime = 0f
                            this@HomeScreenViewModel.isPlayerLoading = false
                            this@HomeScreenViewModel.isServicePlaying = false
                            this@HomeScreenViewModel.isServiceNotificationActive = false
                            this@HomeScreenViewModel.isServiceNotificationActive = false
                            this@HomeScreenViewModel.isPlaying = true
                            mp.start()
                            this@HomeScreenViewModel.startPlaybackProgressUpdater()
                            this@HomeScreenViewModel.updateMusicNotification()
                        }
                        setOnCompletionListener {
                            when (this@HomeScreenViewModel.repeatMode) {
                                RepeatMode.ONE -> {
                                    it.seekTo(0)
                                    it.start()
                                }
                                RepeatMode.ALL -> this@HomeScreenViewModel.nextSong()
                                else -> {
                                    this@HomeScreenViewModel.isPlaying = false
                                    this@HomeScreenViewModel.updateMusicNotification()
                                }
                            }
                        }
                        setOnErrorListener { mp, what, extra ->
                            val errorMsg = when (what) {
                                android.media.MediaPlayer.MEDIA_ERROR_UNKNOWN -> "Unknown playback error"
                                android.media.MediaPlayer.MEDIA_ERROR_SERVER_DIED -> "Audio system error"
                                else -> "Playback failed (error $what)"
                            }
                            android.util.Log.e("MusicPlayer", "MediaPlayer error: $errorMsg (extra: $extra) for URL: ${fileMeta.url}")
                            Toast.makeText(getApplication(), "Cannot play ${trackName}: $errorMsg", Toast.LENGTH_SHORT).show()
                            this@HomeScreenViewModel.isPlayerLoading = false
                            this@HomeScreenViewModel.isPlaying = false
                            try {
                                mp.reset()
                                mp.release()
                            } catch (e: Exception) {
                                android.util.Log.e("MusicPlayer", "Error releasing MediaPlayer", e)
                            }
                            true
                        }
                        prepareAsync()
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                isPlayerLoading = false
                isPlaying = false
                Toast.makeText(getApplication(), "Player error: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun startPlaybackProgressUpdater() {
        playbackJob?.cancel()
        playbackJob = viewModelScope.launch {
            var lastWidgetUpdate = 0L
            while (mediaPlayer != null && isPlaying) {
                mediaPlayer?.let { mp ->
                    currentTime = mp.currentPosition / 1000f
                    duration = if (mp.duration > 0) mp.duration / 1000f else duration
                }
                val now = System.currentTimeMillis()
                if (now - lastWidgetUpdate >= 1000L) {
                    updateMusicNotification()
                    lastWidgetUpdate = now
                }
                kotlinx.coroutines.delay(500)
            }
        }
    }

    fun togglePlayPause() {
        if (isServiceNotificationActive) {
            sendActionToService(MusicPlayerService.ACTION_PLAY_PAUSE)
            return
        }
        mediaPlayer?.let { player ->
            try {
                if (player.isPlaying) {
                    player.pause()
                    isPlaying = false
                } else {
                    player.start()
                    isServicePlaying = false
                    isPlaying = true
                    startPlaybackProgressUpdater()
                }
            } catch (e: IllegalStateException) {
                android.util.Log.e("MusicPlayer", "togglePlayPause failed, invalid player state", e)
            }
            updateMusicNotification()
        }
    }

    fun nextSong() {
        if (isServiceNotificationActive) {
            sendActionToService(MusicPlayerService.ACTION_NEXT)
            return
        }
        val nextIndex = when {
            isShuffleMode -> (0 until spotifyList.length()).random()
            currentPlayingIndex < spotifyList.length() - 1 -> currentPlayingIndex + 1
            repeatMode == RepeatMode.ALL -> 0
            else -> return
        }
        playSongAtIndex(nextIndex)
    }

    fun previousSong() {
        if (isServiceNotificationActive) {
            sendActionToService(MusicPlayerService.ACTION_PREV)
            return
        }
        val previousIndex = when {
            currentPlayingIndex > 0 -> currentPlayingIndex - 1
            repeatMode == RepeatMode.ALL -> spotifyList.length() - 1
            else -> return
        }
        playSongAtIndex(previousIndex)
    }

    fun toggleShuffle() {
        if (isServiceNotificationActive) {
            sendActionToService(MusicPlayerService.ACTION_SHUFFLE)
            return
        }
        isShuffleMode = !isShuffleMode
        updateMusicNotification()
    }

    fun closePlayer() {
        isFullPlayerVisible = false
        showPlayer = false
        isPlaying = false
        currentPlayingIndex = -1
        currentLocalIndex = -1
        isLocalPlayback = false
        isServiceNotificationActive = false
        localPlaybackList.clear()
        playbackJob?.cancel()
        if (mediaPlayer?.isPlaying == true) {
            try {
                mediaPlayer?.pause()
            } catch (ignored: IllegalStateException) {
            }
        }
        stopMusicService()
        persistPlayerWidgetState("No song selected", "")
        MusicPlayerWidgetProvider.updateAllWidgets(getApplication())
    }

    fun getCurrentSong(): Track? {
        return if (isServiceNotificationActive && serviceTitle.isNotBlank()) {
            Track(serviceTitle, serviceArtist)
        } else if (isLocalPlayback && currentLocalIndex in localPlaybackList.indices) {
            val item = localPlaybackList[currentLocalIndex]
            Track(item.title, item.artist)
        } else if (!isLocalPlayback && currentPlayingIndex in 0 until spotifyList.length()) {
            val track = spotifyList.getJSONObject(currentPlayingIndex)
            Track(track.getString("title"), track.getString("artist"))
        } else null
    }

    fun seekTo(positionSeconds: Float) {
        if (isServiceNotificationActive) {
            serviceCurrentTime = positionSeconds.coerceIn(0f, serviceDuration)
            sendActionToService(MusicPlayerService.ACTION_SEEK_TO) {
                putExtra(MusicPlayerService.EXTRA_SEEK_POSITION, positionSeconds)
            }
            return
        }
        currentTime = positionSeconds.coerceIn(0f, duration)
        if (mediaPlayer != null && !isPlayerLoading && duration > 0f) {
            try {
                mediaPlayer?.seekTo((currentTime * 1000).toInt())
            } catch (e: IllegalStateException) {
                android.util.Log.e("MusicPlayer", "Seek failed, invalid player state", e)
            }
        }
        updateMusicNotification()
    }

    fun seekBy(deltaSeconds: Float) {
        if (isServiceNotificationActive) {
            seekTo((serviceCurrentTime + deltaSeconds).coerceIn(0f, serviceDuration))
        } else {
            seekTo((currentTime + deltaSeconds).coerceIn(0f, duration))
        }
    }

    fun setVolume(newVolume: Float) {
        _volume = newVolume.coerceIn(0f, 1f)
        if (isServiceNotificationActive) {
            serviceVolume = _volume
            sendActionToService(MusicPlayerService.ACTION_SET_VOLUME) {
                putExtra(MusicPlayerService.EXTRA_VOLUME, _volume)
            }
            return
        }
        try {
            mediaPlayer?.setVolume(_volume, _volume)
        } catch (e: IllegalStateException) {
            android.util.Log.e("MusicPlayer", "Volume set failed, invalid player state", e)
        }
    }

    fun toggleRepeatMode() {
        if (isServiceNotificationActive) {
            sendActionToService(MusicPlayerService.ACTION_REPEAT)
            return
        }
        repeatMode = when (repeatMode) {
            RepeatMode.NONE -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.NONE
        }
        updateMusicNotification()
    }

    fun toggleFavorite() {
        if (isServiceNotificationActive) {
            sendActionToService(MusicPlayerService.ACTION_TOGGLE_FAVORITE)
            return
        }
        isFavorite = !isFavorite
        updateMusicNotification()
    }

    private fun stopAppPlayback() {
        playbackJob?.cancel()
        try {
            if (mediaPlayer?.isPlaying == true) {
                mediaPlayer?.pause()
            }
            mediaPlayer?.release()
        } catch (_: Exception) {}
        mediaPlayer = null
        isPlaying = false
        isPlayerLoading = false
        showPlayer = false
        isLocalPlayback = false
        isServiceNotificationActive = false
        currentPlayingIndex = -1
        currentLocalIndex = -1
        updateMusicNotification()
    }

    fun togglePlayerCollapse() {
        isPlayerCollapsed = !isPlayerCollapsed
    }

    fun showFullPlayer() { isFullPlayerVisible = true }
    fun hideFullPlayer() { isFullPlayerVisible = false }

    // Album art and audio metadata of the currently playing song.
    // Reads mutableStateOf fields so Compose recomposition is triggered automatically.
    val currentSongAlbumArt: String?
        get() = if (isServiceNotificationActive && serviceSongPosition in localPlaybackList.indices) {
            localPlaybackList[serviceSongPosition].albumArtUri
        } else if (isLocalPlayback && currentLocalIndex in localPlaybackList.indices) {
            localPlaybackList[currentLocalIndex].albumArtUri
        } else null

    val currentSongBitrate: Int?
        get() = if (isServiceNotificationActive && serviceSongPosition in localPlaybackList.indices) {
            localPlaybackList[serviceSongPosition].bitrate
        } else if (isLocalPlayback && currentLocalIndex in localPlaybackList.indices) {
            localPlaybackList[currentLocalIndex].bitrate
        } else null

    val currentSongSampleRate: Int?
        get() = if (isServiceNotificationActive && serviceSongPosition in localPlaybackList.indices) {
            localPlaybackList[serviceSongPosition].sampleRate
        } else if (isLocalPlayback && currentLocalIndex in localPlaybackList.indices) {
            localPlaybackList[currentLocalIndex].sampleRate
        } else null

    val currentSongMimeType: String?
        get() = if (isServiceNotificationActive && serviceSongPosition in localPlaybackList.indices) {
            localPlaybackList[serviceSongPosition].mimeType
        } else if (isLocalPlayback && currentLocalIndex in localPlaybackList.indices) {
            localPlaybackList[currentLocalIndex].mimeType
        } else null

    val currentSongLyrics: String?
        get() = if (isServiceNotificationActive && serviceSongPosition in localPlaybackList.indices) {
            localPlaybackList[serviceSongPosition].lyrics
        } else if (isLocalPlayback && currentLocalIndex in localPlaybackList.indices) {
            localPlaybackList[currentLocalIndex].lyrics
        } else null

    /** Snapshot of the full playback queue (read-only). */
    val localPlaybackQueue: List<LocalPlaybackItem>
        get() = localPlaybackList.toList()

    /** Index of the currently playing song in [localPlaybackQueue]. */
    val currentQueueIndex: Int
        get() = if (isServiceNotificationActive) serviceSongPosition else currentLocalIndex

    /** Jump to a specific index in the current playback queue. */
    fun playFromQueueIndex(index: Int) {
        if (index in localPlaybackList.indices) {
            sendActionToService(MusicPlayerService.ACTION_PLAY_SONG_INDEX) {
                putExtra(MusicPlayerService.EXTRA_SONG_INDEX, index)
            }
        }
    }

    fun resetPlayerPosition() {
        playerOffsetX = 0f
        playerOffsetY = 0f
    }

    fun updatePlayerPosition(x: Float, y: Float) {
        playerOffsetX = x
        playerOffsetY = y
    }

    // ── Queue manipulation ────────────────────────────────────────────────────

    /**
     * Remove a song at [index] from the local playback queue.
     * Safe to call regardless of playback mode; in service mode the visual
     * queue list is updated but the service's internal queue is unaffected.
     */
    fun removeFromQueueAt(index: Int) {
        if (index !in localPlaybackList.indices) return
        localPlaybackList.removeAt(index)
        when {
            localPlaybackList.isEmpty() -> stopAppPlayback()
            index < currentLocalIndex   -> currentLocalIndex = (currentLocalIndex - 1).coerceAtLeast(0)
            index == currentLocalIndex  -> currentLocalIndex = index.coerceAtMost(localPlaybackList.size - 1)
            // index > currentLocalIndex: no adjustment needed
        }
    }

    /**
     * Keep only the currently-playing song in the queue and discard the rest.
     */
    fun clearQueue() {
        val current = localPlaybackList.getOrNull(
            if (isServiceNotificationActive) serviceSongPosition else currentLocalIndex
        )
        localPlaybackList.clear()
        if (current != null) {
            localPlaybackList.add(current)
            currentLocalIndex = 0
        } else {
            stopAppPlayback()
        }
    }

    fun openSleepTimerDialog() { showSleepTimerDialog = true }
    fun closeSleepTimerDialog() { showSleepTimerDialog = false }

    fun setSleepTimer(seconds: Long) {
        appSleepTimerJob?.cancel()
        sleepTimerRemainingSeconds = seconds
        showSleepTimerDialog = false
        appSleepTimerJob = viewModelScope.launch {
            while (sleepTimerRemainingSeconds > 0L) {
                kotlinx.coroutines.delay(1000L)
                sleepTimerRemainingSeconds = (sleepTimerRemainingSeconds - 1L).coerceAtLeast(0L)
                if (sleepTimerRemainingSeconds == 0L) {
                    if (isPlaying) togglePlayPause()
                    break
                }
            }
        }
    }

    fun cancelSleepTimer() {
        appSleepTimerJob?.cancel()
        appSleepTimerJob = null
        sleepTimerRemainingSeconds = 0L
        showSleepTimerDialog = false
    }

    override fun onCleared() {
        super.onCleared()
        SpotifyDownloadControlReceiver.cancelCallback = null
        SpotifyDownloadControlReceiver.pauseCallback  = null
        SpotifyDownloadControlReceiver.resumeCallback = null
        cancelSpotifyNotif()
        try {
            LocalBroadcastManager.getInstance(getApplication()).unregisterReceiver(notificationActionReceiver)
        } catch (e: Exception) {
            e.printStackTrace()
        }
        appSleepTimerJob?.cancel()
        playbackJob?.cancel()
        mediaPlayer?.release()
        mediaPlayer = null
    }
}

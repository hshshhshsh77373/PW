package dev.sumanth.spd.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.MediaPlayer
import android.os.Build
import android.os.IBinder
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.media.app.NotificationCompat.MediaStyle
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import dev.sumanth.spd.MainActivity
import dev.sumanth.spd.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray

class MusicPlayerService : Service() {

    companion object {
        const val CHANNEL_ID = "music_player_channel"
        const val NOTIFICATION_ID = 1001

        const val ACTION_UPDATE = "dev.sumanth.spd.ACTION_UPDATE"
        const val ACTION_UPDATE_NOTIFICATION = "dev.sumanth.spd.ACTION_UPDATE_NOTIFICATION"
        const val ACTION_STOP_APP_PLAYER = "dev.sumanth.spd.ACTION_STOP_APP_PLAYER"
        const val ACTION_STOP_LOCAL_PLAYER = "dev.sumanth.spd.ACTION_STOP_LOCAL_PLAYER"
        const val ACTION_PLAY_PAUSE = "dev.sumanth.spd.ACTION_PLAY_PAUSE"
        const val ACTION_NEXT = "dev.sumanth.spd.ACTION_NEXT"
        const val ACTION_PREV = "dev.sumanth.spd.ACTION_PREV"
        const val ACTION_CLOSE = "dev.sumanth.spd.ACTION_CLOSE"
        const val ACTION_SHUFFLE = "dev.sumanth.spd.ACTION_SHUFFLE"
        const val ACTION_REPEAT = "dev.sumanth.spd.ACTION_REPEAT"
        const val ACTION_TOGGLE_FAVORITE = "dev.sumanth.spd.ACTION_TOGGLE_FAVORITE"
        const val ACTION_SEEK_BACKWARD = "dev.sumanth.spd.ACTION_SEEK_BACKWARD"
        const val ACTION_SEEK_FORWARD = "dev.sumanth.spd.ACTION_SEEK_FORWARD"
        const val ACTION_SEEK_TO = "dev.sumanth.spd.ACTION_SEEK_TO"
        const val ACTION_PLAY_SONG_INDEX = "dev.sumanth.spd.ACTION_PLAY_SONG_INDEX"
        const val ACTION_SPEED_CHANGE = "dev.sumanth.spd.ACTION_SPEED_CHANGE"
        const val ACTION_SET_VOLUME = "dev.sumanth.spd.ACTION_SET_VOLUME"
        const val ACTION_VOLUME_UP = "dev.sumanth.spd.ACTION_VOLUME_UP"
        const val ACTION_VOLUME_DOWN = "dev.sumanth.spd.ACTION_VOLUME_DOWN"
        const val ACTION_EQUALIZER = "dev.sumanth.spd.ACTION_EQUALIZER"
        const val ACTION_SET_WIDGET_SLEEP_TIMER = "dev.sumanth.spd.ACTION_SET_WIDGET_SLEEP_TIMER"
        const val ACTION_CANCEL_WIDGET_SLEEP_TIMER = "dev.sumanth.spd.ACTION_CANCEL_WIDGET_SLEEP_TIMER"
        const val EXTRA_SLEEP_DURATION_SECONDS = "extra_sleep_duration_seconds"

        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_ARTIST = "extra_artist"
        const val EXTRA_IS_PLAYING = "extra_is_playing"
        const val EXTRA_CURRENT_TIME = "extra_current_time"
        const val EXTRA_DURATION = "extra_duration"
        const val EXTRA_IS_LOADING = "extra_is_loading"
        const val EXTRA_IS_SHUFFLE = "extra_is_shuffle"
        const val EXTRA_REPEAT_MODE = "extra_repeat_mode"
        const val EXTRA_IS_FAVORITE = "extra_is_favorite"
        const val EXTRA_SONG_INDEX = "extra_song_index"
        const val EXTRA_HANDLED_BY_SERVICE = "extra_handled_by_service"
        const val EXTRA_SPEED = "extra_speed"
        const val EXTRA_VOLUME = "extra_volume"
        const val EXTRA_SONG_POSITION = "extra_song_position"
        const val EXTRA_SONG_TOTAL = "extra_song_total"
        const val EXTRA_SEEK_POSITION = "extra_seek_position"
        const val EXTRA_START_POSITION_MS = "extra_start_position_ms"

        private const val PENDING_PREFS = "player_pending_prefs"
        private const val KEY_PENDING_ACTION = "pending_action"

        fun savePendingAction(context: Context, action: String) {
            context.getSharedPreferences(PENDING_PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_PENDING_ACTION, action).apply()
        }

        fun consumePendingAction(context: Context): String? {
            val prefs = context.getSharedPreferences(PENDING_PREFS, Context.MODE_PRIVATE)
            val action = prefs.getString(KEY_PENDING_ACTION, null)
            if (action != null) prefs.edit().remove(KEY_PENDING_ACTION).apply()
            return action
        }

        fun buildUpdateIntent(
            context: Context,
            title: String,
            artist: String,
            isPlaying: Boolean,
            currentTime: Float,
            duration: Float,
            isLoading: Boolean,
            isShuffle: Boolean,
            repeatMode: Int,
            isFavorite: Boolean,
            speed: Float = 1f,
            volume: Float = 1f,
            songPosition: Int = -1,
            songTotal: Int = 0
        ): Intent {
            return Intent(context, MusicPlayerService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_ARTIST, artist)
                putExtra(EXTRA_IS_PLAYING, isPlaying)
                putExtra(EXTRA_CURRENT_TIME, currentTime)
                putExtra(EXTRA_DURATION, duration)
                putExtra(EXTRA_IS_LOADING, isLoading)
                putExtra(EXTRA_IS_SHUFFLE, isShuffle)
                putExtra(EXTRA_REPEAT_MODE, repeatMode)
                putExtra(EXTRA_IS_FAVORITE, isFavorite)
                putExtra(EXTRA_SPEED, speed)
                putExtra(EXTRA_VOLUME, volume)
                putExtra(EXTRA_SONG_POSITION, songPosition)
                putExtra(EXTRA_SONG_TOTAL, songTotal)
            }
        }
    }

    data class LocalPlaybackSong(
        val title: String,
        val artist: String,
        val filePath: String,
        val duration: Long,
        val index: Int
    )

    private var mediaSession: MediaSessionCompat? = null
    private val localPlaybackList = mutableListOf<LocalPlaybackSong>()
    private var currentLocalIndex = -1
    private var localMediaPlayer: MediaPlayer? = null
    private var isLocalLoading = false
    private var localShuffleMode = false
    private var localRepeatMode = 0 // 0=none, 1=one, 2=all
    private var localProgressJob: Job? = null
    private var widgetAnimationFrame = 0
    private var lastWidgetSongIndex = Int.MIN_VALUE

    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var widgetSleepTimerJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSharedPreferences("player_widget_prefs", Context.MODE_PRIVATE)
            .edit()
            .putBoolean(MusicPlayerWidgetProvider.KEY_SERVICE_CONTROL_STATE_VALID, false)
            .apply()
        createNotificationChannel()
        setupMediaSession()
    }

    override fun onDestroy() {
        widgetSleepTimerJob?.cancel()
        serviceScope.cancel()
        releaseLocalPlayer()
        localPlaybackList.clear()
        mediaSession?.isActive = false
        mediaSession?.release()
        mediaSession = null
        super.onDestroy()
    }

    private fun setupMediaSession() {
        mediaSession = MediaSessionCompat(this, "SPDMusicPlayer").apply {
            setFlags(
                MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS or
                    MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS
            )
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() {
                    handlePlayPause()
                }

                override fun onPause() {
                    handlePlayPause()
                }

                override fun onSkipToNext() {
                    handleNext()
                }

                override fun onSkipToPrevious() {
                    handlePrev()
                }

                override fun onFastForward() {
                    handleSeekForward()
                }

                override fun onRewind() {
                    handleSeekBackward()
                }

                override fun onSeekTo(pos: Long) {
                    handleSeekTo(pos / 1000f)
                }

                override fun onStop() {
                    handleClose()
                }
            })
            isActive = true
        }
    }

    private fun dispatchAction(action: String) {
        savePendingAction(this, action)
        LocalBroadcastManager.getInstance(this).sendBroadcast(
            Intent(action).apply { setPackage(packageName) }
        )
    }

    private fun handlePlaySongIndex(songIndex: Int, startPositionMs: Long = 0L) {
        if (!loadLocalPlaybackList()) return
        if (songIndex !in localPlaybackList.indices) return

        val song = localPlaybackList[songIndex]
        currentLocalIndex = songIndex
        savePendingAction(this, ACTION_PLAY_SONG_INDEX)
        getSharedPreferences(PENDING_PREFS, Context.MODE_PRIVATE)
            .edit().putInt("pending_song_index", songIndex).apply()

        LocalBroadcastManager.getInstance(this).sendBroadcast(
            Intent(ACTION_PLAY_SONG_INDEX).apply {
                setPackage(packageName)
                putExtra(EXTRA_SONG_INDEX, songIndex)
                putExtra(EXTRA_HANDLED_BY_SERVICE, true)
            }
        )

        playLocalSong(song, startPositionMs)
    }

    private fun handlePlayPause(): Boolean {
        localMediaPlayer?.let {
            if (it.isPlaying) {
                it.pause()
                localProgressJob?.cancel()
                saveWidgetPlaybackState(
                    getCurrentSongTitle(),
                    getCurrentSongArtist(),
                    false,
                    false,
                    getCurrentPlaybackPosition(),
                    getCurrentDuration(),
                    refreshWidgetList = false
                )
                updateAppNotification(false, getCurrentPlaybackPosition(), getCurrentDuration(), false, getCurrentSongTitle(), getCurrentSongArtist())
            } else {
                it.start()
                startLocalProgressUpdates()
                saveWidgetPlaybackState(
                    getCurrentSongTitle(),
                    getCurrentSongArtist(),
                    true,
                    false,
                    getCurrentPlaybackPosition(),
                    getCurrentDuration(),
                    refreshWidgetList = false
                )
                updateAppNotification(true, getCurrentPlaybackPosition(), getCurrentDuration(), false, getCurrentSongTitle(), getCurrentSongArtist())
            }
            return true
        }
        return false
    }

    private fun playLocalSong(song: LocalPlaybackSong, startPositionMs: Long = 0L) {
        LocalBroadcastManager.getInstance(this).sendBroadcast(
            Intent(ACTION_STOP_APP_PLAYER).apply { setPackage(packageName) }
        )
        releaseLocalPlayer()
        isLocalLoading = true
        updateAppNotification(false, 0f, 0f, true, song.title, song.artist)
        saveWidgetPlaybackState(song.title, song.artist, false, true, 0f, 0f)

        try {
            localMediaPlayer = MediaPlayer().apply {
                setAudioAttributes(
                    android.media.AudioAttributes.Builder()
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                        .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                        .build()
                )
                setDataSource(song.filePath)
                setOnPreparedListener { player: MediaPlayer ->
                    isLocalLoading = false
                    if (startPositionMs > 0L) {
                        player.seekTo(startPositionMs.coerceIn(0L, player.duration.toLong()).toInt())
                    }
                    player.start()
                    val startSec = (startPositionMs / 1000f).coerceAtLeast(0f)
                    val durationSeconds = (player.duration / 1000f).coerceAtLeast(0f)
                    startLocalProgressUpdates()
                    updateAppNotification(true, startSec, durationSeconds, false, song.title, song.artist)
                    saveWidgetPlaybackState(
                        song.title,
                        song.artist,
                        true,
                        false,
                        startSec,
                        durationSeconds,
                        refreshWidgetList = false
                    )
                    MusicPlayerWidgetProvider.notifySongListChangedAllWidgets(this@MusicPlayerService)
                }
                setOnCompletionListener { player: MediaPlayer ->
                    when {
                        localRepeatMode == 1 -> {
                            player.seekTo(0)
                            player.start()
                            startLocalProgressUpdates()
                        }
                        localShuffleMode && localPlaybackList.size > 1 -> {
                            val nextIndex = localPlaybackList.indices.filter { it != currentLocalIndex }.random()
                            currentLocalIndex = nextIndex
                            playLocalSong(localPlaybackList[nextIndex])
                        }
                        localRepeatMode == 2 -> {
                            handleNext()
                        }
                        currentLocalIndex < localPlaybackList.size - 1 -> {
                            handleNext()
                        }
                        else -> {
                            updateAppNotification(false, getCurrentPlaybackPosition(), getCurrentDuration(), false, song.title, song.artist)
                            saveWidgetPlaybackState(song.title, song.artist, false, false, getCurrentPlaybackPosition(), getCurrentDuration())
                        }
                    }
                }
                setOnErrorListener { mp: MediaPlayer, what: Int, extra: Int ->
                    updateAppNotification(false, 0f, 0f, false, song.title, song.artist)
                    saveWidgetPlaybackState(song.title, song.artist, false, false, 0f, 0f)
                    false
                }
                prepareAsync()
            }
        } catch (e: Exception) {
            updateAppNotification(false, 0f, 0f, false, song.title, song.artist)
            saveWidgetPlaybackState(song.title, song.artist, false, false, 0f, 0f)
        }
    }

    private fun getCurrentSongTitle(): String {
        return localPlaybackList.getOrNull(currentLocalIndex)?.title ?: "Unknown"
    }

    private fun getCurrentSongArtist(): String {
        return localPlaybackList.getOrNull(currentLocalIndex)?.artist ?: ""
    }

    private fun getCurrentPlaybackPosition(): Float {
        return localMediaPlayer?.currentPosition?.div(1000f) ?: 0f
    }

    private fun getCurrentDuration(): Float {
        return localMediaPlayer?.duration?.div(1000f) ?: 0f
    }

    private fun updateServiceNotification(
        isPlaying: Boolean,
        currentTime: Float = getCurrentPlaybackPosition(),
        duration: Float = getCurrentDuration(),
        isLoading: Boolean = false,
        title: String = getCurrentSongTitle(),
        artist: String = getCurrentSongArtist(),
        shuffle: Boolean = localShuffleMode,
        repeatMode: Int = localRepeatMode,
        isFavorite: Boolean = false,
        speed: Float = 1f,
        volume: Float = 1f,
        songPos: Int = currentLocalIndex,
        songTotal: Int = localPlaybackList.size
    ) {
        val notification = buildNotification(
            title,
            artist,
            isPlaying,
            currentTime,
            duration,
            isLoading,
            shuffle,
            repeatMode,
            isFavorite,
            speed,
            volume,
            songPos,
            songTotal
        )
        startForeground(NOTIFICATION_ID, notification)
    }

    private fun updateAppNotification(
        isPlaying: Boolean,
        currentTime: Float = getCurrentPlaybackPosition(),
        duration: Float = getCurrentDuration(),
        isLoading: Boolean = false,
        title: String = getCurrentSongTitle(),
        artist: String = getCurrentSongArtist(),
        shuffle: Boolean = localShuffleMode,
        repeatMode: Int = localRepeatMode,
        isFavorite: Boolean = false,
        speed: Float = 1f,
        volume: Float = 1f,
        songPos: Int = currentLocalIndex,
        songTotal: Int = localPlaybackList.size
    ) {
        sendAppPlaybackUpdate(
            isPlaying = isPlaying,
            currentTime = currentTime,
            duration = duration,
            isLoading = isLoading,
            title = title,
            artist = artist,
            shuffle = shuffle,
            repeatMode = repeatMode,
            isFavorite = isFavorite,
            speed = speed,
            volume = volume,
            songPos = songPos,
            songTotal = songTotal
        )
        updateServiceNotification(isPlaying, currentTime, duration, isLoading, title, artist, shuffle, repeatMode, isFavorite, speed, volume, songPos, songTotal)
    }

    private fun sendAppPlaybackUpdate(
        isPlaying: Boolean,
        currentTime: Float,
        duration: Float,
        isLoading: Boolean,
        title: String,
        artist: String,
        shuffle: Boolean,
        repeatMode: Int,
        isFavorite: Boolean,
        speed: Float,
        volume: Float,
        songPos: Int,
        songTotal: Int
    ) {
        LocalBroadcastManager.getInstance(this).sendBroadcast(
            Intent(ACTION_UPDATE_NOTIFICATION).apply {
                setPackage(packageName)
                putExtra(EXTRA_IS_PLAYING, isPlaying)
                putExtra(EXTRA_CURRENT_TIME, currentTime)
                putExtra(EXTRA_DURATION, duration)
                putExtra(EXTRA_IS_LOADING, isLoading)
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_ARTIST, artist)
                putExtra(EXTRA_IS_SHUFFLE, shuffle)
                putExtra(EXTRA_REPEAT_MODE, repeatMode)
                putExtra(EXTRA_IS_FAVORITE, isFavorite)
                putExtra(EXTRA_SPEED, speed)
                putExtra(EXTRA_VOLUME, volume)
                putExtra(EXTRA_SONG_POSITION, songPos)
                putExtra(EXTRA_SONG_TOTAL, songTotal)
            }
        )
    }

    /**
     * Sends frequent position updates to the in-app player without rebuilding
     * the foreground notification on every tick. The Library seek bar uses
     * these broadcasts for smooth playback progress.
     */
    private fun startLocalProgressUpdates() {
        localProgressJob?.cancel()
        localProgressJob = serviceScope.launch {
            var lastNotificationUpdate = 0L
            var lastWidgetUpdate = 0L
            while (isActive) {
                val player = localMediaPlayer ?: break
                val playing = runCatching { player.isPlaying }.getOrDefault(false)
                val position = runCatching { player.currentPosition / 1000f }.getOrDefault(0f)
                val duration = runCatching { player.duration / 1000f }.getOrDefault(0f)
                val title = getCurrentSongTitle()
                val artist = getCurrentSongArtist()

                sendAppPlaybackUpdate(
                    isPlaying = playing,
                    currentTime = position,
                    duration = duration,
                    isLoading = isLocalLoading,
                    title = title,
                    artist = artist,
                    shuffle = localShuffleMode,
                    repeatMode = localRepeatMode,
                    isFavorite = false,
                    speed = 1f,
                    volume = 1f,
                    songPos = currentLocalIndex,
                    songTotal = localPlaybackList.size
                )

                val now = System.currentTimeMillis()
                if (now - lastNotificationUpdate >= 1000L) {
                    updateServiceNotification(
                        isPlaying = playing,
                        currentTime = position,
                        duration = duration,
                        isLoading = isLocalLoading,
                        title = title,
                        artist = artist,
                        shuffle = localShuffleMode,
                        repeatMode = localRepeatMode,
                        songPos = currentLocalIndex,
                        songTotal = localPlaybackList.size
                    )
                    lastNotificationUpdate = now
                }
                if (now - lastWidgetUpdate >= 250L) {
                    widgetAnimationFrame = (widgetAnimationFrame + 1) % 4
                    saveWidgetPlaybackState(
                        title,
                        artist,
                        playing,
                        isLocalLoading,
                        position,
                        duration,
                        animationFrame = widgetAnimationFrame,
                        refreshWidgetList = false
                    )
                    lastWidgetUpdate = now
                }

                if (!playing) break
                delay(250L)
            }
        }
    }

    private fun saveWidgetPlaybackState(
        title: String,
        artist: String,
        isPlaying: Boolean,
        isLoading: Boolean,
        currentTime: Float,
        duration: Float,
        shuffle: Boolean = localShuffleMode,
        repeatMode: Int = localRepeatMode,
        animationFrame: Int = widgetAnimationFrame,
        refreshWidgetList: Boolean = true
    ) {
        val prefs = getSharedPreferences("player_widget_prefs", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("title", title)
            .putString("artist", artist)
            .putFloat("current_time", currentTime)
            .putFloat("duration", duration)
            .putBoolean("is_playing", isPlaying)
            .putBoolean("is_loading", isLoading)
            .putBoolean("is_shuffle", shuffle)
            .putInt("repeat_mode", repeatMode)
            .putBoolean(MusicPlayerWidgetProvider.KEY_SERVICE_CONTROL_STATE_VALID, true)
            .putBoolean(MusicPlayerWidgetProvider.KEY_SERVICE_IS_SHUFFLE, shuffle)
            .putInt(MusicPlayerWidgetProvider.KEY_SERVICE_REPEAT_MODE, repeatMode)
            .putInt("animation_frame", animationFrame)
            .putInt("current_playing_index", currentLocalIndex)
            .apply()
        val songChanged = currentLocalIndex != lastWidgetSongIndex
        if (songChanged) {
            WidgetSongListFactory.saveCurrentIndex(this, currentLocalIndex)
            lastWidgetSongIndex = currentLocalIndex
        }
        if (refreshWidgetList && songChanged) {
            MusicPlayerWidgetProvider.notifySongListChangedAllWidgets(this)
        }
        MusicPlayerWidgetProvider.updatePlaybackStateAllWidgets(this)
    }

    private fun loadLocalPlaybackList(): Boolean {
        localPlaybackList.clear()
        val prefs = getSharedPreferences(WidgetSongListFactory.PREFS_NAME, Context.MODE_PRIVATE)
        val jsonStr = prefs.getString(WidgetSongListFactory.KEY_SONGS_JSON, null) ?: return false
        return try {
            val arr = JSONArray(jsonStr)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val filePath = obj.optString("filePath", "")
                if (filePath.isBlank()) continue
                localPlaybackList.add(
                    LocalPlaybackSong(
                        title = obj.optString("title", "Unknown"),
                        artist = obj.optString("artist", ""),
                        filePath = filePath,
                        duration = obj.optLong("duration", 0L),
                        index = i
                    )
                )
            }
            localPlaybackList.isNotEmpty()
        } catch (e: Exception) {
            false
        }
    }

    private fun releaseLocalPlayer() {
        localProgressJob?.cancel()
        localProgressJob = null
        localMediaPlayer?.reset()
        localMediaPlayer?.release()
        localMediaPlayer = null
        getSharedPreferences("player_widget_prefs", Context.MODE_PRIVATE)
            .edit()
            .putBoolean(MusicPlayerWidgetProvider.KEY_SERVICE_CONTROL_STATE_VALID, false)
            .apply()
    }

    private fun handleNext(): Boolean {
        if (localPlaybackList.isEmpty() || currentLocalIndex < 0) return false
        val nextIndex = when {
            localShuffleMode && localPlaybackList.size > 1 -> {
                localPlaybackList.indices.filter { it != currentLocalIndex }.random()
            }
            currentLocalIndex < localPlaybackList.size - 1 -> currentLocalIndex + 1
            localRepeatMode == 2 -> 0
            else -> return false
        }
        currentLocalIndex = nextIndex
        val nextSong = localPlaybackList[nextIndex]
        playLocalSong(nextSong)
        return true
    }

    private fun handlePrev(): Boolean {
        if (localPlaybackList.isEmpty() || currentLocalIndex < 0) return false
        val prevIndex = when {
            localShuffleMode && localPlaybackList.size > 1 -> {
                localPlaybackList.indices.filter { it != currentLocalIndex }.random()
            }
            currentLocalIndex > 0 -> currentLocalIndex - 1
            localRepeatMode == 2 -> localPlaybackList.size - 1
            else -> return false
        }
        currentLocalIndex = prevIndex
        val prevSong = localPlaybackList[prevIndex]
        playLocalSong(prevSong)
        return true
    }

    private fun handleSeekForward(): Boolean {
        localMediaPlayer?.let {
            val newPos = (it.currentPosition + 10000).coerceAtMost(it.duration)
            it.seekTo(newPos)
            updateAppNotification(it.isPlaying, newPos / 1000f, it.duration / 1000f, false, getCurrentSongTitle(), getCurrentSongArtist())
            saveWidgetPlaybackState(
                getCurrentSongTitle(),
                getCurrentSongArtist(),
                it.isPlaying,
                false,
                newPos / 1000f,
                it.duration / 1000f,
                refreshWidgetList = false
            )
            return true
        }
        return false
    }

    private fun handleSeekBackward(): Boolean {
        localMediaPlayer?.let {
            val newPos = (it.currentPosition - 10000).coerceAtLeast(0)
            it.seekTo(newPos)
            updateAppNotification(it.isPlaying, newPos / 1000f, it.duration / 1000f, false, getCurrentSongTitle(), getCurrentSongArtist())
            saveWidgetPlaybackState(
                getCurrentSongTitle(),
                getCurrentSongArtist(),
                it.isPlaying,
                false,
                newPos / 1000f,
                it.duration / 1000f,
                refreshWidgetList = false
            )
            return true
        }
        return false
    }

    private fun handleSeekTo(positionSeconds: Float): Boolean {
        localMediaPlayer?.let {
            val newPos = (positionSeconds * 1000).toInt().coerceIn(0, it.duration)
            it.seekTo(newPos)
            updateAppNotification(it.isPlaying, newPos / 1000f, it.duration / 1000f, false, getCurrentSongTitle(), getCurrentSongArtist())
            saveWidgetPlaybackState(
                getCurrentSongTitle(),
                getCurrentSongArtist(),
                it.isPlaying,
                false,
                newPos / 1000f,
                it.duration / 1000f,
                refreshWidgetList = false
            )
            return true
        }
        return false
    }

    private fun handleClose() {
        val hadLocalPlayer = localMediaPlayer != null
        releaseLocalPlayer()
        localPlaybackList.clear()
        currentLocalIndex = -1
        isLocalLoading = false

        // If we had our own local player, clear the widget state
        if (hadLocalPlayer) {
            val prefs = getSharedPreferences("player_widget_prefs", Context.MODE_PRIVATE)
            prefs.edit()
                .putString("title", "No song selected")
                .putString("artist", "")
                .putBoolean("is_playing", false)
                .putBoolean("is_loading", false)
                .putFloat("current_time", 0f)
                .putFloat("duration", 0f)
                .putInt("current_playing_index", -1)
                .apply()
            MusicPlayerWidgetProvider.updateAllWidgets(this)
        }

        // Always tell the ViewModel to stop its player too
        LocalBroadcastManager.getInstance(this).sendBroadcast(
            Intent(ACTION_CLOSE).apply { setPackage(packageName) }
        )

        // Stop the foreground service and remove the notification
        mediaSession?.isActive = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    private fun handleShuffle(): Boolean {
        if (localPlaybackList.isEmpty() || currentLocalIndex < 0) return false
        localShuffleMode = !localShuffleMode
        val playing = localMediaPlayer?.isPlaying ?: false
        saveWidgetPlaybackState(
            getCurrentSongTitle(),
            getCurrentSongArtist(),
            playing,
            false,
            getCurrentPlaybackPosition(),
            getCurrentDuration(),
            localShuffleMode,
            localRepeatMode,
            refreshWidgetList = false
        )
        updateAppNotification(playing, getCurrentPlaybackPosition(), getCurrentDuration(), false, getCurrentSongTitle(), getCurrentSongArtist(), localShuffleMode, localRepeatMode)
        return true
    }

    private fun handleRepeat(): Boolean {
        if (localPlaybackList.isEmpty() || currentLocalIndex < 0) return false
        localRepeatMode = (localRepeatMode + 1) % 3
        val playing = localMediaPlayer?.isPlaying ?: false
        saveWidgetPlaybackState(
            getCurrentSongTitle(),
            getCurrentSongArtist(),
            playing,
            false,
            getCurrentPlaybackPosition(),
            getCurrentDuration(),
            localShuffleMode,
            localRepeatMode,
            refreshWidgetList = false
        )
        updateAppNotification(playing, getCurrentPlaybackPosition(), getCurrentDuration(), false, getCurrentSongTitle(), getCurrentSongArtist(), localShuffleMode, localRepeatMode)
        return true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY_PAUSE -> {
                val action = intent.action ?: return START_STICKY
                if (!handlePlayPause()) {
                    dispatchAction(action)
                }
            }
            ACTION_NEXT -> {
                if (!handleNext()) {
                    dispatchAction(ACTION_NEXT)
                }
            }
            ACTION_PREV -> {
                if (!handlePrev()) {
                    dispatchAction(ACTION_PREV)
                }
            }
            ACTION_SEEK_FORWARD -> {
                if (!handleSeekForward()) {
                    dispatchAction(ACTION_SEEK_FORWARD)
                }
            }
            ACTION_SEEK_BACKWARD -> {
                if (!handleSeekBackward()) {
                    dispatchAction(ACTION_SEEK_BACKWARD)
                }
            }
            ACTION_SEEK_TO -> {
                val seekPosition = intent?.getFloatExtra(EXTRA_SEEK_POSITION, -1f) ?: -1f
                if (seekPosition >= 0f) {
                    if (!handleSeekTo(seekPosition)) {
                        dispatchAction(ACTION_SEEK_TO)
                    }
                }
            }
            ACTION_STOP_LOCAL_PLAYER -> {
                // App library is taking over — release our local player immediately
                // so notification buttons dispatch to the ViewModel instead of being
                // handled internally. Do NOT dispatch ACTION_CLOSE or stop the service.
                releaseLocalPlayer()
                localPlaybackList.clear()
                currentLocalIndex = -1
                isLocalLoading = false
                // Android 8+ requires startForeground() within 5s of startForegroundService().
                // Call it now with a loading placeholder; ACTION_UPDATE replaces it shortly.
                val placeholder = buildNotification(
                    "Loading...", "", false, 0f, 0f,
                    isLoading = true, isShuffle = false, repeatMode = 0, isFavorite = false
                )
                startForeground(NOTIFICATION_ID, placeholder)
            }
            ACTION_CLOSE -> {
                handleClose()
            }
            ACTION_SHUFFLE -> {
                if (!handleShuffle()) {
                    dispatchAction(ACTION_SHUFFLE)
                }
            }
            ACTION_REPEAT -> {
                if (!handleRepeat()) {
                    dispatchAction(ACTION_REPEAT)
                }
            }
            ACTION_SPEED_CHANGE -> {
                val speed = intent.getFloatExtra(EXTRA_SPEED, 1f)
                if (localMediaPlayer != null) {
                    try {
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                            localMediaPlayer?.playbackParams =
                                (localMediaPlayer?.playbackParams ?: android.media.PlaybackParams())
                                    .setSpeed(speed)
                        }
                    } catch (_: Exception) {}
                } else {
                    dispatchAction(ACTION_SPEED_CHANGE)
                }
            }
            ACTION_SET_VOLUME -> {
                val volume = intent.getFloatExtra(EXTRA_VOLUME, 1f).coerceIn(0f, 1f)
                if (localMediaPlayer != null) {
                    try {
                        localMediaPlayer?.setVolume(volume, volume)
                    } catch (_: Exception) {}
                } else {
                    dispatchAction(ACTION_SET_VOLUME)
                }
            }
            ACTION_TOGGLE_FAVORITE,
            ACTION_VOLUME_UP,
            ACTION_VOLUME_DOWN,
            ACTION_EQUALIZER -> {
                val action = intent.action ?: return START_STICKY
                dispatchAction(action)
            }
            ACTION_PLAY_SONG_INDEX -> {
                val songIndex = intent.getIntExtra(EXTRA_SONG_INDEX, -1)
                val startPositionMs = intent.getLongExtra(EXTRA_START_POSITION_MS, 0L)
                if (songIndex >= 0) {
                    handlePlaySongIndex(songIndex, startPositionMs)
                }
            }
            ACTION_UPDATE -> handleUpdate(intent)
            ACTION_SET_WIDGET_SLEEP_TIMER -> {
                val seconds = intent.getLongExtra(EXTRA_SLEEP_DURATION_SECONDS, 0L)
                if (seconds > 0L) startWidgetSleepTimer(seconds)
            }
            ACTION_CANCEL_WIDGET_SLEEP_TIMER -> cancelWidgetSleepTimer()
        }
        return START_STICKY
    }

    private fun startWidgetSleepTimer(seconds: Long) {
        widgetSleepTimerJob?.cancel()
        val endTime = System.currentTimeMillis() + (seconds * 1000L)
        getSharedPreferences("player_widget_prefs", Context.MODE_PRIVATE)
            .edit().putLong("widget_sleep_end_time", endTime).apply()
        MusicPlayerWidgetProvider.updatePlaybackStateAllWidgets(this)

        widgetSleepTimerJob = serviceScope.launch {
            while (true) {
                delay(1000L)
                val remaining = ((endTime - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
                getSharedPreferences("player_widget_prefs", Context.MODE_PRIVATE)
                    .edit().putLong("widget_sleep_end_time", if (remaining > 0L) endTime else 0L).apply()
                MusicPlayerWidgetProvider.updatePlaybackStateAllWidgets(this@MusicPlayerService)
                if (remaining <= 0L) {
                    localMediaPlayer?.let { player ->
                        if (player.isPlaying) {
                            player.pause()
                            updateAppNotification(false, getCurrentPlaybackPosition(), getCurrentDuration())
                            saveWidgetPlaybackState(getCurrentSongTitle(), getCurrentSongArtist(), false, false, getCurrentPlaybackPosition(), getCurrentDuration())
                        }
                    }
                    widgetSleepTimerJob = null
                    break
                }
            }
        }
    }

    private fun cancelWidgetSleepTimer() {
        widgetSleepTimerJob?.cancel()
        widgetSleepTimerJob = null
        getSharedPreferences("player_widget_prefs", Context.MODE_PRIVATE)
            .edit().putLong("widget_sleep_end_time", 0L).apply()
        MusicPlayerWidgetProvider.updatePlaybackStateAllWidgets(this)
    }

    private fun handleUpdate(intent: Intent) {
        val title = intent.getStringExtra(EXTRA_TITLE) ?: "Unknown"
        val artist = intent.getStringExtra(EXTRA_ARTIST) ?: ""
        val isPlaying = intent.getBooleanExtra(EXTRA_IS_PLAYING, false)
        val currentTime = intent.getFloatExtra(EXTRA_CURRENT_TIME, 0f)
        val duration = intent.getFloatExtra(EXTRA_DURATION, 0f)
        val isLoading = intent.getBooleanExtra(EXTRA_IS_LOADING, false)
        val isShuffle = intent.getBooleanExtra(EXTRA_IS_SHUFFLE, false)
        val repeatMode = intent.getIntExtra(EXTRA_REPEAT_MODE, 0)
        val isFavorite = intent.getBooleanExtra(EXTRA_IS_FAVORITE, false)
        val speed = intent.getFloatExtra(EXTRA_SPEED, 1f)
        val volume = intent.getFloatExtra(EXTRA_VOLUME, 1f)
        val songPos = intent.getIntExtra(EXTRA_SONG_POSITION, -1)
        val songTotal = intent.getIntExtra(EXTRA_SONG_TOTAL, 0)

        updateMediaSession(title, artist, isPlaying, currentTime, duration)

        val notification = buildNotification(
            title, artist, isPlaying, currentTime, duration,
            isLoading, isShuffle, repeatMode, isFavorite,
            speed, volume, songPos, songTotal
        )
        startForeground(NOTIFICATION_ID, notification)
    }

    private fun updateMediaSession(
        title: String,
        artist: String,
        isPlaying: Boolean,
        currentTime: Float,
        duration: Float
    ) {
        val session = mediaSession ?: return
        session.setMetadata(
            MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, artist)
                .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, (duration * 1000).toLong())
                .build()
        )
        session.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setState(
                    if (isPlaying) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED,
                    (currentTime * 1000).toLong(),
                    if (isPlaying) 1f else 0f
                )
                .setActions(
                    PlaybackStateCompat.ACTION_PLAY or
                        PlaybackStateCompat.ACTION_PAUSE or
                        PlaybackStateCompat.ACTION_PLAY_PAUSE or
                        PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                        PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
                        PlaybackStateCompat.ACTION_SEEK_TO or
                        PlaybackStateCompat.ACTION_FAST_FORWARD or
                        PlaybackStateCompat.ACTION_REWIND or
                        PlaybackStateCompat.ACTION_STOP
                )
                .build()
        )
    }

    private fun launchApp() {
        try {
            val i = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                    Intent.FLAG_ACTIVITY_NEW_TASK
            }
            startActivity(i)
        } catch (_: Exception) {}
    }

    private fun buildNotification(
        title: String,
        artist: String,
        isPlaying: Boolean,
        currentTime: Float,
        duration: Float,
        isLoading: Boolean,
        isShuffle: Boolean,
        repeatMode: Int,
        isFavorite: Boolean,
        speed: Float = 1f,
        volume: Float = 1f,
        songPos: Int = -1,
        songTotal: Int = 0
    ): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val prevIntent = buildServicePendingIntent(ACTION_PREV, 1)
        val playPauseIntent = buildServicePendingIntent(ACTION_PLAY_PAUSE, 2)
        val nextIntent = buildServicePendingIntent(ACTION_NEXT, 3)
        val closeIntent = buildServicePendingIntent(ACTION_CLOSE, 4)
        val shuffleIntent = buildServicePendingIntent(ACTION_SHUFFLE, 5)
        val repeatIntent = buildServicePendingIntent(ACTION_REPEAT, 6)
        val favoriteIntent = buildServicePendingIntent(ACTION_TOGGLE_FAVORITE, 7)
        val seekBackIntent = buildServicePendingIntent(ACTION_SEEK_BACKWARD, 8)
        val seekFwdIntent = buildServicePendingIntent(ACTION_SEEK_FORWARD, 9)
        val speedIntent = buildServicePendingIntent(ACTION_SPEED_CHANGE, 10)
        val volUpIntent = buildServicePendingIntent(ACTION_VOLUME_UP, 11)
        val volDownIntent = buildServicePendingIntent(ACTION_VOLUME_DOWN, 12)
        val eqIntent = buildServicePendingIntent(ACTION_EQUALIZER, 13)

        val progressPct = if (duration > 0f) ((currentTime.coerceIn(0f, duration) / duration) * 100).toInt() else 0
        val volumePct = (volume.coerceIn(0f, 1f) * 100).toInt()
        val speedLabel = when {
            speed <= 0.76f -> "0.75×"
            speed <= 1.01f -> "1×"
            speed <= 1.26f -> "1.25×"
            speed <= 1.51f -> "1.5×"
            else -> "2×"
        }
        val queueLabel = if (songPos >= 0 && songTotal > 0) "${songPos + 1} / $songTotal" else ""

        val largeIcon = try {
            BitmapFactory.decodeResource(resources, R.drawable.spd_icon)
        } catch (_: Exception) { null }

        val sessionToken = mediaSession?.sessionToken
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_music_note_widget)
            .setContentTitle(if (isLoading) "Loading..." else title)
            .setContentText(artist.ifBlank { "Unknown Artist" })
            .setSubText(if (isPlaying) "▶ Playing" else "⏸ Paused")
            .apply { if (largeIcon != null) setLargeIcon(largeIcon) }
            .setContentIntent(openAppIntent)
            .setDeleteIntent(closeIntent)
            .setOngoing(isPlaying)
            .setShowWhen(false)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setProgress(100, progressPct, false)
            .addAction(R.drawable.ic_fast_rewind_widget, "Rewind", seekBackIntent)
            .addAction(R.drawable.ic_skip_prev_widget, "Previous", prevIntent)
            .addAction(
                if (isPlaying) R.drawable.ic_pause_widget else R.drawable.ic_play_widget,
                if (isPlaying) "Pause" else "Play",
                playPauseIntent
            )
            .addAction(R.drawable.ic_skip_next_widget, "Next", nextIntent)
            .addAction(R.drawable.ic_fast_forward_widget, "Forward", seekFwdIntent)
            .addAction(
                if (isShuffle) R.drawable.ic_shuffle_widget else R.drawable.ic_shuffle_widget,
                "Shuffle",
                shuffleIntent
            )
            .addAction(
                when (repeatMode) {
                    1 -> R.drawable.ic_repeat_one_widget
                    2 -> R.drawable.ic_repeat_widget
                    else -> R.drawable.ic_repeat_widget
                },
                "Repeat",
                repeatIntent
            )

        if (sessionToken != null) {
            builder.setStyle(
                MediaStyle()
                    .setMediaSession(sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
                    .setShowCancelButton(true)
                    .setCancelButtonIntent(closeIntent)
            )
        }

        return builder.build()
    }

    private fun buildServicePendingIntent(action: String, requestCode: Int): PendingIntent {
        return PendingIntent.getService(
            this, requestCode,
            Intent(this, MusicPlayerService::class.java).apply { this.action = action },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "SPD Music Player",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "SPD Music Player Controls"
                setShowBadge(false)
                lightColor = Color.parseColor("#1DB954")
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }
}

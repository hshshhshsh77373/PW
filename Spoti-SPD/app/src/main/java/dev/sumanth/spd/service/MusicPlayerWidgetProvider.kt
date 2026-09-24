package dev.sumanth.spd.service

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.RemoteViews
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import dev.sumanth.spd.MainActivity
import dev.sumanth.spd.R
import dev.sumanth.spd.SleepTimerDialogActivity
import dev.sumanth.spd.SongPickerDialogActivity
import dev.sumanth.spd.service.MusicPlayerService
import dev.sumanth.spd.service.LibraryRefreshWorker
import dev.sumanth.spd.utils.SharedPref

class MusicPlayerWidgetProvider : AppWidgetProvider() {

    companion object {
        private const val PREFS_NAME = "player_widget_prefs"
        private const val KEY_TITLE = "title"
        private const val KEY_ARTIST = "artist"
        private const val KEY_CURRENT_TIME = "current_time"
        private const val KEY_DURATION = "duration"
        private const val KEY_IS_PLAYING = "is_playing"
        private const val KEY_IS_LOADING = "is_loading"
        private const val KEY_IS_SHUFFLE = "is_shuffle"
        private const val KEY_REPEAT_MODE = "repeat_mode"
        const val KEY_SERVICE_CONTROL_STATE_VALID = "widget_service_control_state_valid"
        const val KEY_SERVICE_IS_SHUFFLE = "widget_service_is_shuffle"
        const val KEY_SERVICE_REPEAT_MODE = "widget_service_repeat_mode"
        private const val KEY_IS_FAVORITE = "is_favorite"
        private const val KEY_SCAN_MODE = "scan_mode"  // true = whole storage, false = selected locations
        private const val KEY_LIST_REFRESHING = "widget_list_refreshing"
        const val KEY_SCROLL_TO_ACTIVE_ON_REFRESH = "widget_scroll_to_active_on_refresh"
        
        private const val REQUEST_CODE_SONG_CLICK = 999
        private const val KEY_WIDGET_SLEEP_END_TIME = "widget_sleep_end_time"

        const val ACTION_REFRESH_LIBRARY = "dev.sumanth.spd.ACTION_REFRESH_LIBRARY"
        const val ACTION_OPEN_LIBRARY = "dev.sumanth.spd.ACTION_OPEN_LIBRARY"
        const val ACTION_PICK_SONG = "dev.sumanth.spd.ACTION_PICK_SONG"
        const val ACTION_TOGGLE_SCAN_MODE = "dev.sumanth.spd.ACTION_TOGGLE_SCAN_MODE"
        const val EXTRA_REFRESH_LIBRARY = "extra_refresh_library"

        fun updateAllWidgets(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val thisWidget = ComponentName(context, MusicPlayerWidgetProvider::class.java)
            val ids = manager.getAppWidgetIds(thisWidget)
            if (ids.isEmpty()) return
            ids.forEach { appWidgetId ->
                updateAppWidget(context, manager, appWidgetId)
                // Notify that the list data has changed so RemoteViewsService refreshes.
                manager.notifyAppWidgetViewDataChanged(appWidgetId, R.id.widget_song_list)
            }
        }

        /**
         * Applies only rapidly changing controls to an already inflated widget.
         * This deliberately does not touch the RemoteViews adapter, so playback
         * ticks do not reload the whole song list and its album art.
         */
        fun updatePlaybackStateAllWidgets(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val thisWidget = ComponentName(context, MusicPlayerWidgetProvider::class.java)
            val ids = manager.getAppWidgetIds(thisWidget)
            if (ids.isEmpty()) return

            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            ids.forEach { appWidgetId ->
                val partialViews = RemoteViews(context.packageName, R.layout.widget_music_player)
                applyPlaybackState(partialViews, prefs)
                manager.partiallyUpdateAppWidget(appWidgetId, partialViews)
            }
        }

        fun updateAppWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int,
            scrollToActive: Boolean = false
        ) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val title = prefs.getString(KEY_TITLE, "No song selected") ?: "No song selected"
            val artist = prefs.getString(KEY_ARTIST, "") ?: ""
            val currentTime = prefs.getFloat(KEY_CURRENT_TIME, 0f)
            val duration = prefs.getFloat(KEY_DURATION, 0f)
            val isPlaying = prefs.getBoolean(KEY_IS_PLAYING, false)
            val isLoading = prefs.getBoolean(KEY_IS_LOADING, false)
            val isShuffle = widgetShuffle(prefs)
            val repeatMode = widgetRepeatMode(prefs)
            val isFavorite = prefs.getBoolean(KEY_IS_FAVORITE, false)
            val scanMode = SharedPref(context).getScanWholeStorage()

            val songListPrefs = context.getSharedPreferences(WidgetSongListFactory.PREFS_NAME, Context.MODE_PRIVATE)
            val songsJson = songListPrefs.getString(WidgetSongListFactory.KEY_SONGS_JSON, null)
            val songCount = if (!songsJson.isNullOrBlank()) {
                try { org.json.JSONArray(songsJson).length() } catch (_: Exception) { 0 }
            } else 0

            val progress = if (duration > 0f) {
                ((currentTime.coerceIn(0f, duration) / duration) * 100).toInt()
            } else {
                0
            }

            val remoteViews = RemoteViews(context.packageName, R.layout.widget_music_player).apply {
                setTextViewText(R.id.widget_title, title)
                setTextViewText(R.id.widget_artist, artist)
                setProgressBar(R.id.widget_progress, 100, progress, false)
                setImageViewResource(
                    R.id.widget_play_pause,
                    if (isPlaying) R.drawable.ic_pause_widget else R.drawable.ic_play_widget
                )
                setImageViewResource(
                    R.id.widget_shuffle,
                    if (isShuffle) R.drawable.ic_shuffle_active_widget else R.drawable.ic_shuffle_widget
                )
                setImageViewResource(
                    R.id.widget_repeat,
                    when (repeatMode) {
                        1 -> R.drawable.ic_repeat_one_active_widget
                        2 -> R.drawable.ic_repeat_active_widget
                        else -> R.drawable.ic_repeat_widget
                    }
                )
                setImageViewResource(R.id.widget_prev, R.drawable.ic_skip_prev_widget)
                setImageViewResource(R.id.widget_next, R.drawable.ic_skip_next_widget)
                setImageViewResource(R.id.widget_refresh, R.drawable.ic_sync_widget)
                setImageViewResource(
                    R.id.widget_scan_toggle,
                    if (scanMode) R.drawable.ic_folder_outline_active_widget else R.drawable.ic_folder_outline_widget
                )
                setImageViewResource(R.id.widget_sort_btn, R.drawable.ic_sort_widget)
                setImageViewResource(
                    R.id.widget_sleep_timer_btn,
                    if (sleepActive(prefs)) R.drawable.ic_sleep_active_widget else R.drawable.ic_sleep_widget
                )
                setImageViewResource(
                    R.id.widget_favorite,
                    if (isFavorite) R.drawable.ic_favorite_widget else R.drawable.ic_favorite_border_widget
                )
                val statusText = when {
                    isLoading || prefs.getBoolean(KEY_LIST_REFRESHING, false) -> "Loading..."
                    songCount > 0 -> "${if (scanMode) "Whole" else "Selected"} : $songCount songs"
                    else -> if (scanMode) "Whole : 0 songs" else "Selected : 0 songs"
                }
                setTextViewText(R.id.widget_status, statusText)
                val sleepEndTime = prefs.getLong(KEY_WIDGET_SLEEP_END_TIME, 0L)
                val sleepRemaining = ((sleepEndTime - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
                val sleepActive = sleepEndTime > 0L && sleepRemaining > 0L
                if (sleepActive) {
                    val h = sleepRemaining / 3600
                    val m = (sleepRemaining % 3600) / 60
                    val s = sleepRemaining % 60
                    val countdownText = if (h > 0) "⏱ %02d:%02d:%02d".format(h, m, s) else "⏱ %02d:%02d".format(m, s)
                    setTextViewText(R.id.widget_sleep_timer_countdown, countdownText)
                    setViewVisibility(R.id.widget_sleep_timer_countdown, android.view.View.VISIBLE)
                } else {
                    setViewVisibility(R.id.widget_sleep_timer_countdown, android.view.View.GONE)
                }
                setOnClickPendingIntent(R.id.widget_sleep_timer_countdown, buildSleepTimerDialogIntent(context))
                setOnClickPendingIntent(R.id.widget_sleep_timer_btn, buildSleepTimerDialogIntent(context))
                setOnClickPendingIntent(R.id.widget_sort_btn, buildSortDialogIntent(context))
                setOnClickPendingIntent(R.id.widget_scan_toggle, buildScanToggleIntent(context))
                setOnClickPendingIntent(R.id.widget_shuffle, buildControlIntent(context, MusicPlayerService.ACTION_SHUFFLE))
                setOnClickPendingIntent(R.id.widget_prev, buildControlIntent(context, MusicPlayerService.ACTION_PREV))
                setOnClickPendingIntent(R.id.widget_play_pause, buildControlIntent(context, MusicPlayerService.ACTION_PLAY_PAUSE))
                setOnClickPendingIntent(R.id.widget_next, buildControlIntent(context, MusicPlayerService.ACTION_NEXT))
                setOnClickPendingIntent(R.id.widget_repeat, buildControlIntent(context, MusicPlayerService.ACTION_REPEAT))
                setOnClickPendingIntent(R.id.widget_favorite, buildControlIntent(context, MusicPlayerService.ACTION_TOGGLE_FAVORITE))
                setOnClickPendingIntent(R.id.widget_change_song, buildPickSongIntent(context))
                setOnClickPendingIntent(R.id.widget_refresh, buildRefreshIntent(context))
                setOnClickPendingIntent(R.id.widget_progress, buildOpenLibraryIntent(context, false))
                setOnClickPendingIntent(R.id.widget_root, buildOpenLibraryIntent(context, false))
                
                // Set up remote adapter for song list
                val intent = Intent(context, WidgetSongListService::class.java)
                setRemoteAdapter(R.id.widget_song_list, intent)
                
                // Set up pending intent template for song list item clicks
                val songClickIntent = Intent(context, MusicPlayerService::class.java).apply {
                    action = MusicPlayerService.ACTION_PLAY_SONG_INDEX
                    flags = PendingIntent.FLAG_UPDATE_CURRENT
                }
                val songClickTemplate = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    PendingIntent.getForegroundService(
                        context,
                        REQUEST_CODE_SONG_CLICK,
                        songClickIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                    )
                } else {
                    PendingIntent.getService(
                        context,
                        REQUEST_CODE_SONG_CLICK,
                        songClickIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                    )
                }
                setPendingIntentTemplate(R.id.widget_song_list, songClickTemplate)
            }
            applyPlaybackState(remoteViews, prefs)
            if (scrollToActive && prefs.getBoolean(KEY_IS_PLAYING, false)) {
                applyListScrollPosition(remoteViews, WidgetSongListFactory.getCurrentSortedPosition(context))
            }
            appWidgetManager.updateAppWidget(appWidgetId, remoteViews)
        }

        fun updateLibraryStatusAllWidgets(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val thisWidget = ComponentName(context, MusicPlayerWidgetProvider::class.java)
            val ids = manager.getAppWidgetIds(thisWidget)
            if (ids.isEmpty()) return

            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val scanMode = SharedPref(context).getScanWholeStorage()
            val loading = prefs.getBoolean(KEY_IS_LOADING, false) ||
                prefs.getBoolean(KEY_LIST_REFRESHING, false)
            val songCount = getSongCount(context)
            val statusText = when {
                loading -> "Loading..."
                songCount > 0 -> "${if (scanMode) "Whole" else "Selected"} : $songCount songs"
                else -> "${if (scanMode) "Whole" else "Selected"} : 0 songs"
            }

            ids.forEach { appWidgetId ->
                val partialViews = RemoteViews(context.packageName, R.layout.widget_music_player)
                partialViews.setTextViewText(R.id.widget_status, statusText)
                partialViews.setImageViewResource(
                    R.id.widget_scan_toggle,
                    if (scanMode) R.drawable.ic_folder_outline_active_widget
                    else R.drawable.ic_folder_outline_widget
                )
                manager.partiallyUpdateAppWidget(appWidgetId, partialViews)
            }
        }

        fun notifySongListChangedAllWidgets(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val thisWidget = ComponentName(context, MusicPlayerWidgetProvider::class.java)
            val ids = manager.getAppWidgetIds(thisWidget)
            if (ids.isEmpty()) return

            ids.forEach { appWidgetId ->
                manager.notifyAppWidgetViewDataChanged(appWidgetId, R.id.widget_song_list)
            }
        }

        fun scheduleActiveSongScrollAllWidgets(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val widget = ComponentName(context, MusicPlayerWidgetProvider::class.java)
            manager.getAppWidgetIds(widget).forEach { appWidgetId ->
                scheduleActiveSongScroll(context, appWidgetId)
            }
        }

        private fun scheduleActiveSongScroll(context: Context, appWidgetId: Int) {
            Handler(Looper.getMainLooper()).postDelayed({
                val manager = AppWidgetManager.getInstance(context)
                val widget = ComponentName(context, MusicPlayerWidgetProvider::class.java)
                if (appWidgetId !in manager.getAppWidgetIds(widget)) {
                    return@postDelayed
                }

                val position = WidgetSongListFactory.getCurrentSortedPosition(context)
                if (position < 0) return@postDelayed

                val partialViews = RemoteViews(context.packageName, R.layout.widget_music_player)
                applyListScrollPosition(partialViews, position)
                manager.partiallyUpdateAppWidget(appWidgetId, partialViews)
            }, 500L)
        }

        private fun getSongCount(context: Context): Int {
            val songsJson = context
                .getSharedPreferences(WidgetSongListFactory.PREFS_NAME, Context.MODE_PRIVATE)
                .getString(WidgetSongListFactory.KEY_SONGS_JSON, null)
            return if (!songsJson.isNullOrBlank()) {
                try {
                    org.json.JSONArray(songsJson).length()
                } catch (_: Exception) {
                    0
                }
            } else {
                0
            }
        }

        private fun applyListScrollPosition(remoteViews: RemoteViews, position: Int) {
            if (position < 0) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                remoteViews.setScrollPosition(R.id.widget_song_list, position)
            } else {
                remoteViews.setInt(R.id.widget_song_list, "setSelection", position)
            }
        }

        private fun widgetShuffle(prefs: android.content.SharedPreferences): Boolean {
            return if (prefs.getBoolean(KEY_SERVICE_CONTROL_STATE_VALID, false)) {
                prefs.getBoolean(KEY_SERVICE_IS_SHUFFLE, false)
            } else {
                prefs.getBoolean(KEY_IS_SHUFFLE, false)
            }
        }

        private fun widgetRepeatMode(prefs: android.content.SharedPreferences): Int {
            return if (prefs.getBoolean(KEY_SERVICE_CONTROL_STATE_VALID, false)) {
                prefs.getInt(KEY_SERVICE_REPEAT_MODE, 0)
            } else {
                prefs.getInt(KEY_REPEAT_MODE, 0)
            }
        }

        private fun applyPlaybackState(
            remoteViews: RemoteViews,
            prefs: android.content.SharedPreferences
        ) {
            val currentTime = prefs.getFloat(KEY_CURRENT_TIME, 0f)
            val duration = prefs.getFloat(KEY_DURATION, 0f)
            val isPlaying = prefs.getBoolean(KEY_IS_PLAYING, false)
            val isShuffle = widgetShuffle(prefs)
            val repeatMode = widgetRepeatMode(prefs)
            val progress = if (duration > 0f) {
                ((currentTime.coerceIn(0f, duration) / duration) * 100).toInt()
            } else 0

            remoteViews.setProgressBar(R.id.widget_progress, 100, progress, false)
            remoteViews.setImageViewResource(
                R.id.widget_play_pause,
                if (isPlaying) R.drawable.ic_pause_widget else R.drawable.ic_play_widget
            )
            remoteViews.setImageViewResource(
                R.id.widget_shuffle,
                if (isShuffle) R.drawable.ic_shuffle_active_widget else R.drawable.ic_shuffle_widget
            )
            remoteViews.setImageViewResource(
                R.id.widget_repeat,
                when (repeatMode) {
                    1 -> R.drawable.ic_repeat_one_active_widget
                    2 -> R.drawable.ic_repeat_active_widget
                    else -> R.drawable.ic_repeat_widget
                }
            )
            val sleepEndTime = prefs.getLong(KEY_WIDGET_SLEEP_END_TIME, 0L)
            val sleepRemaining = ((sleepEndTime - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
            val sleepIsActive = sleepEndTime > 0L && sleepRemaining > 0L
            remoteViews.setImageViewResource(
                R.id.widget_sleep_timer_btn,
                if (sleepIsActive) R.drawable.ic_sleep_active_widget else R.drawable.ic_sleep_widget
            )
            if (sleepIsActive) {
                val h = sleepRemaining / 3600
                val m = (sleepRemaining % 3600) / 60
                val s = sleepRemaining % 60
                val countdownText = if (h > 0) {
                    "⏱ %02d:%02d:%02d".format(h, m, s)
                } else {
                    "⏱ %02d:%02d".format(m, s)
                }
                remoteViews.setTextViewText(R.id.widget_sleep_timer_countdown, countdownText)
                remoteViews.setViewVisibility(R.id.widget_sleep_timer_countdown, android.view.View.VISIBLE)
            } else {
                remoteViews.setViewVisibility(R.id.widget_sleep_timer_countdown, android.view.View.GONE)
            }
        }

        private fun sleepActive(prefs: android.content.SharedPreferences): Boolean {
            val endTime = prefs.getLong(KEY_WIDGET_SLEEP_END_TIME, 0L)
            return endTime > System.currentTimeMillis()
        }

        private fun buildRefreshIntent(context: Context): PendingIntent {
            val intent = Intent(context, MusicPlayerWidgetProvider::class.java).apply {
                action = ACTION_REFRESH_LIBRARY
            }
            return PendingIntent.getBroadcast(
                context,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun buildOpenLibraryIntent(context: Context, refresh: Boolean): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).apply {
                action = ACTION_OPEN_LIBRARY
                putExtra(EXTRA_REFRESH_LIBRARY, refresh)
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
            }
            return PendingIntent.getActivity(
                context,
                1,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun buildPickSongIntent(context: Context): PendingIntent {
            val intent = Intent(context, SongPickerDialogActivity::class.java).apply {
                action = ACTION_PICK_SONG
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            return PendingIntent.getActivity(
                context,
                2,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun buildSleepTimerDialogIntent(context: Context): PendingIntent {
            val intent = Intent(context, SleepTimerDialogActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            return PendingIntent.getActivity(
                context,
                5,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun buildSortDialogIntent(context: Context): PendingIntent {
            val intent = Intent(context, dev.sumanth.spd.WidgetSortDialogActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            return PendingIntent.getActivity(
                context,
                6,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun buildScanToggleIntent(context: Context): PendingIntent {
            val intent = Intent(context, MusicPlayerWidgetProvider::class.java).apply {
                action = ACTION_TOGGLE_SCAN_MODE
            }
            return PendingIntent.getBroadcast(
                context,
                3,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun buildControlIntent(context: Context, action: String): PendingIntent {
            val intent = Intent(context, MusicPlayerService::class.java).apply { this.action = action }
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                PendingIntent.getForegroundService(
                    context,
                    action.hashCode(),
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            } else {
                PendingIntent.getService(
                    context,
                    action.hashCode(),
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        updateAllWidgets(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_REFRESH_LIBRARY -> {
                // Set loading state and run a background worker to refresh library safely
                val playerPrefs = context.getSharedPreferences("player_widget_prefs", Context.MODE_PRIVATE)
                playerPrefs.edit()
                    .putBoolean("is_loading", true)
                    .putBoolean(KEY_SCROLL_TO_ACTIVE_ON_REFRESH, true)
                    .apply()
                updateLibraryStatusAllWidgets(context)

                val work = OneTimeWorkRequestBuilder<LibraryRefreshWorker>().build()
                WorkManager.getInstance(context)
                    .enqueueUniqueWork("widget_library_refresh", ExistingWorkPolicy.REPLACE, work)
            }
            ACTION_TOGGLE_SCAN_MODE -> {
                // Toggle scan mode preference and sync with library settings
                val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val sharedPref = SharedPref(context)
                val currentScanMode = sharedPref.getScanWholeStorage()
                val newScanMode = !currentScanMode
                sharedPref.storeScanWholeStorage(newScanMode)
                prefs.edit()
                    .putBoolean(KEY_SCAN_MODE, newScanMode)
                    .putBoolean("is_loading", true)
                    .apply()
                updateLibraryStatusAllWidgets(context)
                val work = OneTimeWorkRequestBuilder<LibraryRefreshWorker>().build()
                WorkManager.getInstance(context)
                    .enqueueUniqueWork("widget_library_refresh", ExistingWorkPolicy.REPLACE, work)
            }
            ACTION_OPEN_LIBRARY -> {
                context?.let {
                    buildOpenLibraryIntent(it, false).send()
                }
            }
            AppWidgetManager.ACTION_APPWIDGET_UPDATE -> {
                context?.let {
                    updateAllWidgets(it)
                }
            }
        }
    }
}

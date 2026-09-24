package dev.sumanth.spd.service

import android.content.Context
import android.content.Context.MODE_PRIVATE
import android.os.Environment
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.sumanth.spd.utils.LibraryScanner
import dev.sumanth.spd.utils.SharedPref
import org.json.JSONArray
import org.json.JSONObject

class LibraryRefreshWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        return try {
            val playerPrefs = applicationContext
                .getSharedPreferences("player_widget_prefs", MODE_PRIVATE)
            val sharedPref = SharedPref(applicationContext)
            val scanWholeStorage = sharedPref.getScanWholeStorage()
            val scanPath = if (scanWholeStorage) {
                @Suppress("DEPRECATION")
                Environment.getExternalStorageDirectory().absolutePath
            } else {
                sharedPref.getLibraryScanPath()
            }

            val songs = LibraryScanner(applicationContext).scanDirectory(scanPath) { _, _ -> }
            val songsJson = JSONArray().apply {
                songs.forEach { song ->
                    put(JSONObject().apply {
                        put("title", song.title)
                        put("artist", song.artist)
                        put("filePath", song.filePath)
                        put("albumArtUri", song.albumArtUri)
                        put("duration", song.duration)
                    })
                }
            }

            WidgetSongListFactory.saveSongsToPrefs(applicationContext, songsJson.toString())
            val currentIndex = applicationContext
                .getSharedPreferences("player_widget_prefs", MODE_PRIVATE)
                .getInt("current_playing_index", -1)
            WidgetSongListFactory.saveCurrentIndex(applicationContext, currentIndex)

            playerPrefs
                .edit()
                .putBoolean("is_loading", false)
                .putBoolean(WidgetSongListFactory.KEY_LIST_REFRESHING, false)
                .apply()

            MusicPlayerWidgetProvider.updateLibraryStatusAllWidgets(applicationContext)
            MusicPlayerWidgetProvider.notifySongListChangedAllWidgets(applicationContext)
            Result.success()
        } catch (e: Exception) {
            e.printStackTrace()
            try {
                applicationContext.getSharedPreferences("player_widget_prefs", MODE_PRIVATE)
                    .edit()
                    .putBoolean("is_loading", false)
                    .putBoolean(WidgetSongListFactory.KEY_LIST_REFRESHING, false)
                    .putBoolean(MusicPlayerWidgetProvider.KEY_SCROLL_TO_ACTIVE_ON_REFRESH, false)
                    .apply()
            } catch (_: Exception) {
            }
            Result.failure()
        }
    }
}

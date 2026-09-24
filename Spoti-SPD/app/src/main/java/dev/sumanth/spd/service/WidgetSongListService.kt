package dev.sumanth.spd.service

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import dev.sumanth.spd.R
import dev.sumanth.spd.utils.WidgetLogger
import org.json.JSONArray

class WidgetSongListService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory {
        return try {
            WidgetLogger(applicationContext).logInfo("WidgetSongListService onGetViewFactory called")
            WidgetSongListFactory(applicationContext, intent)
        } catch (e: Exception) {
            WidgetSongListFactory.saveLastError(applicationContext, "Factory init failed: ${e.message}")
            WidgetLogger(applicationContext).logError("WidgetSongListService onGetViewFactory failed", e)
            throw e
        }
    }
}

class WidgetSongListFactory(
    private val context: Context,
    private val intent: Intent? = null
) : RemoteViewsService.RemoteViewsFactory {

    private val logger = WidgetLogger(context)

    companion object {
        const val PREFS_NAME = "widget_song_list_prefs"
        const val KEY_SONGS_JSON = "songs_json"
        const val KEY_CURRENT_INDEX = "current_song_index"
        const val KEY_LAST_ERROR = "last_error"
        const val KEY_LIST_REFRESHING = "widget_list_refreshing"

        const val SORT_RECENT = "recent"
        const val SORT_TITLE_ASC = "title_asc"
        const val SORT_TITLE_DESC = "title_desc"
        const val SORT_ARTIST_ASC = "artist_asc"
        const val SORT_LONGEST = "longest"
        const val SORT_FAVORITES = "favorites"

        private const val TYPE_SONG = 0
        private const val TYPE_PLACEHOLDER = 1

        fun saveSongsToPrefs(context: Context, songsJson: String) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY_SONGS_JSON, songsJson).apply()
        }

        fun saveCurrentIndex(context: Context, index: Int) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putInt(KEY_CURRENT_INDEX, index).apply()
        }

        fun getCurrentSortedPosition(context: Context): Int {
            val playerPrefs = context.getSharedPreferences("player_widget_prefs", Context.MODE_PRIVATE)
            val currentIndex = playerPrefs.getInt("current_playing_index", -1)
            if (currentIndex < 0) return -1

            val json = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_SONGS_JSON, null) ?: return -1
            return try {
                val songs = mutableListOf<SongEntry>()
                val array = JSONArray(json)
                for (i in 0 until array.length()) {
                    val item = array.getJSONObject(i)
                    songs += SongEntry(
                        title = item.optString("title", "Unknown"),
                        artist = item.optString("artist", ""),
                        filePath = item.optString("filePath", ""),
                        albumArtUri = item.optString("albumArtUri", "").ifBlank { null },
                        duration = item.optLong("duration", 0L),
                        index = i
                    )
                }
                val sortOrder = playerPrefs.getString("widget_sort_order", SORT_RECENT) ?: SORT_RECENT
                val favorites = context.getSharedPreferences("library_prefs", Context.MODE_PRIVATE)
                    .getStringSet("favorites", emptySet()) ?: emptySet()
                sortSongs(songs, sortOrder, favorites).indexOfFirst { it.index == currentIndex }
            } catch (_: Exception) {
                -1
            }
        }

        private fun sortSongs(
            songs: List<SongEntry>,
            sortOrder: String,
            favorites: Set<String>
        ): List<SongEntry> {
            return when (sortOrder) {
                SORT_TITLE_ASC -> songs.sortedBy { it.title.lowercase() }
                SORT_TITLE_DESC -> songs.sortedByDescending { it.title.lowercase() }
                SORT_ARTIST_ASC -> songs.sortedBy { it.artist.lowercase() }
                SORT_LONGEST -> songs.sortedByDescending { it.duration }
                SORT_FAVORITES -> songs.sortedWith(
                    compareByDescending<SongEntry> { favorites.contains(it.filePath) }
                        .thenBy { it.title.lowercase() }
                )
                else -> songs.sortedByDescending { java.io.File(it.filePath).lastModified() }
            }
        }

        fun saveLastError(context: Context, error: String) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY_LAST_ERROR, error).apply()
        }

        fun getLastError(context: Context): String {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_LAST_ERROR, "") ?: ""
        }
    }

    data class SongEntry(
        val title: String,
        val artist: String,
        val filePath: String,
        val albumArtUri: String?,
        val duration: Long,
        val index: Int
    )

    private val songs = mutableListOf<SongEntry>()
    private var currentIndex = -1
    private var playerIsPlaying = false
    private var animationFrame = 0
    private var isEmpty = true
    private val albumArtCache = HashMap<String, Bitmap?>()

    override fun onCreate() {
        logger.logInfo("WidgetSongListFactory onCreate called")
        loadData()
    }

    override fun onDataSetChanged() {
        logger.logInfo("WidgetSongListFactory onDataSetChanged called")
        loadData()
    }

    override fun onDestroy() {
        logger.logInfo("WidgetSongListFactory onDestroy called")
        songs.clear()
    }

    private fun loadData() {
        logger.logDebug("WidgetSongListFactory loadData called")
        songs.clear()
        try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            currentIndex = prefs.getInt(KEY_CURRENT_INDEX, -1)
            
            // Also check player_widget_prefs for current playing index from service
            val playerPrefs = context.getSharedPreferences("player_widget_prefs", Context.MODE_PRIVATE)
            val serviceCurrentIndex = playerPrefs.getInt("current_playing_index", -1)
            playerIsPlaying = playerPrefs.getBoolean("is_playing", false)
            animationFrame = playerPrefs.getInt("animation_frame", 0)
            if (serviceCurrentIndex >= 0) {
                currentIndex = serviceCurrentIndex
            }
            
            val jsonStr = prefs.getString(KEY_SONGS_JSON, null)
            if (jsonStr.isNullOrBlank()) {
                isEmpty = true
                clearListRefreshFlag(playerPrefs)
                consumeRefreshScrollRequest(playerPrefs, shouldScroll = false)
                logger.logInfo("No songs data found in preferences")
                return
            }
            val arr = JSONArray(jsonStr)
            for (i in 0 until arr.length()) {
                try {
                    val obj = arr.getJSONObject(i)
                    songs.add(
                        SongEntry(
                            title = obj.optString("title", "Unknown").take(60),
                            artist = obj.optString("artist", "").take(40),
                            filePath = obj.optString("filePath", ""),
                            albumArtUri = obj.optString("albumArtUri", "").ifBlank { null },
                            duration = obj.optLong("duration", 0L),
                            index = i
                        )
                    )
                } catch (e: Exception) {
                    logger.logWarn("Failed to parse song at index $i", mapOf("error" to e.message))
                }
            }
            isEmpty = songs.isEmpty()

            if (!isEmpty) {
                val sortOrder = context.getSharedPreferences("player_widget_prefs", Context.MODE_PRIVATE)
                    .getString("widget_sort_order", SORT_RECENT) ?: SORT_RECENT
                val favorites = context.getSharedPreferences("library_prefs", Context.MODE_PRIVATE)
                    .getStringSet("favorites", emptySet()) ?: emptySet()
                val sorted = sortSongs(songs, sortOrder, favorites)
                songs.clear()
                songs.addAll(sorted)
            }

            clearListRefreshFlag(playerPrefs)
            consumeRefreshScrollRequest(playerPrefs, shouldScroll = !isEmpty)

            logger.logInfo("Loaded songs data", mapOf(
                "songCount" to songs.size,
                "currentIndex" to currentIndex,
                "isEmpty" to isEmpty
            ))
        } catch (e: Exception) {
            isEmpty = true
            val playerPrefs = context.getSharedPreferences("player_widget_prefs", Context.MODE_PRIVATE)
            clearListRefreshFlag(playerPrefs)
            consumeRefreshScrollRequest(playerPrefs, shouldScroll = false)
            val errorMessage = "Load error: ${e.message?.take(80)}"
            saveLastError(context, errorMessage)
            logger.logError("Failed to load songs data", e, mapOf("error" to errorMessage))
        }
    }

    private fun clearListRefreshFlag(playerPrefs: android.content.SharedPreferences) {
        if (playerPrefs.getBoolean(KEY_LIST_REFRESHING, false)) {
            playerPrefs.edit().putBoolean(KEY_LIST_REFRESHING, false).apply()
            MusicPlayerWidgetProvider.updateLibraryStatusAllWidgets(context)
        }
    }

    private fun consumeRefreshScrollRequest(
        playerPrefs: android.content.SharedPreferences,
        shouldScroll: Boolean
    ) {
        if (!playerPrefs.getBoolean(MusicPlayerWidgetProvider.KEY_SCROLL_TO_ACTIVE_ON_REFRESH, false)) {
            return
        }
        playerPrefs.edit()
            .putBoolean(MusicPlayerWidgetProvider.KEY_SCROLL_TO_ACTIVE_ON_REFRESH, false)
            .apply()
        if (shouldScroll) {
            MusicPlayerWidgetProvider.scheduleActiveSongScrollAllWidgets(context)
        }
    }

    override fun getCount(): Int = if (isEmpty) 1 else songs.size

    override fun getViewTypeCount(): Int = 2

    override fun getItemId(position: Int): Long {
        return if (isEmpty) position.toLong() else songs.getOrNull(position)?.index?.toLong() ?: position.toLong()
    }

    override fun hasStableIds(): Boolean = true

    override fun getLoadingView(): RemoteViews {
        return RemoteViews(context.packageName, R.layout.widget_song_loading)
    }

    override fun getViewAt(position: Int): RemoteViews {
        logger.logDebug("getViewAt called", mapOf("position" to position, "isEmpty" to isEmpty, "songsSize" to songs.size))
        if (isEmpty) {
            logger.logDebug("Returning placeholder view (empty)")
            return buildPlaceholderView()
        }
        if (position < 0 || position >= songs.size) {
            logger.logWarn("Invalid position requested", mapOf("position" to position, "songsSize" to songs.size))
            return buildPlaceholderView()
        }
        return try {
            val song = songs[position]
            val isCurrentSong = song.index == currentIndex
            val isPlaying = isCurrentSong && playerIsPlaying
            logger.logDebug("Building song view", mapOf(
                "position" to position,
                "title" to song.title,
                "isPlaying" to isPlaying,
                "isCurrentSong" to isCurrentSong
            ))
            buildSongView(song, isCurrentSong, isPlaying)
        } catch (e: Exception) {
            saveLastError(context, "View error: ${e.message?.take(80)}")
            logger.logError("Failed to build song view", e, mapOf("position" to position))
            buildPlaceholderView()
        }
    }

    private fun buildSongView(
        song: SongEntry,
        isCurrentSong: Boolean,
        isPlaying: Boolean
    ): RemoteViews {
        return RemoteViews(context.packageName, R.layout.widget_song_item).apply {
            setTextViewText(R.id.song_item_title, song.title.ifBlank { "Unknown" })
            setTextViewText(R.id.song_item_artist, song.artist.ifBlank { "Unknown Artist" })

            val durationSec = (song.duration / 1000).toInt()
            val durationStr = if (durationSec > 0)
                "%d:%02d".format(durationSec / 60, durationSec % 60)
            else ""
            setTextViewText(R.id.song_item_duration, durationStr)

            loadAlbumArt(song.albumArtUri)?.let {
                setImageViewBitmap(R.id.song_item_icon, it)
            } ?: setImageViewResource(R.id.song_item_icon, R.drawable.ic_music_note_widget)

            if (isPlaying) {
                val equalizerFrame = when (animationFrame) {
                    1 -> R.drawable.ic_equalizer_frame_2_widget
                    2 -> R.drawable.ic_equalizer_frame_3_widget
                    3 -> R.drawable.ic_equalizer_frame_4_widget
                    else -> R.drawable.ic_equalizer_frame_1_widget
                }
                setImageViewResource(R.id.song_item_equalizer, equalizerFrame)
                setViewVisibility(R.id.song_item_equalizer, android.view.View.VISIBLE)
            } else if (isCurrentSong) {
                setImageViewResource(R.id.song_item_equalizer, R.drawable.ic_play_widget)
                setViewVisibility(R.id.song_item_equalizer, android.view.View.VISIBLE)
            } else {
                setViewVisibility(R.id.song_item_equalizer, android.view.View.GONE)
            }
            if (isCurrentSong) {
                setInt(R.id.song_item_root, "setBackgroundResource", R.drawable.widget_song_item_playing_bg)
                setTextColor(R.id.song_item_title, 0xFFF4F7FA.toInt())
                setTextColor(R.id.song_item_artist, 0xFFB9C3D3.toInt())
            } else {
                setInt(R.id.song_item_root, "setBackgroundResource", R.drawable.widget_song_item_bg)
                setTextColor(R.id.song_item_title, 0xFFFFFFFF.toInt())
                setTextColor(R.id.song_item_artist, 0xFFB9C3D3.toInt())
            }

            val fillIntent = Intent().putExtra(MusicPlayerService.EXTRA_SONG_INDEX, song.index)
            setOnClickFillInIntent(R.id.song_item_root, fillIntent)
        }
    }

    private fun loadAlbumArt(albumArtUri: String?): Bitmap? {
        if (albumArtUri.isNullOrBlank()) return null
        if (albumArtCache.containsKey(albumArtUri)) return albumArtCache[albumArtUri]
        return try {
            val source = if (albumArtUri.startsWith("content://")) {
                context.contentResolver.openInputStream(android.net.Uri.parse(albumArtUri)).use {
                    BitmapFactory.decodeStream(it)
                }
            } else {
                BitmapFactory.decodeFile(albumArtUri)
            }
            val bitmap = source?.let { roundedBitmap(it, 62) }
            albumArtCache[albumArtUri] = bitmap
            bitmap
        } catch (_: Exception) {
            albumArtCache[albumArtUri] = null
            null
        }
    }

    private fun roundedBitmap(source: Bitmap, size: Int): Bitmap {
        val scaled = Bitmap.createScaledBitmap(source, size, size, true)
        val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = android.graphics.BitmapShader(
                scaled,
                android.graphics.Shader.TileMode.CLAMP,
                android.graphics.Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(RectF(0f, 0f, size.toFloat(), size.toFloat()), 14f, 14f, paint)
        if (scaled !== source) scaled.recycle()
        return output
    }

    private fun buildPlaceholderView(): RemoteViews {
        return RemoteViews(context.packageName, R.layout.widget_song_item).apply {
            setTextViewText(R.id.song_item_title, "No songs loaded")
            setTextViewText(R.id.song_item_artist, "Tap Library tab to load songs")
            setTextViewText(R.id.song_item_duration, "")
            setImageViewResource(R.id.song_item_icon, R.drawable.ic_music_note_widget)
            setViewVisibility(R.id.song_item_equalizer, android.view.View.GONE)
            setInt(R.id.song_item_root, "setBackgroundResource", R.drawable.widget_song_item_bg)
            setTextColor(R.id.song_item_title, 0xFF666688.toInt())
            setTextColor(R.id.song_item_artist, 0xFF666688.toInt())
        }
    }
}

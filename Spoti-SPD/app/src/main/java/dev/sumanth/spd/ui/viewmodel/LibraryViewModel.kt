package dev.sumanth.spd.ui.viewmodel

import android.app.Application
import android.content.Context
import android.content.IntentSender
import android.content.SharedPreferences
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Environment
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.sumanth.spd.model.LocalSong
import dev.sumanth.spd.service.MusicPlayerWidgetProvider
import dev.sumanth.spd.service.WidgetSongListFactory
import dev.sumanth.spd.ui.components.CoverArtUpdate
import dev.sumanth.spd.utils.LibraryScanner
import dev.sumanth.spd.utils.MediaStoreFileHelper
import dev.sumanth.spd.utils.MetadataEditError
import dev.sumanth.spd.utils.SharedPref
import dev.sumanth.spd.utils.SongMetadataEditor
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

enum class LibrarySortOrder {
    DATE_ADDED, TITLE_ASC, TITLE_DESC, ARTIST_ASC, DURATION_DESC, FAVORITES_FIRST
}

class LibraryViewModel(application: Application) : AndroidViewModel(application) {

    private val scanner = LibraryScanner(application)
    private val sharedPref = SharedPref(application)

    companion object {
        private const val PREFS_NAME = "library_widget_prefs"
        private const val KEY_SONG_COUNT = "song_count"
        private const val KEY_TOTAL_DURATION = "total_duration"
        private const val KEY_TOTAL_SIZE = "total_size"
        private const val KEY_SCAN_PATH = "scan_path"
        private const val KEY_IS_SCANNING = "is_scanning"
    }

    private val _songs = MutableStateFlow<List<LocalSong>>(emptyList())
    private val _isScanning = MutableStateFlow(false)
    private val _scanProgress = MutableStateFlow(Pair(0, 0))
    private val _sortOrder = MutableStateFlow(LibrarySortOrder.DATE_ADDED)
    private val _searchQuery = MutableStateFlow("")
    private val _favorites = MutableStateFlow(setOf<String>())
    private val _scanError = MutableStateFlow<String?>(null)
    private val _scanWholeStorage = MutableStateFlow(false)
    private val _libraryScanPath = MutableStateFlow(sharedPref.getLibraryScanPath())
    private val preferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == SharedPref.KEY_SCAN_WHOLE_STORAGE) {
            val enabled = sharedPref.getScanWholeStorage()
            if (enabled != _scanWholeStorage.value) {
                _scanWholeStorage.value = enabled
                refresh()
            }
        }
    }
    val scanWholeStorage: StateFlow<Boolean> = _scanWholeStorage.asStateFlow()

    val scanPath: StateFlow<String> = combine(_scanWholeStorage, _libraryScanPath) { scanWhole, path ->
        if (scanWhole) {
            Environment.getExternalStorageDirectory().absolutePath
        } else {
            path
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), _libraryScanPath.value)

    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()
    val scanProgress: StateFlow<Pair<Int, Int>> = _scanProgress.asStateFlow()
    val sortOrder: StateFlow<LibrarySortOrder> = _sortOrder.asStateFlow()
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()
    val scanError: StateFlow<String?> = _scanError.asStateFlow()

    val filteredSortedSongs: StateFlow<List<LocalSong>> =
        combine(_songs, sortOrder, searchQuery, _favorites) { songs, order, query, favorites ->
            val withFavs = songs.map { it.copy(isFavorite = favorites.contains(it.filePath)) }
            val filtered = if (query.isBlank()) withFavs else withFavs.filter {
                it.title.contains(query, ignoreCase = true) ||
                        it.artist.contains(query, ignoreCase = true) ||
                        it.album.contains(query, ignoreCase = true)
            }
            when (order) {
                LibrarySortOrder.DATE_ADDED -> filtered.sortedByDescending { it.dateModified }
                LibrarySortOrder.TITLE_ASC -> filtered.sortedBy { it.title.lowercase() }
                LibrarySortOrder.TITLE_DESC -> filtered.sortedByDescending { it.title.lowercase() }
                LibrarySortOrder.ARTIST_ASC -> filtered.sortedBy { it.artist.lowercase() }
                LibrarySortOrder.DURATION_DESC -> filtered.sortedByDescending { it.duration }
                LibrarySortOrder.FAVORITES_FIRST -> filtered.sortedByDescending { it.isFavorite }
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        // Save filtered songs to widget whenever they change
        viewModelScope.launch {
            filteredSortedSongs.collect { songs ->
                saveFilteredSongsForWidget(songs)
            }
        }
    }

    val totalDuration: StateFlow<Long> = _songs
        .map { songs -> songs.sumOf { it.duration } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0L)

    val totalSize: StateFlow<Long> = _songs
        .map { songs -> songs.sumOf { it.size } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0L)

    val songCount: StateFlow<Int> = _songs
        .map { it.size }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    init {
        loadFavorites()
        _scanWholeStorage.value = sharedPref.getScanWholeStorage()
        sharedPref.registerOnChangeListener(preferenceListener)
        refresh()
    }

    override fun onCleared() {
        sharedPref.unregisterOnChangeListener(preferenceListener)
        super.onCleared()
    }

    fun refresh() {
        viewModelScope.launch {
            _isScanning.value = true
            persistWidgetState(true)
            _scanProgress.value = Pair(0, 0)
            _scanError.value = null
            try {
                val path = scanPath.value
                val songs = scanner.scanDirectory(path) { processed, total ->
                    _scanProgress.value = Pair(processed, total)
                }
                _songs.value = songs
                persistWidgetState(false)
                
                // Save songs to widget list preferences for widget display
                val songsJson = JSONArray().apply {
                    songs.forEach { song ->
                        put(org.json.JSONObject().apply {
                            put("title", song.title)
                            put("artist", song.artist)
                            put("filePath", song.filePath)
                            put("albumArtUri", song.albumArtUri)
                            put("duration", song.duration)
                        })
                    }
                }
                WidgetSongListFactory.saveSongsToPrefs(getApplication(), songsJson.toString())
                // Keep the service's active song so a refresh can restore its position.
                val currentIndex = getApplication<Application>()
                    .getSharedPreferences("player_widget_prefs", Context.MODE_PRIVATE)
                    .getInt("current_playing_index", -1)
                WidgetSongListFactory.saveCurrentIndex(getApplication(), currentIndex)
            } catch (e: Exception) {
                _scanError.value = e.message
                persistWidgetState(false)
            } finally {
                _isScanning.value = false
                // Clear loading before rebuilding the widget so the final count is shown.
                val playerPrefs = getApplication<Application>()
                    .getSharedPreferences("player_widget_prefs", Context.MODE_PRIVATE)
                playerPrefs.edit().putBoolean("is_loading", false).apply()
                MusicPlayerWidgetProvider.updateAllWidgets(getApplication())
            }
        }
    }

    fun setScanWholeStorage(enabled: Boolean) {
        _scanWholeStorage.value = enabled
        sharedPref.storeScanWholeStorage(enabled)
        refresh()
    }

    fun setLibraryScanPath(path: String) {
        sharedPref.storeLibraryScanPath(path)
        _libraryScanPath.value = path
        if (!_scanWholeStorage.value) {
            refresh()
        }
    }

    private fun persistWidgetState(isScanning: Boolean) {
        val prefs = getApplication<Application>().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putInt(KEY_SONG_COUNT, _songs.value.size)
            .putLong(KEY_TOTAL_DURATION, _songs.value.sumOf { it.duration })
            .putLong(KEY_TOTAL_SIZE, _songs.value.sumOf { it.size })
            .putString(KEY_SCAN_PATH, scanPath.value)
            .putBoolean(KEY_IS_SCANNING, isScanning)
            .apply()

        val playerPrefs = getApplication<Application>().getSharedPreferences("player_widget_prefs", Context.MODE_PRIVATE)
        playerPrefs.edit().putInt("song_count", _songs.value.size).apply()
    }

    private fun saveFilteredSongsForWidget(songs: List<LocalSong>) {
        val arr = JSONArray()
        songs.forEachIndexed { _, song ->
            arr.put(JSONObject().apply {
                put("title", song.title)
                put("artist", song.artist)
                put("filePath", song.filePath)
                put("albumArtUri", song.albumArtUri)
                put("duration", song.duration)
            })
        }
        WidgetSongListFactory.saveSongsToPrefs(getApplication(), arr.toString())
        // Update widget to refresh the list
        MusicPlayerWidgetProvider.updateAllWidgets(getApplication())
    }

    private fun saveSongsForWidget() {
        val arr = JSONArray()
        _songs.value.forEachIndexed { _, song ->
            arr.put(JSONObject().apply {
                put("title", song.title)
                put("artist", song.artist)
                put("filePath", song.filePath)
                put("albumArtUri", song.albumArtUri)
                put("duration", song.duration)
            })
        }
        WidgetSongListFactory.saveSongsToPrefs(getApplication(), arr.toString())
    }

    fun setSortOrder(order: LibrarySortOrder) {
        _sortOrder.value = order
    }

    fun setSearchQuery(q: String) {
        _searchQuery.value = q
    }

    fun toggleFavorite(song: LocalSong) {
        val current = _favorites.value.toMutableSet()
        if (current.contains(song.filePath)) {
            current.remove(song.filePath)
        } else {
            current.add(song.filePath)
        }
        _favorites.value = current
        saveFavorites()
    }

    fun deleteSong(song: LocalSong): Boolean {
        return try {
            val deleted = File(song.filePath).delete()
            if (deleted) {
                _songs.value = _songs.value.filter { it.filePath != song.filePath }
            }
            deleted
        } catch (e: Exception) {
            false
        }
    }

    // MediaStore write-permission request for Android 11+ ("Allow SPD to modify this file?").
    // Buffered (never dropped) since each emission corresponds 1:1 with a queued pending edit.
    private val _writePermissionRequest = MutableSharedFlow<IntentSender>(
        extraBufferCapacity = Int.MAX_VALUE
    )
    val writePermissionRequest: SharedFlow<IntentSender> = _writePermissionRequest.asSharedFlow()

    private data class PendingMetadataEdit(
        val song: LocalSong,
        val title: String,
        val artist: String,
        val album: String,
        val albumArtist: String,
        val composer: String,
        val genre: String,
        val lyrics: String,
        val trackNumber: Int,
        val discNumber: Int?,
        val replayGainTrackGainDb: String,
        val replayGainAlbumGainDb: String,
        val coverArtUpdate: CoverArtUpdate?,
        val onResult: (Boolean, String) -> Unit
    )

    // FIFO queue so multiple edits requested in quick succession (each triggering its own
    // permission dialog) don't overwrite one another; each write-permission emission pairs 1:1
    // with the oldest still-unresolved entry.
    private val pendingMetadataEditQueue = ArrayDeque<PendingMetadataEdit>()

    /**
     * Edits a song's metadata by writing real tags (and, if provided, embedded cover art)
     * directly into the audio file -- same behavior as PixelPlayer. On Android 11+, this first
     * requests MediaStore write permission via the system "Allow SPD to modify this file?"
     * dialog; [onResult] fires once the edit actually completes (or is denied/fails).
     */
    fun editSongMetadata(
        song: LocalSong,
        title: String,
        artist: String,
        album: String,
        albumArtist: String,
        composer: String,
        genre: String,
        lyrics: String,
        trackNumber: Int,
        discNumber: Int?,
        replayGainTrackGainDb: String,
        replayGainAlbumGainDb: String,
        coverArtUpdate: CoverArtUpdate?,
        onResult: (success: Boolean, message: String) -> Unit
    ) {
        viewModelScope.launch {
            val context = getApplication<Application>()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val intentSender = MediaStoreFileHelper.createWriteRequestForPath(context, song.filePath)
                if (intentSender != null) {
                    pendingMetadataEditQueue.addLast(
                        PendingMetadataEdit(
                            song, title, artist, album, albumArtist, composer, genre, lyrics,
                            trackNumber, discNumber, replayGainTrackGainDb, replayGainAlbumGainDb,
                            coverArtUpdate, onResult
                        )
                    )
                    _writePermissionRequest.emit(intentSender)
                    return@launch
                }
            }
            performMetadataEdit(
                song, title, artist, album, albumArtist, composer, genre, lyrics,
                trackNumber, discNumber, replayGainTrackGainDb, replayGainAlbumGainDb,
                coverArtUpdate, onResult
            )
        }
    }

    /** Called by the UI after the user grants/denies the MediaStore write-permission dialog. */
    fun onWritePermissionResult(granted: Boolean) {
        val pending = pendingMetadataEditQueue.removeFirstOrNull() ?: return
        if (!granted) {
            pending.onResult(false, "Permission denied: SPD needs access to modify this file")
            return
        }
        viewModelScope.launch {
            performMetadataEdit(
                pending.song, pending.title, pending.artist, pending.album, pending.albumArtist,
                pending.composer, pending.genre, pending.lyrics, pending.trackNumber,
                pending.discNumber, pending.replayGainTrackGainDb, pending.replayGainAlbumGainDb,
                pending.coverArtUpdate, pending.onResult
            )
        }
    }

    private suspend fun performMetadataEdit(
        song: LocalSong,
        title: String,
        artist: String,
        album: String,
        albumArtist: String,
        composer: String,
        genre: String,
        lyrics: String,
        trackNumber: Int,
        discNumber: Int?,
        replayGainTrackGainDb: String,
        replayGainAlbumGainDb: String,
        coverArtUpdate: CoverArtUpdate?,
        onResult: (Boolean, String) -> Unit
    ) {
        val context = getApplication<Application>()
        val result = SongMetadataEditor.editSongMetadata(
            context = context,
            filePath = song.filePath,
            newTitle = title,
            newArtist = artist,
            newAlbum = album,
            newAlbumArtist = albumArtist.takeIf { it.isNotBlank() },
            newComposer = composer.takeIf { it.isNotBlank() },
            newGenre = genre,
            newLyrics = lyrics,
            newTrackNumber = trackNumber,
            newDiscNumber = discNumber,
            newReplayGainTrackGainDb = replayGainTrackGainDb,
            newReplayGainAlbumGainDb = replayGainAlbumGainDb,
            coverArtUpdate = coverArtUpdate
        )

        if (result.success) {
            val resolvedAlbumArtUri = when {
                coverArtUpdate?.isDeletion == true -> null
                result.updatedAlbumArtPath != null -> result.updatedAlbumArtPath
                else -> refreshEmbeddedAlbumArt(song.filePath) ?: song.albumArtUri
            }
            _songs.value = _songs.value.map { s ->
                if (s.filePath == song.filePath) {
                    s.copy(
                        title = title,
                        artist = artist,
                        album = album,
                        albumArtist = albumArtist.ifBlank { null },
                        composer = composer.ifBlank { null },
                        genre = genre.ifBlank { null },
                        lyrics = lyrics.ifBlank { null },
                        trackNumber = trackNumber,
                        discNumber = discNumber,
                        replayGainTrackGainDb = replayGainTrackGainDb.ifBlank { null },
                        replayGainAlbumGainDb = replayGainAlbumGainDb.ifBlank { null },
                        albumArtUri = resolvedAlbumArtUri
                    )
                } else s
            }
            onResult(true, "Saved to \"${song.filePath.substringAfterLast('/')}\"")
        } else {
            onResult(false, result.errorMessage ?: describeError(result.error))
        }
    }

    private fun describeError(error: MetadataEditError?): String = when (error) {
        MetadataEditError.FILE_NOT_FOUND -> "The song file could not be found."
        MetadataEditError.NO_WRITE_PERMISSION -> "Cannot edit this file: permission was not granted."
        MetadataEditError.INVALID_INPUT -> "Invalid input provided."
        MetadataEditError.UNSUPPORTED_FORMAT -> "This file format is not supported for editing."
        MetadataEditError.IO_ERROR -> "An error occurred while writing to the file."
        MetadataEditError.UNKNOWN, null -> "An unknown error occurred while editing metadata."
    }

    /** Re-extracts embedded cover art after a tag-only edit so the UI reflects the file on disk. */
    private fun refreshEmbeddedAlbumArt(filePath: String): String? {
        return try {
            val retriever = MediaMetadataRetriever()
            retriever.setDataSource(filePath)
            val artBytes = retriever.embeddedPicture
            retriever.release()
            if (artBytes == null) return null
            val cacheDir = File(getApplication<Application>().cacheDir, "album_art").apply { mkdirs() }
            val artFile = File(cacheDir, "refreshed_${System.nanoTime()}.jpg")
            artFile.writeBytes(artBytes)
            artFile.absolutePath
        } catch (e: Exception) {
            null
        }
    }

    private fun loadFavorites() {
        val prefs = getApplication<Application>()
            .getSharedPreferences("library_prefs", Context.MODE_PRIVATE)
        val favSet = prefs.getStringSet("favorites", emptySet()) ?: emptySet()
        _favorites.value = favSet
    }

    private fun saveFavorites() {
        getApplication<Application>()
            .getSharedPreferences("library_prefs", Context.MODE_PRIVATE)
            .edit()
            .putStringSet("favorites", _favorites.value)
            .apply()
    }
}

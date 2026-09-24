package dev.sumanth.spd.ui.viewmodel

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Environment
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.sumanth.spd.model.LocalVideo
import dev.sumanth.spd.service.YoutubeDownloadService
import dev.sumanth.spd.utils.SharedPref
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class VideoSortOrder {
    DATE_ADDED, TITLE_ASC, TITLE_DESC, DURATION_DESC, SIZE_DESC, FAVORITES_FIRST
}

class YoutubeLibraryViewModel(application: Application) : AndroidViewModel(application) {

    private val sharedPref = SharedPref(application)

    private val _videos = MutableStateFlow<List<LocalVideo>>(emptyList())
    private val _isScanning = MutableStateFlow(false)
    private val _scanProgress = MutableStateFlow(Pair(0, 0))
    private val _searchQuery = MutableStateFlow("")
    private val _sortOrder = MutableStateFlow(VideoSortOrder.DATE_ADDED)
    private val _favorites = MutableStateFlow(setOf<String>())
    private val _scanWholeStorage = MutableStateFlow(sharedPref.getYtScanWholeStorage())
    private val _ytScanPath = MutableStateFlow(sharedPref.getYtLibraryScanPath())

    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()
    val scanProgress: StateFlow<Pair<Int, Int>> = _scanProgress.asStateFlow()
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()
    val sortOrder: StateFlow<VideoSortOrder> = _sortOrder.asStateFlow()
    val scanWholeStorage: StateFlow<Boolean> = _scanWholeStorage.asStateFlow()

    val scanPath: StateFlow<String> = combine(_scanWholeStorage, _ytScanPath) { whole, path ->
        if (whole) Environment.getExternalStorageDirectory().absolutePath else path
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), _ytScanPath.value)

    val videoCount: StateFlow<Int> = _videos
        .map { it.size }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val totalSize: StateFlow<Long> = _videos
        .map { videos -> videos.sumOf { it.size } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0L)

    val totalDuration: StateFlow<Long> = _videos
        .map { videos -> videos.sumOf { it.duration } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0L)

    val filteredSortedVideos: StateFlow<List<LocalVideo>> =
        combine(_videos, _sortOrder, _searchQuery, _favorites) { videos, order, query, favs ->
            val withFavs = videos.map { it.copy(isFavorite = favs.contains(it.filePath)) }
            val filtered = if (query.isBlank()) withFavs else withFavs.filter {
                it.title.contains(query, ignoreCase = true) ||
                        it.channelName.contains(query, ignoreCase = true)
            }
            when (order) {
                VideoSortOrder.DATE_ADDED -> filtered.sortedByDescending { it.dateModified }
                VideoSortOrder.TITLE_ASC -> filtered.sortedBy { it.title.lowercase() }
                VideoSortOrder.TITLE_DESC -> filtered.sortedByDescending { it.title.lowercase() }
                VideoSortOrder.DURATION_DESC -> filtered.sortedByDescending { it.duration }
                VideoSortOrder.SIZE_DESC -> filtered.sortedByDescending { it.size }
                VideoSortOrder.FAVORITES_FIRST -> filtered.sortedByDescending { it.isFavorite }
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val downloadCompleteReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            if (intent.action == YoutubeDownloadService.ACTION_DOWNLOAD_COMPLETE) {
                val isAudio = intent.getBooleanExtra(YoutubeDownloadService.EXTRA_IS_AUDIO_ONLY, false)
                if (!isAudio) refresh()
            }
        }
    }

    init {
        loadFavorites()
        refresh()
        val filter = IntentFilter(YoutubeDownloadService.ACTION_DOWNLOAD_COMPLETE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            application.registerReceiver(downloadCompleteReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            application.registerReceiver(downloadCompleteReceiver, filter)
        }
    }

    override fun onCleared() {
        getApplication<Application>().unregisterReceiver(downloadCompleteReceiver)
        super.onCleared()
    }

    fun refresh() {
        viewModelScope.launch(Dispatchers.IO) {
            _isScanning.value = true
            _scanProgress.value = Pair(0, 0)
            val rootPath = if (_scanWholeStorage.value)
                Environment.getExternalStorageDirectory().absolutePath
            else
                _ytScanPath.value

            val rootDir = File(rootPath)
            val videos = mutableListOf<LocalVideo>()

            if (rootDir.exists()) {
                val allFiles = rootDir.walkTopDown()
                    .filter { it.isFile && it.extension.lowercase() in listOf("mp4", "mkv", "webm") }
                    .toList()
                val total = allFiles.size
                _scanProgress.value = Pair(0, total)
                allFiles.forEachIndexed { idx, file ->
                    val meta = extractVideoMeta(file)
                    videos.add(meta)
                    _scanProgress.value = Pair(idx + 1, total)
                }
            }

            withContext(Dispatchers.Main) {
                _videos.value = videos
                _isScanning.value = false
                _scanProgress.value = Pair(0, 0)
            }
        }
    }

    fun setScanWholeStorage(enabled: Boolean) {
        _scanWholeStorage.value = enabled
        sharedPref.storeYtScanWholeStorage(enabled)
        refresh()
    }

    fun setLibraryScanPath(path: String) {
        _ytScanPath.value = path
        sharedPref.storeYtLibraryScanPath(path)
        if (!_scanWholeStorage.value) refresh()
    }

    private fun extractVideoMeta(file: File): LocalVideo {
        var title = file.nameWithoutExtension
        var duration = 0L
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            val dur = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            duration = dur?.toLongOrNull() ?: 0L
            val titleMeta = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
            if (!titleMeta.isNullOrBlank()) title = titleMeta
        } catch (_: Exception) {
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
        return LocalVideo(
            filePath = file.absolutePath,
            title = title,
            channelName = "",
            duration = duration,
            size = file.length(),
            dateModified = file.lastModified()
        )
    }

    fun setSearchQuery(q: String) { _searchQuery.value = q }

    fun setSortOrder(order: VideoSortOrder) { _sortOrder.value = order }

    fun toggleFavorite(video: LocalVideo) {
        val current = _favorites.value.toMutableSet()
        if (current.contains(video.filePath)) current.remove(video.filePath)
        else current.add(video.filePath)
        _favorites.value = current
        saveFavorites()
    }

    fun deleteVideo(video: LocalVideo): Boolean {
        return try {
            val deleted = File(video.filePath).delete()
            if (deleted) _videos.value = _videos.value.filter { it.filePath != video.filePath }
            deleted
        } catch (_: Exception) { false }
    }

    private fun loadFavorites() {
        val prefs = getApplication<Application>()
            .getSharedPreferences("yt_library_prefs", Context.MODE_PRIVATE)
        _favorites.value = prefs.getStringSet("yt_favorites", emptySet()) ?: emptySet()
    }

    private fun saveFavorites() {
        getApplication<Application>()
            .getSharedPreferences("yt_library_prefs", Context.MODE_PRIVATE)
            .edit().putStringSet("yt_favorites", _favorites.value).apply()
    }
}

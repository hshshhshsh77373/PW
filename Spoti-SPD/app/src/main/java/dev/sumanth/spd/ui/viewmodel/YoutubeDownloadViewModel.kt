package dev.sumanth.spd.ui.viewmodel

import android.app.Application
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.Context
import android.content.ClipboardManager
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.sumanth.spd.service.YoutubeDownloadService
import dev.sumanth.spd.utils.SharedPref
import dev.sumanth.spd.utils.YoutubeAudioOption
import dev.sumanth.spd.utils.VideoQualityOption
import dev.sumanth.spd.utils.YoutubeDownloadHistoryManager
import dev.sumanth.spd.utils.YoutubeDownloadManager
import dev.sumanth.spd.utils.YoutubePlaylistInfo
import dev.sumanth.spd.utils.YoutubeSearchResult
import dev.sumanth.spd.utils.YoutubeSearchSession
import dev.sumanth.spd.utils.YoutubeVideoInfo
import dev.sumanth.spd.utils.YtDownloadHistoryEntry
import dev.sumanth.spd.utils.withAudio
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.LinkedHashMap

sealed class YoutubeUiState {
    object Idle : YoutubeUiState()
    object Loading : YoutubeUiState()
    data class SearchResults(
        val results: List<YoutubeSearchResult>,
        val isLoadingMore: Boolean = false,
        val hasMore: Boolean = true
    ) : YoutubeUiState()
    data class SingleVideo(val info: YoutubeVideoInfo) : YoutubeUiState()
    data class PlaylistResult(val info: YoutubePlaylistInfo) : YoutubeUiState()
    data class Error(val message: String) : YoutubeUiState()
}

data class ActiveDownload(
    val outputPath: String,
    val title: String,
    val progress: Int,
    val done: Boolean = false,
    val failed: Boolean = false,
    val paused: Boolean = false,
    val speedBps: Long = 0L,
    val bytesDownloaded: Long = 0L,
    val bytesTotal: Long = 0L,
    val isAudioOnly: Boolean = false,
    val startedAtMs: Long = System.currentTimeMillis()
)

class YoutubeDownloadViewModel(application: Application) : AndroidViewModel(application) {

    private val sharedPref = SharedPref(application)
    private val playbackInfoCache = object : LinkedHashMap<String, YoutubeVideoInfo>(
        12,
        0.75f,
        true
    ) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, YoutubeVideoInfo>?
        ): Boolean = size > 12
    }

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _videoDownloadPath = MutableStateFlow(sharedPref.getDownloadPath())
    val videoDownloadPath: StateFlow<String> = _videoDownloadPath.asStateFlow()

    private val _uiState = MutableStateFlow<YoutubeUiState>(YoutubeUiState.Idle)
    val uiState: StateFlow<YoutubeUiState> = _uiState.asStateFlow()
    private var activeSearchSession: YoutubeSearchSession? = null
    private var searchRequestId = 0L

    private val _selectedQualities = MutableStateFlow<Map<String, VideoQualityOption>>(emptyMap())
    val selectedQualities: StateFlow<Map<String, VideoQualityOption>> = _selectedQualities.asStateFlow()

    private val _selectedAudioOptions = MutableStateFlow<Map<String, YoutubeAudioOption>>(emptyMap())
    val selectedAudioOptions: StateFlow<Map<String, YoutubeAudioOption>> = _selectedAudioOptions.asStateFlow()

    private val _selectedVideos = MutableStateFlow<Set<String>>(emptySet())
    val selectedVideos: StateFlow<Set<String>> = _selectedVideos.asStateFlow()

    private val _activeDownloads = MutableStateFlow<Map<String, ActiveDownload>>(emptyMap())
    val activeDownloads: StateFlow<Map<String, ActiveDownload>> = _activeDownloads.asStateFlow()

    private val _toast = MutableStateFlow<String?>(null)
    val toast: StateFlow<String?> = _toast.asStateFlow()

    private val _ytHistory = MutableStateFlow<List<YtDownloadHistoryEntry>>(emptyList())
    val ytHistory: StateFlow<List<YtDownloadHistoryEntry>> = _ytHistory.asStateFlow()

    private val _isPausedAll = MutableStateFlow(false)
    val isPausedAll: StateFlow<Boolean> = _isPausedAll.asStateFlow()

    private val downloadReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            // Handle global (path-less) broadcasts first
            when (intent.action) {
                YoutubeDownloadService.ACTION_ALL_PAUSED -> {
                    _isPausedAll.value = true
                    val current = _activeDownloads.value.toMutableMap()
                    current.forEach { (k, v) ->
                        if (!v.done && !v.failed) current[k] = v.copy(paused = true, speedBps = 0L)
                    }
                    _activeDownloads.value = current
                    return
                }
                YoutubeDownloadService.ACTION_ALL_RESUMED -> {
                    _isPausedAll.value = false
                    val current = _activeDownloads.value.toMutableMap()
                    current.forEach { (k, v) ->
                        if (v.paused) current[k] = v.copy(paused = false)
                    }
                    _activeDownloads.value = current
                    return
                }
            }

            val path = intent.getStringExtra(YoutubeDownloadService.EXTRA_SAVED_PATH) ?: return
            when (intent.action) {
                YoutubeDownloadService.ACTION_DOWNLOAD_PROGRESS -> {
                    val pct = intent.getIntExtra(YoutubeDownloadService.EXTRA_PROGRESS, 0)
                    val bytesDone = intent.getLongExtra(YoutubeDownloadService.EXTRA_BYTES_DONE, 0L)
                    val bytesTotal = intent.getLongExtra(YoutubeDownloadService.EXTRA_BYTES_TOTAL, 0L)
                    val speed = intent.getLongExtra(YoutubeDownloadService.EXTRA_SPEED_BPS, -1L)
                    val current = _activeDownloads.value.toMutableMap()
                    val existing = current[path] ?: return
                    current[path] = existing.copy(
                        progress = pct,
                        bytesDownloaded = bytesDone,
                        bytesTotal = bytesTotal,
                        speedBps = if (speed >= 0L) speed else existing.speedBps,
                        paused = false
                    )
                    _activeDownloads.value = current
                }
                YoutubeDownloadService.ACTION_DOWNLOAD_COMPLETE -> {
                    val current = _activeDownloads.value.toMutableMap()
                    val existing = current[path] ?: return
                    current[path] = existing.copy(progress = 100, done = true, speedBps = 0L)
                    _activeDownloads.value = current
                    val isAudio = intent.getBooleanExtra(YoutubeDownloadService.EXTRA_IS_AUDIO_ONLY, false)
                    _toast.value = if (isAudio) "Download complete → added to Songs" else "Download complete"
                    YoutubeDownloadHistoryManager.add(
                        getApplication(),
                        YtDownloadHistoryEntry(
                            title = existing.title,
                            outputPath = path,
                            isAudioOnly = existing.isAudioOnly,
                            timestampMs = System.currentTimeMillis(),
                            succeeded = true
                        )
                    )
                    _ytHistory.value = YoutubeDownloadHistoryManager.getAll(getApplication())
                }
                YoutubeDownloadService.ACTION_DOWNLOAD_FAILED -> {
                    val err = intent.getStringExtra(YoutubeDownloadService.EXTRA_ERROR) ?: "Failed"
                    val current = _activeDownloads.value.toMutableMap()
                    val existing = current[path] ?: return
                    current[path] = existing.copy(failed = true, speedBps = 0L)
                    _activeDownloads.value = current
                    if (err != "Cancelled") _toast.value = "Failed: $err"
                    YoutubeDownloadHistoryManager.add(
                        getApplication(),
                        YtDownloadHistoryEntry(
                            title = existing.title,
                            outputPath = path,
                            isAudioOnly = existing.isAudioOnly,
                            timestampMs = System.currentTimeMillis(),
                            succeeded = false,
                            errorMsg = err
                        )
                    )
                    _ytHistory.value = YoutubeDownloadHistoryManager.getAll(getApplication())
                }
                YoutubeDownloadService.ACTION_DOWNLOAD_PAUSED -> {
                    val current = _activeDownloads.value.toMutableMap()
                    current[path]?.let { existing ->
                        current[path] = existing.copy(paused = true, speedBps = 0L)
                        _activeDownloads.value = current
                    }
                }
            }
        }
    }

    init {
        val filter = IntentFilter().apply {
            addAction(YoutubeDownloadService.ACTION_DOWNLOAD_PROGRESS)
            addAction(YoutubeDownloadService.ACTION_DOWNLOAD_COMPLETE)
            addAction(YoutubeDownloadService.ACTION_DOWNLOAD_FAILED)
            addAction(YoutubeDownloadService.ACTION_DOWNLOAD_PAUSED)
            addAction(YoutubeDownloadService.ACTION_ALL_PAUSED)
            addAction(YoutubeDownloadService.ACTION_ALL_RESUMED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            application.registerReceiver(downloadReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            application.registerReceiver(downloadReceiver, filter)
        }
        _ytHistory.value = YoutubeDownloadHistoryManager.getAll(application)
    }

    override fun onCleared() {
        getApplication<Application>().unregisterReceiver(downloadReceiver)
        super.onCleared()
    }

    fun cancelDownload(outputPath: String) {
        val ctx = getApplication<Application>()
        val intent = Intent(ctx, YoutubeDownloadService::class.java).apply {
            action = YoutubeDownloadService.ACTION_CANCEL_DOWNLOAD
            putExtra(YoutubeDownloadService.EXTRA_OUTPUT_PATH, outputPath)
        }
        ctx.startService(intent)
        val current = _activeDownloads.value.toMutableMap()
        current[outputPath] = current[outputPath]?.copy(failed = true) ?: return
        _activeDownloads.value = current
    }

    // ── Search select mode ────────────────────────────────────────────────────
    private val _searchSelectMode = MutableStateFlow(false)
    val searchSelectMode: StateFlow<Boolean> = _searchSelectMode.asStateFlow()

    fun toggleSearchSelectMode() {
        _searchSelectMode.value = !_searchSelectMode.value
        if (!_searchSelectMode.value) _selectedVideos.value = emptySet()
    }

    fun exitSearchSelectMode() {
        _searchSelectMode.value = false
        _selectedVideos.value = emptySet()
    }

    // ── Bulk quality picker ───────────────────────────────────────────────────

    // List of (searchResult, videoInfo) pairs ready for quality selection
    private val _bulkQualityItems = MutableStateFlow<List<Pair<YoutubeSearchResult, YoutubeVideoInfo>>?>(null)
    val bulkQualityItems: StateFlow<List<Pair<YoutubeSearchResult, YoutubeVideoInfo>>?> = _bulkQualityItems.asStateFlow()

    private val _bulkQualityLoading = MutableStateFlow(false)
    val bulkQualityLoading: StateFlow<Boolean> = _bulkQualityLoading.asStateFlow()

    // Quality labels that every selected video has in common
    private val _bulkCommonQualityLabels = MutableStateFlow<List<String>>(emptyList())
    val bulkCommonQualityLabels: StateFlow<List<String>> = _bulkCommonQualityLabels.asStateFlow()

    private val _bulkCommonAudioOptions = MutableStateFlow<List<YoutubeAudioOption>>(emptyList())
    val bulkCommonAudioOptions: StateFlow<List<YoutubeAudioOption>> = _bulkCommonAudioOptions.asStateFlow()

    /**
     * Called when user taps "Download X Selected".
     * Fetches video info for every selected video in parallel, then
     * intersects their quality labels and exposes results for the picker sheet.
     */
    fun initBulkDownload(results: List<YoutubeSearchResult>) {
        val selected = _selectedVideos.value
        val toFetch = results.filter { selected.contains(it.url) }
        if (toFetch.isEmpty()) return

        exitSearchSelectMode()
        _bulkQualityLoading.value = true
        _bulkQualityItems.value  = null

        viewModelScope.launch(Dispatchers.IO) {
            val loaded = mutableListOf<Pair<YoutubeSearchResult, YoutubeVideoInfo>>()
            toFetch.forEach { result ->
                try {
                    val info = YoutubeDownloadManager.getVideoInfo(result.url)
                    loaded.add(result to info)
                } catch (_: Exception) {}
            }

            // Find common quality labels
            val commonLabels: List<String> = if (loaded.isEmpty()) {
                emptyList()
            } else {
                loaded
                    .map { (_, info) -> info.qualities.map { it.label }.toSet() }
                    .reduce { acc, set -> acc intersect set }
                    .toList()
            }
            val commonAudioLabels: Set<String> = if (loaded.isEmpty()) {
                emptySet()
            } else {
                loaded
                    .map { (_, info) -> info.audioOptions.map { it.label }.toSet() }
                    .reduce { acc, set -> acc intersect set }
            }
            val commonAudioOptions = loaded.firstOrNull()?.second?.audioOptions
                ?.filter { it.label in commonAudioLabels }
                .orEmpty()

            withContext(Dispatchers.Main) {
                _bulkQualityItems.value = loaded
                _bulkCommonQualityLabels.value = commonLabels
                _bulkCommonAudioOptions.value = commonAudioOptions
                _bulkQualityLoading.value = false
            }
        }
    }

    /**
     * Called when the user picks a quality in the bulk picker sheet.
     * Starts all queued downloads simultaneously at the chosen quality label.
     */
    fun executeBulkDownload(qualityLabel: String, audioLabel: String? = null) {
        val items = _bulkQualityItems.value ?: return
        _bulkQualityItems.value = null

        items.forEach { (result, info) ->
            val audio = audioLabel?.let { label ->
                info.audioOptions.firstOrNull { it.label == label }
            } ?: info.audioOptions.firstOrNull()
            val quality = info.qualities.firstOrNull { it.label == qualityLabel }
                ?: info.qualities.firstOrNull { !it.isAudioOnly }
                ?: info.qualities.firstOrNull()
                ?: return@forEach
            downloadSingle(
                result.url,
                quality.withAudio(audio),
                result.title,
                result.channelName,
                result.thumbnailUrl
            )
        }
    }

    fun cancelBulkDownload() {
        _bulkQualityItems.value = null
        _bulkCommonAudioOptions.value = emptyList()
        _bulkQualityLoading.value = false
    }

    fun pauseAllDownloads() {
        val ctx = getApplication<Application>()
        ctx.startService(Intent(ctx, YoutubeDownloadService::class.java).apply {
            action = YoutubeDownloadService.ACTION_PAUSE_ALL
        })
    }

    fun resumeAllDownloads() {
        val ctx = getApplication<Application>()
        ctx.startService(Intent(ctx, YoutubeDownloadService::class.java).apply {
            action = YoutubeDownloadService.ACTION_RESUME_ALL
        })
    }

    fun refreshHistory() {
        _ytHistory.value = YoutubeDownloadHistoryManager.getAll(getApplication())
    }

    fun clearYtHistory() {
        YoutubeDownloadHistoryManager.clear(getApplication())
        _ytHistory.value = emptyList()
    }

    fun removeYtHistoryEntry(id: String) {
        YoutubeDownloadHistoryManager.removeById(getApplication(), id)
        _ytHistory.value = YoutubeDownloadHistoryManager.getAll(getApplication())
    }

    fun setVideoDownloadPath(path: String) {
        _videoDownloadPath.value = path
        sharedPref.storeDownloadPath(path)
    }

    fun onQueryChange(q: String) {
        _query.value = q
    }

    fun showToast(message: String) { _toast.value = message }

    fun clearToast() { _toast.value = null }

    fun search() {
        val q = _query.value.trim()
        if (q.isEmpty()) return
        val requestId = ++searchRequestId
        activeSearchSession = null
        _uiState.value = YoutubeUiState.Loading
        viewModelScope.launch(Dispatchers.IO) {
            try {
                when (YoutubeDownloadManager.detectUrlType(q)) {
                    YoutubeDownloadManager.UrlType.VIDEO -> {
                        val info = YoutubeDownloadManager.getVideoInfo(q)
                        withContext(Dispatchers.Main) {
                            if (searchRequestId != requestId) return@withContext
                            initializeSelection(q, info)
                            _uiState.value = YoutubeUiState.SingleVideo(info)
                        }
                    }
                    YoutubeDownloadManager.UrlType.PLAYLIST -> {
                        val info = YoutubeDownloadManager.getPlaylistInfo(q)
                        withContext(Dispatchers.Main) {
                            if (searchRequestId != requestId) return@withContext
                            _selectedVideos.value = info.videos.map { it.url }.toSet()
                            _uiState.value = YoutubeUiState.PlaylistResult(info)
                        }
                    }
                    YoutubeDownloadManager.UrlType.SEARCH -> {
                        val session = YoutubeDownloadManager.createSearchSession(q)
                        val firstPage = session.loadInitialPage()
                        withContext(Dispatchers.Main) {
                            if (searchRequestId != requestId) return@withContext
                            activeSearchSession = session
                            _uiState.value = YoutubeUiState.SearchResults(
                                results = firstPage.results,
                                hasMore = firstPage.hasNextPage
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    if (searchRequestId != requestId) return@withContext
                    _uiState.value = YoutubeUiState.Error(e.message ?: "Unknown error")
                }
            }
        }
    }

    fun loadMoreSearchResults() {
        val current = _uiState.value as? YoutubeUiState.SearchResults ?: return
        val session = activeSearchSession ?: return
        if (current.isLoadingMore || !current.hasMore) return

        _uiState.value = current.copy(isLoadingMore = true)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val nextPage = session.loadNextPage()
                withContext(Dispatchers.Main) {
                    if (activeSearchSession !== session) return@withContext
                    val latest = _uiState.value as? YoutubeUiState.SearchResults ?: return@withContext
                    _uiState.value = latest.copy(
                        results = (latest.results + nextPage.results)
                            .distinctBy { it.url },
                        isLoadingMore = false,
                        hasMore = nextPage.hasNextPage
                    )
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    if (activeSearchSession !== session) return@withContext
                    val latest = _uiState.value as? YoutubeUiState.SearchResults ?: return@withContext
                    _uiState.value = latest.copy(isLoadingMore = false)
                    _toast.value = "Could not load more YouTube results"
                }
            }
        }
    }

    fun toggleVideoSelection(url: String) {
        val current = _selectedVideos.value.toMutableSet()
        if (current.contains(url)) current.remove(url) else current.add(url)
        _selectedVideos.value = current
    }

    fun selectAllVideos(urls: List<String>) {
        _selectedVideos.value = urls.toSet()
    }

    fun deselectAllVideos() {
        _selectedVideos.value = emptySet()
    }

    fun setQualityForVideo(url: String, quality: VideoQualityOption) {
        val audio = _selectedAudioOptions.value[url]
        _selectedQualities.value = _selectedQualities.value.toMutableMap().apply {
            put(url, quality.withAudio(audio))
        }
    }

    fun setAudioForVideo(url: String, audio: YoutubeAudioOption) {
        _selectedAudioOptions.value = _selectedAudioOptions.value.toMutableMap().apply {
            put(url, audio)
        }
        _selectedQualities.value[url]?.let { quality ->
            _selectedQualities.value = _selectedQualities.value.toMutableMap().apply {
                put(url, quality.withAudio(audio))
            }
        }
    }

    fun initializeSelection(url: String, info: YoutubeVideoInfo) {
        val audio = _selectedAudioOptions.value[url] ?: info.audioOptions.firstOrNull()
        if (audio != null) {
            _selectedAudioOptions.value = _selectedAudioOptions.value.toMutableMap().apply {
                put(url, audio)
            }
        }
        if (!_selectedQualities.value.containsKey(url)) {
            val quality = info.qualities.firstOrNull { !it.isAudioOnly }
                ?: info.qualities.firstOrNull()
            if (quality != null) {
                _selectedQualities.value = _selectedQualities.value.toMutableMap().apply {
                    put(url, quality.withAudio(audio))
                }
            }
        }
    }

    fun copyLink(url: String) {
        val clipboard = getApplication<Application>()
            .getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("YouTube link", url))
        _toast.value = "Link copied"
    }

    fun loadVideoInfoForResult(
        result: YoutubeSearchResult,
        onLoaded: (YoutubeVideoInfo) -> Unit,
        onError: (String) -> Unit = {},
        resolveStreamSizes: Boolean = false
    ) {
        if (!resolveStreamSizes) {
            synchronized(playbackInfoCache) {
                playbackInfoCache[result.url]?.let { cached ->
                    onLoaded(cached)
                    return
                }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                // Playback only needs stream URLs. Resolving byte sizes performs
                // a HEAD request for every available stream and made first play
                // unnecessarily slow. Download/quality-picker callers opt in
                // so playback-only cached metadata is never shown as download
                // metadata with "Size unavailable".
                val info = YoutubeDownloadManager.getVideoInfo(
                    result.url,
                    resolveStreamSizes = resolveStreamSizes
                )
                synchronized(playbackInfoCache) {
                    playbackInfoCache[result.url] = info
                }
                withContext(Dispatchers.Main) {
                    initializeSelection(result.url, info)
                    onLoaded(info)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    onError(e.message ?: "Unable to load video streams")
                }
            }
        }
    }

    fun prefetchPlaybackInfo(
        results: List<YoutubeSearchResult>,
        onLoaded: (YoutubeSearchResult, YoutubeVideoInfo) -> Unit = { _, _ -> }
    ) {
        val cached = results.mapNotNull { result ->
            synchronized(playbackInfoCache) {
                playbackInfoCache[result.url]?.let { result to it }
            }
        }
        if (cached.isNotEmpty()) {
            viewModelScope.launch(Dispatchers.Main) {
                cached.forEach { (result, info) -> onLoaded(result, info) }
            }
        }

        val pending = results.filter { result ->
            synchronized(playbackInfoCache) { !playbackInfoCache.containsKey(result.url) }
        }
        if (pending.isEmpty()) return

        viewModelScope.launch(Dispatchers.IO) {
            // Keep this sequential and bounded. Parallel extractor requests can
            // trigger YouTube throttling and make the active player less stable.
            pending.take(4).forEach { result ->
                try {
                    val info = YoutubeDownloadManager.getVideoInfo(
                        result.url,
                        resolveStreamSizes = false
                    )
                    synchronized(playbackInfoCache) {
                        playbackInfoCache[result.url] = info
                    }
                    withContext(Dispatchers.Main) {
                        onLoaded(result, info)
                    }
                } catch (_: Exception) {
                    // Prefetch is opportunistic. The normal tap path retries
                    // extraction and reports a visible error if it also fails.
                }
            }
        }
    }

    fun downloadSingle(
        url: String,
        quality: VideoQualityOption,
        title: String,
        channel: String,
        thumbnailUrl: String? = null
    ) {
        val ctx = getApplication<Application>()
        val downloadPath = _videoDownloadPath.value
        val outputPath = if (quality.isAudioOnly) {
            "$downloadPath/${sanitize(title)}.mp3"
        } else {
            val videoDir = "$downloadPath/YouTube Videos"
            File(videoDir).mkdirs()
            "$videoDir/${sanitize(title)}.mp4"
        }

        val current = _activeDownloads.value.toMutableMap()
        current[outputPath] = ActiveDownload(
            outputPath = outputPath,
            title = title,
            progress = 0,
            isAudioOnly = quality.isAudioOnly
        )
        _activeDownloads.value = current

        val intent = Intent(ctx, YoutubeDownloadService::class.java).apply {
            action = YoutubeDownloadService.ACTION_DOWNLOAD
            putExtra(YoutubeDownloadService.EXTRA_STREAM_URL, quality.streamUrl)
            putExtra(YoutubeDownloadService.EXTRA_AUDIO_URL, quality.audioStreamUrl)
            putExtra(YoutubeDownloadService.EXTRA_TITLE, title)
            putExtra(YoutubeDownloadService.EXTRA_CHANNEL, channel)
            putExtra(YoutubeDownloadService.EXTRA_THUMBNAIL_URL, thumbnailUrl)
            putExtra(YoutubeDownloadService.EXTRA_OUTPUT_PATH, outputPath)
            putExtra(YoutubeDownloadService.EXTRA_IS_AUDIO_ONLY, quality.isAudioOnly)
            putExtra(YoutubeDownloadService.EXTRA_NEEDS_MUX, quality.needsMuxing)
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            ctx.startForegroundService(intent)
        } else {
            ctx.startService(intent)
        }
    }

    fun downloadSelected(
        videos: List<YoutubeSearchResult>,
        defaultQualityLabel: String = "720p"
    ) {
        val selected = _selectedVideos.value
        val toDownload = videos.filter { selected.contains(it.url) }
        viewModelScope.launch(Dispatchers.IO) {
            toDownload.forEach { result ->
                try {
                    val info = YoutubeDownloadManager.getVideoInfo(result.url)
                    val quality = info.qualities.firstOrNull { it.label == defaultQualityLabel }
                        ?: info.qualities.firstOrNull { !it.isAudioOnly }
                        ?: info.qualities.firstOrNull()
                        ?: return@forEach
                    withContext(Dispatchers.Main) {
                        downloadSingle(
                            result.url,
                            quality,
                            result.title,
                            result.channelName,
                            result.thumbnailUrl
                        )
                    }
                } catch (_: Exception) {}
            }
        }
    }

    private fun sanitize(name: String) = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(100)
}

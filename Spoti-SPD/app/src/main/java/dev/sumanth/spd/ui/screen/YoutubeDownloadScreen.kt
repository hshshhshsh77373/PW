package dev.sumanth.spd.ui.screen

import android.os.Environment
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import dev.sumanth.spd.model.SharedLinkDestination
import dev.sumanth.spd.model.SharedLinkRequest
import dev.sumanth.spd.ui.viewmodel.ActiveDownload
import dev.sumanth.spd.ui.component.YoutubeOnlinePlayer
import dev.sumanth.spd.ui.component.YoutubeOnlinePlayerState
import dev.sumanth.spd.ui.viewmodel.YoutubeDownloadViewModel
import dev.sumanth.spd.ui.viewmodel.YoutubeUiState
import dev.sumanth.spd.utils.YoutubeAudioOption
import dev.sumanth.spd.utils.VideoQualityOption
import dev.sumanth.spd.utils.YoutubeSearchResult
import dev.sumanth.spd.utils.YoutubeVideoInfo
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun YoutubeDownloadScreen(
    ytViewModel: YoutubeDownloadViewModel = viewModel(),
    onlinePlayerState: YoutubeOnlinePlayerState? = null,
    sharedLinkRequest: SharedLinkRequest? = null,
    onSharedLinkHandled: (Long) -> Unit = {}
) {
    val sharedOnlinePlayerState = onlinePlayerState ?: remember { YoutubeOnlinePlayerState() }
    val query by ytViewModel.query.collectAsState()
    val uiState by ytViewModel.uiState.collectAsState()
    val selectedVideos by ytViewModel.selectedVideos.collectAsState()
    val selectedQualities by ytViewModel.selectedQualities.collectAsState()
    val selectedAudioOptions by ytViewModel.selectedAudioOptions.collectAsState()
    val activeDownloads by ytViewModel.activeDownloads.collectAsState()
    val isPausedAll by ytViewModel.isPausedAll.collectAsState()
    val toast by ytViewModel.toast.collectAsState()
    val videoDownloadPath by ytViewModel.videoDownloadPath.collectAsState()
    val searchSelectMode by ytViewModel.searchSelectMode.collectAsState()

    val liveDownloads = activeDownloads.values.filter { !it.done && !it.failed }

    val bulkQualityItems by ytViewModel.bulkQualityItems.collectAsState()
    val bulkQualityLoading by ytViewModel.bulkQualityLoading.collectAsState()
    val bulkCommonQualityLabels by ytViewModel.bulkCommonQualityLabels.collectAsState()
    val bulkCommonAudioOptions by ytViewModel.bulkCommonAudioOptions.collectAsState()

    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val searchListState = rememberLazyListState()

    LaunchedEffect(sharedLinkRequest?.id) {
        val request = sharedLinkRequest ?: return@LaunchedEffect
        if (request.destination == SharedLinkDestination.YOUTUBE) {
            ytViewModel.onQueryChange(request.url)
            keyboard?.hide()
            ytViewModel.search()
        }
        onSharedLinkHandled(request.id)
    }

    val downloadFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        uri?.let {
            val path = it.path?.let { p ->
                val raw = p.removePrefix("/tree/primary:")
                "${Environment.getExternalStorageDirectory().absolutePath}/$raw"
            } ?: videoDownloadPath
            ytViewModel.setVideoDownloadPath(path)
        }
    }

    LaunchedEffect(toast) {
        if (toast != null) {
            kotlinx.coroutines.delay(3000)
            ytViewModel.clearToast()
        }
    }

    LaunchedEffect(searchListState, uiState) {
        snapshotFlow {
            val layoutInfo = searchListState.layoutInfo
            val lastVisibleItem = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            lastVisibleItem to layoutInfo.totalItemsCount
        }
            .distinctUntilChanged()
            .collect { (lastVisibleItem, totalItems) ->
                if (totalItems > 0 && lastVisibleItem >= totalItems - 4) {
                    ytViewModel.loadMoreSearchResults()
                }
            }
    }

    var qualitySheetVideo by remember { mutableStateOf<YoutubeVideoInfo?>(null) }
    var qualitySheetUrl by remember { mutableStateOf<String?>(null) }
    val qualitySheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var showHistory by remember { mutableStateOf(false) }
    var showWatchHistory by remember { mutableStateOf(false) }
    BackHandler(enabled = showHistory || showWatchHistory) {
        showHistory = false
        showWatchHistory = false
    }

    fun playOnlineResult(
        result: YoutubeSearchResult,
        index: Int,
        queue: List<YoutubeSearchResult>,
        resumePositionMs: Long = 0L
    ) {
        val requestId = sharedOnlinePlayerState.beginRequest()
        sharedOnlinePlayerState.queue = queue
        sharedOnlinePlayerState.currentIndex = index
        sharedOnlinePlayerState.resumePositionMs = resumePositionMs
        sharedOnlinePlayerState.prefetchedInfo = emptyMap()
        sharedOnlinePlayerState.loading = true
        sharedOnlinePlayerState.info = null
        ytViewModel.loadVideoInfoForResult(
            result = result,
            onLoaded = {
                if (sharedOnlinePlayerState.isCurrentRequest(requestId)) {
                    sharedOnlinePlayerState.info = it
                    sharedOnlinePlayerState.loading = false
                    ytViewModel.prefetchPlaybackInfo(
                        queue.drop(index + 1),
                        onLoaded = { prefetchedResult, prefetched ->
                            if (sharedOnlinePlayerState.isCurrentRequest(requestId)) {
                                sharedOnlinePlayerState.prefetchedInfo =
                                    sharedOnlinePlayerState.prefetchedInfo +
                                        (prefetchedResult.url to prefetched)
                            }
                        }
                    )
                }
            },
            onError = {
                if (sharedOnlinePlayerState.isCurrentRequest(requestId)) {
                    sharedOnlinePlayerState.loading = false
                    ytViewModel.showToast("Could not play this video")
                }
            }
        )
    }

    sharedOnlinePlayerState.onQueueItemSelected = { nextIndex ->
        sharedOnlinePlayerState.queue.getOrNull(nextIndex)?.let {
            playOnlineResult(it, nextIndex, sharedOnlinePlayerState.queue)
        }
    }
    val currentOnlineUrl = sharedOnlinePlayerState.queue
        .getOrNull(sharedOnlinePlayerState.currentIndex)
        ?.url
        ?: sharedOnlinePlayerState.info?.url

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                state = searchListState,
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                if (!sharedOnlinePlayerState.isActive) {
                    item {
                        YtHeader(
                            downloadPath = videoDownloadPath,
                            onChangeFolder = { downloadFolderLauncher.launch(null) },
                            onHistoryClick = { showHistory = true },
                            onWatchHistoryClick = { showWatchHistory = true }
                        )
                    }
                }

                stickyHeader {
                    SearchBar(
                        query = query,
                        onQueryChange = ytViewModel::onQueryChange,
                        onSearch = {
                            keyboard?.hide()
                            ytViewModel.search()
                        },
                        onClear = { ytViewModel.onQueryChange("") }
                    )
                }

            if (liveDownloads.isNotEmpty()) {
                item {
                    ActiveDownloadsBanner(
                        count = liveDownloads.size,
                        isPausedAll = isPausedAll,
                        onPauseResume = {
                            if (isPausedAll) ytViewModel.resumeAllDownloads()
                            else ytViewModel.pauseAllDownloads()
                        },
                        onCancelAll = {
                            liveDownloads.forEach { ytViewModel.cancelDownload(it.outputPath) }
                        }
                    )
                }
            }

            when (val state = uiState) {
                is YoutubeUiState.Loading -> {
                    item {
                        Box(
                            modifier = Modifier.fillMaxWidth().height(300.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                                Spacer(modifier = Modifier.height(12.dp))
                                Text("Fetching from YouTube…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }

                is YoutubeUiState.Error -> {
                    item {
                        ErrorCard(message = state.message)
                    }
                }

                is YoutubeUiState.SearchResults -> {
                    item {
                        // Header row: result count + select mode controls
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (searchSelectMode && selectedVideos.isNotEmpty())
                                    "${selectedVideos.size} selected"
                                else "${state.results.size} results",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (searchSelectMode && selectedVideos.isNotEmpty())
                                    MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.weight(1f))
                            if (searchSelectMode) {
                                // Select All button
                                TextButton(onClick = {
                                    if (selectedVideos.size == state.results.size)
                                        ytViewModel.deselectAllVideos()
                                    else
                                        ytViewModel.selectAllVideos(state.results.map { it.url })
                                }) {
                                    Icon(
                                        if (selectedVideos.size == state.results.size)
                                            Icons.Default.DoneAll else Icons.Default.CheckBoxOutlineBlank,
                                        null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        if (selectedVideos.size == state.results.size) "Deselect All" else "Select All",
                                        fontSize = 12.sp
                                    )
                                }
                                // Done / close select mode
                                IconButton(onClick = ytViewModel::exitSearchSelectMode, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Default.Close, "Exit select", modifier = Modifier.size(18.dp))
                                }
                            } else {
                                // Enter select mode
                                TextButton(onClick = ytViewModel::toggleSearchSelectMode) {
                                    Icon(Icons.Default.CheckBox, null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.width(4.dp))
                                    Text("Select", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }

                    // "Download X Selected" sticky bar
                    if (searchSelectMode && selectedVideos.isNotEmpty()) {
                        item {
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 4.dp),
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.primary
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            // Fetch video infos + show quality picker
                                            ytViewModel.initBulkDownload(state.results)
                                        }
                                        .padding(horizontal = 20.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Icon(Icons.Default.Download, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(20.dp))
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        "Download ${selectedVideos.size} Selected — Pick Quality",
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp
                                    )
                                }
                            }
                        }
                    }

                    itemsIndexed(state.results) { resultIndex, result ->
                        val download = activeDownloads.values.firstOrNull { d -> d.title == result.title }
                        val isSelected = selectedVideos.contains(result.url)
                        SearchResultItem(
                            result = result,
                            activeDownload = download,
                            isSelectMode = searchSelectMode,
                            isSelected = isSelected,
                            isCurrentlyPlaying = sharedOnlinePlayerState.isActive &&
                                currentOnlineUrl == result.url,
                            isPlayerPlaying = sharedOnlinePlayerState.isPlaying,
                            onToggle = { ytViewModel.toggleVideoSelection(result.url) },
                            onCopyClick = { ytViewModel.copyLink(result.url) },
                            onCancelClick = { download?.let { ytViewModel.cancelDownload(it.outputPath) } },
                            onDownloadClick = { url ->
                                ytViewModel.loadVideoInfoForResult(result, onLoaded = { info ->
                                    val url2 = result.url
                                    qualitySheetVideo = info
                                    qualitySheetUrl = url2
                                    ytViewModel.initializeSelection(url2, info)
                                    scope.launch { qualitySheetState.show() }
                                }, resolveStreamSizes = true)
                            },
                            onPlayClick = {
                                playOnlineResult(result, resultIndex, state.results)
                            }
                        )
                    }

                    if (state.isLoadingMore) {
                        item(key = "search-loading-more") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 18.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(24.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    } else if (!state.hasMore) {
                        item(key = "search-end") {
                            Text(
                                text = "No more YouTube results",
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 18.dp),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                is YoutubeUiState.SingleVideo -> {
                    item {
                        val singleDl = activeDownloads.values.firstOrNull { it.title == state.info.title }
                        SingleVideoCard(
                            info = state.info,
                            quality = selectedQualities[state.info.url],
                            activeDownload = singleDl,
                            onPlayClick = {
                                val result = YoutubeSearchResult(
                                    url = state.info.url,
                                    title = state.info.title,
                                    channelName = state.info.channelName,
                                    thumbnailUrl = state.info.thumbnailUrl,
                                    durationSec = state.info.durationSec
                                )
                                playOnlineResult(
                                    result = result,
                                    index = 0,
                                    queue = listOf(result)
                                )
                            },
                            onCopyClick = { ytViewModel.copyLink(state.info.url) },
                            onQualityClick = {
                                qualitySheetVideo = state.info
                                qualitySheetUrl = state.info.url
                                ytViewModel.initializeSelection(state.info.url, state.info)
                                scope.launch { qualitySheetState.show() }
                            },
                            onCancelClick = { singleDl?.let { ytViewModel.cancelDownload(it.outputPath) } },
                            onDownloadClick = {
                                val q = selectedQualities[state.info.url] ?: return@SingleVideoCard
                                 ytViewModel.downloadSingle(
                                     state.info.url,
                                     q,
                                     state.info.title,
                                     state.info.channelName,
                                     state.info.thumbnailUrl
                                 )
                            }
                        )
                    }
                }

                is YoutubeUiState.PlaylistResult -> {
                    item {
                        PlaylistHeader(
                            info = state.info,
                            selectedCount = selectedVideos.size,
                            totalCount = state.info.videos.size,
                            onSelectAll = { ytViewModel.selectAllVideos(state.info.videos.map { it.url }) },
                            onDeselectAll = ytViewModel::deselectAllVideos,
                            onDownloadSelected = { ytViewModel.downloadSelected(state.info.videos) }
                        )
                    }
                    items(state.info.videos) { video ->
                        val isSelected = selectedVideos.contains(video.url)
                        val download = activeDownloads.values.firstOrNull { it.title == video.title }
                        PlaylistVideoItem(
                            video = video,
                            isSelected = isSelected,
                            activeDownload = download,
                            onToggle = { ytViewModel.toggleVideoSelection(video.url) },
                            onCopyClick = { ytViewModel.copyLink(video.url) },
                            onCancelClick = { download?.let { ytViewModel.cancelDownload(it.outputPath) } },
                            onDownloadClick = {
                                ytViewModel.loadVideoInfoForResult(video, onLoaded = { info ->
                                    qualitySheetVideo = info
                                    qualitySheetUrl = video.url
                                    ytViewModel.initializeSelection(video.url, info)
                                    scope.launch { qualitySheetState.show() }
                                }, resolveStreamSizes = true)
                            }
                        )
                    }
                }

                is YoutubeUiState.Idle -> {
                    item {
                        IdleHint()
                    }
                }
            }

                item { Spacer(modifier = Modifier.height(80.dp)) }
            }
        }

        toast?.let { msg ->
            AnimatedVisibility(
                visible = true,
                enter = fadeIn() + slideInVertically { it },
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.primary,
                    shadowElevation = 8.dp
                ) {
                    Text(
                        text = msg,
                        color = MaterialTheme.colorScheme.onPrimary,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
                    )
                }
            }
        }
    }

    if (qualitySheetVideo != null && qualitySheetUrl != null) {
        ModalBottomSheet(
            onDismissRequest = {
                qualitySheetVideo = null
                qualitySheetUrl = null
            },
            sheetState = qualitySheetState,
            sheetGesturesEnabled = false,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        ) {
            val info = qualitySheetVideo!!
            val url = qualitySheetUrl!!
            QualityPickerSheet(
                info = info,
                selectedQuality = selectedQualities[url],
                selectedAudio = selectedAudioOptions[url] ?: info.audioOptions.firstOrNull(),
                onQualitySelect = { ytViewModel.setQualityForVideo(url, it) },
                onAudioSelect = { ytViewModel.setAudioForVideo(url, it) },
                onDownload = { q ->
                     ytViewModel.downloadSingle(
                         url,
                         q,
                         info.title,
                         info.channelName,
                         info.thumbnailUrl
                     )
                    qualitySheetVideo = null
                    qualitySheetUrl = null
                    scope.launch { qualitySheetState.hide() }
                }
            )
        }
    }

    // ── Bulk quality loading overlay ──────────────────────────────────────────
    if (bulkQualityLoading) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { ytViewModel.cancelBulkDownload() },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.6f)),
                contentAlignment = Alignment.Center
            ) {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
                ) {
                    Column(
                        modifier = Modifier.padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                        Text("Fetching video info…", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Finding qualities available for all selected videos",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            }
        }
    }

    // ── Bulk quality picker sheet ─────────────────────────────────────────────
    if (bulkQualityItems != null) {
        val bulkSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { ytViewModel.cancelBulkDownload() },
            sheetState = bulkSheetState,
            sheetGesturesEnabled = false,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        ) {
            BulkQualityPickerSheet(
                videoCount = bulkQualityItems!!.size,
                commonQualityLabels = bulkCommonQualityLabels,
                commonAudioOptions = bulkCommonAudioOptions,
                onDownload = { label, audio ->
                    ytViewModel.executeBulkDownload(label, audio)
                    scope.launch { bulkSheetState.hide() }
                },
                onDismiss = { ytViewModel.cancelBulkDownload() }
            )
        }
    }

    if (showHistory) {
        YoutubeDownloadHistoryScreen(
            ytViewModel = ytViewModel,
            onDismiss = { showHistory = false }
        )
    }
    if (showWatchHistory) {
        YoutubeWatchHistoryScreen(
            onDismiss = { showWatchHistory = false },
            onPlay = { entry ->
                showWatchHistory = false
                val result = YoutubeSearchResult(
                    url = entry.url,
                    title = entry.title,
                    channelName = entry.channelName,
                    thumbnailUrl = entry.thumbnailUrl,
                    durationSec = entry.durationSec
                )
                playOnlineResult(
                    result = result,
                    index = 0,
                    queue = listOf(result),
                    resumePositionMs = entry.positionMs
                )
            }
        )
    }
}

@Composable
private fun YtHeader(
    downloadPath: String,
    onChangeFolder: () -> Unit,
    onHistoryClick: () -> Unit = {},
    onWatchHistoryClick: () -> Unit = {}
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                androidx.compose.ui.graphics.Brush.verticalGradient(
                    listOf(
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.28f),
                        MaterialTheme.colorScheme.background
                    )
                )
            )
            .padding(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.PlayCircle, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(28.dp))
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("YouTube Downloader", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
                Text("Search or paste a video/playlist URL", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                IconButton(onClick = onWatchHistoryClick) {
                    Icon(
                        Icons.Default.History,
                        contentDescription = "Watch history",
                        tint = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.85f),
                        modifier = Modifier.size(24.dp)
                    )
                }
                IconButton(onClick = onHistoryClick) {
                    Icon(
                        Icons.Default.Download,
                        contentDescription = "Download history",
                        tint = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.85f),
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }

        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.72f),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Folder,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = downloadPath,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = onChangeFolder,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = "Change download folder",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchBar(query: String, onQueryChange: (String) -> Unit, onSearch: () -> Unit, onClear: () -> Unit) {
    val context = LocalContext.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.weight(1f),
            placeholder = { Text("Search or paste YouTube URL…") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = onClear) {
                        Icon(Icons.Default.Clear, contentDescription = "Clear")
                    }
                } else {
                    IconButton(onClick = {
                        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                                as android.content.ClipboardManager
                        val text = clipboard.primaryClip?.getItemAt(0)?.text?.toString()
                        if (!text.isNullOrBlank()) onQueryChange(text.trim())
                    }) {
                        Icon(Icons.Default.ContentPaste, contentDescription = "Paste", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearch() }),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MaterialTheme.colorScheme.primary,
                unfocusedBorderColor = MaterialTheme.colorScheme.outline
            )
        )
        Spacer(modifier = Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.primary)
                .clickable { onSearch() },
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Default.Search, contentDescription = "Search", tint = MaterialTheme.colorScheme.onPrimary)
        }
    }
}

@Composable
private fun ActiveDownloadsBanner(
    count: Int,
    isPausedAll: Boolean,
    onPauseResume: () -> Unit,
    onCancelAll: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 4.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isPausedAll) {
                Icon(Icons.Default.Pause, null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(18.dp))
            } else {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            }
            Spacer(Modifier.width(10.dp))
            Text(
                if (isPausedAll) "Paused — $count download${if (count != 1) "s" else ""}"
                else "$count download${if (count != 1) "s" else ""} in progress",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = if (isPausedAll) MaterialTheme.colorScheme.primary.copy(alpha = 0.15f) else MaterialTheme.colorScheme.secondary.copy(alpha = 0.15f),
                modifier = Modifier.clickable { onPauseResume() }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        if (isPausedAll) Icons.Default.PlayArrow else Icons.Default.Pause,
                        null,
                        tint = if (isPausedAll) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        if (isPausedAll) "Resume" else "Pause",
                        color = if (isPausedAll) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            Spacer(Modifier.width(6.dp))
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                modifier = Modifier.clickable { onCancelAll() }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Icons.Default.Close, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(12.dp))
                    Text("All", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun SearchResultItem(
    result: YoutubeSearchResult,
    activeDownload: ActiveDownload?,
    isSelectMode: Boolean = false,
    isSelected: Boolean = false,
    isCurrentlyPlaying: Boolean = false,
    isPlayerPlaying: Boolean = false,
    onToggle: () -> Unit = {},
    onCopyClick: () -> Unit = {},
    onCancelClick: (() -> Unit)? = null,
    onDownloadClick: (String) -> Unit,
    onPlayClick: () -> Unit = {}
) {
    val cardBg = when {
        isSelected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
        else -> MaterialTheme.colorScheme.surfaceContainer
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 5.dp)
            .then(
                if (isSelectMode) Modifier.clickable { onToggle() }
                else Modifier.clickable { onPlayClick() }
            ),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = cardBg)
    ) {
        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {

            // Checkbox in select mode
            if (isSelectMode) {
                Checkbox(
                    checked = isSelected,
                    onCheckedChange = { onToggle() },
                    colors = CheckboxDefaults.colors(
                        checkedColor = MaterialTheme.colorScheme.primary,
                        uncheckedColor = MaterialTheme.colorScheme.onSurfaceVariant
                    ),
                    modifier = Modifier.size(32.dp)
                )
                Spacer(Modifier.width(4.dp))
            }

            Box(
                modifier = Modifier.size(width = 100.dp, height = 64.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                if (result.thumbnailUrl != null) {
                    AsyncImage(model = result.thumbnailUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    if (result.thumbnailUrl == null) {
                        Icon(Icons.Default.PlayCircle, contentDescription = null, tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(28.dp))
                    }
                }
                if (isCurrentlyPlaying) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.72f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            if (isPlayerPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = if (isPlayerPlaying) "Playing now" else "Paused",
                            tint = Color.White,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                }
                if (result.durationSec > 0) {
                    Surface(
                        modifier = Modifier.align(Alignment.BottomEnd).padding(3.dp),
                        shape = RoundedCornerShape(4.dp),
                        color = Color.Black.copy(alpha = 0.8f)
                    ) {
                        Text(
                            text = formatDur(result.durationSec),
                            color = Color.White,
                            fontSize = 10.sp,
                            modifier = Modifier.padding(horizontal = 3.dp, vertical = 1.dp)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(result.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(modifier = Modifier.height(2.dp))
                Text(result.channelName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                if (isCurrentlyPlaying) {
                    Spacer(modifier = Modifier.height(3.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            if (isPlayerPlaying) Icons.Default.PlayArrow else Icons.Default.Pause,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            if (isPlayerPlaying) "Playing now" else "Paused",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                if (result.viewCount != null) {
                    Text(formatViews(result.viewCount), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (activeDownload != null) {
                    Spacer(modifier = Modifier.height(4.dp))
                    val barColor = when {
                        activeDownload.done -> MaterialTheme.colorScheme.primary
                        activeDownload.paused -> MaterialTheme.colorScheme.secondary
                        else -> MaterialTheme.colorScheme.primary
                    }
                    LinearProgressIndicator(
                        progress = { activeDownload.progress / 100f },
                        modifier = Modifier.fillMaxWidth(),
                        color = barColor
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            when {
                                activeDownload.done -> "Done ✓"
                                activeDownload.failed -> "Failed"
                                activeDownload.paused -> "Paused at ${activeDownload.progress}%"
                                else -> "${activeDownload.progress}%"
                            },
                            fontSize = 10.sp,
                            color = when {
                                activeDownload.done -> MaterialTheme.colorScheme.primary
                                activeDownload.failed -> MaterialTheme.colorScheme.error
                                activeDownload.paused -> MaterialTheme.colorScheme.secondary
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                        if (activeDownload.speedBps > 0L && !activeDownload.done && !activeDownload.failed && !activeDownload.paused) {
                            Text(
                                fmtSpeedSmall(activeDownload.speedBps),
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }

            // Action button — hidden in select mode
            if (!isSelectMode) {
                Spacer(modifier = Modifier.width(6.dp))
                val isActive = activeDownload != null && !activeDownload.done && !activeDownload.failed
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onCopyClick, modifier = Modifier.size(36.dp)) {
                        Icon(
                            Icons.Default.ContentCopy,
                            contentDescription = "Copy YouTube link",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    activeDownload?.done == true -> MaterialTheme.colorScheme.primary
                                    isActive -> MaterialTheme.colorScheme.errorContainer
                                    else -> MaterialTheme.colorScheme.primary
                                }
                            )
                            .clickable {
                                if (isActive) onCancelClick?.invoke()
                                else if (activeDownload == null || activeDownload.failed) onDownloadClick(result.url)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        when {
                            isActive -> Icon(Icons.Default.Close, contentDescription = "Cancel", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp))
                            else -> Icon(Icons.Default.Download, contentDescription = "Download", tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SingleVideoCard(
    info: YoutubeVideoInfo,
    quality: VideoQualityOption?,
    activeDownload: ActiveDownload?,
    onPlayClick: () -> Unit,
    onCopyClick: () -> Unit,
    onQualityClick: () -> Unit,
    onCancelClick: (() -> Unit)? = null,
    onDownloadClick: () -> Unit
) {
    Column(modifier = Modifier.padding(16.dp)) {
        Box(
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(16.dp)).background(Color.Black)
                .clickable(onClick = onPlayClick)
        ) {
            if (info.thumbnailUrl != null) {
                AsyncImage(model = info.thumbnailUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            Icon(Icons.Default.PlayCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(48.dp).align(Alignment.Center))
        }
        Spacer(modifier = Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                info.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onCopyClick) {
                Icon(
                    Icons.Default.ContentCopy,
                    contentDescription = "Copy YouTube link",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Text(info.channelName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        if (info.durationSec > 0) Text(formatDur(info.durationSec), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

        Spacer(modifier = Modifier.height(16.dp))

        Text("Select Quality", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(modifier = Modifier.height(8.dp))
        FilledTonalButton(
            onClick = onQualityClick,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text(quality?.label ?: "Select Quality")
        }
        Spacer(modifier = Modifier.height(10.dp))

        if (activeDownload != null) {
            val barColor = when {
                activeDownload.done -> MaterialTheme.colorScheme.primary
                activeDownload.paused -> MaterialTheme.colorScheme.secondary
                else -> MaterialTheme.colorScheme.primary
            }
            LinearProgressIndicator(
                progress = { activeDownload.progress / 100f },
                modifier = Modifier.fillMaxWidth(),
                color = barColor
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    when {
                        activeDownload.done -> "Download complete ✓"
                        activeDownload.paused -> "Paused at ${activeDownload.progress}%"
                        else -> "Downloading… ${activeDownload.progress}%"
                    },
                    color = when {
                        activeDownload.done -> MaterialTheme.colorScheme.primary
                        activeDownload.paused -> MaterialTheme.colorScheme.secondary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall
                )
                if (!activeDownload.done) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                        modifier = Modifier.clickable { onCancelClick?.invoke() }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Default.Close, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(12.dp))
                            Text("Cancel", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        } else {
            Button(
                onClick = onDownloadClick,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
            ) {
                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Download")
            }
        }
    }
}

@Composable
private fun PlaylistHeader(
    info: dev.sumanth.spd.utils.YoutubePlaylistInfo,
    selectedCount: Int,
    totalCount: Int,
    onSelectAll: () -> Unit,
    onDeselectAll: () -> Unit,
    onDownloadSelected: () -> Unit
) {
    Column(modifier = Modifier.padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)).background(Color.Black)
            ) {
                if (info.thumbnailUrl != null) {
                    AsyncImage(model = info.thumbnailUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(info.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 2)
        Text(info.channelName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                Text("$totalCount videos", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = if (selectedCount == totalCount) onDeselectAll else onSelectAll) {
                Text(if (selectedCount == totalCount) "Deselect All" else "Select All ($totalCount)")
            }
            Spacer(modifier = Modifier.weight(1f))
            Button(
                onClick = onDownloadSelected,
                enabled = selectedCount > 0,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
            ) {
                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Download $selectedCount")
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    "$selectedCount / $totalCount selected",
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun PlaylistVideoItem(
    video: YoutubeSearchResult,
    isSelected: Boolean,
    activeDownload: ActiveDownload?,
    onToggle: () -> Unit,
    onCopyClick: () -> Unit = {},
    onCancelClick: (() -> Unit)? = null,
    onDownloadClick: () -> Unit
) {
    val borderColor = if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent
    val isActive = activeDownload != null && !activeDownload.done && !activeDownload.failed
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            .border(1.5.dp, borderColor, RoundedCornerShape(14.dp)),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.05f)
            else MaterialTheme.colorScheme.surfaceContainer
        )
    ) {
        Row(
            modifier = Modifier.padding(10.dp).clickable { onToggle() },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                contentDescription = null,
                tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Box(
                modifier = Modifier.size(width = 88.dp, height = 56.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                if (video.thumbnailUrl != null) {
                    AsyncImage(model = video.thumbnailUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
                if (video.durationSec > 0) {
                    Surface(
                        modifier = Modifier.align(Alignment.BottomEnd).padding(2.dp),
                        shape = RoundedCornerShape(3.dp),
                        color = Color.Black.copy(alpha = 0.8f)
                    ) {
                        Text(formatDur(video.durationSec), color = Color.White, fontSize = 9.sp, modifier = Modifier.padding(horizontal = 2.dp, vertical = 1.dp))
                    }
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(video.title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(video.channelName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                if (activeDownload != null) {
                    val barColor = when {
                        activeDownload.done -> MaterialTheme.colorScheme.primary
                        activeDownload.paused -> MaterialTheme.colorScheme.secondary
                        else -> MaterialTheme.colorScheme.primary
                    }
                    LinearProgressIndicator(
                        progress = { activeDownload.progress / 100f },
                        modifier = Modifier.fillMaxWidth().padding(top = 3.dp),
                        color = barColor
                    )
                    if (!activeDownload.done) {
                        Text(
                            if (activeDownload.paused) "Paused at ${activeDownload.progress}%"
                            else "${activeDownload.progress}%",
                            fontSize = 9.sp,
                            color = if (activeDownload.paused) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.width(4.dp))
            IconButton(onClick = onCopyClick, modifier = Modifier.size(34.dp)) {
                Icon(
                    Icons.Default.ContentCopy,
                    contentDescription = "Copy YouTube link",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
            }
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            activeDownload?.done == true -> MaterialTheme.colorScheme.primary
                            isActive -> MaterialTheme.colorScheme.errorContainer
                            else -> MaterialTheme.colorScheme.surfaceVariant
                        }
                    )
                    .clickable {
                        if (isActive) onCancelClick?.invoke()
                        else onDownloadClick()
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (isActive) Icons.Default.Close else Icons.Default.Download,
                    contentDescription = if (isActive) "Cancel" else "Download",
                    tint = when {
                        activeDownload?.done == true -> Color.Black
                        isActive -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QualityPickerSheet(
    info: YoutubeVideoInfo,
    selectedQuality: VideoQualityOption?,
    selectedAudio: YoutubeAudioOption?,
    onQualitySelect: (VideoQualityOption) -> Unit,
    onAudioSelect: (YoutubeAudioOption) -> Unit,
    onDownload: (VideoQualityOption) -> Unit
) {
    var selectedTab by remember { mutableStateOf(0) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp)) {
            Text("Choose Quality", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                info.title,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PickerPill(
                text = "Quality",
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 }
            )
            PickerPill(
                text = "Audio language",
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 }
            )
        }

        androidx.compose.foundation.lazy.LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .heightIn(max = 380.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (selectedTab == 0) {
                items(info.qualities) { q ->
                    val isSelected = q.label == selectedQuality?.label &&
                        q.streamUrl == selectedQuality?.streamUrl
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                if (isSelected) 2.dp else 0.dp,
                                if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                RoundedCornerShape(12.dp)
                            )
                            .clickable { onQualitySelect(q) },
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.1f) else MaterialTheme.colorScheme.surfaceContainer
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(q.label, fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal)
                                Text(
                                    when {
                                        q.isAudioOnly -> "Saved to Songs library as MP3"
                                        q.needsMuxing -> "Video + selected audio merged"
                                        q.fallbackVideoOnlyUrl != null -> "Video with built-in audio; alternate language uses merge"
                                        else -> "Video + built-in audio"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                formatBytes(q.sizeBytes),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp)
                            )
                            if (isSelected) {
                                Icon(
                                    Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            } else if (info.audioOptions.isEmpty()) {
                item {
                    Text(
                        "No alternate audio languages were provided by this video.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            } else {
                items(info.audioOptions) { audio ->
                    val isSelected = audio.id == selectedAudio?.id
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                if (isSelected) 2.dp else 0.dp,
                                if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                RoundedCornerShape(12.dp)
                            )
                            .clickable { onAudioSelect(audio) },
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.1f) else MaterialTheme.colorScheme.surfaceContainer
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(audio.label, fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal)
                                Text(
                                    if (audio.isDefault) "Default audio language" else "Available audio language",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                formatBytes(audio.sizeBytes),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp)
                            )
                            if (isSelected) {
                                Icon(
                                    Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp)) {
            Button(
                onClick = { selectedQuality?.let { onDownload(it) } },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                enabled = selectedQuality != null
            ) {
                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    "Download ${selectedQuality?.label ?: ""} · ${formatBytes(selectedQuality?.sizeBytes ?: -1L)}",
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun PickerPill(
    text: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(50),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
    ) {
        Text(
            text = text,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
        )
    }
}

@Composable
private fun IdleHint() {
    Column(
        modifier = Modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(Icons.Default.PlayCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(72.dp))
        Spacer(modifier = Modifier.height(16.dp))
        Text("Download YouTube Videos", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(modifier = Modifier.height(8.dp))
        Text("• Paste a YouTube video link\n• Paste a YouTube playlist link\n• Search by keyword", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ErrorCard(message: String) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
    ) {
        Text(
            "Error: $message",
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.padding(16.dp)
        )
    }
}

private fun fmtSpeedSmall(bps: Long): String = when {
    bps >= 1_048_576L -> "%.1f MB/s".format(bps / 1_048_576.0)
    bps >= 1024L -> "%.0f KB/s".format(bps / 1024.0)
    else -> "$bps B/s"
}

private fun formatDur(seconds: Long): String {
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

private fun formatViews(count: Long): String {
    return when {
        count >= 1_000_000_000 -> "%.1fB views".format(count / 1_000_000_000.0)
        count >= 1_000_000 -> "%.1fM views".format(count / 1_000_000.0)
        count >= 1_000 -> "%.1fK views".format(count / 1_000.0)
        else -> "$count views"
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "Size unavailable"
    val gb = 1024.0 * 1024.0 * 1024.0
    val mb = 1024.0 * 1024.0
    return when {
        bytes >= gb -> "%.2f GB".format(bytes / gb)
        bytes >= mb -> "%.1f MB".format(bytes / mb)
        else -> "%.0f KB".format(bytes / 1024.0)
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Bulk Quality Picker Sheet
// Shown after video infos are loaded; displays only qualities common to ALL
// selected videos.
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun BulkQualityPickerSheet(
    videoCount: Int,
    commonQualityLabels: List<String>,
    commonAudioOptions: List<YoutubeAudioOption>,
    onDownload: (String, String?) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedLabel by remember {
        mutableStateOf(
            // Auto-pick the first actual video option returned by the extractor.
            commonQualityLabels.firstOrNull { !it.contains("Audio", ignoreCase = true) }
                ?: commonQualityLabels.firstOrNull()
        )
    }
    var selectedAudioLabel by remember { mutableStateOf(commonAudioOptions.firstOrNull()?.label) }
    var selectedTab by remember { mutableStateOf(0) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(bottom = 8.dp)
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "Choose Quality for All",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    "Applies to all $videoCount selected videos",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onDismiss) {
                Icon(Icons.Default.Close, contentDescription = "Cancel")
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PickerPill("Quality", selectedTab == 0) { selectedTab = 0 }
            PickerPill("Audio language", selectedTab == 1) { selectedTab = 1 }
        }

        if (commonQualityLabels.isEmpty()) {
            // No common qualities — shouldn't normally happen
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("No common quality found", fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "The selected videos don't share any quality options.\nTry selecting fewer videos.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                    Spacer(Modifier.height(16.dp))
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
            }
        } else {
            // Quality and audio lists
            androidx.compose.foundation.lazy.LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(max = 360.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = 16.dp, vertical = 4.dp
                ),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (selectedTab == 0) {
                    items(commonQualityLabels) { label ->
                        val isSelected = label == selectedLabel
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(
                                    if (isSelected) 2.dp else 0.dp,
                                    if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                    RoundedCornerShape(12.dp)
                                )
                                .clickable { selectedLabel = label },
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = if (isSelected)
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
                                else
                                    MaterialTheme.colorScheme.surfaceContainer
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        label,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                    )
                                    Text(
                                        "Video saved to YouTube Videos folder",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (isSelected) {
                                    Icon(
                                        Icons.Default.CheckCircle,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                        }
                    }
                } else if (commonAudioOptions.isEmpty()) {
                    item {
                        Text(
                            "No common audio language is available for all selected videos.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                } else {
                    items(commonAudioOptions) { audio ->
                        val isSelected = audio.label == selectedAudioLabel
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(
                                    if (isSelected) 2.dp else 0.dp,
                                    if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                    RoundedCornerShape(12.dp)
                                )
                                .clickable { selectedAudioLabel = audio.label },
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = if (isSelected)
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
                                else
                                    MaterialTheme.colorScheme.surfaceContainer
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        audio.label,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                    )
                                    Text(
                                        if (audio.isDefault) "Default audio language" else "Audio language",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    formatBytes(audio.sizeBytes),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 8.dp)
                                )
                                if (isSelected) {
                                    Icon(
                                        Icons.Default.CheckCircle,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(4.dp))

            // Download button
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Button(
                    onClick = { selectedLabel?.let { onDownload(it, selectedAudioLabel) } },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    enabled = selectedLabel != null
                ) {
                    Icon(Icons.Default.Download, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Download $videoCount videos at ${selectedLabel ?: ""}",
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

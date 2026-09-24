package dev.sumanth.spd.ui.screen

import android.os.Environment
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import dev.sumanth.spd.model.LocalVideo
import dev.sumanth.spd.ui.component.VideoPlayerScreen
import dev.sumanth.spd.ui.viewmodel.VideoSortOrder
import dev.sumanth.spd.ui.viewmodel.YoutubeLibraryViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import androidx.compose.foundation.Image
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.asImageBitmap

private fun fmtDur(ms: Long): String {
    val s = ms / 1000
    val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

private fun fmtSize(bytes: Long): String = when {
    bytes >= 1_073_741_824L -> "%.1f GB".format(bytes / 1_073_741_824.0)
    bytes >= 1_048_576L -> "%.1f MB".format(bytes / 1_048_576.0)
    bytes >= 1024L -> "%.1f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}

@Composable
private fun VideoThumbnail(filePath: String, modifier: Modifier = Modifier) {
    val bitmap by produceState<android.graphics.Bitmap?>(initialValue = null, filePath) {
        value = withContext(Dispatchers.IO) {
            try {
                val retriever = android.media.MediaMetadataRetriever()
                retriever.setDataSource(filePath)
                val frame = retriever.getFrameAtTime(1_000_000L, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                retriever.release()
                frame
            } catch (_: Exception) { null }
        }
    }
    val bmp = bitmap
    if (bmp != null) {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier
        )
    } else {
        Icon(
            Icons.Default.VideoLibrary,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
            modifier = Modifier.size(32.dp)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun YoutubeLibraryTab(
    ytLibraryViewModel: YoutubeLibraryViewModel = viewModel(),
    showPlayer: Boolean = false
) {
    val videos by ytLibraryViewModel.filteredSortedVideos.collectAsState()
    val isScanning by ytLibraryViewModel.isScanning.collectAsState()
    val searchQuery by ytLibraryViewModel.searchQuery.collectAsState()
    val sortOrder by ytLibraryViewModel.sortOrder.collectAsState()
    val videoCount by ytLibraryViewModel.videoCount.collectAsState()
    val totalDuration by ytLibraryViewModel.totalDuration.collectAsState()
    val totalSize by ytLibraryViewModel.totalSize.collectAsState()
    val scanWholeStorage by ytLibraryViewModel.scanWholeStorage.collectAsState()
    val scanPath by ytLibraryViewModel.scanPath.collectAsState()
    val scanProgress by ytLibraryViewModel.scanProgress.collectAsState()

    var searchActive by remember { mutableStateOf(false) }
    var showSortSheet by remember { mutableStateOf(false) }
    var videoToDelete by remember { mutableStateOf<LocalVideo?>(null) }
    var playerVideo by remember { mutableStateOf<LocalVideo?>(null) }
    var playerIndex by remember { mutableStateOf(0) }

    val sortSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()

    val scanFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        uri?.let {
            val path = it.path?.let { p ->
                val raw = p.removePrefix("/tree/primary:")
                "${Environment.getExternalStorageDirectory().absolutePath}/$raw"
            } ?: scanPath
            ytLibraryViewModel.setLibraryScanPath(path)
        }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "ytFab")
    val fabRotation by infiniteTransition.animateFloat(
        initialValue = 0f, targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
        label = "ytFabRot"
    )
    val fabRot = if (isScanning) fabRotation else 0f

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            item {
                YtLibraryHeader(
                    videoCount = videoCount,
                    totalDuration = totalDuration,
                    totalSize = totalSize,
                    isScanning = isScanning,
                    scanProgress = scanProgress,
                    scanWholeStorage = scanWholeStorage,
                    scanPath = scanPath,
                    onToggleWholeStorage = { ytLibraryViewModel.setScanWholeStorage(it) },
                    onChangeFolder = { scanFolderLauncher.launch(null) }
                )
            }
            item {
                YtLibraryControls(
                    searchQuery = searchQuery,
                    searchActive = searchActive,
                    sortOrder = sortOrder,
                    onSearchToggle = { searchActive = !searchActive },
                    onQueryChange = { ytLibraryViewModel.setSearchQuery(it) },
                    onSortClick = { showSortSheet = true },
                    onClearSearch = { ytLibraryViewModel.setSearchQuery(""); searchActive = false },
                    onSortOrderChange = { ytLibraryViewModel.setSortOrder(it) }
                )
            }
            if (videos.isEmpty() && !isScanning) {
                item { YtEmptyState(onRefresh = { ytLibraryViewModel.refresh() }) }
            }
            itemsIndexed(items = videos, key = { _, v -> v.filePath }) { index, video ->
                Column {
                    AnimatedVisibility(
                        visible = true,
                        enter = fadeIn(tween(300, delayMillis = (index * 30).coerceAtMost(300))) +
                                slideInVertically(tween(300, delayMillis = (index * 30).coerceAtMost(300))) { it / 2 }
                    ) {
                        SwipeableVideoItem(
                            video = video,
                            onTap = {
                                playerVideo = video
                                playerIndex = index
                            },
                            onFavorite = { ytLibraryViewModel.toggleFavorite(video) },
                            onDelete = { videoToDelete = video }
                        )
                    }
                }
            }
            item { Spacer(modifier = Modifier.height(96.dp)) }
        }

        FloatingActionButton(
            onClick = { if (!isScanning) ytLibraryViewModel.refresh() },
            modifier = Modifier.align(Alignment.BottomEnd)
                .padding(bottom = if (showPlayer) 110.dp else 24.dp, end = 16.dp),
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary
        ) {
            Icon(Icons.Filled.Refresh, contentDescription = "Refresh", modifier = Modifier.rotate(fabRot))
        }
    }

    if (videoToDelete != null) {
        AlertDialog(
            onDismissRequest = { videoToDelete = null },
            title = { Text("Delete Video") },
            text = { Text("Delete \"${videoToDelete!!.title}\"?") },
            confirmButton = {
                Button(
                    onClick = { ytLibraryViewModel.deleteVideo(videoToDelete!!); videoToDelete = null },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { videoToDelete = null }) { Text("Cancel") } }
        )
    }

    if (showSortSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSortSheet = false },
            sheetState = sortSheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        ) {
            VideoSortSheet(currentOrder = sortOrder, onSelect = {
                ytLibraryViewModel.setSortOrder(it)
                showSortSheet = false
                scope.launch { sortSheetState.hide() }
            })
        }
    }

    if (playerVideo != null) {
        VideoPlayerScreen(
            video = playerVideo!!,
            playlist = videos,
            startIndex = playerIndex,
            onDismiss = { playerVideo = null }
        )
    }
}

@Composable
private fun YtLibraryHeader(
    videoCount: Int,
    totalDuration: Long,
    totalSize: Long,
    isScanning: Boolean,
    scanProgress: Pair<Int, Int>,
    scanWholeStorage: Boolean,
    scanPath: String,
    onToggleWholeStorage: (Boolean) -> Unit,
    onChangeFolder: () -> Unit
) {
    val infiniteTransition = rememberInfiniteTransition(label = "ytHeaderPulse")
    val iconScale by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = if (isScanning) 1.15f else 1f,
        animationSpec = infiniteRepeatable(
            tween(700, easing = LinearEasing),
            repeatMode = androidx.compose.animation.core.RepeatMode.Reverse
        ),
        label = "ytIconScale"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.28f),
                        MaterialTheme.colorScheme.background
                    )
                )
            )
            .padding(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .scale(if (isScanning) iconScale else 1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.VideoLibrary,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(24.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "YouTube Library",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    "Downloaded videos",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.5f)
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Switch(
                    checked = scanWholeStorage,
                    onCheckedChange = onToggleWholeStorage,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                        checkedTrackColor = MaterialTheme.colorScheme.primary,
                        uncheckedThumbColor = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                        uncheckedTrackColor = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.2f),
                        uncheckedBorderColor = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.3f)
                    )
                )
                Text(
                    text = if (scanWholeStorage) "All storage" else "Selected",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (scanWholeStorage) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground.copy(alpha = 0.5f),
                    fontSize = 9.sp
                )
            }
        }

        AnimatedVisibility(
            visible = !scanWholeStorage,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Spacer(modifier = Modifier.height(10.dp))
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
                            text = scanPath,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.75f),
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
                                contentDescription = "Change scan folder",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            YtStatBlock(
                modifier = Modifier.weight(1f),
                icon = Icons.Default.VideoLibrary,
                label = "Videos",
                value = "$videoCount",
                accentColor = MaterialTheme.colorScheme.primary
            )
            YtStatBlock(
                modifier = Modifier.weight(1f),
                icon = Icons.Default.PlayArrow,
                label = "Duration",
                value = if (totalDuration > 0) fmtDur(totalDuration) else "—",
                accentColor = MaterialTheme.colorScheme.secondary
            )
            YtStatBlock(
                modifier = Modifier.weight(1f),
                icon = Icons.Default.Album,
                label = "Storage",
                value = if (totalSize > 0) fmtSize(totalSize) else "—",
                accentColor = MaterialTheme.colorScheme.tertiary
            )
        }

        AnimatedVisibility(
            visible = isScanning,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Spacer(modifier = Modifier.height(10.dp))
                val (done, total) = scanProgress
                LinearProgressIndicator(
                    progress = { if (total > 0) done.toFloat() / total else 0f },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.15f)
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (total > 0) "Scanned $done of $total files…" else "Scanning…",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.5f),
                    fontSize = 10.sp
                )
            }
        }
    }
}

@Composable
private fun YtStatBlock(
    modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    value: String,
    accentColor: Color = MaterialTheme.colorScheme.primary
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = accentColor.copy(alpha = 0.12f),
        tonalElevation = 2.dp
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(icon, null, tint = accentColor, modifier = Modifier.size(16.dp))
            Text(
                value,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = accentColor
            )
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun YtLibraryControls(
    searchQuery: String, searchActive: Boolean, sortOrder: VideoSortOrder,
    onSearchToggle: () -> Unit, onQueryChange: (String) -> Unit,
    onSortClick: () -> Unit, onClearSearch: () -> Unit, onSortOrderChange: (VideoSortOrder) -> Unit
) {
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(searchActive) {
        if (searchActive) {
            try { focusRequester.requestFocus() } catch (_: Exception) {}
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .animateContentSize(spring(stiffness = Spring.StiffnessMedium)),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 2.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        Icons.Filled.Search, null,
                        tint = if (searchActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp).clickable { onSearchToggle() }
                    )
                    if (searchActive) {
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = onQueryChange,
                            modifier = Modifier
                                .weight(1f)
                                .focusRequester(focusRequester),
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            singleLine = true,
                            decorationBox = { inner ->
                                if (searchQuery.isEmpty()) {
                                    Text(
                                        "Search videos, channels…",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                inner()
                            }
                        )
                        if (searchQuery.isNotEmpty()) {
                            Icon(
                                Icons.Filled.Close, null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp).clickable { onClearSearch() }
                            )
                        }
                    } else {
                        Text(
                            "Search videos, channels…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f).clickable { onSearchToggle() }
                        )
                    }
                }
            }

            Surface(
                modifier = Modifier.size(46.dp).clickable(onClick = onSortClick),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 2.dp
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Sort, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                }
            }
        }

        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val orders = listOf(
                VideoSortOrder.DATE_ADDED to "Recent",
                VideoSortOrder.TITLE_ASC to "A-Z",
                VideoSortOrder.DURATION_DESC to "Duration",
                VideoSortOrder.SIZE_DESC to "Size",
                VideoSortOrder.FAVORITES_FIRST to "Favorites"
            )
            items(orders.size) { i ->
                val (order, label) = orders[i]
                val selected = sortOrder == order
                val chipColor by animateColorAsState(
                    if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer,
                    label = "ytChipColor"
                )
                val textColor by animateColorAsState(
                    if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    label = "ytTextColor"
                )
                Surface(
                    modifier = Modifier.clickable { onSortOrderChange(order) },
                    shape = RoundedCornerShape(20.dp),
                    color = chipColor
                ) {
                    Text(
                        label,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = textColor,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                    )
                }
            }
        }
    }
}

@Composable
private fun SwipeableVideoItem(
    video: LocalVideo,
    onTap: () -> Unit,
    onFavorite: () -> Unit,
    onDelete: () -> Unit
) {
    val ctx = LocalContext.current
    var offsetX by remember { mutableFloatStateOf(0f) }
    val animatedOffset by animateFloatAsState(targetValue = offsetX, animationSpec = spring(stiffness = Spring.StiffnessMedium), label = "swipe")
    val threshold = 150f
    var showMenu by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 5.dp)
            .clip(RoundedCornerShape(16.dp))
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(86.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            if (animatedOffset < -50f) {
                Box(
                    modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.error),
                    contentAlignment = Alignment.CenterEnd
                ) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete", tint = Color.White, modifier = Modifier.padding(end = 24.dp).size(24.dp))
                }
            } else if (animatedOffset > 50f) {
                Box(
                    modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Icon(if (video.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder, contentDescription = "Favorite", tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.padding(start = 24.dp).size(24.dp))
                }
            }
        }

        Card(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(animatedOffset.roundToInt(), 0) }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            when {
                                offsetX < -threshold -> { onDelete(); offsetX = 0f }
                                offsetX > threshold -> { onFavorite(); offsetX = 0f }
                                else -> offsetX = 0f
                            }
                        },
                        onDragCancel = { offsetX = 0f },
                        onHorizontalDrag = { _, delta ->
                            offsetX = (offsetX + delta).coerceIn(-200f, 200f)
                        }
                    )
                }
                .clickable { onTap() },
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
        ) {
            Row(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                // ── Thumbnail ──────────────────────────────────────────────
                Box(
                    modifier = Modifier.size(width = 100.dp, height = 64.dp).clip(RoundedCornerShape(10.dp)).background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    VideoThumbnail(
                        filePath = video.filePath,
                        modifier = Modifier.fillMaxSize()
                    )
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Box(modifier = Modifier.size(28.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)), contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                    }
                    if (video.duration > 0) {
                        Surface(modifier = Modifier.align(Alignment.BottomEnd).padding(3.dp), shape = RoundedCornerShape(4.dp), color = Color.Black.copy(alpha = 0.8f)) {
                            Text(fmtDur(video.duration), color = Color.White, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 3.dp, vertical = 1.dp))
                        }
                    }
                }
                Spacer(modifier = Modifier.width(10.dp))
                // ── Info ───────────────────────────────────────────────────
                Column(modifier = Modifier.weight(1f)) {
                    Text(video.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (video.channelName.isNotBlank()) {
                        Text(video.channelName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                    Text(fmtSize(video.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                // ── Trailing: fav icon + 3-dot menu ───────────────────────
                if (video.isFavorite) {
                    Icon(Icons.Default.Favorite, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(2.dp))
                }
                Box {
                    IconButton(
                        onClick = { showMenu = true },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Default.MoreVert, contentDescription = "More options", modifier = Modifier.size(18.dp))
                    }
                    DropdownMenu(
                        expanded = showMenu,
                        onDismissRequest = { showMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Play as Audio") },
                            leadingIcon = { Icon(Icons.Default.AudioFile, null, tint = MaterialTheme.colorScheme.primary) },
                            onClick = {
                                showMenu = false
                                playVideoAsAudio(ctx, video)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Share") },
                            leadingIcon = { Icon(Icons.Default.Share, null) },
                            onClick = {
                                showMenu = false
                                shareVideo(ctx, video)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Copy Title") },
                            leadingIcon = { Icon(Icons.Default.ContentCopy, null) },
                            onClick = {
                                showMenu = false
                                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("title", video.title))
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                            leadingIcon = { Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error) },
                            onClick = {
                                showMenu = false
                                onDelete()
                            }
                        )
                    }
                }
            }
        }
    }
}

private fun playVideoAsAudio(ctx: Context, video: LocalVideo) {
    try {
        val prefs = ctx.getSharedPreferences("widget_song_list_prefs", Context.MODE_PRIVATE)
        val songJson = org.json.JSONArray().apply {
            put(org.json.JSONObject().apply {
                put("title", video.title)
                put("artist", video.channelName.ifBlank { "YouTube" })
                put("filePath", video.filePath)
            })
        }.toString()
        prefs.edit().putString("songs_json", songJson).apply()
        val intent = Intent(ctx, dev.sumanth.spd.service.MusicPlayerService::class.java).apply {
            action = "dev.sumanth.spd.ACTION_PLAY_SONG_INDEX"
            putExtra("extra_song_index", 0)
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            ctx.startForegroundService(intent)
        } else {
            ctx.startService(intent)
        }
    } catch (_: Exception) {}
}

private fun shareVideo(ctx: Context, video: LocalVideo) {
    try {
        val file = java.io.File(video.filePath)
        if (!file.exists()) return
        val uri = androidx.core.content.FileProvider.getUriForFile(
            ctx, "${ctx.packageName}.fileprovider", file
        )
        val mimeType = when {
            video.filePath.endsWith(".mp3", ignoreCase = true) -> "audio/mpeg"
            video.filePath.endsWith(".m4a", ignoreCase = true) -> "audio/mp4"
            video.filePath.endsWith(".webm", ignoreCase = true) -> "video/webm"
            else -> "video/mp4"
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(Intent.createChooser(intent, "Share via").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) {
        android.widget.Toast.makeText(ctx, "Share failed: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
    }
}

private fun openVideoFolder(ctx: Context, video: LocalVideo) {
    val folder = java.io.File(video.filePath).parentFile ?: return
    // Approach 1: DocumentsUI content URI (works on stock Android / Files app)
    try {
        val storagePath = "/storage/emulated/0/"
        if (folder.absolutePath.startsWith(storagePath)) {
            val relative = folder.absolutePath.removePrefix(storagePath)
            val encoded = Uri.encode(relative)
            val uri = Uri.parse("content://com.android.externalstorage.documents/document/primary:$encoded")
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "vnd.android.document/directory")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(intent)
            return
        }
    } catch (_: Exception) {}
    // Approach 2: generic file manager fallback
    try {
        @Suppress("DEPRECATION")
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.fromFile(folder), "*/*")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(intent)
    } catch (_: Exception) {}
}

@Composable
private fun YtEmptyState(onRefresh: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(48.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(Icons.Default.VideoLibrary, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(64.dp))
        Spacer(modifier = Modifier.height(16.dp))
        Text("No YouTube videos yet", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(modifier = Modifier.height(8.dp))
        Text("Download videos from the YouTube tab", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(modifier = Modifier.height(20.dp))
        TextButton(onClick = onRefresh) { Text("Refresh") }
    }
}

@Composable
private fun VideoSortSheet(currentOrder: VideoSortOrder, onSelect: (VideoSortOrder) -> Unit) {
    val options = listOf(
        VideoSortOrder.DATE_ADDED to "Date Added",
        VideoSortOrder.TITLE_ASC to "Title A–Z",
        VideoSortOrder.TITLE_DESC to "Title Z–A",
        VideoSortOrder.DURATION_DESC to "Duration (Longest)",
        VideoSortOrder.SIZE_DESC to "File Size (Largest)",
        VideoSortOrder.FAVORITES_FIRST to "Favorites First"
    )
    Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
        Text("Sort By", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(12.dp))
        options.forEach { (order, label) ->
            Row(
                modifier = Modifier.fillMaxWidth().clickable { onSelect(order) }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(selected = currentOrder == order, onClick = { onSelect(order) }, colors = RadioButtonDefaults.colors(selectedColor = MaterialTheme.colorScheme.primary))
                Spacer(modifier = Modifier.width(8.dp))
                Text(label, style = MaterialTheme.typography.bodyMedium)
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

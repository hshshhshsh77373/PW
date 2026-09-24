package dev.sumanth.spd.ui.components

import android.content.ActivityNotFoundException
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.provider.MediaStore
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import racra.compose.smooth_corner_rect_library.AbsoluteSmoothCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import dev.sumanth.spd.model.LocalSong
import kotlinx.coroutines.launch
import java.io.File

private fun formatDuration(ms: Long): String {
    val totalSec = ms / 1000
    val hours = totalSec / 3600
    val minutes = (totalSec % 3600) / 60
    val seconds = totalSec % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds)
    else "%02d:%02d".format(minutes, seconds)
}

private fun mimeTypeToFormat(mimeType: String?): String {
    return when {
        mimeType == null -> "-"
        mimeType.contains("mp3") || mimeType.contains("mpeg") -> "MP3"
        mimeType.contains("m4a") || mimeType.contains("mp4") -> "M4A"
        mimeType.contains("flac") -> "FLAC"
        mimeType.contains("wav") -> "WAV"
        mimeType.contains("ogg") -> "OGG"
        mimeType.contains("aac") -> "AAC"
        mimeType.contains("opus") -> "OPUS"
        mimeType.contains("wma") -> "WMA"
        else -> mimeType.substringAfterLast("/").uppercase()
    }
}

enum class ToneTarget {
    Ringtone, Notification, Alarm
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongOptionsBottomSheet(
    song: LocalSong,
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
    onDismiss: () -> Unit,
    onPlaySong: () -> Unit,
    onAddToQueue: () -> Unit,
    onAddNextToQueue: () -> Unit,
    onAddToPlayList: () -> Unit,
    onDeleteSong: () -> Unit,
    onEditSong: (title: String, artist: String, album: String, albumArtist: String, composer: String, genre: String, lyrics: String, trackNumber: Int, discNumber: Int?, replayGainTrackGainDb: String, replayGainAlbumGainDb: String, coverArtUpdate: CoverArtUpdate?) -> Unit,
    removeFromListTrigger: () -> Unit,
) {
    val context = LocalContext.current
    var showEditSheet by remember { mutableStateOf(false) }
    var showTonePickerDialog by remember { mutableStateOf(false) }
    var toneConfirmationTarget by remember { mutableStateOf<ToneTarget?>(null) }
    var pendingTonePermissionSong by remember { mutableStateOf<LocalSong?>(null) }
    var pendingTonePermissionTarget by remember { mutableStateOf<ToneTarget?>(null) }

    val ringtonePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        val pendingSong = pendingTonePermissionSong
        val pendingTarget = pendingTonePermissionTarget
        pendingTonePermissionSong = null
        pendingTonePermissionTarget = null
        if (pendingSong == null || pendingTarget == null) return@rememberLauncherForActivityResult
        if (Settings.System.canWrite(context)) {
            setSongAsTone(context, pendingSong, pendingTarget) { msg ->
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            }
        } else {
            Toast.makeText(context, "Permission to modify system settings was not granted.", Toast.LENGTH_LONG).show()
        }
    }

    fun requestTonePermission(songToSet: LocalSong, target: ToneTarget) {
        pendingTonePermissionSong = songToSet
        pendingTonePermissionTarget = target
        Toast.makeText(context, "Please grant permission to modify system settings.", Toast.LENGTH_LONG).show()
        try {
            ringtonePermissionLauncher.launch(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
            })
        } catch (_: ActivityNotFoundException) {
            try {
                ringtonePermissionLauncher.launch(Intent(Settings.ACTION_SETTINGS))
            } catch (e: Exception) {
                pendingTonePermissionSong = null
                pendingTonePermissionTarget = null
                Toast.makeText(context, "Failed to open settings: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun handleSetTone(target: ToneTarget) {
        if (Settings.System.canWrite(context)) {
            setSongAsTone(context, song, target) { msg ->
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            }
        } else {
            requestTonePermission(song, target)
        }
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val configuration = LocalConfiguration.current
    val safeInsets = WindowInsets.safeDrawing.asPaddingValues()
    val maxPagerHeight = (
        configuration.screenHeightDp.dp -
            safeInsets.calculateTopPadding() -
            safeInsets.calculateBottomPadding() -
            180.dp
    ).coerceAtLeast(280.dp)

    var heightAnimationEnabled by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(32)
        heightAnimationEnabled = true
    }

    val pagerState = rememberPagerState(pageCount = { 2 })
    val scope = rememberCoroutineScope()

    val evenCornerRadiusElems = 26.dp
    val albumArtShape = remember(evenCornerRadiusElems) {
        AbsoluteSmoothCornerShape(
            cornerRadiusTR = evenCornerRadiusElems, smoothnessAsPercentBR = 60, cornerRadiusBR = evenCornerRadiusElems,
            smoothnessAsPercentTL = 60, cornerRadiusTL = evenCornerRadiusElems, smoothnessAsPercentBL = 60,
            cornerRadiusBL = evenCornerRadiusElems, smoothnessAsPercentTR = 60
        )
    }
    val playButtonShape = remember(evenCornerRadiusElems) {
        AbsoluteSmoothCornerShape(
            cornerRadiusTR = evenCornerRadiusElems, smoothnessAsPercentBR = 60, cornerRadiusBR = evenCornerRadiusElems,
            smoothnessAsPercentTL = 60, cornerRadiusTL = evenCornerRadiusElems, smoothnessAsPercentBL = 60,
            cornerRadiusBL = evenCornerRadiusElems, smoothnessAsPercentTR = 60
        )
    }

    val audioMetaLabel = remember(song) {
        val parts = buildList {
            song.sampleRate?.takeIf { it > 0 }
                ?.let { add(String.format(java.util.Locale.US, "%.1f kHz", it / 1000.0)) }
            song.bitrate?.takeIf { it > 0 }
                ?.let { add("${it / 1000} kbps") }
            mimeTypeToFormat(song.mimeType).takeIf { it != "-" }?.let { add(it) }
        }
        parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    val infoSegmentContainerShape = remember {
        AbsoluteSmoothCornerShape(
            cornerRadiusTR = 20.dp, smoothnessAsPercentBR = 60, cornerRadiusBR = 20.dp,
            smoothnessAsPercentTL = 60, cornerRadiusTL = 20.dp, smoothnessAsPercentBL = 60,
            cornerRadiusBL = 20.dp, smoothnessAsPercentTR = 60
        )
    }
    val infoSegmentItemShape = remember { RoundedCornerShape(8.dp) }

    ModalBottomSheet(
        onDismissRequest = {
            if (!showEditSheet) {
                onDismiss()
            }
        },
        sheetState = sheetState,
    ) {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Header row: album art + title + edit button
                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(80.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Album Art
                        Box(
                            modifier = Modifier
                                .size(80.dp)
                                .clip(albumArtShape)
                                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                            contentAlignment = Alignment.Center
                        ) {
                            if (song.albumArtUri != null) {
                                AsyncImage(
                                    model = ImageRequest.Builder(context)
                                        .data(File(song.albumArtUri))
                                        .crossfade(true)
                                        .build(),
                                    contentDescription = "Album art",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            } else {
                                Icon(
                                    Icons.Rounded.MusicNote,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(36.dp)
                                )
                            }
                        }

                        // Song title (auto-sizing)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            AutoSizingTextToFill(
                                text = song.title,
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Light,
                                maxLines = 2,
                                modifier = Modifier.fillMaxWidth().padding(end = 4.dp)
                            )
                        }

                        // Edit pencil button
                        FilledTonalIconButton(
                            modifier = Modifier
                                .fillMaxHeight()
                                .padding(vertical = 6.dp),
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceBright,
                                contentColor = MaterialTheme.colorScheme.onSurface
                            ),
                            onClick = { showEditSheet = true },
                        ) {
                            Icon(
                                modifier = Modifier.padding(horizontal = 8.dp),
                                imageVector = Icons.Rounded.Edit,
                                contentDescription = "Edit song metadata"
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Swipeable pager content
                var isPageTransitioning by remember { mutableStateOf(false) }
                LaunchedEffect(pagerState.currentPage, pagerState.isScrollInProgress) {
                    if (pagerState.isScrollInProgress) {
                        isPageTransitioning = true
                    } else {
                        kotlinx.coroutines.delay(300)
                        isPageTransitioning = false
                    }
                }
                val sizeAnimationSpec = if (heightAnimationEnabled && isPageTransitioning) {
                    tween<androidx.compose.ui.unit.IntSize>(durationMillis = 280, easing = FastOutSlowInEasing)
                } else {
                    androidx.compose.animation.core.snap()
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = maxPagerHeight)
                        .animateContentSize(
                            animationSpec = sizeAnimationSpec,
                            alignment = Alignment.TopCenter
                        )
                ) {
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier
                            .wrapContentHeight()
                            .fillMaxWidth(),
                        verticalAlignment = Alignment.Top
                    ) { page ->
                        when (page) {
                            0 -> {
                                // OPTIONS page
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .graphicsLayer {
                                            val pageOffset = page - (pagerState.currentPage + pagerState.currentPageOffsetFraction)
                                            val progress = kotlin.math.abs(pageOffset).coerceIn(0f, 1f)
                                            scaleX = 1f + 0.15f * progress * (1f - progress)
                                            translationX = pageOffset * size.width * 0.15f
                                            transformOrigin = TransformOrigin(0.5f, 0.5f)
                                        }
                                        .verticalScroll(rememberScrollState())
                                        .padding(horizontal = 16.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row1Actions(
                                        isFavorite = isFavorite,
                                        onPlaySong = onPlaySong,
                                        onToggleFavorite = onToggleFavorite,
                                        onShareClick = {
                                            try {
                                                val file = File(song.filePath)
                                                val uri = androidx.core.content.FileProvider.getUriForFile(
                                                    context,
                                                    "${context.packageName}.fileprovider",
                                                    file
                                                )
                                                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                    type = "audio/*"
                                                    putExtra(Intent.EXTRA_STREAM, uri)
                                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                }
                                                context.startActivity(Intent.createChooser(shareIntent, "Share song"))
                                            } catch (e: Exception) {
                                                // Fallback: try sharing just the file path
                                                try {
                                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                        type = "text/plain"
                                                        putExtra(Intent.EXTRA_TEXT, song.filePath)
                                                    }
                                                    context.startActivity(Intent.createChooser(shareIntent, "Share song"))
                                                } catch (e2: Exception) {
                                                    Toast.makeText(context, "Cannot share: ${e2.localizedMessage}", Toast.LENGTH_LONG).show()
                                                }
                                            }
                                        },
                                        playButtonShape = playButtonShape,
                                        evenCornerRadiusElems = evenCornerRadiusElems
                                    )

                                    Row2Actions(
                                        onAddToQueue = {
                                            Toast.makeText(context, "Add to queue — coming soon", Toast.LENGTH_SHORT).show()
                                            onAddToQueue()
                                        },
                                        onAddNextToQueue = {
                                            Toast.makeText(context, "Play next — coming soon", Toast.LENGTH_SHORT).show()
                                            onAddNextToQueue()
                                        }
                                    )

                                    Row3Actions(
                                        onAddToPlaylist = {
                                            Toast.makeText(context, "Add to playlist — coming soon", Toast.LENGTH_SHORT).show()
                                            onAddToPlayList()
                                        },
                                        onDelete = {
                                            onDeleteSong()
                                        }
                                    )

                                    RingtoneActionButton(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 66.dp),
                                        showText = true,
                                        onClick = { showTonePickerDialog = true }
                                    )

                                    Spacer(Modifier.height(80.dp))
                                }
                            }

                            1 -> {
                                // INFO page
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .graphicsLayer {
                                            val pageOffset = page - (pagerState.currentPage + pagerState.currentPageOffsetFraction)
                                            val progress = kotlin.math.abs(pageOffset).coerceIn(0f, 1f)
                                            scaleX = 1f + 0.15f * progress * (1f - progress)
                                            translationX = pageOffset * size.width * 0.15f
                                            transformOrigin = TransformOrigin(0.5f, 0.5f)
                                        }
                                        .verticalScroll(rememberScrollState())
                                        .padding(horizontal = 16.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(infoSegmentContainerShape),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        SongInfoSegmentedListItem(
                                            headline = "Duration",
                                            supporting = formatDuration(song.duration),
                                            icon = Icons.Rounded.Schedule,
                                            iconDescription = "Duration",
                                            shape = infoSegmentItemShape,
                                        )

                                        if (!song.genre.isNullOrEmpty()) {
                                            SongInfoSegmentedListItem(
                                                headline = "Genre",
                                                supporting = song.genre,
                                                icon = Icons.Rounded.MusicNote,
                                                iconDescription = "Genre",
                                                shape = infoSegmentItemShape,
                                            )
                                        }

                                        SongInfoSegmentedListItem(
                                            headline = "Album",
                                            supporting = song.album,
                                            icon = Icons.Rounded.Album,
                                            iconDescription = "Album",
                                            shape = infoSegmentItemShape,
                                        )

                                        SongInfoSegmentedListItem(
                                            headline = "Artist",
                                            supporting = song.artist,
                                            icon = Icons.Rounded.Person,
                                            iconDescription = "Artist",
                                            shape = infoSegmentItemShape,
                                        )

                                        if (!audioMetaLabel.isNullOrEmpty()) {
                                            SongInfoSegmentedListItem(
                                                headline = "Song info",
                                                supporting = audioMetaLabel,
                                                icon = Icons.Rounded.Info,
                                                iconDescription = "Song info",
                                                shape = infoSegmentItemShape,
                                            )
                                        }

                                        SongInfoSegmentedListItem(
                                            headline = "Path",
                                            supporting = song.filePath,
                                            icon = Icons.Rounded.AudioFile,
                                            iconDescription = "File path",
                                            shape = infoSegmentItemShape,
                                        )
                                    }
                                    Spacer(Modifier.height(80.dp))
                                }
                            }
                        }
                    }
                }
            }

            // Bottom Tab Bar
            PrimaryTabRow(
                selectedTabIndex = pagerState.currentPage,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .padding(5.dp),
                containerColor = Color.Transparent,
                divider = {},
                indicator = {}
            ) {
                TabAnimation(
                    index = 0,
                    title = "OPTIONS",
                    selectedIndex = pagerState.currentPage,
                    onClick = { scope.launch { pagerState.animateScrollToPage(0) } },
                    transformOrigin = TransformOrigin(0f, 0.5f)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.Menu,
                            contentDescription = "Options",
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("OPTIONS", fontWeight = FontWeight.Bold)
                    }
                }

                TabAnimation(
                    index = 1,
                    title = "INFO",
                    selectedIndex = pagerState.currentPage,
                    onClick = { scope.launch { pagerState.animateScrollToPage(1) } },
                    transformOrigin = TransformOrigin(1f, 0.5f)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.Info,
                            contentDescription = "Info",
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("INFO", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    // Edit Song Sheet
    EditSongSheet(
        visible = showEditSheet,
        song = song,
        onDismiss = { showEditSheet = false },
        onSave = { title, artist, album, albumArtist, composer, genre, lyrics, trackNumber, discNumber, replayGainTrackGainDb, replayGainAlbumGainDb, coverArtUpdate ->
            onEditSong(title, artist, album, albumArtist, composer, genre, lyrics, trackNumber, discNumber, replayGainTrackGainDb, replayGainAlbumGainDb, coverArtUpdate)
            showEditSheet = false
        }
    )

    // Tone picker dialog
    if (showTonePickerDialog) {
        ToneTargetPickerDialog(
            onDismiss = { showTonePickerDialog = false },
            onTargetSelected = { target ->
                showTonePickerDialog = false
                toneConfirmationTarget = target
            }
        )
    }

    // Tone confirmation dialog
    toneConfirmationTarget?.let { target ->
        ToneConfirmationDialog(
            song = song,
            target = target,
            onDismiss = { toneConfirmationTarget = null },
            onConfirm = {
                toneConfirmationTarget = null
                handleSetTone(target)
            }
        )
    }
}

private fun setSongAsTone(context: Context, song: LocalSong, target: ToneTarget, onResult: (String) -> Unit) {
    try {
        val file = File(song.filePath)
        if (!file.exists()) {
            onResult("File not found: ${song.filePath}")
            return
        }

        // Resolve the existing MediaStore URI for this file by querying instead of inserting.
        // Inserting fails with UNIQUE constraint (files_data._data) because the song is already
        // indexed in MediaStore. We update the existing row's tone flags instead — same approach
        // as PixelPlayer's markAsToneCandidate / resolveMediaStoreAudioUri.
        val existingUri = findMediaStoreAudioUri(context, song.filePath)

        val toneUri: Uri
        if (existingUri != null) {
            // Update only the tone flags on the existing MediaStore record
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.IS_RINGTONE, target == ToneTarget.Ringtone)
                put(MediaStore.Audio.Media.IS_NOTIFICATION, target == ToneTarget.Notification)
                put(MediaStore.Audio.Media.IS_ALARM, target == ToneTarget.Alarm)
            }
            context.contentResolver.update(existingUri, values, null, null)
            toneUri = existingUri
        } else {
            // File not yet indexed in MediaStore — safe to insert for the first time
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DATA, song.filePath)
                put(MediaStore.MediaColumns.TITLE, song.title)
                put(MediaStore.MediaColumns.MIME_TYPE, song.mimeType ?: "audio/mpeg")
                put(MediaStore.Audio.Media.IS_RINGTONE, target == ToneTarget.Ringtone)
                put(MediaStore.Audio.Media.IS_NOTIFICATION, target == ToneTarget.Notification)
                put(MediaStore.Audio.Media.IS_ALARM, target == ToneTarget.Alarm)
            }
            val baseUri = MediaStore.Audio.Media.getContentUriForPath(song.filePath) ?: run {
                onResult("Failed to set ${target.name.lowercase()}: no media URI for path")
                return
            }
            toneUri = context.contentResolver.insert(baseUri, values) ?: run {
                onResult("Failed to set ${target.name.lowercase()}")
                return
            }
        }

        val type = when (target) {
            ToneTarget.Ringtone -> RingtoneManager.TYPE_RINGTONE
            ToneTarget.Notification -> RingtoneManager.TYPE_NOTIFICATION
            ToneTarget.Alarm -> RingtoneManager.TYPE_ALARM
        }
        RingtoneManager.setActualDefaultRingtoneUri(context, type, toneUri)
        val label = when (target) {
            ToneTarget.Ringtone -> "ringtone"
            ToneTarget.Notification -> "notification sound"
            ToneTarget.Alarm -> "alarm"
        }
        onResult("\"${song.title}\" set as $label")
    } catch (e: Exception) {
        onResult("Error: ${e.localizedMessage ?: "Unknown error"}")
    }
}

/**
 * Queries MediaStore for the existing content URI of an audio file by its file path.
 * Returns null if the file is not yet indexed in MediaStore.
 */
private fun findMediaStoreAudioUri(context: Context, path: String): Uri? {
    if (path.isBlank()) return null
    val projection = arrayOf(MediaStore.Audio.Media._ID)
    val selection = "${MediaStore.Audio.Media.DATA} = ?"
    val selectionArgs = arrayOf(path)
    return runCatching {
        context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            null,
        )?.use { cursor ->
            if (!cursor.moveToFirst()) null
            else {
                val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID))
                ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
            }
        }
    }.getOrNull()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ToneTargetPickerDialog(
    onDismiss: () -> Unit,
    onTargetSelected: (ToneTarget) -> Unit,
) {
    BasicAlertDialog(onDismissRequest = onDismiss) {
        Surface(
            shape = AbsoluteSmoothCornerShape(
                cornerRadiusTR = 32.dp, smoothnessAsPercentBR = 60, cornerRadiusBR = 32.dp,
                smoothnessAsPercentTL = 60, cornerRadiusTL = 32.dp, smoothnessAsPercentBL = 60,
                cornerRadiusBL = 32.dp, smoothnessAsPercentTR = 60
            ),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ToneDialogIcon(target = null)
                    Text(
                        text = "Set as sound",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text(
                    text = "Choose where to use this song as a system sound.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Column(
                    modifier = Modifier.clip(RoundedCornerShape(22.dp)),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    ToneTarget.entries.forEach { target ->
                        ToneTargetOption(
                            target = target,
                            onClick = { onTargetSelected(target) },
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Cancel")
                    }
                }
            }
        }
    }
}

@Composable
private fun ToneTargetOption(
    target: ToneTarget,
    onClick: () -> Unit,
) {
    ListItem(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape = RoundedCornerShape(4.dp))
            .clickable(onClick = onClick),
        colors = ListItemDefaults.colors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        ),
        leadingContent = {
            ToneDialogIcon(
                target = target,
                modifier = Modifier.size(42.dp),
                iconModifier = Modifier.size(22.dp),
            )
        },
        headlineContent = {
            Text(
                text = when (target) {
                    ToneTarget.Ringtone -> "Ringtone"
                    ToneTarget.Notification -> "Notification"
                    ToneTarget.Alarm -> "Alarm"
                },
                fontWeight = FontWeight.SemiBold,
            )
        },
        supportingContent = {
            Text(
                text = when (target) {
                    ToneTarget.Ringtone -> "Set as the default ringtone"
                    ToneTarget.Notification -> "Set as the default notification sound"
                    ToneTarget.Alarm -> "Set as the default alarm sound"
                }
            )
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ToneConfirmationDialog(
    song: LocalSong,
    target: ToneTarget,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    BasicAlertDialog(onDismissRequest = onDismiss) {
        Surface(
            shape = AbsoluteSmoothCornerShape(
                cornerRadiusTR = 32.dp, smoothnessAsPercentBR = 60, cornerRadiusBR = 32.dp,
                smoothnessAsPercentTL = 60, cornerRadiusTL = 32.dp, smoothnessAsPercentBL = 60,
                cornerRadiusBL = 32.dp, smoothnessAsPercentTR = 60
            ),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ToneDialogIcon(target = target)
                    Text(
                        text = "Set as sound",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
                val targetLabel = when (target) {
                    ToneTarget.Ringtone -> "ringtone"
                    ToneTarget.Notification -> "notification sound"
                    ToneTarget.Alarm -> "alarm"
                }
                Text(
                    text = "Set \"${song.title}\" as your $targetLabel?",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Cancel")
                    }
                    FilledTonalButton(onClick = onConfirm) {
                        Text("Set")
                    }
                }
            }
        }
    }
}

@Composable
private fun ToneDialogIcon(
    target: ToneTarget?,
    modifier: Modifier = Modifier.size(56.dp),
    iconModifier: Modifier = Modifier.size(28.dp),
) {
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = when (target) {
                ToneTarget.Ringtone -> Icons.Rounded.MusicNote
                ToneTarget.Notification, null -> Icons.Rounded.Notifications
                ToneTarget.Alarm -> Icons.Rounded.Schedule
            },
            contentDescription = null,
            modifier = iconModifier,
            tint = MaterialTheme.colorScheme.onSecondaryContainer,
        )
    }
}

@Composable
private fun RingtoneActionButton(
    modifier: Modifier,
    showText: Boolean,
    compactText: Boolean = false,
    interactionSource: MutableInteractionSource? = null,
    onClick: () -> Unit,
) {
    val colors = ButtonDefaults.filledTonalButtonColors(
        containerColor = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    )

    if (showText) {
        FilledTonalButton(
            modifier = modifier,
            colors = colors,
            contentPadding = PaddingValues(horizontal = if (compactText) 12.dp else 18.dp),
            shape = CircleShape,
            onClick = onClick,
            interactionSource = interactionSource ?: remember { MutableInteractionSource() },
        ) {
            Icon(
                modifier = Modifier.size(if (compactText) 20.dp else 24.dp),
                imageVector = Icons.Rounded.Notifications,
                contentDescription = "Set as sound",
            )
            Spacer(Modifier.width(if (compactText) 6.dp else 8.dp))
            Text(
                text = "Set as sound",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    } else {
        FilledTonalIconButton(
            modifier = modifier,
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ),
            shape = CircleShape,
            onClick = onClick,
            interactionSource = interactionSource ?: remember { MutableInteractionSource() },
        ) {
            Icon(
                modifier = Modifier.size(FloatingActionButtonDefaults.LargeIconSize),
                imageVector = Icons.Rounded.Notifications,
                contentDescription = "Set as sound",
            )
        }
    }
}

@Composable
private fun SongInfoSegmentedListItem(
    headline: String,
    supporting: String,
    icon: ImageVector,
    iconDescription: String,
    shape: Shape,
    onClick: (() -> Unit)? = null,
) {
    val modifier = Modifier
        .fillMaxWidth()
        .clip(shape)
        .let { base -> if (onClick != null) base.clickable(onClick = onClick) else base }

    Surface(
        modifier = modifier,
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        ListItem(
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            headlineContent = { Text(headline) },
            supportingContent = { Text(supporting) },
            leadingContent = {
                Icon(imageVector = icon, contentDescription = iconDescription)
            }
        )
    }
}

@Composable
private fun Row1Actions(
    isFavorite: Boolean,
    onPlaySong: () -> Unit,
    onToggleFavorite: () -> Unit,
    onShareClick: () -> Unit,
    playButtonShape: Shape,
    evenCornerRadiusElems: androidx.compose.ui.unit.Dp
) {
    val coroutineScope = rememberCoroutineScope()
    var clickPending by remember { mutableStateOf(false) }

    val playInteractionSource = remember { MutableInteractionSource() }
    val isPlayPressed by playInteractionSource.collectIsPressedAsState()
    var playVisualPressed by remember { mutableStateOf(false) }
    LaunchedEffect(isPlayPressed) {
        if (isPlayPressed) playVisualPressed = true
        else { kotlinx.coroutines.delay(180); playVisualPressed = false }
    }

    val favoriteInteractionSource = remember { MutableInteractionSource() }
    val isFavoritePressed by favoriteInteractionSource.collectIsPressedAsState()
    var favoriteVisualPressed by remember { mutableStateOf(false) }
    LaunchedEffect(isFavoritePressed) {
        if (isFavoritePressed) favoriteVisualPressed = true
        else { kotlinx.coroutines.delay(180); favoriteVisualPressed = false }
    }

    val shareInteractionSource = remember { MutableInteractionSource() }
    val isSharePressed by shareInteractionSource.collectIsPressedAsState()
    var shareVisualPressed by remember { mutableStateOf(false) }
    LaunchedEffect(isSharePressed) {
        if (isSharePressed) shareVisualPressed = true
        else { kotlinx.coroutines.delay(180); shareVisualPressed = false }
    }

    val pressSpec = spring<Float>(dampingRatio = 0.8f, stiffness = 300f)

    val pressFractionPlay by animateFloatAsState(
        targetValue = if (playVisualPressed) 1f else 0f,
        animationSpec = pressSpec, label = "PlayPressFraction"
    )
    val pressFractionFavorite by animateFloatAsState(
        targetValue = if (favoriteVisualPressed) 1f else 0f,
        animationSpec = pressSpec, label = "FavoritePressFraction"
    )
    val pressFractionShare by animateFloatAsState(
        targetValue = if (shareVisualPressed) 1f else 0f,
        animationSpec = pressSpec, label = "SharePressFraction"
    )

    val weightPlay = (0.5f + 0.08f * pressFractionPlay - 0.05f * pressFractionFavorite - 0.05f * pressFractionShare).coerceAtLeast(0.1f)
    val weightFavorite = (0.25f + 0.08f * pressFractionFavorite - 0.04f * pressFractionPlay - 0.03f * pressFractionShare).coerceAtLeast(0.05f)
    val weightShare = (0.25f + 0.08f * pressFractionShare - 0.04f * pressFractionPlay - 0.03f * pressFractionFavorite).coerceAtLeast(0.05f)

    val favoriteButtonCornerRadius by animateDpAsState(
        targetValue = if (isFavorite) evenCornerRadiusElems else 60.dp,
        animationSpec = tween(durationMillis = 300), label = "FavoriteCornerAnimation"
    )
    val favoriteButtonContainerColor by animateColorAsState(
        targetValue = if (isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
        animationSpec = tween(durationMillis = 300), label = "FavoriteContainerColorAnimation"
    )
    val favoriteButtonContentColor by animateColorAsState(
        targetValue = if (isFavorite) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(durationMillis = 300), label = "FavoriteContentColorAnimation"
    )

    val favoriteButtonShape = AbsoluteSmoothCornerShape(
        cornerRadiusTR = favoriteButtonCornerRadius, smoothnessAsPercentBR = 60,
        cornerRadiusBR = favoriteButtonCornerRadius, smoothnessAsPercentTL = 60,
        cornerRadiusTL = favoriteButtonCornerRadius, smoothnessAsPercentBL = 60,
        cornerRadiusBL = favoriteButtonCornerRadius, smoothnessAsPercentTR = 60
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        FilledTonalButton(
            modifier = Modifier
                .weight(weightPlay)
                .heightIn(min = 80.dp),
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
            ),
            contentPadding = PaddingValues(horizontal = 10.dp),
            shape = playButtonShape,
            interactionSource = playInteractionSource,
            onClick = {
                if (clickPending) return@FilledTonalButton
                clickPending = true
                playVisualPressed = true
                coroutineScope.launch {
                    kotlinx.coroutines.delay(180)
                    playVisualPressed = false
                    clickPending = false
                    onPlaySong()
                }
            }
        ) {
            Icon(Icons.Rounded.PlayArrow, contentDescription = "Play")
            Spacer(Modifier.width(6.dp))
            TightWrapText(
                text = "Play",
                modifier = Modifier.padding(end = 4.dp),
                overflow = TextOverflow.Ellipsis,
                maxLines = 2,
                lineHeight = 22.sp,
                style = MaterialTheme.typography.titleLarge
            )
        }

        FilledIconButton(
            modifier = Modifier
                .weight(weightFavorite)
                .fillMaxHeight(),
            onClick = {
                if (clickPending) return@FilledIconButton
                clickPending = true
                favoriteVisualPressed = true
                coroutineScope.launch {
                    kotlinx.coroutines.delay(180)
                    favoriteVisualPressed = false
                    clickPending = false
                    onToggleFavorite()
                }
            },
            shape = favoriteButtonShape,
            interactionSource = favoriteInteractionSource,
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = favoriteButtonContainerColor,
                contentColor = favoriteButtonContentColor
            )
        ) {
            Icon(
                modifier = Modifier.size(FloatingActionButtonDefaults.LargeIconSize),
                imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                contentDescription = if (isFavorite) "Remove from favorites" else "Add to favorites"
            )
        }

        FilledTonalIconButton(
            modifier = Modifier
                .weight(weightShare)
                .fillMaxHeight(),
            onClick = {
                if (clickPending) return@FilledTonalIconButton
                clickPending = true
                shareVisualPressed = true
                coroutineScope.launch {
                    kotlinx.coroutines.delay(180)
                    shareVisualPressed = false
                    clickPending = false
                    onShareClick()
                }
            },
            shape = CircleShape,
            interactionSource = shareInteractionSource
        ) {
            Icon(
                modifier = Modifier.size(FloatingActionButtonDefaults.LargeIconSize),
                imageVector = Icons.Rounded.Share,
                contentDescription = "Share song"
            )
        }
    }
}

@Composable
private fun Row2Actions(
    onAddToQueue: () -> Unit,
    onAddNextToQueue: () -> Unit
) {
    val coroutineScope = rememberCoroutineScope()
    var clickPending by remember { mutableStateOf(false) }

    val queueInteractionSource = remember { MutableInteractionSource() }
    val isQueuePressed by queueInteractionSource.collectIsPressedAsState()
    var queueVisualPressed by remember { mutableStateOf(false) }
    LaunchedEffect(isQueuePressed) {
        if (isQueuePressed) queueVisualPressed = true
        else { kotlinx.coroutines.delay(180); queueVisualPressed = false }
    }

    val nextInteractionSource = remember { MutableInteractionSource() }
    val isNextPressed by nextInteractionSource.collectIsPressedAsState()
    var nextVisualPressed by remember { mutableStateOf(false) }
    LaunchedEffect(isNextPressed) {
        if (isNextPressed) nextVisualPressed = true
        else { kotlinx.coroutines.delay(180); nextVisualPressed = false }
    }

    val pressSpec = spring<Float>(dampingRatio = 0.8f, stiffness = 300f)

    val pressFractionQueue by animateFloatAsState(
        targetValue = if (queueVisualPressed) 1f else 0f,
        animationSpec = pressSpec, label = "QueuePressFraction"
    )
    val pressFractionNext by animateFloatAsState(
        targetValue = if (nextVisualPressed) 1f else 0f,
        animationSpec = pressSpec, label = "NextPressFraction"
    )

    val weightQueue = (0.6f + 0.08f * pressFractionQueue - 0.08f * pressFractionNext).coerceAtLeast(0.1f)
    val weightNext = (0.4f + 0.08f * pressFractionNext - 0.08f * pressFractionQueue).coerceAtLeast(0.1f)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        FilledTonalButton(
            modifier = Modifier
                .weight(weightQueue)
                .heightIn(min = 66.dp),
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                contentColor = MaterialTheme.colorScheme.onTertiaryContainer
            ),
            contentPadding = PaddingValues(horizontal = 10.dp),
            shape = CircleShape,
            interactionSource = queueInteractionSource,
            onClick = {
                if (clickPending) return@FilledTonalButton
                clickPending = true
                queueVisualPressed = true
                coroutineScope.launch {
                    kotlinx.coroutines.delay(180)
                    queueVisualPressed = false
                    clickPending = false
                    onAddToQueue()
                }
            }
        ) {
            Icon(Icons.AutoMirrored.Rounded.QueueMusic, contentDescription = "Add to queue")
            Spacer(Modifier.width(6.dp))
            TightWrapText(
                text = "Add to queue",
                modifier = Modifier.padding(end = 4.dp),
                overflow = TextOverflow.Ellipsis,
                maxLines = 2,
                lineHeight = 20.sp
            )
        }

        FilledTonalButton(
            modifier = Modifier
                .weight(weightNext)
                .heightIn(min = 66.dp),
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.tertiary,
                contentColor = MaterialTheme.colorScheme.onTertiary
            ),
            contentPadding = PaddingValues(horizontal = 10.dp),
            shape = CircleShape,
            interactionSource = nextInteractionSource,
            onClick = {
                if (clickPending) return@FilledTonalButton
                clickPending = true
                nextVisualPressed = true
                coroutineScope.launch {
                    kotlinx.coroutines.delay(180)
                    nextVisualPressed = false
                    clickPending = false
                    onAddNextToQueue()
                }
            }
        ) {
            Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = "Play next")
            Spacer(Modifier.width(6.dp))
            TightWrapText(
                text = "Next",
                modifier = Modifier.padding(end = 4.dp),
                overflow = TextOverflow.Ellipsis,
                maxLines = 2,
                lineHeight = 20.sp
            )
        }
    }
}

@Composable
private fun Row3Actions(
    onAddToPlaylist: () -> Unit,
    onDelete: () -> Unit
) {
    val coroutineScope = rememberCoroutineScope()
    var clickPending by remember { mutableStateOf(false) }

    val playlistInteractionSource = remember { MutableInteractionSource() }
    val isPlaylistPressed by playlistInteractionSource.collectIsPressedAsState()
    var playlistVisualPressed by remember { mutableStateOf(false) }
    LaunchedEffect(isPlaylistPressed) {
        if (isPlaylistPressed) playlistVisualPressed = true
        else { kotlinx.coroutines.delay(180); playlistVisualPressed = false }
    }

    val deleteInteractionSource = remember { MutableInteractionSource() }
    val isDeletePressed by deleteInteractionSource.collectIsPressedAsState()
    var deleteVisualPressed by remember { mutableStateOf(false) }
    LaunchedEffect(isDeletePressed) {
        if (isDeletePressed) deleteVisualPressed = true
        else { kotlinx.coroutines.delay(180); deleteVisualPressed = false }
    }

    val pressSpec = spring<Float>(dampingRatio = 0.8f, stiffness = 300f)

    val pressFractionPlaylist by animateFloatAsState(
        targetValue = if (playlistVisualPressed) 1f else 0f,
        animationSpec = pressSpec, label = "PlaylistPressFraction"
    )
    val pressFractionDelete by animateFloatAsState(
        targetValue = if (deleteVisualPressed) 1f else 0f,
        animationSpec = pressSpec, label = "DeletePressFraction"
    )

    val weightPlaylist = (0.5f + 0.08f * pressFractionPlaylist - 0.08f * pressFractionDelete).coerceAtLeast(0.1f)
    val weightDelete = (0.5f + 0.08f * pressFractionDelete - 0.08f * pressFractionPlaylist).coerceAtLeast(0.1f)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        FilledTonalButton(
            modifier = Modifier
                .weight(weightPlaylist)
                .heightIn(min = 66.dp),
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
            ),
            contentPadding = PaddingValues(horizontal = 10.dp),
            shape = CircleShape,
            interactionSource = playlistInteractionSource,
            onClick = {
                if (clickPending) return@FilledTonalButton
                clickPending = true
                playlistVisualPressed = true
                coroutineScope.launch {
                    kotlinx.coroutines.delay(180)
                    playlistVisualPressed = false
                    clickPending = false
                    onAddToPlaylist()
                }
            }
        ) {
            Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, contentDescription = "Add to playlist")
            Spacer(Modifier.width(6.dp))
            TightWrapText(
                text = "Playlist",
                modifier = Modifier.padding(end = 4.dp),
                overflow = TextOverflow.Ellipsis,
                maxLines = 2,
                lineHeight = 20.sp
            )
        }

        FilledTonalButton(
            modifier = Modifier
                .weight(weightDelete)
                .heightIn(min = 66.dp),
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer
            ),
            contentPadding = PaddingValues(horizontal = 10.dp),
            shape = CircleShape,
            interactionSource = deleteInteractionSource,
            onClick = {
                if (clickPending) return@FilledTonalButton
                clickPending = true
                deleteVisualPressed = true
                coroutineScope.launch {
                    kotlinx.coroutines.delay(180)
                    deleteVisualPressed = false
                    clickPending = false
                    onDelete()
                }
            }
        ) {
            Icon(Icons.Default.DeleteForever, contentDescription = "Delete")
            Spacer(Modifier.width(6.dp))
            TightWrapText(
                text = "Delete",
                modifier = Modifier.padding(end = 4.dp),
                overflow = TextOverflow.Ellipsis,
                maxLines = 2,
                lineHeight = 20.sp
            )
        }
    }
}

package dev.sumanth.spd

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.IconButton
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import android.net.Uri
import android.provider.OpenableColumns
import dev.sumanth.spd.model.LocalPlaybackItem
import dev.sumanth.spd.model.LocalVideo
import dev.sumanth.spd.model.NavigationItem
import dev.sumanth.spd.model.SharedLinkDestination
import dev.sumanth.spd.model.SharedLinkRequest
import dev.sumanth.spd.ui.component.Background
import dev.sumanth.spd.ui.component.BottomBar
import dev.sumanth.spd.ui.component.FloatingMusicPlayer
import dev.sumanth.spd.ui.component.FullScreenMusicPlayer
import dev.sumanth.spd.ui.component.PermissionDialog
import dev.sumanth.spd.ui.component.TopBar
import dev.sumanth.spd.ui.component.VideoPlayerScreen
import dev.sumanth.spd.ui.component.YoutubeOnlinePlayer
import dev.sumanth.spd.ui.component.YoutubeOnlinePlayerState
import dev.sumanth.spd.ui.screen.HomeScreen
import dev.sumanth.spd.ui.screen.HistoryScreen
import dev.sumanth.spd.ui.screen.LibraryScreen
import dev.sumanth.spd.ui.screen.PreferencesScreen
import dev.sumanth.spd.ui.screen.ThemeStudioScreen
import dev.sumanth.spd.ui.screen.YoutubeDownloadScreen
import dev.sumanth.spd.ui.theme.SpotifyGreen
import dev.sumanth.spd.ui.viewmodel.HomeScreenViewModel
import dev.sumanth.spd.ui.viewmodel.LibraryViewModel
import dev.sumanth.spd.utils.NewPipeDownloader
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import org.schabi.newpipe.extractor.NewPipe
import java.util.Locale

private val SHARED_LINK_PATTERN = Regex(
    """(?i)(?:https?://|www\.)[^\s<>"']+|(?:[a-z0-9-]+\.)?(?:youtube\.com|youtu\.be|youtube-nocookie\.com|youtube\.app\.goo\.gl|spotify\.com|spotify\.link|spoti\.fi|spotify\.app\.link)/[^\s<>"']+|spotify:(?:track|album|playlist|artist|episode|show):[a-z0-9]+|intent://[^\s<>"']+"""
)

class MainActivity : ComponentActivity() {

    companion object {
        const val ACTION_OPEN_LIBRARY = "dev.sumanth.spd.ACTION_OPEN_LIBRARY"
        const val ACTION_PICK_SONG = "dev.sumanth.spd.ACTION_PICK_SONG"
        const val EXTRA_REFRESH_LIBRARY = "extra_refresh_library"
    }

    private val navigationItems = listOf(
        NavigationItem("Home", Icons.Filled.Home, Icons.Outlined.Home),
        NavigationItem("History", Icons.Filled.History, Icons.Outlined.History),
        NavigationItem("Library", Icons.Filled.LibraryMusic, Icons.Outlined.LibraryMusic),
        NavigationItem("YouTube", Icons.Filled.PlayCircle, Icons.Outlined.PlayCircle),
        NavigationItem("Settings", Icons.Filled.Settings, Icons.Outlined.Settings)
    )

    private val homeViewModel: HomeScreenViewModel by viewModels()
    private val libraryViewModel: LibraryViewModel by viewModels()
    private val widgetIntentState = mutableStateOf<Intent?>(null)
    private val showSongPickerState = mutableStateOf(false)
    private val externalVideoState = mutableStateOf<LocalVideo?>(null)
    private val incomingSharedLinkState = mutableStateOf<SharedLinkRequest?>(null)
    private val pendingYoutubeShareState = mutableStateOf<SharedLinkRequest?>(null)
    private var sharedLinkRequestId = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        handleWidgetIntent(intent)
        enableEdgeToEdge()

        NewPipe.init(NewPipeDownloader.getInstance())

        val crashSharedPref = getSharedPreferences("crash_log", MODE_PRIVATE)
        val crashError = crashSharedPref.getString("error", null)
        val crashStack = crashSharedPref.getString("stack", "") ?: ""
        val hasCrash = crashError != null
        if (hasCrash) {
            crashSharedPref.edit().clear().apply()
        }

        setContent {
            val pagerState = rememberPagerState(pageCount = { navigationItems.size })
            val scope = rememberCoroutineScope()
            val pageHistory = remember { mutableStateListOf(0) }
            val suppressNextPageHistoryEntry = remember { mutableStateOf(false) }
            var showThemeStudio by remember { mutableStateOf(false) }
            val title by remember(showThemeStudio) {
                derivedStateOf {
                    if (showThemeStudio && pagerState.currentPage == 4) {
                        "Theme Studio"
                    } else {
                        navigationItems[pagerState.currentPage].title
                    }
                }
            }

            val songs by libraryViewModel.filteredSortedSongs.collectAsState(initial = emptyList())
            val youtubePlayerState = remember { YoutubeOnlinePlayerState() }
            var showCrashDialog by remember { mutableStateOf(hasCrash) }

            val notifPermissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { }

            LaunchedEffect(Unit) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    if (ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.POST_NOTIFICATIONS
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            }

            LaunchedEffect(widgetIntentState.value) {
                widgetIntentState.value?.let { widgetIntent ->
                    if (widgetIntent.action == ACTION_OPEN_LIBRARY) {
                        pagerState.scrollToPage(2)
                        if (widgetIntent.getBooleanExtra(EXTRA_REFRESH_LIBRARY, false)) {
                            libraryViewModel.refresh()
                        }
                    }
                    widgetIntentState.value = null
                }
            }

            LaunchedEffect(incomingSharedLinkState.value?.id) {
                val request = incomingSharedLinkState.value ?: return@LaunchedEffect
                when (request.destination) {
                    SharedLinkDestination.SPOTIFY -> {
                        pagerState.animateScrollToPage(0)
                        homeViewModel.spotifyLink = request.url
                        homeViewModel.startScraping()
                    }
                    SharedLinkDestination.YOUTUBE -> {
                        pagerState.animateScrollToPage(3)
                        pendingYoutubeShareState.value = request
                    }
                }
                if (incomingSharedLinkState.value?.id == request.id) {
                    incomingSharedLinkState.value = null
                }
            }

            LaunchedEffect(homeViewModel.navigateToHistory) {
                if (homeViewModel.navigateToHistory) {
                    pagerState.animateScrollToPage(1)
                    homeViewModel.navigateToHistory = false
                }
            }

            LaunchedEffect(pagerState) {
                snapshotFlow { pagerState.currentPage }
                    .drop(1)
                    .collect { page ->
                        if (suppressNextPageHistoryEntry.value) {
                            suppressNextPageHistoryEntry.value = false
                        } else if (pageHistory.lastOrNull() != page) {
                            pageHistory.remove(page)
                            pageHistory.add(page)
                        }
                    }
            }

            BackHandler {
                when {
                    showCrashDialog -> showCrashDialog = false
                    showSongPickerState.value -> showSongPickerState.value = false
                    externalVideoState.value != null -> externalVideoState.value = null
                    showThemeStudio -> showThemeStudio = false
                    pageHistory.size > 1 -> {
                        val previousPage = pageHistory[pageHistory.lastIndex - 1]
                        pageHistory.removeAt(pageHistory.lastIndex)
                        suppressNextPageHistoryEntry.value = true
                        scope.launch {
                            pagerState.animateScrollToPage(previousPage)
                        }
                    }
                    else -> finish()
                }
            }

            Background {
                Scaffold(
                    topBar = { TopBar(title) },
                    bottomBar = {
                        if (!showThemeStudio) {
                            BottomBar(navigationItems, pagerState)
                        }
                    }
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            if (youtubePlayerState.isActive) {
                                // Keep the player mounted while another tab is
                                // selected so ExoPlayer and its position survive.
                                // Only expose its mini-player layout on YouTube.
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(
                                            if (pagerState.currentPage == 3) {
                                                Modifier
                                            } else {
                                                Modifier.height(0.dp)
                                            }
                                        )
                                ) {
                                    YoutubeOnlinePlayer(
                                        info = youtubePlayerState.info,
                                        loading = youtubePlayerState.loading,
                                        queue = youtubePlayerState.queue,
                                        currentIndex = youtubePlayerState.currentIndex,
                                        prefetchedInfo = youtubePlayerState.prefetchedInfo,
                                        resumePositionMs = youtubePlayerState.resumePositionMs,
                                        onQueueItemSelected = { index ->
                                            youtubePlayerState.onQueueItemSelected?.invoke(index)
                                        },
                                        onDismiss = youtubePlayerState::clear,
                                        onPlaybackStateChanged = { playing, _ ->
                                            youtubePlayerState.isPlaying = playing
                                        }
                                    )
                                }
                            }

                            HorizontalPager(
                                state = pagerState,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                            ) { page ->
                                when (page) {
                                    0 -> HomeScreen(homeViewModel)
                                    1 -> HistoryScreen()
                                    2 -> LibraryScreen(homeViewModel, libraryViewModel)
                                    3 -> YoutubeDownloadScreen(
                                        onlinePlayerState = youtubePlayerState,
                                        sharedLinkRequest = pendingYoutubeShareState.value,
                                        onSharedLinkHandled = { requestId ->
                                            if (pendingYoutubeShareState.value?.id == requestId) {
                                                pendingYoutubeShareState.value = null
                                            }
                                        }
                                    )
                                    4 -> if (showThemeStudio) {
                                        ThemeStudioScreen(onBack = { showThemeStudio = false })
                                    } else {
                                        PreferencesScreen(onThemeStudioClick = { showThemeStudio = true })
                                    }
                                }
                            }
                        }

                        if (homeViewModel.showPlayer) {
                            FloatingMusicPlayer(homeViewModel)
                        }
                    }

                    PermissionDialog(this@MainActivity)

                    if (showSongPickerState.value) {
                        SongPickerDialog(
                            songs = songs.map { LocalPlaybackItem(it.filePath, it.title, it.artist) },
                            onSongSelected = { index ->
                                homeViewModel.playLocalPlaylist(
                                    songs.map { LocalPlaybackItem(it.filePath, it.title, it.artist) },
                                    index
                                )
                                showSongPickerState.value = false
                            },
                            onDismiss = { showSongPickerState.value = false }
                        )
                    }

                    if (showCrashDialog) {
                        CrashDialog(
                            errorMessage = crashError ?: "Unknown error",
                            stackTrace = crashStack,
                            onDismiss = { showCrashDialog = false }
                        )
                    }

                    // External video opened via "Open With" from file manager
                    val extVideo = externalVideoState.value
                    if (extVideo != null) {
                        VideoPlayerScreen(
                            video = extVideo,
                            onDismiss = { externalVideoState.value = null }
                        )
                    }
                }

                // Full-screen player overlay: placed outside Scaffold so it covers
                // the top bar and bottom nav bar for a true full-screen experience.
                if (homeViewModel.showPlayer) {
                    FullScreenMusicPlayer(homeViewModel)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleWidgetIntent(intent)
    }

    private fun handleWidgetIntent(intent: Intent?) {
        when (intent?.action) {
            ACTION_OPEN_LIBRARY -> widgetIntentState.value = intent
            ACTION_PICK_SONG -> showSongPickerState.value = true
            Intent.ACTION_VIEW -> handleVideoViewIntent(intent)
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE ->
                intent?.let(::handleSharedLinkIntent)
        }
    }

    private fun handleSharedLinkIntent(intent: Intent) {
        val payload = runCatching { extractSharedText(intent) }.getOrDefault("")
        val sharedLink = extractSupportedSharedLink(payload)
        if (sharedLink == null) {
            Toast.makeText(
                this,
                "Share a Spotify or YouTube link to open it in SPD.",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        sharedLinkRequestId += 1L
        incomingSharedLinkState.value = SharedLinkRequest(
            id = sharedLinkRequestId,
            url = sharedLink.first,
            destination = sharedLink.second
        )
    }

    private fun extractSharedText(intent: Intent): String {
        val parts = mutableListOf<String>()

        fun appendValue(value: Any?) {
            when (value) {
                is CharSequence -> value.toString().takeIf(String::isNotBlank)?.let(parts::add)
                is Uri -> parts += value.toString()
                is Iterable<*> -> value.forEach(::appendValue)
                is Array<*> -> value.forEach(::appendValue)
            }
        }

        appendValue(intent.extras?.get(Intent.EXTRA_TEXT))
        appendValue(intent.extras?.get(Intent.EXTRA_SUBJECT))
        appendValue(intent.extras?.get(Intent.EXTRA_STREAM))
        intent.data?.let(::appendValue)
        intent.clipData?.let { clipData ->
            for (index in 0 until clipData.itemCount) {
                val item = clipData.getItemAt(index)
                appendValue(item.text)
                item.uri?.let(::appendValue)
            }
        }

        return parts.joinToString(separator = "\n")
    }

    private fun extractSupportedSharedLink(
        payload: String
    ): Pair<String, SharedLinkDestination>? {
        for (match in SHARED_LINK_PATTERN.findAll(payload)) {
            val candidate = match.value.trimEnd('.', ',', ';', '!', '?', ')', ']', '}')
            normalizeAndClassifySharedLink(candidate)?.let { return it }
        }
        return null
    }

    private fun normalizeAndClassifySharedLink(
        rawLink: String
    ): Pair<String, SharedLinkDestination>? {
        var link = rawLink.trim()
        if (link.startsWith("intent://", ignoreCase = true)) {
            val fallback = Regex("""(?i)S\.browser_fallback_url=([^;]+)""")
                .find(link)
                ?.groupValues
                ?.getOrNull(1)
                ?.let(Uri::decode)
            if (!fallback.isNullOrBlank()) link = fallback
        }

        if (link.startsWith("spotify:", ignoreCase = true)) {
            val spotifyPath = link.substringAfter(':').replace(':', '/')
            link = "https://open.spotify.com/$spotifyPath"
        } else if (
            link.startsWith("www.", ignoreCase = true) ||
            !link.contains("://")
        ) {
            link = "https://$link"
        }

        val host = Uri.parse(link).host?.lowercase(Locale.ROOT)?.removePrefix("www.")
            ?: return null
        val destination = when {
            host == "youtu.be" ||
                host == "youtube-nocookie.com" ||
                host.endsWith(".youtube-nocookie.com") ||
                host == "youtube.app.goo.gl" ||
                host == "youtube.com" ||
                host.endsWith(".youtube.com") -> SharedLinkDestination.YOUTUBE
            host == "spotify.com" ||
                host.endsWith(".spotify.com") ||
                host == "spotify.link" ||
                host.endsWith(".spotify.link") ||
                host == "spoti.fi" ||
                host == "spotify.app.link" -> SharedLinkDestination.SPOTIFY
            else -> return null
        }

        val parsedUri = Uri.parse(link)
        if (parsedUri.encodedPath.isNullOrBlank() && parsedUri.getQueryParameter("v").isNullOrBlank()) {
            return null
        }
        return link to destination
    }

    private fun handleVideoViewIntent(intent: Intent) {
        val uri: Uri = intent.data ?: return
        val mimeType = intent.type ?: contentResolver.getType(uri) ?: ""
        val isVideo = mimeType.startsWith("video/") ||
            uri.path?.let { p ->
                listOf(".mp4", ".mkv", ".webm", ".avi", ".mov", ".m4v", ".3gp", ".ts")
                    .any { p.endsWith(it, ignoreCase = true) }
            } == true
        if (!isVideo) return

        // Resolve display title
        val title: String = try {
            when {
                uri.scheme == "content" -> {
                    contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { cursor ->
                            if (cursor.moveToFirst())
                                cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
                                    ?.substringBeforeLast('.') ?: "Video"
                            else "Video"
                        } ?: "Video"
                }
                uri.scheme == "file" -> {
                    uri.lastPathSegment?.substringBeforeLast('.') ?: "Video"
                }
                else -> uri.lastPathSegment?.substringBeforeLast('.') ?: "Video"
            }
        } catch (_: Exception) { "Video" }

        // For file:// URIs use the actual path; for content:// pass the URI string
        // (ExoPlayer handles both via MediaItem.fromUri)
        val filePath = if (uri.scheme == "file") uri.path ?: uri.toString() else uri.toString()

        externalVideoState.value = LocalVideo(
            filePath = filePath,
            title = title,
            channelName = "",
            duration = 0L,
            size = 0L,
            dateModified = 0L
        )
    }
}

@Composable
fun SongPickerDialog(
    songs: List<LocalPlaybackItem>,
    onSongSelected: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.8f)
                .padding(8.dp),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 8.dp
        ) {
            Column(
                modifier = Modifier.fillMaxSize()
            ) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Select Song",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                }

                // Song list
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 8.dp)
                ) {
                    itemsIndexed(songs) { index, song ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSongSelected(index) }
                                .padding(vertical = 12.dp, horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // Serial number
                            Text(
                                "${index + 1}",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.width(32.dp)
                            )

                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(start = 16.dp)
                            ) {
                                Text(
                                    song.title,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    song.artist,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Icon(
                                Icons.Default.PlayArrow,
                                contentDescription = "Play",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CrashDialog(
    errorMessage: String,
    stackTrace: String,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .padding(8.dp),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 8.dp
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.errorContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Filled.BugReport,
                            null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                    Column {
                        Text(
                            "App Crashed",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.error
                        )
                        Text(
                            "An unexpected error occurred",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            errorMessage,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.error
                        )
                        Text(
                            stackTrace.take(600),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TextButton(
                        onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val clip = ClipData.newPlainText("Crash Log", "$errorMessage\n\n$stackTrace")
                            clipboard.setPrimaryClip(clip)
                            Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Filled.ContentCopy, null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Copy Log")
                    }
                    Button(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SpotifyGreen,
                            contentColor = Color.Black
                        ),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text("OK", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

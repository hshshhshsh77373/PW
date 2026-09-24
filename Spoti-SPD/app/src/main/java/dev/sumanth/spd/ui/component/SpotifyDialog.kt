package dev.sumanth.spd.ui.component

import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.sumanth.spd.ui.theme.SpotifyGreen
import dev.sumanth.spd.ui.viewmodel.HomeScreenViewModel
import dev.sumanth.spd.ui.viewmodel.Status
import dev.sumanth.spd.utils.SpotifyManager
import org.json.JSONArray

private fun isScrapablePage(url: String?): Boolean {
    if (url == null) return false
    return url.contains("open.spotify.com/playlist/") ||
        url.contains("open.spotify.com/album/") ||
        url.contains("open.spotify.com/track/")
}

private fun pageTypeLabel(url: String?): String {
    return when {
        url?.contains("/playlist/") == true -> "Playlist — ready to scrape"
        url?.contains("/album/") == true -> "Album — ready to scrape"
        url?.contains("/track/") == true -> "Track — ready to scrape"
        url?.contains("/search/") == true -> "Search results — navigate to playlist or album"
        url?.contains("open.spotify.com") == true -> "Navigate to a playlist or album, then tap Scrape"
        else -> "Navigate to a playlist, album, or track"
    }
}

@Composable
fun SpotifyDialog(viewModel: HomeScreenViewModel) {
    var searchQuery by remember { mutableStateOf("") }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var isScraping by remember { mutableStateOf(false) }
    var currentPageType by remember { mutableStateOf("Navigate to a playlist or album, then tap Scrape") }

    fun navigateTo(input: String) {
        if (input.isBlank()) return
        val url = if (input.trim().startsWith("http")) {
            input.trim()
        } else {
            val encoded = java.net.URLEncoder.encode(input.trim(), "UTF-8").replace("+", "%20")
            "https://open.spotify.com/search/results/$encoded"
        }
        webViewRef?.loadUrl(url)
    }

    fun manualScrape() {
        val wv = webViewRef ?: return
        isScraping = true
        wv.evaluateJavascript(SpotifyManager.jsScript, null)
    }

    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(640.dp)
                .padding(12.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp
        ) {
            Column {
                // ---- Header ----
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(SpotifyGreen),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Filled.MusicNote,
                                contentDescription = null,
                                tint = Color.Black,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Column {
                            Text(
                                "Spotify Browser",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                currentPageType,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }

                    // Manual Scrape button
                    Button(
                        onClick = { manualScrape() },
                        enabled = !isScraping,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SpotifyGreen,
                            contentColor = Color.Black,
                            disabledContainerColor = SpotifyGreen.copy(alpha = 0.4f),
                            disabledContentColor = Color.Black.copy(alpha = 0.5f)
                        ),
                        modifier = Modifier
                            .height(36.dp)
                            .padding(end = 4.dp)
                    ) {
                        if (isScraping) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = Color.Black
                            )
                        } else {
                            Text(
                                "Scrape",
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }

                    IconButton(onClick = { viewModel.appStatus = Status.IDLE }) {
                        Icon(Icons.Filled.Close, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                // ---- Search bar ----
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Search songs, playlists, albums...") },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        leadingIcon = {
                            Icon(
                                Icons.Filled.Search,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { navigateTo(searchQuery) }),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = SpotifyGreen,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
                        )
                    )
                    IconButton(
                        onClick = { navigateTo(searchQuery) },
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(SpotifyGreen)
                    ) {
                        Icon(
                            Icons.Filled.Search,
                            contentDescription = "Go",
                            tint = Color.Black,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                // ---- Progress bar ----
                if (isLoading) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp),
                        color = SpotifyGreen,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    )
                }

                // ---- WebView ----
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp))
                ) {
                    AndroidView(
                        factory = { context ->
                            WebView(context).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.useWideViewPort = true
                                settings.loadWithOverviewMode = true
                                settings.userAgentString =
                                    "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/119.0.0.0 Mobile Safari/537.36"

                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): Boolean {
                                        val url = request?.url?.toString() ?: return false
                                        if (url.startsWith("intent://")) {
                                            extractFallbackUrl(url)?.let { fallback ->
                                                view?.loadUrl(fallback)
                                                return true
                                            }
                                        }
                                        if (url.startsWith("spotify:")) {
                                            view?.loadUrl(convertSpotifyUri(url))
                                            return true
                                        }
                                        return false
                                    }

                                    override fun onPageStarted(
                                        view: WebView?,
                                        url: String?,
                                        favicon: Bitmap?
                                    ) {
                                        super.onPageStarted(view, url, favicon)
                                        isLoading = true
                                        isScraping = false
                                        currentPageType = pageTypeLabel(url)
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        super.onPageFinished(view, url)
                                        isLoading = false
                                        Log.d("Scraper", "Page finished: $url")
                                        currentPageType = pageTypeLabel(url)
                                        if (isScrapablePage(url)) {
                                            isScraping = true
                                            view?.evaluateJavascript(SpotifyManager.jsScript, null)
                                        }
                                    }
                                }

                                webChromeClient = object : WebChromeClient() {
                                    override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                                        consoleMessage?.message()?.let { msg ->
                                            if (msg.startsWith("FINAL_ROWS:")) {
                                                val rows = JSONArray(msg.substringAfter("FINAL_ROWS: "))
                                                Log.d("Scraper", "FINAL_DATA: ${rows.length()}")
                                                viewModel.spotifyList = rows
                                                viewModel.appStatus = Status.SCRAPED
                                                isScraping = false
                                            } else if (msg.startsWith("JS: ERROR")) {
                                                isScraping = false
                                                viewModel.appStatus = Status.IDLE
                                            } else {
                                                Log.d("WebViewConsole", msg)
                                            }
                                        }
                                        return true
                                    }
                                }

                                loadUrl(viewModel.spotifyLink)
                            }.also { webViewRef = it }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
    }
}

private fun extractFallbackUrl(intentUrl: String): String? {
    val fallbackMatch = Regex("S\\.browser_fallback_url=([^;]+)").find(intentUrl)?.groups?.get(1)?.value
    return fallbackMatch?.let { Uri.decode(it) }
}

private fun convertSpotifyUri(spotifyUri: String): String {
    val path = spotifyUri.removePrefix("spotify:").replace(":", "/")
    return "https://open.spotify.com/$path"
}

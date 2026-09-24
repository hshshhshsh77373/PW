# SPD - Spotify Playlist Downloader

An advanced Android app that downloads Spotify playlists and YouTube videos using NewPipe Extractor and FFmpeg for audio conversion.

## Build

This is an Android project built with Kotlin + Jetpack Compose. Actual APK build happens via GitHub Actions (not in Replit). The workflow here just shows project info.

## Architecture

- **Language**: Kotlin
- **UI**: Jetpack Compose with Material 3
- **Min SDK**: 24 (Android 7.0)
- **Target SDK**: 34 (Android 14)

---

## All Features

### Spotify Download
- Scrape Spotify playlists / albums / individual tracks via embedded WebView (`SpotifyDialog.kt`)
- Download individual songs or entire playlists
- ZIP archive creation for batch downloads
- MP3 conversion via FFmpeg
- Success/failure rate per playlist tracked in history

### Music Library (Songs Tab)
- Auto-scans download folder for `.mp3` files (including YouTube audio-only downloads)
- Animated stats header: total songs, total duration, total size
- Search by title / artist
- Sort by name, date, size, duration, artist
- Swipe-to-delete with undo snackbar
- Mark favorites (persisted across sessions)
- Tap to play in the floating music player
- Pull-to-refresh (FAB)

### Floating Music Player
- Persists across all 4 original tabs (rendered in `MainActivity`)
- Collapsible bottom-sheet with mini-player bar
- Full controls: play/pause, prev/next, seek slider, shuffle, repeat, volume, favorite
- Synced with `MusicPlayerService` via `BroadcastReceiver` in `HomeScreenViewModel`

### Music Player Service & Widget
- `MusicPlayerService` — foreground service with `MediaSession` + `MediaStyle` notification
  - Notification controls: Shuffle | Seek−10s | Prev | Play/Pause | Next | Seek+10s | Repeat | Favorite | Close
  - Lockscreen / quick-settings media card via `MediaSession`
  - Compact view: Prev / Play-Pause / Next
- `MusicPlayerWidgetProvider` — home screen widget
  - Scrollable song list (`ListView` via `RemoteViewsService`)
  - Currently playing song highlighted in SpotifyGreen
  - Tap any song → plays it (works when app is closed)
  - All playback controls + Refresh button
  - Resize: min 280×300dp → 280×200dp

### Download History
- Card-based list of past download sessions
- Tap card → opens folder in system file manager (`DocumentsContract`)
- Expandable song list per session
- Song count, success rate, download date shown

### Preferences
- Download folder picker
- Auto-update toggle
- About / version info

### Crash Recovery
- Full-screen crash dialog with stacktrace copy-to-clipboard

### Auto-Update Checker
- Polls GitHub Releases on launch; shows `UpdateDialog` if newer version found

---

## YouTube Feature (New)

### 5th Bottom Tab — YouTube
- `YoutubeDownloadScreen.kt` — full search & download UI

#### Search
- Search bar with YouTube-red accent
- Searches via NewPipe Extractor → shows thumbnail, title, channel, duration, view count cards
- Loading skeleton + error state

#### URL / Playlist Detection
- Paste a YouTube video URL → fetches video info directly
- Paste a playlist URL → shows thumbnail grid with multi-select
  - "Select All" / individual checkboxes
  - "Download Selected" button with count badge

#### Quality Selector
- Per-video quality picker: 720p, 480p, 360p, Audio Only
  - 720p/480p/360p = combined stream (direct download, no mux)
  - 1080p+ = video-only + audio-only streams → FFmpeg muxed to MP4 (where available)
  - Audio Only → saves as `.mp3` in Songs folder (appears in Songs library tab)

#### Download State
- Per-card progress indicator (0–100%)
- Status chips: Queued → Downloading → Done / Failed

### YouTube Download Service (`YoutubeDownloadService.kt`)
- Foreground service with `START_STICKY` + `stopWithTask="false"` → **survives app swipe-from-recents**
- `foregroundServiceType="dataSync"` (Android 12+ requirement)
- Notification shows per-song progress percentage (low-priority channel, no sound)
- Coroutine `Channel`-based download queue (sequential, cancellable)
- Broadcasts `ACTION_DOWNLOAD_PROGRESS / COMPLETE / FAILED` with `setPackage()` (no leakage)

### YouTube Library Tab (inside Library screen)
- `LibraryScreen` now has two pill sub-tabs at top:
  - **🎵 Songs** (SpotifyGreen) — original library, unchanged
  - **▶ YouTube** (YouTube-red) — downloaded video library
- `YoutubeLibraryTab.kt` — same feature parity as Songs tab:
  - Animated stats header (video count, total duration, total size)
  - Search by title / channel
  - Sort by name / date / size / duration
  - Swipe-to-delete with undo
  - Favorites
  - Tap → opens `VideoPlayerScreen`

### Full-Screen Video Player (`VideoPlayerScreen.kt`)
- Dialog fills entire screen (black background)
- ExoPlayer `PlayerView` with `useController = false` (custom controls overlay)

#### Gesture Controls (Pro Video Player Style)
- **Single tap** — show / hide controls overlay (with 4-second auto-hide)
- **Double tap left** — seek −10 seconds
- **Double tap right** — seek +10 seconds
- **Swipe left/right (horizontal drag)**
  - Seeks through video relative to drag distance
  - Full screen width = up to 3 minutes of seek span
  - Live preview: center overlay shows `±H:MM:SS` delta + destination timestamp + mini progress bar
  - Seek is committed on finger release
- **Swipe up/down on RIGHT side of screen**
  - Controls media volume
  - Real vertical pill slider appears on right edge (SpotifyGreen fill)
  - Volume icon + percentage label
  - Auto-hides 1.8 s after last touch
- **Swipe up/down on LEFT side of screen**
  - Controls screen brightness (in-app window brightness, no permission needed)
  - Real vertical pill slider appears on left edge (gold fill)
  - Brightness icon + percentage label
  - Auto-hides 1.8 s after last touch

#### Resize / Aspect Ratio Modes (5 modes, cycle with button)
| Mode | ExoPlayer constant | Description |
|------|--------------------|-------------|
| **Fit** | `RESIZE_MODE_FIT` | Maintain aspect ratio, letterbox/pillarbox |
| **Zoom** | `RESIZE_MODE_ZOOM` | Zoom to fill screen, crop edges |
| **Stretch** | `RESIZE_MODE_FILL` | Stretch to fill (ignores aspect ratio) |
| **Full Width** | `RESIZE_MODE_FIXED_WIDTH` | Fill width, adjust height |
| **Full Height** | `RESIZE_MODE_FIXED_HEIGHT` | Fill height, adjust width |
- Button in top bar shows current mode name below the icon (SpotifyGreen)
- Tap cycles to next mode; applies instantly to `PlayerView.resizeMode`

#### Other Controls
- Close button (top left)
- Title + channel (top centre)
- Playback speed selector (0.25×–3×) with current speed shown below icon
- Fullscreen toggle (landscape orientation)
- Bottom seek slider (SpotifyGreen thumb + track)
- Current / total time labels (current turns green during gesture seek)
- Prev / Next skip buttons (when playing a playlist)
- Play/Pause large circle button (SpotifyGreen)
- ±10 s rewind / fast-forward buttons
- Playlist position counter (e.g. "3 / 12")

---

## Key Components

### Screens
- `HomeScreen.kt` — Main Spotify download screen
- `HistoryScreen.kt` — Download history
- `LibraryScreen.kt` — Music library with 🎵 Songs / ▶ YouTube tab switcher
- `PreferencesScreen.kt` — Settings
- `YoutubeDownloadScreen.kt` — YouTube search, URL/playlist download

### New Files (YouTube Feature)
- `model/LocalVideo.kt` — data class for a downloaded video file
- `utils/YoutubeDownloadManager.kt` — NewPipe search, video info, playlist info, stream download, FFmpeg mux
- `service/YoutubeDownloadService.kt` — Foreground download service
- `ui/viewmodel/YoutubeDownloadViewModel.kt` — Search/download state + BroadcastReceiver
- `ui/viewmodel/YoutubeLibraryViewModel.kt` — YouTube Videos folder scanner
- `ui/screen/YoutubeDownloadScreen.kt` — YouTube download UI (search, URL, playlist grid)
- `ui/screen/YoutubeLibraryTab.kt` — YouTube library tab (swipe-delete, favorites, sort, search)
- `ui/component/VideoPlayerScreen.kt` — Full-screen ExoPlayer with all gestures + resize

### Services
- `MusicPlayerService.kt` — Foreground service with MediaSession + MediaStyle notification
- `MusicPlayerWidgetProvider.kt` + `WidgetSongListService.kt` — Home screen widget
- `YoutubeDownloadService.kt` — Foreground service for YouTube downloads (survives recents swipe)

### ViewModels
- `HomeScreenViewModel.kt` — Spotify download state, BroadcastReceiver bridge
- `LibraryViewModel.kt` — Songs library state
- `YoutubeDownloadViewModel.kt` — YouTube search/download state
- `YoutubeLibraryViewModel.kt` — YouTube library state

### Utils
- `DownloadManager.kt` — NewPipe audio download + FFmpeg MP3
- `YoutubeDownloadManager.kt` — NewPipe video/audio download + FFmpeg mux
- `SpotifyManager.kt` — Spotify track scraping via JS injection
- `DownloadHistoryManager.kt` — SharedPreferences JSON history
- `SharedPref.kt` — App settings
- `PermissionUtils.kt` — Storage permission helpers

---

## Design System

- **Primary accent**: `#1DB954` (SpotifyGreen)
- **YouTube accent**: `#FF0000` (YouTube red)
- **Dark background**: `#101410`
- **Light background**: `#F6FBF7`
- **Cards**: `RoundedCornerShape(20.dp)` throughout
- **Typography**: Material 3 type scale with custom weight overrides

---

## Dependencies Added (YouTube Feature)
- `androidx.core:core-splashscreen:1.0.1` — Splash screen
- `io.coil-kt:coil-compose:2.6.0` — Async image loading (video thumbnails)
- `com.github.teamnewpipe:NewPipeExtractor:v0.26.3` — YouTube extraction (existing)
- `androidx.media3:media3-exoplayer:1.1.1` — ExoPlayer (existing)
- `androidx.media3:media3-ui:1.1.1` — `PlayerView` + `AspectRatioFrameLayout` (existing)

## Permissions Added
- `android.permission.FOREGROUND_SERVICE_DATA_SYNC` (Android 14+)

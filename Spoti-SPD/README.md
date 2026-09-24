# SPD — Spotify Playlist Downloader

<div align="center">

<img src="docs/icon.png" alt="SPD app icon" width="120" height="120" />

**A Kotlin and Jetpack Compose Android app for downloading, organizing, and playing music and YouTube media.**

[![Version](https://img.shields.io/badge/version-1.10.4-blue.svg)](app/build.gradle.kts)
[![Android](https://img.shields.io/badge/Android-7.0%2B-3ddc84.svg)](https://developer.android.com/about/versions/nougat)
[![Target SDK](https://img.shields.io/badge/target%20SDK-36-4285f4.svg)](https://developer.android.com/about/versions/16)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.2.10-7f52ff.svg)](https://kotlinlang.org/)
[![Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-6750a4.svg)](https://developer.android.com/compose)
[![License](https://img.shields.io/badge/license-MIT-red.svg)](LICENSE)

[Download](#download) · [Features](#features) · [Build from source](#build-from-source) · [Architecture](#architecture)

</div>

---

## About

SPD is an Android media downloader and player with two connected workflows:

- Download tracks from Spotify links through the built-in Spotify browser.
- Search, stream, and download YouTube videos, playlists, and audio tracks.
- Scan downloaded media into local music and video libraries.
- Play local music in the background or play YouTube media online.

The app is designed for Android 7.0 (API 24) and newer. The current application version is
**1.10.4** (`versionCode 26`).

> **Legal note:** SPD is an independent open-source project. Only download or use media when
> you have the right to do so. You are responsible for following the terms of the services you
> use and the copyright laws that apply to you.

## Screenshots

<div align="center">
<table>
  <tr>
    <td align="center">
      <img src="docs/screenshot_home.png" alt="SPD home screen" width="210" /><br />
      <b>Home</b>
    </td>
    <td align="center">
      <img src="docs/screenshot_library.png" alt="SPD music library" width="210" /><br />
      <b>Library</b>
    </td>
    <td align="center">
      <img src="docs/screenshot_player.png" alt="SPD video player" width="420" /><br />
      <b>Video player</b>
    </td>
    <td align="center">
      <img src="docs/screenshot_widget.png" alt="SPD home screen widget" width="210" /><br />
      <b>Widget</b>
    </td>
  </tr>
</table>
</div>

## Features

### Spotify downloads

- Open Spotify playlist, album, or track links in the embedded Spotify browser.
- Extract one track or a complete playlist for download.
- Download selected tracks or package a batch as a ZIP archive.
- Resolve audio through the app's downloader pipeline and convert to MP3 where selected.
- Preserve downloaded metadata and embed resolved cover art when available.
- Pause, resume, or cancel an active download from the app and its notification.
- See the current track, overall progress, and success/failure results in download history.

The Home screen also recognizes pasted YouTube links and routes them to the YouTube flow.

### YouTube search and downloads

The YouTube tab supports:

- Search with NewPipe Extractor, including thumbnails, title, channel, duration, and view count.
- Load a single video from a URL.
- Load a playlist from a URL and select individual items or all items.
- Queue multiple downloads with per-item progress and `Queued`, `Downloading`, `Done`, and
  `Failed` states.
- Pause or resume all active downloads.
- Choose an available video quality or audio-only output.
- Download video and audio streams separately and mux them into MP4 when required.
- Save audio-only downloads as MP3 files that appear in the Songs library.
- Continue downloads in a foreground service when the app is removed from Recents.
- View active, session, and persistent YouTube download history.

YouTube extraction depends on upstream service behavior. If YouTube changes its endpoints or
requires verification, update SPD before assuming the local downloader is broken. The app includes
a health check that can report search, stream, network, or verification failures.

### Online YouTube player

YouTube results can be played without downloading them first:

- Mini-player that remains mounted while navigating between tabs.
- Full-screen playback using Media3 ExoPlayer.
- Automatic quality selection based on the estimated connection speed.
- Adaptive DASH playback when YouTube provides the required stream metadata.
- Manual video quality and audio-track selection.
- Prefetching of the next queue item to make playlist transitions faster.
- Resume position tracking through YouTube watch history.
- Previous/next queue controls, seek controls, fullscreen mode, and audio-only handoff.

### Local music library

The Songs library scans the selected folder, or optionally all available storage, for:

`mp3` · `m4a` · `flac` · `wav` · `ogg` · `aac` · `opus` · `wma`

Library features include:

- Song count, total duration, and total storage statistics.
- Search by title and artist.
- Sort by name, date, size, duration, or artist.
- Album artwork extraction and caching from embedded file art.
- Persistent favorites.
- Swipe-to-delete with confirmation.
- Pull-to-refresh scanning with progress.
- A local playback queue and a collapsible floating music player.
- A separate YouTube library tab for downloaded videos, with search, sorting, favorites,
  scanning, deletion, and full-screen playback.

### Metadata editor

Use the three-dot menu on a local song to edit supported embedded metadata, including:

- Title
- Artist
- Album
- Album artist
- Composer
- Genre
- Lyrics
- Track number
- Disc number
- Track and album ReplayGain values
- Embedded cover art

SPD writes supported tags to the media file using JAudioTagger. On Android versions that require
it, the system may ask you to approve write access before the file is changed.

### Local music player

- Floating mini-player available above the main tabs.
- Full-screen music player with album art and metadata.
- Background playback through `MusicPlayerService`.
- Media session integration for the lock screen and system media controls.
- Play/pause, previous/next, seeking, shuffle, repeat, volume, favorites, queue, lyrics, and
  sleep timer controls.
- Audio metadata and embedded artwork are used when available.

### Home screen widget

The music widget provides:

- A scrollable list of local songs.
- Current-song highlighting and animated playing state.
- Play, pause, previous, next, shuffle, repeat, seek, volume, favorite, refresh, and sleep timer
  controls.
- A shortcut into the library.
- Widget list sorting and scan controls.
- Updates from the playback service without rebuilding the entire list on every playback tick.

### Video player

Downloaded videos open in the custom full-screen player. The player includes:

- Fit, Zoom, Stretch, Full Width, and Full Height resize modes.
- Play/pause, previous/next, ±10-second seek, repeat, speed, mute, orientation, and
  picture-in-picture controls.
- Playback speed presets from 0.25× to 4× plus custom speed from 0.1× to 8×.
- Sleep timer presets and a visible countdown.
- Horizontal gesture seeking with a destination preview.
- Right-side volume gestures and left-side brightness gestures.
- Saved resume position for partially watched videos.
- Audio-only handoff to the background music player.
- Stylus and touch annotation tools:
  - Laser pointer with dot or trail mode.
  - Pen, highlighter, and eraser.
  - Color palette, eyedropper, fast colors, opacity, thickness, and fade controls.
  - Undo, redo, clear, pause/resume, and screenshot actions.
- Support for opening compatible video files from other Android apps.

### Theme Studio and settings

Theme Studio applies appearance changes across the app and persists them between launches:

- System, light, or dark mode.
- Presets including Spotify, Ivory, Aurora, Ocean, Sunset, Mono, Midnight Club, Velvet Room,
  Matcha Atelier, Ember Noir, Lavender Haze, Cobalt Signal, Desert Vinyl, and Terminal Green.
- Custom accent color and hue.
- Solid, gradient, or glass surface treatment.
- Adjustable corner softness, ambient glow, animated accents, and compact library layout.
- One-tap reset to the default Spotify theme.

Settings also includes the download location picker, library scan location, widget diagnostics,
and app/about information.

## Main navigation

| Tab | Purpose |
| --- | --- |
| **Home** | Spotify browser, link input, download actions, and the music player entry point |
| **History** | Spotify download sessions and live Spotify download progress |
| **Library** | Songs library plus the downloaded YouTube video library |
| **YouTube** | Search, URL/playlist loading, online playback, and YouTube downloads |
| **Settings** | Download location, Theme Studio, widget diagnostics, and app information |

The app keeps the online YouTube player and local music player state above the pager. Changing
tabs does not unnecessarily stop active playback.

## Download

### GitHub Releases

Download the latest signed APK from the repository's
[Releases page](https://github.com/neet-ctrl/Spoti-SPD/releases).

1. Download the APK for the release you want.
2. Allow your browser or file manager to install apps from that source if Android asks.
3. Install the APK and grant the requested runtime permissions.

### GitHub Actions artifacts

The repository has two build workflows:

- **Build and Release** (`build.yml`) runs on pushes to `main` and manual dispatch. It publishes a
  debug APK artifact and a prerelease debug GitHub release.
- **Build Release APK** (`build-release.yml`) runs on pushes to `main` or `master`, version tags
  beginning with `v`, and manual dispatch. It creates a signed release APK artifact and a
  non-prerelease GitHub release.

Open the repository's [Actions page](https://github.com/neet-ctrl/Spoti-SPD/actions), select a
successful run, and download the APK from its artifacts.

## Build from source

### Requirements

- Android Studio with Android SDK Platform 36 installed, or an equivalent Android SDK setup.
- JDK 17.
- An Android device or emulator running API 24 or newer.
- Internet access for Gradle dependency resolution and media extraction.

The checked-in Gradle wrapper uses **Gradle 9.2.1**, so use the wrapper instead of a globally
installed Gradle version.

### Debug build

```bash
git clone https://github.com/neet-ctrl/Spoti-SPD.git
cd Spoti-SPD

chmod +x ./gradlew
./gradlew assembleDebug
```

The APK is written to:

```text
app/build/outputs/apk/debug/app-debug.apk
```

To install directly on a connected device:

```bash
./gradlew installDebug
```

### Release build

```bash
./gradlew assembleRelease
```

The release build uses the repository's configured release signing setup. Do not commit private
signing credentials or replace a shared release keystore casually; changing signing identity
prevents Android from updating an existing installation in place.

### Spotify credentials in CI

The debug GitHub Actions workflow creates the generated `secrets.xml` resource from the
repository's `CLIENT_ID` and `CLIENT_SECRET` Actions secrets before building. Keep those values
in GitHub Actions secrets or another secure local configuration; never add them to source control
or paste them into an issue.

## Architecture

### Technology stack

- **Language:** Kotlin 2.2.10
- **Build:** Android Gradle Plugin 9.0.1 and Gradle 9.2.1
- **UI:** Jetpack Compose with Material 3
- **State:** ViewModels, Kotlin Coroutines, StateFlow, and SharedPreferences-backed stores
- **Minimum SDK:** 24
- **Compile/target SDK:** 36
- **Video and adaptive playback:** AndroidX Media3 / ExoPlayer 1.1.1
- **Image loading:** Coil 2.6.0
- **YouTube extraction:** NewPipe Extractor 0.26.3
- **Audio tags and artwork:** JAudioTagger 3.0.1
- **Networking:** OkHttp 5.3.2
- **Audio/video processing:** FFmpeg-based processing supplied by the app's media pipeline
- **Background work:** Foreground services and WorkManager
- **Persistence:** SharedPreferences and JSON; this project does not currently use Room

### Project layout

```text
app/src/main/java/dev/sumanth/spd/
├── MainActivity.kt
├── model/
├── service/
│   ├── MusicPlayerService.kt
│   ├── MusicPlayerWidgetProvider.kt
│   ├── WidgetSongListService.kt
│   └── YoutubeDownloadService.kt
├── ui/
│   ├── component/
│   ├── components/
│   ├── screen/
│   ├── theme/
│   └── viewmodel/
└── utils/
    ├── Downloader.kt
    ├── LibraryScanner.kt
    ├── SongMetadataEditor.kt
    ├── Spotify.kt
    └── YoutubeDownloadManager.kt
```

Important boundaries:

- `MainActivity` owns the five-tab pager, overlay dismissal, tab back stack, and shared player
  state.
- `HomeScreenViewModel` owns Spotify input, download state, local music playback state, and
  Spotify download notifications.
- `YoutubeDownloadViewModel` owns YouTube search, URL/playlist resolution, queue state, and
  download broadcasts.
- `YoutubeLibraryViewModel` scans and manages downloaded video files.
- `LibraryViewModel` scans local audio, manages favorites and metadata edits, and coordinates
  MediaStore write permission.
- `MusicPlayerService` provides persistent local playback and media-session integration.
- `YoutubeDownloadService` provides resilient foreground YouTube downloads.

## Permissions

Android asks for different subsets of these permissions depending on the OS version and the
feature being used:

| Permission | Used for |
| --- | --- |
| `INTERNET` | Spotify/YouTube extraction, search, streaming, and downloads |
| `READ_EXTERNAL_STORAGE` | Reading local media on older Android versions |
| `WRITE_EXTERNAL_STORAGE` | Writing media on older Android versions |
| `MANAGE_EXTERNAL_STORAGE` | Optional broad storage scanning where the user enables it |
| `READ_MEDIA_AUDIO` | Reading audio on newer Android versions |
| `READ_MEDIA_VIDEO` | Reading video on newer Android versions |
| `READ_MEDIA_IMAGES` | Reading selected cover-art/image content where required |
| `FOREGROUND_SERVICE` | Long-running playback and download work |
| `FOREGROUND_SERVICE_MEDIA_PLAYBACK` | Background music playback |
| `FOREGROUND_SERVICE_DATA_SYNC` | YouTube download service |
| `POST_NOTIFICATIONS` | Playback and download notifications on Android 13+ |
| `RECEIVE_BOOT_COMPLETED` | Playback/widget service lifecycle support |
| `WRITE_SETTINGS` | In-app brightness control for the video player |

Grant only the access needed for the feature you use. The app's permission dialog and Android's
system settings remain the source of truth for the final permission state.

## Troubleshooting

### Spotify link does not load

Check the network connection and make sure the link is public and valid. Spotify may change the
page structure used by the embedded browser; if extraction stops working after a service change,
check for a newer SPD build.

### YouTube search or download fails

Run the app's health check when it is shown. A failure can mean that YouTube returned no streams,
requested verification, changed its API behavior, or is temporarily unreachable. Updating the
NewPipe-based extraction code may be required after an upstream change.

### Local songs or videos are missing

Open Settings or the relevant library header and choose the correct folder. You can enable a
whole-storage scan when appropriate, then use the refresh button. Confirm that Android granted
the media/storage permission required by your version of Android.

### Metadata editing is rejected

On Android 11 and newer, approve the system dialog allowing SPD to modify the selected media
file. Some formats or locations cannot be edited through the available Android storage APIs.

### Notifications or background playback stop

Allow notifications, remove SPD from battery optimization if your device manufacturer restricts
background work, and avoid force-stopping the app. YouTube downloads run in a foreground service,
but Android can still stop work after an explicit force-stop.

### Release APK cannot update an existing installation

Android requires an update to use the same application ID and signing identity as the installed
APK. Install the matching signed build or uninstall the old build before installing a differently
signed development APK.

## Contributing

1. Fork the repository.
2. Create a focused branch:

   ```bash
   git checkout -b feature/short-description
   ```

3. Make the smallest coherent change.
4. Build the project with `./gradlew assembleDebug`.
5. Test on the oldest supported Android version you can access as well as a current Android
   release.
6. Update documentation when behavior, permissions, or build steps change.
7. Open a pull request with a clear summary and testing notes.

Please keep new UI consistent with the existing Compose/Material 3 structure and keep playback,
download, widget, and storage work in their existing service/viewmodel boundaries.

## License

SPD is released under the [MIT License](LICENSE).

## Acknowledgements

- [NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor) for YouTube extraction.
- [AndroidX Media3](https://developer.android.com/media/media3) for playback and media sessions.
- [JAudioTagger](https://www.jthink.net/jaudiotagger/) for audio tag and artwork support.
- [Jetpack Compose](https://developer.android.com/compose) and Material 3 for the UI toolkit.
- [Coil](https://coil-kt.github.io/coil/) for image loading.

---

**Current version:** 1.10.4 · **Application ID:** `dev.sumanth.spd` · **Maintainer:** Shakti Kumar
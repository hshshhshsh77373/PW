---
name: SPD full-screen player
description: Architecture of the full-screen player, LocalPlaybackItem album art fix, overlay placement, and the faithful PixelPlayer port details.
---

## Implementation (complete as of July 2026)

### Files changed / created
- `app/build.gradle.kts` — added `androidx.palette:palette-ktx:1.0.0`
- `LocalSong.kt` — `LocalPlaybackItem` now has `lyrics: String? = null`
- `HomeScreenViewModel.kt` — added `currentSongLyrics`, `localPlaybackQueue`, `currentQueueIndex`, `playFromQueueIndex(Int)`
- `LibraryScreen.kt` — both `LocalPlaybackItem(...)` construction sites pass `lyrics = it.lyrics`
- `FullScreenMusicPlayer.kt` — complete rewrite (see below)
- `SpdLyricsSheet.kt` — new full-screen lyrics overlay
- `SpdQueueSheet.kt` — new full-screen queue overlay
- `SpdNoLyricsDialog.kt` — dialog when no lyrics found

### FullScreenMusicPlayer architecture

**Dynamic background**: Palette API extracts dominant color from album art file path
(`BitmapFactory.decodeFile`), darkened 28% toward black for top gradient stop.
Fall-back: `Color(0xFF1A3320)`.

**Private composables** (all in FullScreenMusicPlayer.kt):
- `SpdToggleSegmentButton` — faithful port of PixelPlayer's `ToggleSegmentButtonContainer`.
  Animates corner radius (8 dp inactive → `activeCornerRadius` active, Spring.StiffnessLow)
  and background color (tween 250 ms). Takes `ImageVector` instead of drawable resource ID.
- `SpdBottomToggleRow` — faithful port of PixelPlayer's `BottomToggleRow`.
  `AbsoluteSmoothCornerShape(60dp, 60%)` container; three `SpdToggleSegmentButton`s
  (shuffle=SpotifyGreen, repeat=SpotifyGreen, favorite=pink). Height 66 dp.
- `SpdAnimatedPlaybackControls` — faithful port of PixelPlayer's `AnimatedPlaybackControls`.
  `CircleShape` for prev/next; `AbsoluteSmoothCornerShape` for play/pause morphing
  60 dp (paused) → 26 dp (playing) via spring. Weight-based press animation
  (expand 1.1×, compress 0.65× on each click side). `Crossfade(tween(150))` for icon.
  Uses `PlaybackBtnType` enum; auto-resets after 220 ms / 600 ms delay.

**Layout**: Column inside `windowInsetsPadding(systemBars)`.
- Top bar: collapse `CircleShape` + "Now Playing" label + asymmetric queue pill
  (topStart=6dp, topEnd=50dp, bottomStart=6dp, bottomEnd=50dp).
- Album art: `BoxWithConstraints` weight(1f), `AbsoluteSmoothCornerShape(20dp, 60%)`,
  scale animation (0.93 paused → 1.0 playing).
- Metadata row: title (`headlineSmall Bold`) + artist (`titleMedium`) with `basicMarquee`
  when playing; `FilledIconButton` for lyrics (44dp).
- Progress: `Slider` + time labels + audio-meta chip.
- `SpdAnimatedPlaybackControls` height=80dp.
- `SpdBottomToggleRow` height=66dp (fills width).

**Sheet overlays** — `AnimatedVisibility` inside the root `Box` (above main column):
- LyricsSheet: `slideInVertically { it/5 } + fadeIn(220)` — `SpdLyricsSheet`
- QueueSheet: `slideInVertically { it } + fadeIn(260)` — `SpdQueueSheet`
- No-lyrics dialog: rendered outside the Box as a `Dialog`.

### Color mapping (no Material You dynamic color in SPD)
- Skip buttons (prev/next): `Color.White.copy(0.15f)` / `Color.White`
- Play/pause button: `SpotifyGreen` / `Color.Black`
- Toggle row container: `Color.White.copy(0.08f)`
- Toggle inactive: `Color.White.copy(0.13f)` bg / `Color.White.copy(0.50f)` icon
- Shuffle/repeat active: SpotifyGreen / Color.Black
- Favorite active: `Color(0xFFE91E63)` / Color.White

### ViewModel additions
```kotlin
val currentSongLyrics: String?       // reads lyrics from localPlaybackList
val localPlaybackQueue: List<LocalPlaybackItem> // snapshot of localPlaybackList
val currentQueueIndex: Int           // serviceSongPosition or currentLocalIndex
fun playFromQueueIndex(index: Int)   // sendActionToService(ACTION_PLAY_SONG_INDEX)
```

**Why**: `localPlaybackList` is private; queue and lyrics had no public surface before.
`playFromQueueIndex` sends `ACTION_PLAY_SONG_INDEX` to the MusicPlayerService
(the same mechanism used by widget and LibraryScreen).

### Icon strategy
All icons use `Icons.Rounded.*` (from `material-icons-extended`) — no custom drawable
resources needed. SPD's res/drawable only has widget-specific resources.

### SpdLyricsSheet
Shows plain-text `lyrics` in a `verticalScroll` Text centered in the screen.
Bottom: simple 3-button transport row (CircleShape, SpotifyGreen play/pause).
Shows placeholder if lyrics null/blank.

### SpdQueueSheet
`LazyColumn` of `LocalPlaybackItem`s. Current song highlighted with white 10% bg
and an `Icons.Rounded.Equalizer` indicator (SpotifyGreen when playing).
Taps call `onSongClick(index)` → `playFromQueueIndex`. Bottom row: shuffle + repeat pills.
Scrolls to `currentIndex` on open via `LaunchedEffect`.

### SpdNoLyricsDialog
`Dialog` → `Surface(RoundedCornerShape(32.dp), surfaceContainerHigh)`.
Lyrics icon in a `primaryContainer` circle, title, body text directing to Edit Song,
single "Got it" dismiss TextButton.

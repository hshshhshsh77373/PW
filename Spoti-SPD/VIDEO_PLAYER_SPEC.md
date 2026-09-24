# VideoPlayerScreen — Complete Implementation Spec

> Use this document to recreate the full-screen video player exactly.
> Source file: `app/src/main/java/dev/sumanth/spd/ui/component/VideoPlayerScreen.kt`
> Technology: Kotlin, Jetpack Compose, ExoPlayer (media3 1.1.1)

---

## Overview

A full-screen Dialog-based video player using ExoPlayer with a custom Compose controls overlay. No native ExoPlayer controller (`useController = false`). Covers the entire screen with a pure black background. Opened as a Compose `Dialog` with `usePlatformDefaultWidth = false` and `dismissOnBackPress = true`. Forces landscape orientation on open; restores to `SCREEN_ORIENTATION_UNSPECIFIED` on close.

---

## Entry Point

```kotlin
@Composable
fun VideoPlayerScreen(
    video: LocalVideo,              // The video to play
    playlist: List<LocalVideo> = emptyList(),  // Optional playlist
    startIndex: Int = 0,           // Index within playlist to start at
    onDismiss: () -> Unit          // Called when user closes the player
)
```

`LocalVideo` data class fields used:
- `filePath: String` — absolute path to the local video file
- `title: String` — display title (shown in top bar)
- `channelName: String` — channel/artist (shown in SpotifyGreen under title, hidden if blank)

---

## Color Palette

| Role | Value |
|------|-------|
| Background | `Color.Black` |
| Primary accent | `SpotifyGreen` = `#1DB954` |
| Brightness slider | `Color(0xFFFFD700)` (gold) |
| Muted state | `Color(0xFFFF5252)` (red) |
| Active track (speed slider) | `Color(0xFF2196F3)` (blue) |
| Dialog/overlay bg | `Color(0xFF1C1C2E)` (dark navy) |
| Overlay scrim | `Color.Black.copy(alpha = 0.72f–0.88f)` |
| Locked circle bg | `Color.Black.copy(alpha = 0.65f)` |
| White elements | `Color.White` (full/partial alpha) |

---

## State Variables

```
isPlaying       Boolean   — mirrors exoPlayer.isPlaying
position        Long ms   — current playback position
duration        Long ms   — video duration
showControls    Boolean   — overlay visibility (auto-hides after 4s when playing)
isLandscape     Boolean   — true = landscape (default)
playbackSpeed   Float     — current playback speed (default 1f)
showSpeedMenu   Boolean   — speed overlay panel visible
isMuted         Boolean   — audio muted
repeatOne       Boolean   — single-video repeat mode
resizeMode      Enum      — one of 5 VideoResizeMode values
isLocked        Boolean   — screen locked (controls hidden)
showUnlockHint  Boolean   — "Long press to unlock" tip visible
sleepTimerEndMs Long ms   — epoch ms when sleep timer fires (0 = inactive)
sleepTimerRemainingMs Long ms — countdown display value
showSleepDialog Boolean   — sleep timer dialog open
resumePositionMs Long ms  — saved resume position loaded from SharedPrefs
showResumeBanner Boolean  — resume banner visible
volumeLevel     Float 0–1 — normalized volume
brightnessLevel Float 0–1 — in-app window brightness (0.01 min)
showVolumeSlider Boolean  — right-edge slider visible
showBrightnessSlider Boolean — left-edge slider visible
showSeekOverlay Boolean   — centre seek preview overlay visible
seekDeltaMs     Long      — current seek delta for overlay
seekPreviewMs   Long      — preview destination position ms
showDtLeft      Boolean   — double-tap left feedback circle visible
showDtRight     Boolean   — double-tap right feedback circle visible
currentIndex    Int       — current index in playlist
seeking         Boolean   — user dragging seek bar
seekSliderFrac  Float     — seek bar slider fraction
```

---

## Progress Persistence

```kotlin
private const val VIDEO_PROGRESS_PREFS = "video_progress_prefs"
private const val RESUME_THRESHOLD_MS  = 10_000L   // min position to save/resume
private const val FINISH_THRESHOLD     = 0.95f     // treat video as finished
```

- **Auto-save**: every 5 seconds while `isPlaying`, if `position >= 10s` and `position/duration < 0.95`
- **Save on close**: same condition (via `DisposableEffect`)
- **Clear on close**: if `position/duration >= 0.95` (video finished → remove save)
- **Key**: `filePath.hashCode().toString()` in `SharedPreferences`
- **Resume banner**: shown on open if saved position exists and `savedPos >= 10s`; auto-dismisses after 5 seconds

---

## Launch Behavior

1. Force landscape: `requestedOrientation = SCREEN_ORIENTATION_LANDSCAPE`
2. Load video: `exoPlayer.setMediaItem(MediaItem.fromUri(filePath))`, `prepare()`, `playWhenReady = true`
3. Check saved progress: load from SharedPrefs; if `>= 10s` → show resume banner
4. On close (`DisposableEffect.onDispose`): save/clear progress, `exoPlayer.release()`, restore orientation to `SCREEN_ORIENTATION_UNSPECIFIED`

---

## Polling Loop

Runs every 250ms via `LaunchedEffect(exoPlayer)`:
- Updates `isPlaying`, `position`, `duration`
- Updates `seekSliderFrac` (when not in manual seek)
- Auto-saves progress every 5s while playing

---

## Auto-hide Logic

`LaunchedEffect(showControls, isPlaying)`:
- If `showControls && isPlaying` → wait 4000ms → `showControls = false`

---

## Gesture System

Implemented as a single `pointerInput(isLocked)` on the root `Box`, using `awaitEachGesture` + raw pointer tracking.

### When `isLocked = true`
All pointer events are drained without processing. Only the Lock button (bottom-left circle) is interactive.

### When `showSpeedMenu = true`
Pointer events passed to child elements. Gesture seek/swipe disabled.

### Gesture Classification

On first move > `touchSlop`:
- `|dx| > |dy|` → **Horizontal seek** (type 1)
- `|dx| < |dy|` → **Vertical volume/brightness** (type 2)
  - `startX > width * 0.5` → right half = volume
  - `startX < width * 0.5` → left half = brightness

### Gesture: Single Tap
- Finger released with `elapsed < 350ms` and no movement
- If no previous tap within 380ms → schedule single-tap after 390ms: `showControls = !showControls`
- If previous tap within 380ms at same X ±120px → double tap (see below)

### Gesture: Double Tap
- Left half: `seekTo(position - 10_000ms)`, show `showDtLeft` for 650ms
- Right half: `seekTo(position + 10_000ms)`, show `showDtRight` for 650ms
- Resets `lastTapMs = 0`

### Gesture: Horizontal Seek
- Seek span: `min(duration, 180_000ms)` mapped across full screen width
- `delta = (dx / screenWidth) * span`
- `seekPreviewMs = (startPosition + delta).coerceIn(0, duration)`
- Shows `SeekOverlay` at center with live preview
- On finger release: `exoPlayer.seekTo(seekPreviewMs)`, overlay fades after 600ms

### Gesture: Vertical Volume (right half)
- `increment = -(deltaY / screenHeight * 0.65f)` per pointer event
- Clamps to `0f..1f`
- Calls `audioManager.setStreamVolume(STREAM_MUSIC, (level * maxVol).roundToInt(), 0)`
- Shows `VerticalSliderOverlay` at `Alignment.CenterEnd`, padding `end = 14dp`
- Auto-hides 1800ms after finger release

### Gesture: Vertical Brightness (left half)
- Same math as volume
- Clamps to `0.01f..1f`
- Sets `window.attributes.screenBrightness = level` (no permission needed)
- Shows `VerticalSliderOverlay` at `Alignment.CenterStart`, padding `start = 14dp`
- Auto-hides 1800ms after finger release

---

## UI Layer Stack (inside root Box)

```
1. AndroidView (ExoPlayer PlayerView, fullSize, black bg, useController=false)
2. Volume overlay     — CenterEnd, pad end 14dp
3. Brightness overlay — CenterStart, pad start 14dp
4. Seek overlay       — Center
5. Double-tap left    — CenterStart, pad start 56dp
6. Double-tap right   — CenterEnd, pad end 56dp
7. Speed menu overlay — fillMaxSize (scrim + panel)
8. Locked screen      — BottomStart, pad start 20dp, bottom 36dp
9. Controls overlay   — visible when showControls && !isLocked
   a. Resume banner   — BottomCenter, pad bottom 80dp
   b. Top bar         — fillMaxWidth, statusBarsPadding, pad h 2dp, v 2dp
   c. Bottom controls — BottomCenter, navigationBarsPadding, pad h 12dp, v 8dp
```

---

## Top Bar

Horizontal `Row`, `fillMaxWidth`, `statusBarsPadding`, `padding(horizontal=2.dp, vertical=2.dp)`.

### 1. Close Button
- `IconButton` with `Icons.Default.Close`, tint white
- `onClick`: `onDismiss()`

### 2. Title + Channel (weight 1f, pad h 4dp)
- `Column`
- Title: `MaterialTheme.typography.titleSmall`, white, SemiBold, `maxLines=1`, `TextOverflow.Ellipsis`
- Channel (if not blank): `MaterialTheme.typography.bodySmall`, SpotifyGreen

### 3. Lock Button
- `Column(horizontalAlignment = CenterHorizontally)`
- Icon: `Icons.Default.LockOpen`, white
- Label: "Lock", white 50% opacity, 9sp
- `onClick`: `isLocked = true; showControls = false`

### 4. Sleep Timer Button
- Icon: `Icons.Default.Timer`
  - Tint: SpotifyGreen if `sleepTimerEndMs > 0`, else white
- Label: `formatMmSs(sleepTimerRemainingMs)` if active, else "Sleep"
  - Color: SpotifyGreen if active, else white 50%
  - FontWeight: Bold if active, else Normal
- `onClick`: `showSleepDialog = true`

### 5. Resize Mode Button
- Icon: `Icons.Default.AspectRatio`, white
- Label: `resizeMode.label`, SpotifyGreen, 9sp, SemiBold
- `onClick`: `resizeMode = resizeMode.next()`

### 6. Mute Button
- Icon: `Icons.Default.VolumeOff` (muted) / `Icons.Default.VolumeUp` (active)
  - Tint: `Color(0xFFFF5252)` if muted, else white
- Label: "Muted" (red, Bold) / "Mute" (white 50%)
- `onClick`: toggle mute; save/restore previous volume level; call `audioManager.setStreamVolume`

### 7. Speed Button
- Icon: `Icons.Default.Speed`, white
- Label: `"${speed}×"` or `"1×"`
  - Color: SpotifyGreen if `speed != 1f`, else white 50%
  - FontWeight: Bold if not 1×
- `onClick`: `showSpeedMenu = !showSpeedMenu`

### 8. Orientation Button
- Icon: `Icons.Default.ScreenRotation`, SpotifyGreen, 26dp
- Label: "Land." / "Port.", SpotifyGreen, 9sp, SemiBold
- `onClick`: toggle `isLandscape`; set `requestedOrientation` to LANDSCAPE or PORTRAIT

### 9. PiP Button (Android O+)
- Icon: `Icons.Default.PictureInPicture`, white, 26dp
- Label: "PiP", white 50%, 9sp
- `onClick`: `activity.enterPictureInPictureMode(PictureInPictureParams.Builder().build())`

### 10. Audio Button
- Icon: `Icons.Default.Headset`, white, 26dp
- Label: "Audio", white 50%, 9sp
- `onClick`:
  1. Build `JSONObject` with `filePath`, `title`, `artist` (channelName or "YouTube"), `duration`
  2. Write to `WidgetSongListFactory.PREFS_NAME` SharedPrefs as JSON array
  3. Start `MusicPlayerService` with `ACTION_PLAY_SONG_INDEX`, `EXTRA_SONG_INDEX=0`, `EXTRA_START_POSITION_MS=currentPosition`
  4. Call `onDismiss()`

---

## Bottom Controls

`Column`, `Alignment.BottomCenter`, `navigationBarsPadding`, `padding(h=12dp, v=8dp)`.

### Playback Row

`Row`, `fillMaxWidth`, `SpaceEvenly`, `CenterVertically`

| Position | Element | Details |
|----------|---------|---------|
| 1 | **Repeat** | `IconButton`; `Icons.Default.RepeatOne` (SpotifyGreen) / `Icons.Default.Repeat` (white 50%); 22dp; toggles `repeatOne` → `Player.REPEAT_MODE_ONE` / `REPEAT_MODE_OFF` |
| 2 | **Skip Prev** *(playlist only)* | `Icons.Default.SkipPrevious`; 28dp; white (enabled) or white 30% (disabled); `currentIndex > 0` check |
| 3 | **−10s** | `Icons.Default.FastRewind`; white; 30dp; `seekTo(position - 10_000)` |
| 4 | **Play/Pause** | 68dp `Box`, `CircleShape`, SpotifyGreen bg; `Icons.Default.Pause` / `Icons.Default.PlayArrow` in black, 34dp; `onClick` toggles play/pause + `showControls = true` |
| 5 | **+10s** | `Icons.Default.FastForward`; white; 30dp; `seekTo(position + 10_000)` |
| 6 | **Skip Next** *(playlist only)* | `Icons.Default.SkipNext`; 28dp; enabled/disabled same as Prev |
| 7 | **Counter** *(playlist only)* | 40dp Box; `"${currentIndex+1}/${playlist.size}"`, white 55%, 11sp, Medium |

### Seek Bar Row

`Row`, `fillMaxWidth`, `CenterVertically`

- **Current time**: `formatTime(position)` (or `seekPreviewMs` during gesture); SpotifyGreen + Bold during gesture, white + Normal otherwise
- **Slider**: `Modifier.weight(1f).padding(h=8dp)`; SpotifyGreen thumb + active track; white 30% inactive track; `onValueChange` sets `seeking=true`; `onValueChangeFinished` commits seek to ExoPlayer
- **Total time**: `formatTime(duration)`, white, 12sp

---

## Seek Overlay (Centre)

Shown during horizontal swipe gesture. `Box`, `Modifier.align(Alignment.Center)`.

```
RoundedCornerShape(20.dp)
background Color.Black.copy(0.78f)
padding(horizontal=28.dp, vertical=18.dp)
```

Content (`Column`, `CenterHorizontally`):
1. `Row`: `Icons.Default.FastForward` or `Icons.Default.FastRewind` (SpotifyGreen, 30dp) + `±H:MM:SS` delta text (white, 24sp, ExtraBold)
2. Destination timestamp (SpotifyGreen, 13sp, SemiBold)
3. Mini progress bar: `160dp × 3dp`, `RoundedCornerShape(2dp)`, white 25% bg, SpotifyGreen fill proportional to `seekPreviewMs / duration`

---

## Double-tap Feedback

Two instances: left and right.

```
Box, 90dp, CircleShape, white 20% bg
  Column, CenterHorizontally:
    Icon FastForward/FastRewind, white, 30dp
    Text "+10s"/"-10s", white, 13sp, Bold
```

Animations: `fadeIn() + scaleIn(initialScale=0.7f)` → `fadeOut() + scaleOut(targetScale=1.1f)`

---

## Vertical Slider Overlay (`VerticalSliderOverlay`)

Used for both volume (right) and brightness (left).

```
Column, CenterHorizontally, Arrangement.Center
  width=56dp, height=220dp
  RoundedCornerShape(28.dp)
  background Color.Black.copy(0.72f)
  padding(h=10.dp, v=14.dp)
```

Contents:
1. Icon (22dp) — VolumeOff/VolumeUp (SpotifyGreen) or BrightnessMedium (gold #FFD700)
2. `Spacer(10dp)`
3. Track bar: `width=6dp, weight=1f, RoundedCornerShape(3dp), white 20% bg`
   - Fill: `fillMaxWidth, fillMaxHeight(level), Alignment.BottomCenter, RoundedCornerShape(3dp)`, tinted with accent color
4. `Spacer(10dp)`
5. Label: `"${(level*100).roundToInt()}%"`, white, 11sp, Bold

---

## Speed Overlay Panel

Full-screen `AnimatedVisibility` (`fadeIn`/`fadeOut`) over the video.

**Scrim**: `fillMaxSize`, black 88% opacity, click → dismiss

**Panel**: `fillMaxWidth`, black 88%, centred, `padding(h=16dp, v=18dp)`

Contents (Column, CenterHorizontally):
1. **Current speed row**: `"X.XXx"` (white, 22sp, Bold) + pencil button (30dp circle, white 15%, Edit icon) → opens custom speed input dialog
2. **Slider row**: `−` circle | Slider | `+` circle | Reset circle
   - Slider: stepped (speeds.size-2 steps), range 0..11, white thumb, blue active track, white 30% inactive, white 55% inactive ticks
   - `−`/`+` circles: 38dp, white 18%, steps through preset list
   - Reset: 38dp, white 13%, Refresh icon → `speed=1f`
3. **Speed tick labels**: Row, SpaceBetween, `.25 .5 .75 1 1.25 1.5 1.75 2 2.5 3 3.5 4`
   - Active: SpotifyGreen, 10sp, ExtraBold
   - Inactive: white 42%, 8sp, Normal

**Preset speeds list**: `[0.25, 0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0, 2.5, 3.0, 3.5, 4.0]`

---

## Custom Speed Input Dialog

Triggered by pencil icon in speed panel.

```kotlin
containerColor = Color(0xFF1C1C2E)
title: Row — Speed icon (SpotifyGreen, 20dp) + "Custom Speed" (white, Bold)
text:
  "Enter any speed (0.1× – 8×)" — white 60%, 12sp
  OutlinedTextField — decimal keyboard, "×" suffix
    focusedBorderColor = SpotifyGreen
    Range 0.1–8, preview "Will set: X.XX×" in SpotifyGreen
buttons:
  "Set" (SpotifyGreen, Bold) — applies speed
  "Cancel" (white 60%)
```

---

## Sleep Timer Dialog

Triggered by Timer button in top bar.

```kotlin
containerColor = Color(0xFF1C1C2E)
title: Row — Timer icon (SpotifyGreen, 22dp) + "Sleep Timer" (white, Bold)
```

**When NOT active** — preset grid:
- 8 presets: `[5, 10, 15, 20, 30, 45, 60, 90]` minutes
- Two rows of 4
- Each: `weight(1f)`, `RoundedCornerShape(10dp)`, SpotifyGreen 18% bg, `"Xm"` text (SpotifyGreen, Bold, 14sp)
- Tap: sets `sleepTimerEndMs = now + minutes * 60_000`

**When active** — countdown view:
- Pill card: `RoundedCornerShape(12dp)`, SpotifyGreen 15% bg, padding 16dp
  - "Pausing in" (white 70%, 13sp) + countdown `MM:SS` (SpotifyGreen, 36sp, ExtraBold)
- Cancel Timer button: `RoundedCornerShape(10dp)`, red 15% bg, "Cancel Timer" (red #EF5350, SemiBold)

Footer button: `"Keep"` if active, `"Cancel"` if not (white 60%)

**Timer logic**: `LaunchedEffect(sleepTimerEndMs)` — polls every 500ms; when `remaining <= 0` → `exoPlayer.pause()`

---

## Screen Lock

**Locking**: tap Lock button in top bar → `isLocked=true; showControls=false`

**Locked state** (shown via `AnimatedVisibility(isLocked)` at `BottomStart, pad(start=20dp, bottom=36dp)`):
```
Box, 52dp, CircleShape, black 65% bg
  Icon, Icons.Default.Lock, white, 30dp
```
- Single tap → shows "Long press to\nunlock" text (white, 14sp, Center, animates in/out), auto-hides after 1500ms
- Long press → `isLocked=false; showControls=true`

**While locked**: root `pointerInput` drains ALL events (no seek, no volume, no brightness)

---

## Resume Banner

Shown at `BottomCenter, padding(bottom=80dp)` when `showResumeBanner=true`.

```
Row, RoundedCornerShape(50dp), Color(0xFF1A1A2E) 92% bg
padding(h=20dp, v=12dp), spacedBy(10dp), CenterVertically
```

Contents:
1. `Icons.Default.PlayArrow`, SpotifyGreen, 20dp
2. `Column`:
   - `"Resume from H:MM:SS"`, white, 14sp, SemiBold
   - `"Tap to continue · dismiss to restart"`, white 50%, 11sp
3. `Icons.Default.Close`, white 50%, 18dp — click → `showResumeBanner=false`

Behaviour:
- Tap row → `exoPlayer.seekTo(resumePositionMs); showResumeBanner=false`
- Auto-dismisses after 5000ms (`LaunchedEffect(showResumeBanner)`)

---

## Resize Modes

```kotlin
enum class VideoResizeMode(val label: String, val exoMode: Int) {
    FIT    ("Fit",    RESIZE_MODE_FIT),
    ZOOM   ("Zoom",   RESIZE_MODE_ZOOM),
    FILL   ("Stretch",RESIZE_MODE_FILL),
    FULL_W ("Full W", RESIZE_MODE_FIXED_WIDTH),
    FULL_H ("Full H", RESIZE_MODE_FIXED_HEIGHT);
    fun next() = values()[(ordinal + 1) % values().size]
}
```

Applied immediately: `LaunchedEffect(resizeMode) { playerViewRef.value?.resizeMode = resizeMode.exoMode }`

---

## Playlist Navigation

- Prev/Next `SkipPrevious`/`SkipNext` buttons shown only when `playlist.size > 1`
- Disabled (white 30%) at boundaries
- Changing `currentIndex` triggers `LaunchedEffect(currentVideo.filePath)` → load new media + check resume progress

---

## Helper Composables

### `VerticalSliderOverlay(level, icon, tint, label)`
See "Vertical Slider Overlay" section above.

### `SeekOverlay(deltaMs, previewMs, totalMs)`
See "Seek Overlay" section above.

### `DoubleTapFeedback(isForward)`
See "Double-tap Feedback" section above.

### `SleepTimerDialog(isActive, remainingMs, onSet, onCancel, onDismiss)`
See "Sleep Timer Dialog" section above.

---

## Helper Functions

```kotlin
fun formatTime(ms: Long): String  // H:MM:SS or M:SS
fun formatMmSs(ms: Long): String  // always M:SS (no hours)
fun saveVideoProgress(context, filePath, positionMs)
fun loadVideoProgress(context, filePath): Long  // returns 0L if not found
fun clearVideoProgress(context, filePath)
```

---

## Dependencies Required

```kotlin
// build.gradle.kts
implementation("androidx.media3:media3-exoplayer:1.1.1")
implementation("androidx.media3:media3-ui:1.1.1")
```

---

## Manifest (not required for basic player)

For PiP support:
```xml
<activity android:supportsPictureInPicture="true"
          android:configChanges="screenSize|smallestScreenSize|screenLayout|orientation" />
```

---

## Complete Button Reference

| Button | Icon | Location | State indicator | Action |
|--------|------|----------|----------------|--------|
| Close | `Icons.Default.Close` | Top left | — | `onDismiss()` |
| Lock | `Icons.Default.LockOpen` | Top bar | — | Lock screen |
| Sleep Timer | `Icons.Default.Timer` | Top bar | Green + countdown when active | Open sleep dialog |
| Resize | `Icons.Default.AspectRatio` | Top bar | Mode label in SpotifyGreen below | Cycle resize modes |
| Mute | `VolumeOff`/`VolumeUp` | Top bar | Red when muted | Toggle mute |
| Speed | `Icons.Default.Speed` | Top bar | Speed label in SpotifyGreen if ≠1× | Open speed panel |
| Orientation | `Icons.Default.ScreenRotation` | Top bar | "Land."/"Port." in SpotifyGreen | Toggle orientation |
| PiP | `Icons.Default.PictureInPicture` | Top bar | — | Enter PiP mode |
| Audio | `Icons.Default.Headset` | Top bar | — | Hand off to MusicPlayerService |
| Repeat | `Repeat`/`RepeatOne` | Bottom row, left | Green when active | Toggle repeat-one |
| Skip Prev | `Icons.Default.SkipPrevious` | Bottom row | Dim when at start | Go to previous video |
| −10s | `Icons.Default.FastRewind` | Bottom row | — | Seek −10 seconds |
| Play/Pause | `PlayArrow`/`Pause` | Bottom row, centre | SpotifyGreen circle bg | Toggle playback |
| +10s | `Icons.Default.FastForward` | Bottom row | — | Seek +10 seconds |
| Skip Next | `Icons.Default.SkipNext` | Bottom row | Dim when at end | Go to next video |
| Unlock | (Lock icon in circle) | Bottom-left when locked | — | Long-press to unlock |
| Speed − | "−" text | Speed panel | — | Step down speed |
| Speed + | "+" text | Speed panel | — | Step up speed |
| Speed Reset | `Icons.Default.Refresh` | Speed panel | — | Reset to 1× |
| Speed Edit | `Icons.Default.Edit` | Speed panel | — | Open custom speed dialog |
| Sleep Cancel | Text button | Sleep dialog | — | Cancel active timer |
| Resume | Play icon row | Resume banner | — | Seek to saved position |
| Dismiss Resume | `Icons.Default.Close` | Resume banner | — | Hide banner (restart from 0) |

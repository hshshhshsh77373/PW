---
name: Song Options Bottom Sheet Implementation
description: Key decisions and adaptations made when implementing the 3-dot menu / SongOptionsBottomSheet for SPD's Library screen, replicating PixelPlayer's SongInfoBottomSheet.
---

## What was built
- Replaced the heart (favorite) button in `SongItemContent` with a `MoreVert` (3-dot) `IconButton`
- Created `SongOptionsBottomSheet.kt` — exact PixelPlayer SongInfoBottomSheet UI with SPD adaptations
- Created `EditSongSheet.kt` — exact PixelPlayer EditSongSheet UI adapted for SPD
- Created `TabAnimation.kt` — copied directly from PixelPlayer's screens package
- Added new metadata fields to `LocalSong` (`genre`, `albumArtist`, `trackNumber`, `discNumber`, `bitrate`, `sampleRate`, `mimeType`)
- Added `updateSongMetadata()` to `LibraryViewModel` (in-memory only — no ID3 tag write library)

## Key PixelPlayer → SPD adaptations
- `AbsoluteSmoothCornerShape` → `RoundedCornerShape` (smooth-corner library not added)
- `SmartImage` → Coil `AsyncImage` with `File(albumArtUri)` as data source
- `AutoSizingTextToFill` / `TightWrapText` → regular Material3 `Text`
- `hiltViewModel()` → lambdas passed directly from LibraryScreen
- `GoogleSansRounded` / `MontserratFamily` → default M3 typography
- `HorizontalFloatingToolbar` (M3 Expressive) → plain `Surface(shape = CircleShape)` + `Row` (more compatible)
- `Song.albumArtUriString` → `LocalSong.albumArtUri` (nullable String, path to cached .jpg)
- `Song.displayArtist` / `Song.path` → `LocalSong.artist` / `LocalSong.filePath`
- Cover art save: UI shown but no ID3 write (no jaudiotagger in SPD)
- Metadata save: updates in-memory `_songs` StateFlow only; shows "Saved to library" Toast

## FileProvider authority
- Manifest uses `${applicationId}.fileprovider` — use this exact authority when calling `FileProvider.getUriForFile()`
- `file_paths.xml` exists with `<external-path name="external_files" path="."/>`

## Import gotcha: Image naming conflict
- `import androidx.compose.foundation.Image` conflicts with `import androidx.compose.material.icons.rounded.Image`
- Fix: Remove the foundation Image import; use `androidx.compose.foundation.Image(bitmap=...)` as a fully qualified call
- Use `Icons.Rounded.Image` (no separate import needed — access via `Icons` object)

**Why:** Kotlin gives ambiguous import error when both are imported as simple names.

## Button functionality status
- Play, Favorite, Share, Delete, Set as sound: functional
- Add to queue, Next, Playlist: Toast "coming soon" shown (no queue system yet)
- Edit song: saves title/artist/album/albumArtist/genre/trackNumber/discNumber to in-memory model

---
name: SPD edit song fields
description: Full onSave lambda signature and LocalSong fields for EditSongSheet — includes composer, lyrics, replayGain fields added in the bottom-sheet overhaul.
---

## LocalSong fields (all optional, in-memory only — no ID3 write)
- `genre`, `albumArtist`, `trackNumber`, `discNumber`, `bitrate`, `sampleRate`, `mimeType`
- `composer: String? = null`
- `lyrics: String? = null`
- `replayGainTrackGainDb: String? = null`
- `replayGainAlbumGainDb: String? = null`

## onSave / onEditSong lambda signature (11 params in order)
```
title, artist, album, albumArtist, composer, genre, lyrics,
trackNumber: Int, discNumber: Int?,
replayGainTrackGainDb: String, replayGainAlbumGainDb: String
```

This signature must be consistent across: `EditSongSheet.onSave` → `EditSongContent.onSave` → `SongOptionsBottomSheet.onEditSong` → `LibraryScreen` callback → `LibraryViewModel.updateSongMetadata()`.

## LazyColumn field order in EditSongSheet
Cover art → Title → Artist → Album → Album artist → Genre → Track # → Disc # → Composer → ReplayGain track → ReplayGain album → Lyrics

**Why:** Session requirement to match PixelPlayer's EditSongSheet exactly, adding all metadata fields it supports.

**How to apply:** ReplayGain fields use Decimal keyboard type. Lyrics field uses heightIn(min=150.dp) + maxLines=10.

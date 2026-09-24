---
name: SPD real metadata/cover-art writing
description: How SPD actually persists edited song tags and cover art to disk (ported from PixelPlayer's SongMetadataEditor pattern), and the JAudioTagger API quirks that matter.
---

SPD's edit-song flow previously only mutated in-memory `LocalSong` state (`LibraryViewModel.updateSongMetadata`) and silently dropped any cover-art edit — `EditSongSheet`'s `onSave` never even included `coverArtUpdate`. This was replaced with a real on-disk writer.

**Architecture (mirrors PixelPlayer, simplified to a single JAudioTagger pipeline — no TagLib/VorbisJava):**
- `utils/MediaStoreFileHelper.kt` — resolves a MediaStore URI for a raw file path (`Audio.Media.DATA` query) and builds the Android 11+ `MediaStore.createWriteRequest` `IntentSender` for the "Allow SPD to modify this file?" dialog.
- `utils/SongMetadataEditor.kt` — copies the file to a temp cache file, edits tags with JAudioTagger, writes cover art via `AndroidArtwork`, commits, then writes back either directly (if `file.canWrite()`) or via `ContentResolver.openFileDescriptor(uri, "rwt")` using the MediaStore URI.
- `LibraryViewModel.editSongMetadata` — requests the write-permission IntentSender first (SDK 30+), queues the edit (FIFO `ArrayDeque`, not a single overwritable slot — concurrent edits before permission resolves must not clobber each other), and only calls the actual writer once granted.

**Why:** PixelPlayer's real implementation (`Reference/.../data/media/SongMetadataEditor.kt`) is the ground truth for exact JAudioTagger API shapes in this codebase's dependency version (3.0.1) — always check it before guessing an API rather than assuming from general JAudioTagger docs, several signatures differ from what you'd expect:
- Tag access is `audioFile.tag ?: audioFile.createDefaultTag()`, **not** `tagOrCreateAndSetDefault`.
- Cover art uses `AndroidArtwork()` (property-style `binaryData`/`mimeType`/`pictureType = 3`) + `tag.setField(artwork)`, not `ArtworkFactory.getNew()`.
- ReplayGain has no `FieldKey`; it's a raw Vorbis comment field (`VorbisCommentTag.setField(String,String)`) for FLAC/OGG, or an ID3v2 TXXX frame (`FrameBodyTXXX` via `.setDescription()`/`.setText()`, framed as `ID3v23Frame`/`ID3v23Frames` vs `ID3v24Frame`/`ID3v24Frames` depending on whether the tag `is ID3v23Tag`) for MP3/WAV.

**How to apply:** Any future work touching tag/cover-art writing in SPD should extend `SongMetadataEditor.kt` rather than reinvent it, and should keep checking `Reference/.../data/media/SongMetadataEditor.kt` for exact API usage before adding new JAudioTagger calls.

**Known limitation (not yet fixed):** `MediaStoreFileHelper.getMediaStoreUriForPath` only queries `Audio.Media.EXTERNAL_CONTENT_URI` and isn't volume-aware for multi-volume/SD-card storage the way PixelPlayer's `MediaStorePermissionHelper` is — could fail to resolve a URI (and thus the permission dialog) for files on non-primary volumes.

**Shallow scan vs. deep read gap:** `LibraryScanner.kt`'s library scan uses `MediaMetadataRetriever`, which has no standard keys for lyrics or ReplayGain — so `LocalSong.lyrics`/`replayGainTrackGainDb`/`replayGainAlbumGainDb` are always null from a normal scan, even when the file has those tags embedded. PixelPlayer avoids this by deep-reading fresh metadata (via TagLib/JAudioTagger) on-demand when its edit/info sheet opens, rather than trusting the shallow scan. SPD now does the same: `SongMetadataEditor.readDeepMetadata(filePath)` reads lyrics/ReplayGain directly from tags via JAudioTagger, called from `EditSongSheet`'s `LaunchedEffect(song)` and used to fill in only the fields that were blank from the shallow scan.

**Why:** Any `LocalSong` field that `MediaMetadataRetriever` can't extract (check its key list before assuming a field is "just missing from the scanner") needs this same deep-read-on-open pattern rather than being added to `LibraryScanner`, since `MediaMetadataRetriever` fundamentally can't return it.

**How to apply:** If another field is later found similarly blank/wrong in the UI despite being present in the file (e.g. compilation flag, mood, BPM), check first whether `MediaMetadataRetriever` even supports that key — if not, extend `readDeepMetadata`/`DeepScannedSongMetadata` rather than `LibraryScanner`. Current merge strategy is blank-only override (won't overwrite a non-blank but possibly stale `LocalSong` value) — acceptable for now since the shallow scan never populates these fields at all, but revisit if that assumption changes.

---
name: Downloaded audio artwork
description: Artwork flow for audio downloaded through YouTube and Spotify resolution.
---

Downloaded audio files should embed the resolved YouTube thumbnail as front-cover artwork before they are treated as complete. This applies to direct YouTube audio-only downloads and Spotify tracks whose audio is resolved through YouTube.

**Why:** The Library reads embedded artwork from the audio file; a thumbnail shown only in the download screen is not available after scanning.

**How to apply:** Carry the thumbnail URL through the download request, embed it into the final MP3/M4A, and keep artwork failures non-fatal so audio downloads still succeed.

The reliable writer for downloaded files is the existing JAudioTagger `AndroidArtwork` path: write a tagged temporary copy, then copy it over the completed download. The shell-tested FFmpeg mapping is usable for MP3, but the equivalent M4A command can finish without an attached-picture stream.

**Why:** The Library depends on `MediaMetadataRetriever.embeddedPicture`; a successful FFmpeg exit alone does not prove that the final audio file contains readable artwork.

**How to apply:** Use JAudioTagger first for completed MP3/M4A downloads and retain FFmpeg only as a non-fatal fallback. Preserve the thumbnail response MIME type when creating `AndroidArtwork`.

Spotify scrape rows do not contain artwork; artwork must come from the YouTube result used to resolve each track. NewPipe's thumbnail list can be empty for a valid resolved stream, so derive a fallback from the YouTube video ID (`i.ytimg.com`) and use deep tag reading when Android's shallow scanner misses tags.

**Why:** Spotify downloads can otherwise finish with valid audio while Library shows Unknown Artist and initials even though the resolver found a usable YouTube stream.

**How to apply:** Keep Spotify artist extraction separate from artwork resolution: collect artist links from Spotify rows, then resolve and validate title/artist/artwork at the YouTube download boundary.
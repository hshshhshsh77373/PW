---
name: YouTube stream metadata
description: Durable NewPipe extractor constraints for SPD's YouTube picker.
---

NewPipe's `AudioStream` carries track ID, name, locale, track type, bitrate, and codec, while `VideoStream` carries resolution, frame rate, and codec. Stream objects do not provide a universal byte-size field.

**Why:** The picker must show actual available streams and audio languages without inventing quality labels, but size metadata is inconsistent across extractor responses.

**How to apply:** Group audio variants by track identity and choose the highest-bitrate variant for each language. Resolve size from the stream URL's `clen`/`size` query parameter first, then use a bounded HEAD request and show an unavailable state when neither succeeds.

Online playback handoff must use the selected extracted audio stream URL, not the YouTube page URL. The existing music service can accept that direct HTTP media URL through its normal song queue path.

**Why:** A YouTube page URL is not playable media and sending it to the local audio service makes the Audio action appear to work while failing to prepare the track.

**How to apply:** For online full-screen Audio actions, prefer the selected quality's `audioStreamUrl` and pause/remove the shared online ExoPlayer after handing the URL to the music service. Keep the local-file path unchanged for offline videos.
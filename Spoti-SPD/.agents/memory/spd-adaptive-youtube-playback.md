---
name: SPD adaptive YouTube playback
description: The playback architecture used to improve immediate starts, adaptive buffering, and queue transitions in the SPD YouTube tab.
---

Use generated DASH when NewPipe exposes valid HTTP video-only and audio representations with initialization and index byte ranges. Feed that manifest to Media3's DASH source so automatic playback can select representations while buffering; keep direct progressive playback for manual quality/audio choices and as a fallback.

**Why:** A single progressive URL could fail for some extracted videos and made quality changes depend on replacing the active source. Stube's reliable path uses adaptive DASH plus a separate silent player for the nearest next item.

**How to apply:** Preserve the shared activity-level player and rolling cache, generate the adaptive manifest from current extractor metadata, and prefetch only the next queue item's metadata/source to avoid competing network requests.

Playback-prefetched metadata may omit byte sizes for fast startup. Download and
quality-picker flows must explicitly request size-resolved metadata instead of
reusing that playback-only cache entry.

**Why:** The shared cache serves both online playback and download UI; treating
an intentionally incomplete playback entry as download metadata makes every
picker row display an unavailable size.

**How to apply:** Keep playback loads size-free, but bypass the playback cache
for download/quality-picker loads and refresh the entry with resolved sizes.
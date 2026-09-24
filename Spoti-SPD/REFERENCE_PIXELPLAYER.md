# Reference Project: PixelPlayer

Source: https://github.com/PixelPlayerHQ/PixelPlayer (cloned into `/Reference` at the repo root).

This file exists so that **any agent working on this repo** (main agent, task agents, or future
sessions) knows why `/Reference` exists and how to use it. Read this before touching playback,
library, lyrics, widgets, or theming code in the SPD app.

## Why it's here

The user asked to use PixelPlayer as a feature reference for SPD (Spotify Playlist Downloader,
the Kotlin/Compose Android app at the repo root — `app/`). `/Reference` is a **read-only reference
checkout**, not a dependency and not part of the build:

- It is NOT wired into `settings.gradle.kts` / `build.gradle.kts`.
- Do NOT import code from `/Reference` directly into `app/`. Re-implement the relevant feature
  idiomatically inside SPD's own architecture (its own package `dev.sumanth.spd`, its own DI/state
  patterns), using PixelPlayer only as design/behavior inspiration.
- Treat `/Reference` as documentation with source code attached, not a library.

## PixelPlayer feature surface (for gap analysis against SPD)

- Material You dynamic theming, adjustable corner radius/nav bar, dark/light theme, album-art color
  extraction.
- Media3 ExoPlayer playback engine (+FFmpeg), background playback, queue drag-and-drop reorder,
  shuffle/repeat, gapless playback, configurable crossfade transitions.
- Library browse by Songs/Albums/Artists/Genres/Folders, multi-format support (MP3/FLAC/AAC/OGG/WAV),
  smart multi-artist parsing, album-artist grouping, folder filtering.
- Full-text search, Daily Mix (listening-habit based auto playlist), custom playlists, listening
  statistics.
- Synchronized LRC lyrics via LRCLIB API, lyrics editing, scrolling display.
- Artist artwork via Deezer API with LRU + DB caching and fallback icons.
- Chromecast support, Android Auto support, home-screen widgets via Glance.
- Tag editor (TagLib: MP3/FLAC/M4A), AI-generated playlists (Gemini/Deepseek/OpenAI/etc).
- Stack: Kotlin, Compose, Material 3, Hilt, Room, Retrofit/OkHttp, Coil, WorkManager, Glance.

## SPD's current feature surface (for comparison — see `replit.md` for full detail)

SPD already has: Spotify playlist/album/track scraping + download, YouTube search/download via
NewPipe Extractor, a Songs library tab (scan/search/sort/favorite/swipe-delete), a floating music
player + `MusicPlayerService` foreground notification + home-screen widget, download history,
preferences, crash recovery, auto-update checker. SPD does NOT currently have: Room-backed library
DB, playlists, lyrics, tag editing, Chromecast/Android Auto, Material You dynamic theming, or a
Daily Mix / stats feature.

## Suggested candidate features to port from PixelPlayer into SPD

Pick from this list when the user asks "add features from PixelPlayer" without specifics:
1. Synchronized lyrics (LRCLIB) in the floating/full player.
2. Custom user playlists (distinct from Spotify-sourced playlists) with a Room-backed model.
3. Tag editor for downloaded MP3s (TagLib).
4. Material You dynamic color theming + adjustable UI corner radius.
5. Queue management with drag-and-drop reorder in the player.
6. Listening statistics / Daily Mix style auto-playlist.
7. Chromecast output.

Always confirm scope with the user before implementing — this list is a menu, not a mandate.

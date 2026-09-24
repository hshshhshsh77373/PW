---
name: SPD smooth corners config
description: AbsoluteSmoothCornerShape radius/smoothness values for every SPD UI surface; all use smoothnessAsPercent = 60.
---

Library: `com.github.racra:smooth-corner-rect-android-compose:v1.0.0` (JitPack already in settings.gradle.kts).

| Surface | Corner radius | Smoothness |
|---|---|---|
| Album art / play button | 26 dp | 60% |
| List items / info segment container | 20 dp | 60% |
| Favorite button | animated Dp (26dp favorited ↔ 60dp unfavorited) | 60% |
| Tone dialogs (Picker & Confirmation) | 32 dp | 60% |
| EditSong text fields | 10 dp | 60% |
| CoverArtEditorCard | 12 dp | 60% |

**Why:** PixelPlayer uses squircle shapes everywhere via this library; SPD must match identically.

**How to apply:** All 8 named params needed — `cornerRadiusTR/BR/TL/BL` + `smoothnessAsPercentTR/BR/TL/BL`. Use the same value for all four corners/smoothness values to get uniform squircle.

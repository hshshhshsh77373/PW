---
name: PixelPlayer reference checkout
description: Why /Reference (PixelPlayer clone) exists in this repo and how agents should use it.
---

`/Reference` is a static, git-history-stripped clone of https://github.com/PixelPlayerHQ/PixelPlayer
kept at the repo root as a **read-only feature reference** for SPD (the Kotlin/Compose Android app
in `app/`). See `REFERENCE_PIXELPLAYER.md` at the repo root for the full gap analysis and candidate
feature list.

**Rule:** never wire `/Reference` into the Gradle build and never import its code directly into
`app/`. Re-implement any adopted feature natively inside SPD's own package/architecture — use
PixelPlayer only for design/behavior inspiration.

**Why:** the user wants PixelPlayer used purely as an inspiration source, not a dependency, so SPD
stays a single self-contained Gradle project buildable via GitHub Actions.

---
name: AppForge icon transparency
description: AppForge launcher icon treatment for downloaded favicons and uploaded artwork.
---

Downloaded website favicons should preserve their source alpha like uploaded artwork. Do not add a white canvas or force square/circle masks to favicon assets.

**Why:** The user asked for favicon output to retain transparency just like manual RGBA uploads.

**How to apply:** Keep the bitmap processing path for favicons and uploads alpha-preserving; only remove transparency if the user explicitly requests it.

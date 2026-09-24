---
name: Annotation touch routing
description: Finger and stylus input rules for the video annotation experience.
---

Finger input should retain normal video-player behavior everywhere except the exact open annotation settings panel; stylus input remains dedicated to annotation strokes.

**Why:** A full-screen modal touch guard makes normal finger playback controls stop working whenever annotation tools are expanded.

**How to apply:** Isolate only the measured settings-panel bounds from video gesture handling. Do not use a global annotation-toolbar boolean to block finger input.
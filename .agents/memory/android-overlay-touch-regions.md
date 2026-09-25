---
name: Android overlay touch regions
description: Public Android SDK limits for configuring touchable areas on system overlay windows.
---

The public Android SDK does not expose arbitrary touch regions on `WindowManager.LayoutParams`. Toggling `FLAG_NOT_TOUCHABLE` only switches the entire window between interactive and click-through; it cannot preserve a small interactive control, so the global collapsed control uses a separate small overlay window.

**Why:** A direct `touchableRegion` assignment does not compile against the project's Android 34 SDK because that property is not part of the public API. The global annotation controller needs its disabled-eye icon to remain interactive while the rest of the phone stays usable.

**How to apply:** Make the full-screen canvas window touchable only while the toolbar is open. Host the collapsed pencil/eye control in a small draggable overlay window, and keep the canvas window `FLAG_NOT_TOUCHABLE` while collapsed.
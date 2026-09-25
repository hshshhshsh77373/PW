---
name: Android overlay touch regions
description: Public Android SDK limits for configuring touchable areas on system overlay windows.
---

The public Android SDK does not expose arbitrary touch regions on `WindowManager.LayoutParams`. Toggling `FLAG_NOT_TOUCHABLE` only switches the entire window between interactive and click-through; it cannot preserve a small interactive control.

**Why:** A direct `touchableRegion` assignment does not compile against the project's Android 34 SDK because that property is not part of the public API. The global annotation controller needs its disabled-eye icon and toolbar to remain interactive.

**How to apply:** Keep the global overlay window touchable when the annotation UI must remain actionable. If future requirements need both true click-through and an interactive icon, split the icon/toolbar and canvas into separate overlay windows rather than reintroducing the unavailable property.
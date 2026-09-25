---
name: Android overlay touch regions
description: Public Android SDK limits for configuring touchable areas on system overlay windows.
---

The public Android SDK does not expose arbitrary touch regions on `WindowManager.LayoutParams`. For a system overlay, the supported fallback is toggling `FLAG_NOT_TOUCHABLE`, which makes the entire window interactive or click-through.

**Why:** A direct `touchableRegion` assignment does not compile against the project's Android 34 SDK because that property is not part of the public API.

**How to apply:** If the global annotation toolbar must remain interactive while the canvas passes touches through, split the toolbar and canvas into separate overlay windows rather than reintroducing the unavailable property.
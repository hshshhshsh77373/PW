---
name: Widget RemoteViews compatibility
description: Android home-screen widgets must use the supported RemoteViews view/action subset.
---

Keep AppWidget layouts limited to RemoteViews-supported classes and actions. Avoid generic View nodes and runtime ImageView color-filter actions when explicit drawable resources can represent the state.

**Why:** Launcher hosts inflate widgets outside the app process and may reject or silently fail on unsupported RemoteViews elements, even when the app's own resource build succeeds.

**How to apply:** When changing the music widget, prefer ImageView/TextView/FrameLayout/ListView and explicit normal/active drawables; verify state changes through the widget provider and remote list factory.
---
name: Mobile back navigation
description: SPD's Android back-button priority and tab-history behavior.
---

Back handling is centralized in `MainActivity`: dismiss transient overlays first, return from nested screens such as Theme Studio, then walk the recorded tab history. The activity finishes only when there is no overlay and no previous tab.

**Why:** The app uses a pager for its primary screens instead of a navigation controller, so relying on the default Android Back behavior exits the app rather than returning to the user's previous screen.

**How to apply:** New top-level screens should enter the same pager history or expose a higher-priority local `BackHandler` for their own nested state. Overlay components should continue to consume Back before the root handler.
---
name: Theme Studio architecture
description: Durable rules for SPD's app-wide theme customization and live Library preview.
---

Theme customization is app-wide and persistent. Presets and controls must update the shared `ThemeStore` configuration; the root MaterialTheme, background treatment, and Library accent/spacing should consume that same live state.

**Why:** A preview-only theme editor would make the Studio look functional while leaving the real Library unchanged, and screen-local state would be lost on navigation or relaunch.

**How to apply:** Add new theme controls to `SpdThemeConfig`, persist them through `ThemeStore`, expose them through `AppTheme` or the affected screen, and keep preset changes complete rather than mapping only the accent color. Screen-specific components should use `MaterialTheme.colorScheme` roles instead of importing fixed Spotify/YouTube accent constants. Keep text roles opaque and contrast-safe; do not derive `onSurfaceVariant` by stacking alpha on `onSurface`, and use `onPrimary` instead of fixed black/white content on accent surfaces.
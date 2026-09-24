---
name: Annotation renderer parity
description: Which reference annotation renderer defines the live player behavior and how its laser fade timing works.
---

The live reference player embeds the native StylusAnnotationView; use it as the renderer reference. The app's laser fade rule is intentionally narrower: DETECTED stylus contact is active, while HOVERING and WAITING are idle. A detected period keeps temporary laser trails fully visible; once the indicator leaves DETECTED, the selected idle delay runs and the same duration is used for fade-out.

**Why:** The user explicitly chose for hover and waiting to count as idle so hovering cannot postpone laser fade. This product behavior takes precedence over treating every stylus event as active.

**How to apply:** When changing the annotation renderer or laser fade, use the native view path. Keep the two-second stylus-indicator timeout separate from the configured fade idle delay, and do not reset laser idleness for hover or waiting events.
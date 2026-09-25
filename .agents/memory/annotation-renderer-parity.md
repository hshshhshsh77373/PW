---
name: Annotation renderer parity
description: Which reference annotation renderer defines the live player behavior and how its laser fade timing works.
---

The live reference player embeds the native StylusAnnotationView; use it as the renderer reference. The app's laser fade rule is intentionally narrower: DETECTED stylus contact is active, while HOVERING and WAITING are idle. A detected period keeps temporary laser trails fully visible; once the indicator leaves DETECTED, the selected idle delay runs and the same duration is used for fade-out.

**Why:** The user explicitly chose for hover and waiting to count as idle so hovering cannot postpone laser fade. This product behavior takes precedence over treating every stylus event as active.

**How to apply:** When changing the annotation renderer or laser fade, use the native view path. Keep the two-second stylus-indicator timeout separate from the configured fade idle delay, and do not reset laser idleness for hover or waiting events.

Partial erasing must skip strokes outside the eraser bounds, avoid replacing untouched paths, and cache stable render geometry plus pressure summaries. The live eraser cursor should be drawn directly in the native view without blur or a child overlay.

**Why:** The old path rebuilt every annotation during each eraser sample and recalculated saved stroke geometry during every frame, making erasing feel slower than drawing.

**How to apply:** Keep eraser hit-testing conservative with cached stroke bounds, invalidate cached render data only after a partial erase changes a path, and keep hover cursor drawing allocation-free after its first point.
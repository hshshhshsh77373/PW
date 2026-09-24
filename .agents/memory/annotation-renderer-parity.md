---
name: Annotation renderer parity
description: Which reference annotation renderer defines the live player behavior and how its laser fade timing works.
---

The live reference player embeds the native StylusAnnotationView. Its laser fade is inactivity-based: stylus activity updates lastStylusEventAt, the selected fade delay is the quiet period before fading begins, and the same delay is used for the fade-out duration. Activity during the quiet period or fade resets the timer and restores full visibility.

**Why:** The reference also contains a separate Compose AnnotationCanvas with different creation-time fade logic, but VideoPlayerScreen actually wires the native view into the player. Comparing against the Compose helper gives the wrong answer for user-visible behavior.

**How to apply:** When auditing or changing annotation smoothing, pointer routing, or fade behavior, use the native StylusAnnotationView path as the behavioral source of truth.
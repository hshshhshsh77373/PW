---
name: Global calculator overlay touch bounds
description: Scaled Android overlay children do not shrink the system window's touch region.
---

For a resizable system overlay, keep the calculator view at its natural measured size inside a wrapper window and resize the wrapper's WindowManager bounds alongside the visual scale.

**Why:** Scaling only the child view leaves the original system-window rectangle interactive, so taps outside a visually small calculator are intercepted and the resize handle can fall outside the effective touch area.

**How to apply:** Use the wrapper bounds for movement limits and update both width and height on each resize; keep the existing calculator child and resize callbacks unchanged.
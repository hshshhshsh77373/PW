---
name: Floating calculator interactions
description: Interaction parity and scope boundary for the PW floating calculator.
---

The calculator launcher and panel should follow the existing VideoAnnotation drag model: thresholded touch movement, bounded translation, and tap-vs-drag separation. The UI pass can own visible expression text, inverse-label changes, and DEG/RAD presentation, but calculation evaluation belongs to the later OpenCalc integration.

**Why:** The user expects the calculator to feel like the already-working floating annotation control and explicitly deferred the calculation engine until the UI interactions are complete.

**How to apply:** Reuse the annotation gesture behavior when changing calculator movement or resize interactions. Do not add a second calculator engine or silently replace the visible UI with OpenCalc layouts.
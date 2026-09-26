---
name: Floating calculator interactions
description: Interaction parity and engine boundary for the PW floating calculator.
---

The calculator launcher and panel should follow the existing VideoAnnotation drag model: thresholded touch movement, bounded translation, and tap-vs-drag separation. The math path must reuse the calculator/parser sources from OpenCalc directly; PW-specific code should only adapt activity state, formatting preferences, and keypad input.

**Why:** The OpenCalc folder is the reference implementation. Maintaining one evaluator prevents the floating calculator from drifting in operators, percentage handling, functions, errors, precision, or formatting.

**How to apply:** Reuse the annotation gesture behavior when changing calculator movement or resize interactions. Keep UI/layout work separate from engine parity work, and do not introduce a second calculator evaluator.
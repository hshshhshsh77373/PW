---
name: Script toggle flow
description: Product decision for converting JavaScript chat snippets into saved Script Manager toggles.
---

JavaScript snippets from AI chat use Script Manager as the single source of truth: preserve the original script, open the editor, optionally fill metadata with AI, and let the user review and save manually.

**Why:** A separate AI-generated feature/install format created a second persistence path and failed when AI output or credentials were unavailable.

**How to apply:** Keep toggle creation editable and recoverable without AI. Do not reintroduce a separate install button or feature-block workflow for chat scripts.
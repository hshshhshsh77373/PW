---
name: AppForge output branch safety
description: Clarify and protect AppForge's GitHub build target branch behavior.
---

The branch chosen in AppForge is the output branch for the generated commit, not the source branch. Before changing an existing output branch, explain that its ref will be force-updated and require explicit confirmation.

**Why:** The build writes with a forced Git ref update; branch-only commits can become unreachable if the ref moves.

**How to apply:** Keep output/source branch terminology explicit in the UI and preserve the overwrite confirmation around GitHub branch updates.

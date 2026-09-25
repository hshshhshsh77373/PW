---
name: Nested web builder dependencies
description: Dependency installation behavior for the standalone web builder nested in the Android project.
---

When the server entry point is under `/web`, the Replit package installer can install packages at the workspace root instead of using `web/package.json`. Node resolves the parent's `node_modules`, so this can work, but match the version declared by the nested app rather than installing an unpinned latest version. Express 5 changed wildcard route parsing and causes the current Express 4-style catch-all route to fail at startup.

**Why:** A latest-version Express install selected Express 5 and crashed on the existing wildcard path; installing the declared Express 4 version restored startup.

**How to apply:** Before installing a missing dependency for the web builder, check `web/package.json` and use its compatible version. Do not assume an unpinned package install is compatible with the nested app.
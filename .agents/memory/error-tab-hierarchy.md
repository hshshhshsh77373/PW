---
name: Error panel tab hierarchy
description: Main PW's required placement of app and web diagnostics in the floating settings panel.
---

Main PW's floating settings panel has one top-level **Error** chip. Inside it, a compact switch selects **App errors** or **Web console**. Do not make Web console a peer chip in the main panel bar.

**Why:** The user explicitly corrected a prior implementation that exposed two separate top-level chips; that was not the requested hierarchy.

**How to apply:** Keep both diagnostic lists inside the Error content and switch their filtered records with the small in-panel control.

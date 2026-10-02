---
name: Shared AI-tab startup URL
description: Product rule for the AI-tab default URL shown in Display settings.
---

The Display setting for the AI-tab startup URL may contain any URL, including a non-AI website. Apply it only to the provider selected at app startup; switching providers must restore each provider's own last URL.

**Why:** The user asked for the current active AI-tab URL to be usable as a shared default, then clarified that the shared default must not override a provider's own URL when switching between providers.

**How to apply:** Read the active provider WebView's current URL for display and saving. Apply the shared default once to the startup-selected provider. Keep each provider's last URL separate and use it whenever switching to another provider; use its home page only when no saved URL exists.
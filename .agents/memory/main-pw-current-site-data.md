---
name: Main PW current-site data scope
description: Privacy and isolation constraints for the floating Site Data manager.
---

# Rule

Main PW's Website Data Manager applies to the currently open HTTP(S) origin only by default. Never clear data for all sites. Do not include related subdomains until the user confirms the exact affected origins. Show cookie names and presence/status only; never display cookie values. Be explicit that Android WebView does not reveal complete cookie domain/path metadata and that its HTTP cache clear is global, so it must not be used by this site-scoped manager.

**Why:** The user explicitly required the manager to affect only the current website, ask before including related subdomains, never clear all sites, and hide cookie values.

**How to apply:** Preserve these boundaries in any future Site Data UI, cleanup API, or storage-category expansion; describe platform limitations rather than implying broader or more precise cleanup than Android WebView supports.

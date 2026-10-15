---
name: Main PW versus AppForge scope
description: The relationship between the Main PW Android app and AppForge.
---

AppForge is only used to rebrand Main PW with a different URL. When investigating app playback, annotation, crashes, or memory, keep the target on Main PW rather than treating AppForge as the app under diagnosis.

**Why:** The user clarified this project boundary after AppForge was mistaken for the target app.

**How to apply:** Trace runtime behavior in Main PW's Android source and treat AppForge as packaging/rebranding context unless the user explicitly asks about it.

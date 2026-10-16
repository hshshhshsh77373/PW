---
name: Bounded download error UI
description: Prevent large untrusted download diagnostics from freezing Main PW's Android UI.
---

Never render an unbounded URL or exception message directly in an Android `TextView`. Redact query credentials, cap the displayed log, and break long runs of text before adding them to an alert dialog. When a transfer fails, replace its progress notification with a failure notification even if the foreground activity also shows a dialog.

**Why:** A device ANR trace showed the main thread spending time in native line breaking while measuring the download error dialog; the progress notification also remained in its downloading state after failure.

**How to apply:** Apply to future download failure reporting and any diagnostic dialog that displays values derived from websites or server errors.

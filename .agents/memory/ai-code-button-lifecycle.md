---
name: AI code button lifecycle
description: Durable rules for injecting controls into the embedded AI provider chats.
---

The AI provider pages are long-lived single-page WebViews. Their DOM can survive reinjection, and their streaming code blocks mutate continuously.

**Why:** A prior injector treated generic `text` blocks as JavaScript and failed to mark DeepSeek button rows, so its MutationObserver repeatedly created duplicate controls while the response was still streaming.

**How to apply:** Version the injector, remove stale rows before installing a new version, mark every injected row consistently, ignore observer mutations inside injected rows, reject explicit non-JavaScript languages, and require stable text plus an inactive stop-generation control before adding buttons.

The user has set a strict scope boundary: never modify the JavaScript-detection logic inside the embedded AI chat. Treat the chat detector as protected in future AI-tab work unless the user explicitly reverses this instruction.

**Why:** The user explicitly said this detection behavior must not be changed.

**How to apply:** Keep changes to other AI-tab features isolated from the ChatGPT/DeepSeek code-block detection and eligibility logic.
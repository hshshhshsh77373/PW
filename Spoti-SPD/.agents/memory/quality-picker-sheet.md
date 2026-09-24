---
name: Quality picker sheet scrolling
description: Interaction rule for YouTube quality picker bottom sheets with nested scrollable quality lists.
---

Quality picker bottom sheets must disable the sheet swipe gesture while keeping the inner quality list scrollable. The list reaching its top must never turn a downward drag into a sheet collapse or dismiss.

**Why:** Nested scroll handoff in `ModalBottomSheet` can interpret a downward drag at the top of the `LazyColumn` as a request to move the sheet, which unexpectedly closes the picker.

**How to apply:** Keep explicit dismissal through back/outside dismissal and action buttons; do not re-enable sheet drag gestures for single-video or bulk quality pickers unless the nested-scroll behavior is reworked and verified.
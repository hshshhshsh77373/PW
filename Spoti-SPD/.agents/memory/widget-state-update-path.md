---
name: Widget state update path
description: Performance rule for the SPD music widget's frequently changing playback state.
---

Playback position and control-icon changes should use `partiallyUpdateAppWidget`; full `updateAppWidget` plus `notifyAppWidgetViewDataChanged` is reserved for song, ordering, or library-data changes.

**Why:** Rebuilding the widget and reloading the remote song list on every playback tick makes launcher state visibly lag and repeatedly reloads album art.

**How to apply:** Persist the latest state first, then send a partial update for play/pause, progress, shuffle, repeat, and sleep timer. Invalidate the remote adapter only when the list or current-song highlight actually changes.

Collection children cannot be patched individually through the widget host. Cache album-art bitmaps and invalidate the remote list once when the active song changes; animate a fixed header visualizer through partial updates instead of rebuilding every row.

Widget scrolling is user-controlled during playback and list updates. Only an explicit widget reload or completed library refresh may position the list on the active playing song; paused reloads do not jump.
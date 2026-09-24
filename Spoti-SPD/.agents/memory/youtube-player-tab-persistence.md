---
name: YouTube player tab persistence
description: Architecture rule for keeping SPD's online YouTube player alive across main-tab navigation.
---

The online YouTube player belongs to the activity-level content shell, above the tab pager. The YouTube screen supplies search/loading callbacks through shared player state, while the player host owns the ExoPlayer composition.

**Why:** A player remembered inside a pager page can be disposed when that page leaves the composition, stopping playback and losing the mini-player when the user switches tabs.

**How to apply:** Keep queue, selected video, loading, playback status, and the queue-navigation callback in the shared state. Render one host above the pager and let result rows derive their “Playing now” state from the shared current URL and playback flag.
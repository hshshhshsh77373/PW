---
name: Annotation settings persistence
description: Persistence rules for the video annotation toolbar settings.
---

Annotation tool preferences are app-wide user preferences, not per-video state: laser color/size/opacity/fade, pen and highlighter color/thickness/opacity, and saved fast colors should survive player recreation.

**Why:** Keeping these values only in the composable resets the user's working setup whenever the video screen is recreated.

**How to apply:** Load defaults from the shared annotation preferences when the player screen starts and save each settings callback immediately.

Laser fade time is an inactivity delay: stylus activity resets the trail fade
clock, tails remain fully visible during that delay, and only then begin fading.

**Why:** A timer based only on stroke creation makes active writing trails
disappear while the stylus is still being used.

**How to apply:** Keep the fade delay in the persisted laser settings and base
temporary-stroke opacity/removal on the most recent stylus activity timestamp.
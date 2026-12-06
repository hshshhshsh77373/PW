# Standalone Global Annotation App — Implementation Specification

## Goal

Build a small, standalone Android app that draws over other apps. It must not
have a normal launcher screen: users start, open, and stop annotation from
Android's notification shade. Stylus and finger interactions must behave as
described below. This document is the complete product and implementation
brief; it does not depend on PW's browser, calculator app, or other features.

## Non-negotiable product requirements

- Do **not** declare a `MAIN` / `LAUNCHER` activity or show a home screen.
- Provide a **Global Annotation** Quick Settings tile. This is the primary
  notification-shade control and must toggle the overlay without opening an
  app screen.
- While active, show a low-importance, ongoing foreground-service notification.
  Tapping it must reveal or collapse the annotation controls (or otherwise
  operate the overlay directly); it must never launch a main activity. Include
  a Stop action that shuts down the overlay.
- Keep the controls available over other apps, including when the app has no
  activity in the foreground.
- Ask for Android's special **Display over other apps** permission before
  starting the overlay. If it is denied, keep the tile inactive, explain what
  permission is needed, and let the user open the relevant system settings.
- Request screen-capture consent only when a feature actually needs it, such
  as screenshot capture or color sampling. Consent must use Android's
  MediaProjection system flow; a small, non-launcher permission/consent
  activity is allowed.
- Keep drawing settings and tile/service state consistent. The tile must
  reflect the actual service state whenever Android displays or refreshes it.

## Notification-shade and service behavior

1. Tapping the inactive Quick Settings tile checks overlay permission. If
   granted, it starts one foreground overlay service and marks the tile active.
   If missing, it opens the system permission page and does not claim that
   annotation is active; the user can tap the tile again after granting access.
2. Tapping the active tile stops the service, removes its overlay windows and
   ongoing notification, and marks the tile inactive.
3. Starting the service creates a small, draggable floating annotation
   launcher. Tapping it opens the toolbar; closing the toolbar returns to the
   floating launcher. The launcher must remain independently touchable when
   the full-screen drawing surface is not interactive.
4. The ongoing notification indicates that global annotation is active. Its
   actions must target the service or a receiver, not a launcher activity.
   Notification actions and the Quick Settings tile must use the same
   start/stop state and must not create duplicate services or overlay windows.
5. If the service is stopped by Android, explicitly stopped by the user, or
   loses a required permission, clean up every window and capture resource and
   update the tile and notification to the inactive state. Do not silently
   report success after a failed start.

## Overlay and touch behavior

- Use a transparent, full-screen system overlay for ink and a separate,
  small touchable window for the floating launcher. Use the platform's
  application-overlay window type on supported Android versions and the
  appropriate compatibility path on older versions.
- The overlay must not take keyboard focus or make unrelated areas modal.
  Attach or enable its input surface only when annotation is available;
  remove or make it genuinely non-touchable when annotation is hidden or off.
  Do not leave an invisible full-screen window intercepting input.
- **Stylus input draws.** Handle stylus contact, historical motion samples,
  pressure, pointer changes, and hover. Keep strokes smooth and responsive.
  Show a stylus status of Waiting, Hovering, or Detected. Hover is informative;
  it does not count as active contact for laser-fade timing.
- **Finger input does not draw.** Finger gestures outside toolbar controls and
  panels must continue to the app underneath, including taps, scrolling, and
  video controls. Fingers may operate the toolbar, settings panels, and
  floating launcher. Do not turn finger gestures into ink.
- Test event routing on physical devices and current Android versions,
  including Android's restrictions on obscured touches and overlay windows.
  If a device does not allow transparent pass-through with the chosen window
  flags, do not claim finger pass-through works; choose a platform-compatible
  approach and document any limitation.
- When annotation visibility is off, remove/disable the drawing input surface
  while leaving the floating launcher available to restore it. When the
  service is stopped, remove the launcher too.
- The floating launcher and toolbar must be draggable or repositionable as
  appropriate, stay within the screen bounds, and remain usable in portrait
  and landscape.

## Annotation tools and toolbar

Keep the toolbar compact, draggable, accessible, and usable with a finger.
The toolbar must provide:

- **Laser pointer:** selectable color, width, opacity, trail or dot mode,
  optional tail, dashed-line option, fade delay, and optional fixed-length or
  length-detection controls. Temporary laser marks fade after stylus contact
  ends; a detected stylus contact keeps them active. Hovering and Waiting are
  idle states and must not postpone fading.
- **Pen:** freehand drawing and selectable color, width, opacity, and shape.
- **Highlighter:** translucent drawing with its own color, width, opacity, and
  shape settings.
- **Eraser:** stroke removal and partial-path erasing, with adjustable size
  and a visible cursor when supported.
- **Shapes:** freehand, line, rectangle, circle, arrow, triangle, and star.
- **History and visibility:** undo, redo, clear all annotations, and toggle
  ink visibility without losing access to the floating launcher.
- **Other existing toolbar actions:** screenshot, best-effort media
  play/pause, an optional compact calculator panel if matching the PW toolbar,
  stylus status, and a rotate/close control. Media control must be described
  as best effort because Android does not expose a universal playback state
  for arbitrary apps.
- Tool settings, selected tool, and drawing preferences must remain stable
  when the toolbar is collapsed and reopened. Persist settings across service
  restarts; drawing history may be session-only unless durable storage is
  explicitly implemented.

## Screenshot and color sampling

- Use the user's explicit MediaProjection consent for screenshots and
  screen-color sampling. Do not attempt silent screen capture or bypass
  Android's consent UI.
- Save screenshots to a clearly named app folder in Pictures and report
  success or failure to the user.
- For color sampling, capture only after consent, sample the requested screen
  coordinate, update the active tool's color, then release temporary capture
  resources when no longer needed.
- Handle denial, revocation, projection stop, orientation/display-size
  changes, and capture errors visibly and safely.

## Android app structure

Use a native Kotlin Android app with a small set of focused components:

- `GlobalAnnotationTileService`: toggles the foreground service and refreshes
  Quick Settings state.
- `AnnotationOverlayService`: owns the foreground notification, overlay
  windows, lifecycle, permission checks, and capture resources.
- `AnnotationOverlayController`: owns toolbar state, tool selection,
  settings, and floating-control behavior.
- `StylusAnnotationView`: owns native stylus event handling, drawing,
  rendering, erasing, undo/redo, and laser fading.
- A non-exported, non-launcher consent activity only where Android requires
  an activity for MediaProjection consent.

Declare only permissions needed by this standalone app. At minimum, account
for overlay permission, foreground-service requirements for the targeted
Android versions, MediaProjection consent when capture features are included,
and notification permission where required. Declare the Quick Settings tile
with `BIND_QUICK_SETTINGS_TILE`. Do not add browser, network, location,
camera, microphone, or storage permissions unless a separately approved
feature needs them.

For Android versions that require a foreground-service type for overlay work,
declare the applicable type and subtype and comply with the current platform
and distribution-policy requirements. The ongoing notification must use a
dedicated low-importance channel. Keep service intents explicit and internal;
do not expose an exported service to arbitrary callers.

## Acceptance checklist

- [ ] Installing the app does not add a launcher icon that opens a main
  activity or home screen.
- [ ] The user can add the tile to Quick Settings, start annotation from the
  notification shade, and stop it from that tile.
- [ ] Missing overlay permission is explained and requested through Android
  settings; the app does not falsely mark itself active.
- [ ] While active, the ongoing notification appears and its controls work
  without launching a main activity.
- [ ] A floating launcher opens and collapses the toolbar over unrelated apps.
- [ ] Stylus strokes render smoothly; pressure and hover are handled where the
  hardware supports them.
- [ ] Finger input never creates ink. Finger taps and gestures outside
  annotation controls continue to the underlying app.
- [ ] Toolbar and settings controls respond to finger taps; hiding ink does
  not make the restore control unreachable.
- [ ] Laser, pen, highlighter, eraser, shapes, undo, redo, clear, and settings
  behave as specified.
- [ ] Screenshot and color sampling request system consent, handle denial, and
  release capture resources correctly.
- [ ] Service stop, permission loss, and process recreation do not leave
  orphaned windows or a stale active tile/notification.
- [ ] Portrait, landscape, overlay permission denial, notification permission
  denial, and at least one physical stylus device are tested.

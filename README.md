# PW Live – Android App

A full-featured Android WebView app wrapping [pw.live](https://www.pw.live/) — Bharat's trusted educational platform. Built for serious learners who want a distraction-free, feature-rich experience beyond the stock browser.

---

## ✨ Features

### 📱 Core WebView
- **Full-screen, edge-to-edge display** — no status bar clutter
- **Pull to Refresh** — swipe down to reload the page (toggle on/off)
- **External links** — open in your default browser (toggle off) or stay inside the app (toggle on)
- **Desktop Site mode** — switches to a full desktop User-Agent and forces a 1280 px viewport for a proper laptop-like layout
- **App-banner suppression** — automatically removes "Open in App" / "Get the PW App" popups so they never interrupt your session

### ⬇️ Downloads
- **PDF, video & note downloads** — all file types download to your phone
- **Custom download folder** — pick any folder via the system file picker (Storage Access Framework)
- **Blob URL support** — intercepts `blob:` URL downloads that browsers normally can't save
- **Reset to system Downloads** — one tap to go back to the default location

### 📤 Uploads & Media
- **File uploads** — pick files from gallery or storage
- **Camera & microphone** — for live classes and video responses
- **Photo capture** — take a photo directly for upload

### 🎥 Video & Fullscreen
- **Fullscreen video** — video player goes fully immersive (YouTube, Video.js, etc.)
- **Custom view support** — proper `onShowCustomView` / `onHideCustomView` lifecycle
- **Location access** — for region-based content

### 🔔 Notifications
- **Push notification support** — class reminders and alerts

---

## ⚙️ Floating Settings Panel

Open the panel by placing **all four fingers on the screen within 1500 ms**; it opens as soon as the fourth pointer reaches the activity. Or keep using **Volume Up + Volume Down** within 600 ms (in either order). The four-finger gesture adds no visible settings button; the existing volume shortcut remains available. The panel is a native overlay — not part of the webpage — that slides over the WebView without interrupting playback.

### Opening Behaviour
- **Auto-detects video:** if a `<video>` element is playing on the page when you open the panel, it automatically switches to the **VideoPlayer** chip first.
- **Draggable** — drag the header anywhere on screen.
- **Resizable** — drag the `⤡` handle to resize width (220 dp → full screen) and height (120 dp → 75% screen).
- **Mini Pill mode** — tap `⊟` to minimize to a draggable `⚙️` pill; tap the pill to expand again.

---

### 🔧 Chip Sections

The panel is organized into **filter chips**. Chips can be **long-press dragged** to reorder — order is saved across sessions.

| Chip | Contents |
|------|----------|
| **All** | Everything below at once |
| **Controls** | Volume Lock, Keep Screen On, Pull to Refresh |
| **Display** | Text Zoom, Desktop Site, Default Startup Page |
| **Downloads** | Download Folder picker, Reset Download Folder |
| **Tools** | Go Home, Clear Cache, Reload Page, JS Console |
| **VideoPlayer** | Video Status, Playback Speed, Player Lock |

### Chromium DevTools

The DevTools icon in the floating-panel header opens the bundled Chromium DevTools frontend docked alongside the app's existing main WebView. It docks at the bottom in portrait and on the right in landscape; drag the divider to resize it, or tap the close button to return to the page without reloading it. The header icon also toggles DevTools closed. The existing JavaScript console remains available from the Tools chip and Terminal chip, and is hidden while DevTools is open.

The bundled frontend is copied unchanged from the provided Developer Tools Browser checkout. While DevTools is open, the app temporarily restores the page's original console methods and error handlers; the app's console instrumentation is re-enabled when DevTools closes. The app's ad blocker remains active and can synthesize blocked responses, so the Network panel cannot be treated as a complete record of requests that never reached the network. The panels and protocol operations available at runtime depend on the Android System WebView's CDP implementation; desktop feature parity is not guaranteed.

---

### 🔒 Controls

#### Volume Lock
Disables the hardware volume keys so you never accidentally change volume mid-lecture.

| State | Behaviour |
|-------|-----------|
| Volume Lock **OFF** | Normal system volume |
| Volume Lock **ON** | Keys are silently consumed — volume stays fixed |
| Volume Lock **ON** + Player Lock **ON** | Volume keys **toggle play / pause** instead |

> The Vol↑+Vol↓ combo to open the settings panel always works regardless of lock state.

#### Keep Screen On
Prevents the screen from dimming or locking while the panel is open or while you're watching a lecture. Uses `FLAG_KEEP_SCREEN_ON`.

#### Pull to Refresh
Enable or disable swipe-down to reload. Useful to turn off when accidentally triggering it during lecture scrolling.

---

### 🖥️ Display

#### Text Zoom
Slider from **50 % to 200 %** in 5 % steps. Adjusts the WebView text size via `settings.textZoom`. Includes a **Reset** button to snap back to 100 %.

#### Desktop Site
Switches the User-Agent to a desktop Chrome string and forces a **1280 px viewport** — makes PW load in full desktop layout. It stays enforced across page loads and same-domain SPA URL changes, including when a site rewrites its viewport tag. Page reloads automatically when the toggle changes.

#### Default Startup Page
Saves the **current page URL** as your home page. Used by the **Go Home** button in Tools.

#### Force In-App Links
Controls how external links (and `target="_blank"` links) are handled.

| State | Behaviour |
|-------|-----------|
| **OFF** | External links open in the device's default browser |
| **ON** | All http/https links load inside the main WebView — downloads, floating panel, blob support, and every other feature work on those pages too |

---

### 📁 Downloads

#### Download Folder
Pick any folder on your device using the system folder picker. All subsequent downloads go there. The selected path is shown in the panel.

#### Reset Download Folder
Clears the custom path — downloads revert to the system `Downloads/` directory.

#### Download toast notifications
A brief on-screen message appears for every download state change:

| Event | Toast |
|-------|-------|
| Download starts | `Downloading: filename` |
| Download paused | `Download paused` |
| Download resumed | `Download resumed` |
| Download cancelled | `Download cancelled` |
| Download complete | `Downloaded: filename` |

---

### 🛠️ Tools

| Button | Action |
|--------|--------|
| **Go Home** | Loads your saved Default Startup Page URL |
| **Clear Cache** | Clears HTTP cache, Web Storage (localStorage / IndexedDB), and all cookies |
| **Reload Page** | Hard-refreshes the current page |
| **JS Console** | Opens the built-in JavaScript console overlay (see below) |

---

### 🎬 VideoPlayer

Automatically selected when a video is detected on the page.

#### Video Status Card
Live-queries the page's `<video>` element and displays:
- ▶ **Playing** / ⏸ **Paused** + current speed (e.g. `1.5×`)
- ⏱ Timeline in `h:mm:ss / h:mm:ss` format
- 📦 Buffered percentage
- **▶ Resume / ⏸ Pause** button — toggles the video and refreshes status after 250 ms
- **↻ Refresh** button — re-queries on demand

#### Playback Speed
A premium slider from **0× to 5×** in **0.25× steps** (21 positions):

| Marker | Style |
|--------|-------|
| `0×` `1×` `2×` `3×` `4×` `5×` | **Bold** tick labels |
| Quarter steps | Faint dot markers |

- Live **speed badge** (e.g. `2.25×`) updates as you drag.
- **✏ Pencil icon** next to the title → type any speed manually in a dialog (validated to 0.0 – 5.0).
- Works with both native `<video>` elements and **Video.js** managed players.

#### Player Lock
Injects a transparent overlay over the Video.js player, blocking all accidental touches to the controls while still letting you use the app.

**While locked, tap gestures control the video:**

| Gesture | Action |
|---------|--------|
| **1 tap** | Briefly shows 🔒 icon (no seek) |
| **2 taps** | Seek ±10 seconds |
| **3 taps** | Seek ±30 seconds |
| **4 taps** | Seek ±60 seconds |
| **5+ taps** | Seek ±90 seconds |

- **Left half** of player → rewind · **Right half** → fast-forward
- A seek label (e.g. `▶▶ +30s`) fades in on the correct side
- **Tap the 🔒 icon** itself → unlocks the player and syncs the toggle

---

## 🖥️ Built-in JS Console

A full Chrome DevTools-quality JavaScript console overlay injected into every page — runs entirely inside the WebView, no internet required.

Open via **Settings Panel → Tools → JS Console**.

### Features
- **All `console.*` methods** — `log`, `info`, `warn`, `error`, `debug`, `trace`, `table`, `group`, `time`, `count`, `assert`, and more
- **Syntax-highlighted input** — colour-coded keywords, strings, numbers
- **Object inspector** — expandable tree for objects, arrays, Maps, Sets, Promises, DOM nodes, Errors
- **`console.table()`** — renders sortable HTML tables with click-to-sort columns
- **Command history** — ↑/↓ arrows navigate up to 500 previous commands (persisted in `localStorage`)
- **Autocomplete** — `.`-aware property completion, walks prototype chain up to 4 levels
- **Search & filter** — type-filter chips (All / Log / Info / Warn / Errors / Debug) + live text search
- **Copy system** — Copy All visible entries, or copy any single entry with the `⎘` button
- **Paste + Run** — clipboard button reads and immediately executes clipboard content
- **Auto-scroll** — follows new entries; shows a "↓ New messages" badge when scrolled up
- **Resize handle** — drag the top bar to adjust panel height (180 px → 92 vh)
- **Draggable bubble** — collapse to a floating terminal icon; tap to expand
- **Global error capture** — catches `window.onerror` and `unhandledrejection` automatically
- **DevTools globals** — `$_`, `$0`–`$4`, `$()`, `$$()`, `copy()`, `monitor()`, `inspect()`
- **Format specifiers** — `%s`, `%d`, `%f`, `%o`, `%O`, `%c` in `console.log`
- **Idempotent** — injected fresh on every page load; safe to inject twice

---

## 🔌 Permissions Required

| Permission | Why |
|---|---|
| Internet | Load pw.live |
| Camera | Photo uploads, live class camera |
| Microphone | Live classes, audio recording |
| Storage / Files | Download PDFs/videos, file uploads |
| Location | Region-based content |
| Notifications | Class reminders and alerts |

---

## 📦 Getting the APK

Go to the [Releases](../../releases) page and download the latest APK.

### Installing on your phone
1. Download the `.apk` file
2. Go to **Settings → Security** → enable **Install from unknown sources**
3. Open the APK file → tap **Install**

---

## 🏗️ Building Yourself

The APK is automatically built by **GitHub Actions** on every push to `main`.

To trigger a build manually:
**Actions → Build & Release APK → Run workflow**

### Stack
- **Language:** Kotlin
- **Min SDK:** Android 7.0 (API 24)
- **WebView:** Android System WebView
- **Build:** Gradle 8.7 + AGP
- **CI:** GitHub Actions → signed APK release

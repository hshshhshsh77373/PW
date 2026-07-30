# pw_console.js — Full Technical Documentation

> **Purpose:** A production-grade, Chrome DevTools-quality JavaScript console overlay for Android WebView apps. Runs entirely inside the WebView page as an injected script — no external network requests, no native Android UI, works fully offline.

---

## Table of Contents

1. [Overview & Architecture](#1-overview--architecture)
2. [How It Is Injected (Android Side)](#2-how-it-is-injected-android-side)
3. [Android JavaScript Bridge Interfaces](#3-android-javascript-bridge-interfaces)
4. [Complete UI Layout](#4-complete-ui-layout)
   - 4.1 [Panel Structure](#41-panel-structure)
   - 4.2 [Action Bar](#42-action-bar)
   - 4.3 [Filter Toolbar](#43-filter-toolbar)
   - 4.4 [Log Area](#44-log-area)
   - 4.5 [Input Bar](#45-input-bar)
   - 4.6 [Collapse Bubble](#46-collapse-bubble)
5. [Internal State Machine](#5-internal-state-machine)
6. [Console Hook System](#6-console-hook-system)
7. [Entry Lifecycle](#7-entry-lifecycle)
8. [Value Inspector (Object Tree)](#8-value-inspector-object-tree)
9. [Error Renderer](#9-error-renderer)
10. [Promise Inspector](#10-promise-inspector)
11. [DOM Node Inspector](#11-dom-node-inspector)
12. [Format Specifier Support](#12-format-specifier-support)
13. [Table Renderer](#13-table-renderer)
14. [JavaScript Evaluator](#14-javascript-evaluator)
15. [Input History](#15-input-history)
16. [Autocomplete Engine](#16-autocomplete-engine)
17. [Syntax Highlighter](#17-syntax-highlighter)
18. [Search & Filter System](#18-search--filter-system)
19. [Copy System](#19-copy-system)
20. [Resize Handle](#20-resize-handle)
21. [Error Capture (Global Errors)](#21-error-capture-global-errors)
22. [DevTools Helper Globals](#22-devtools-helper-globals)
23. [Public API (`window.__pwConsole`)](#23-public-api-window__pwconsole)
24. [Complete CSS Reference](#24-complete-css-reference)
25. [Constants Reference](#25-constants-reference)
26. [Integrating Into Any WebView App](#26-integrating-into-any-webview-app)

---

## 1. Overview & Architecture

`pw_console.js` is a **self-contained IIFE** (Immediately Invoked Function Expression) that wraps itself in `(function(g) { ... })(globalThis || window)`. It:

- Runs entirely in the page's JavaScript context
- Wraps all `console.*` methods non-destructively (calls both the overlay and the original method)
- Renders an overlay panel fixed to the bottom of the viewport using a `z-index` of `2147483647` (maximum)
- Communicates with the native Android layer via a `window.AndroidConsole` JavaScript interface object
- Stores up to **10,000 log entries** in memory, trimming to 9,000 when the limit is reached
- Persists command history to `localStorage` (up to 500 entries)
- Is **idempotent**: if injected a second time, it just calls `show()` on the existing instance and returns

**Guard clause at the very top:**
```js
if (g.__pwConsole) { g.__pwConsole.show(); return; }
```

---

## 2. How It Is Injected (Android Side)

### Loading the Script Asset

The script lives at `app/src/main/assets/pw_console.js`. It is read in `MainActivity.kt` via:

```kotlin
private fun loadAsset(name: String): String? = try {
    assets.open(name).bufferedReader().use { it.readText() }
} catch (e: Exception) {
    android.util.Log.e("MainActivity", "loadAsset($name) failed: ${e.message}")
    null
}
```

### Injecting into Every Page

Called from `WebViewClient.onPageFinished()`:

```kotlin
private fun injectConsoleHooks(view: WebView) {
    val js = loadAsset("pw_console.js")
    if (js != null) {
        view.evaluateJavascript(js, null)
    } else {
        // Fallback: lightweight bridge-only hooks (no overlay UI)
        view.evaluateJavascript("""...""".trimIndent(), null)
    }
}
```

This means the console overlay is re-injected on every page navigation. Because of the idempotency guard, if somehow the same page fires `onPageFinished` twice, it won't create a second panel.

### When Console Mode is Opened

```kotlin
private fun openConsoleMode() {
    isConsoleMode = true
    binding.webView.evaluateJavascript("window.__pwConsole&&window.__pwConsole.show()", null)
    // Hides the native settings panel chips and scroll area
    chipBarWrapper?.visibility = View.GONE
    panelScrollView?.visibility = View.GONE
    // Shows a "Console active" indicator inside the floating settings panel card
}
```

### When Console Mode is Closed

```kotlin
private fun closeConsoleMode() {
    if (!isConsoleMode) return  // guard against re-entrant calls from JS bridge
    isConsoleMode = false
    binding.webView.evaluateJavascript("window.__pwConsole&&window.__pwConsole.hide()", null)
    panelScrollView?.visibility = View.VISIBLE
    chipBarWrapper?.visibility = View.VISIBLE
    consoleView?.let { panelCard?.removeView(it) }
    consoleView = null
    refreshPanelContent()
}
```

---

## 3. Android JavaScript Bridge Interfaces

### `window.AndroidConsole` (JsConsoleInterface)

Registered via:
```kotlin
binding.webView.addJavascriptInterface(JsConsoleInterface(), "AndroidConsole")
```

| Method | Signature | When Called | What It Does |
|--------|-----------|-------------|--------------|
| `log` | `log(type: String, message: String)` | Every `console.*` call | Adds a `ConsoleEntry` to the native `consoleLog` list |
| `updateBadge` | `updateBadge(total: Int, errors: Int, warns: Int)` | After every new entry is created | Updates the badge counter shown in the floating settings panel's "Console" row |
| `onHide` | `onHide()` | When `hide()` is called in JS (user taps ✕) | Calls `closeConsoleMode()` on the UI thread, syncing the Android floating panel state |

`onHide()` is how the X button in the overlay closes the Android floating settings panel too — the JS `hide()` function always calls `g.AndroidConsole.onHide()` if it exists.

### `window.AndroidDownload` (BlobDownloadInterface)

Separate bridge, not part of the console itself. Handles blob URL downloads.

---

## 4. Complete UI Layout

The entire panel is injected into `document.body`. All element IDs are prefixed with `pw-` to avoid clashing with page styles.

```
┌─────────────────────────────────────────────────────┐
│ #pw-rzh         (resize handle — drag to resize)    │
├─────────────────────────────────────────────────────┤
│ #pw-act         (action bar)                        │
│  [JS CONSOLE label] [⎘ Copy All] [🗑 Clear] [⊟] [✕] │
├─────────────────────────────────────────────────────┤
│ #pw-tb          (filter toolbar)                    │
│  [All][Log][Info][Warn][Errors][Debug] [Filter] [✕] │
├─────────────────────────────────────────────────────┤
│ #pw-la          (log area — scrollable)             │
│  #pw-ll         (log list — flex column)            │
│    .pw-e        (log entry rows)                    │
│    ...                                              │
│  #pw-nm         (↓ New messages badge)              │
├─────────────────────────────────────────────────────┤
│ #pw-ib          (input bar)                         │
│  [>] [textarea #pw-inp] [📋 paste+run btn]          │
│       #pw-ac (autocomplete dropdown)                │
└─────────────────────────────────────────────────────┘

(Floating bubble — separate element, fixed position)
#pw-bubble  (shown when panel is collapsed)
  #pw-bubble-icon   (SVG terminal icon)
  #pw-bubble-badge  (error count badge)
```

### 4.1 Panel Structure

**Element:** `<div id="pw-con">`

- `position: fixed; bottom: 0; left: 0; right: 0`
- Default height: `55vh`, min `180px`, max `92vh`
- `z-index: 2147483647` (maximum possible — always on top)
- Background: `#1e1e1e` (VS Code dark theme)
- Font: `'Menlo', 'Monaco', 'Consolas', 'Courier New', monospace`, 12px
- Hidden via `.ph` class: `display: none`
- Children stacked as a `flex-direction: column`

### 4.2 Action Bar

**Element:** `<div id="pw-act">`

Fixed 34px height bar above the filter chips. Dark indigo background (`#16161e`). Contains:

| Element | ID/Class | Text/Icon | Action |
|---------|----------|-----------|--------|
| Label | `#pw-act-label` | `JS CONSOLE` (uppercase, blue) | None — purely decorative label |
| Copy All | `.pw-ab.pw-ab-copy` | `⎘ Copy All` | Copies all **currently visible** (filtered) entries to clipboard as plain text with timestamps. Shows `✓ Copied!` flash for 1.4s. |
| Clear All | `.pw-ab.pw-ab-clr` | `🗑 Clear` (SVG trash icon) | Clears **all** entries from memory (`entries`, `filtered`, `pendingEntries` arrays) and empties the DOM list. Updates badges. Shows `✓ Cleared!` flash for 1.4s. |
| Collapse | `.pw-ab.pw-ab-coll` | `⊟` | Hides the panel and shows the draggable floating bubble instead. |
| Close (X) | `.pw-ab.pw-ab-back` | `✕` | Calls `hide()` which: hides the panel, sets `isVisible_ = false`, calls `AndroidConsole.onHide()` → triggers `closeConsoleMode()` in Kotlin. |

### 4.3 Filter Toolbar

**Element:** `<div id="pw-tb">`

28px height, `#2d2d30` background. Contains:

| Element | ID/Class | Behavior |
|---------|----------|----------|
| All button | filter button | Shows all entry types |
| Log button | filter button | Shows only `console.log` entries |
| Info button | filter button | Shows only `console.info` entries |
| Warn button | `.on.w` when active | Shows only `console.warn` entries. Active color: amber `#dca700` |
| Errors button | `.on.e` when active | Shows only `console.error` + `console.assert` failures. Active color: red `#f44747` |
| Debug button | filter button | Shows only `console.debug` entries |
| Warn badge | `#pw-bdg-w` | Amber pill showing warn count. Hidden when 0. |
| Error badge | `#pw-bdg-e` | Red pill showing error + assert count. Hidden when 0. |
| Filter search | `#pw-srch` | Text input — live filters visible entries by text match as you type. Supports plain text (case-insensitive by default). |
| Clear | `#pw-btn-cl` | `⊘ Clear` — clears all entries from memory and DOM. Same as Clear All in action bar. |
| Close X | `#pw-btn-x` | `✕` — calls `hide()`. Same as the action bar X button. |

**Filter chip logic:**
- Only one chip is active at a time
- Active chip gets `.on` class (underline in matching color)
- Switching chips calls `refilterAll()` + `renderAll()` — rebuilds the entire DOM from filtered entries

### 4.4 Log Area

**Element:** `<div id="pw-la">` containing `<div id="pw-ll">`

- `#pw-la`: Scrollable container (`overflow-y: auto`), flex `1` (fills remaining height)
- `#pw-ll`: `display: flex; flex-direction: column` — direct parent of all `.pw-e` entry rows
- Custom scrollbar: 6px wide, dark track `#1e1e1e`, thumb `#3c3c3c`

**Auto-scroll behavior:**
- When `autoScroll_` is `true`: new entries scroll into view automatically
- When user manually scrolls up: `autoScroll_` becomes `false`, `#pw-nm` ("↓ New messages") badge appears at the bottom
- Tapping `#pw-nm` re-enables auto-scroll and jumps to bottom

**Entry row (`.pw-e`):**
Each log entry renders as a row with:
```
[icon .pw-ico][timestamp .pw-ts][content .pw-ct][copy btn .pw-e-cp]
```

| Part | Description |
|------|-------------|
| `.pw-ico` | 14px icon for the entry type (see icon table below) |
| `.pw-ts` | Timestamp: `HH:MM:SS.mmm` format, muted gray `#858585` |
| `.pw-ct` | Main content area — `flex: 1`, `word-break: break-word`, `white-space: pre-wrap` |
| `.pw-e-cp` | Per-entry copy button `⎘` — invisible until row is hovered. Tapping copies just this entry. Shows `✓` flash for 1.2s. |

**Entry type colors (left border + background):**

| Type | Class | Left Border | Background |
|------|-------|-------------|------------|
| `warn` | `.ew` | `#dca700` amber | `rgba(255,204,0,.07)` |
| `error`, `assert` | `.ee` / `.ea` | `#f44747` red | `rgba(255,0,0,.07)` |
| `info` | `.ei` | `#569cd6` blue | none |
| `debug` | `.ed` | none | 65% opacity |
| `input` (eval) | `.einput` | `#569cd6` blue | `rgba(86,156,214,.06)` |
| `result` (eval) | `.eresult` | `#4ec9b0` teal | `rgba(78,201,176,.05)` |
| `system` | `.esystem` | none | italic, gray |
| `trace` | `.etrace` | `#c678dd` purple | none |
| `time`, `count` | `.etime`, `.ecount` | none | gray text |
| `group`, `groupCollapsed` | `.egroup` | none | bold |

**Entry type icons:**

| Type | Icon |
|------|------|
| `log` | _(empty)_ |
| `info` | `ℹ` |
| `warn` | `⚠` |
| `error` | `✖` |
| `debug` | `◌` |
| `trace` | `⋮` |
| `input` | `▶` |
| `result` | `◀` |
| `table` | `▦` |
| `dir` | _(empty)_ |
| `group` | `▼` |
| `groupCollapsed` | `▶` |
| `count` | `#` |
| `time` | `⏱` |
| `assert` | `✖` |

**Group indentation:** entries inside a `console.group()` have their `padding-left` increased by `depth × 16px`.

### 4.5 Input Bar

**Element:** `<div id="pw-ib">`

`display: flex; align-items: stretch` — horizontal row fixed at the bottom.

| Element | ID | Description |
|---------|-----|-------------|
| Prompt | `#pw-prt` | `>` character in blue `#569cd6`. 14px, non-selectable. |
| Textarea | `#pw-inp` | Multi-line auto-grow textarea. Placeholder: `// Enter JS…`. Spellcheck off. Max height 120px. |
| Paste+Run | `#pw-paste-run` | SVG clipboard icon. Tapping reads `navigator.clipboard.readText()`, runs the pasted text as JavaScript immediately, then clears the input. |
| Autocomplete | `#pw-ac` | Dropdown that appears above the input bar. `position: absolute; bottom: 100%`. Max height 160px, scrollable. |

**Textarea keyboard shortcuts:**
| Key | Action |
|-----|--------|
| `Enter` (no shift) | Execute code, clear input |
| `Ctrl+Enter` | Execute code, clear input |
| `Arrow Up` | Navigate command history (older) |
| `Arrow Down` | Navigate command history (newer) |
| `Ctrl+L` | Clear all entries |
| `Tab` | Apply selected autocomplete item, or insert 2 spaces |
| `Escape` | Hide autocomplete dropdown |

**Auto-grow logic:** on `oninput`, the textarea height is reset to `auto` then set to `Math.min(scrollHeight, 120)px`.

### 4.6 Collapse Bubble

**Element:** `<div id="pw-bubble">`

A draggable circular floating button that appears when the panel is collapsed via the `⊟` button.

**Appearance:**
- 50×50px circle
- Background: `linear-gradient(145deg, #1e2030, #2d2d40)` — dark blue-purple
- Border: 1.5px solid `#3a3a5a`
- Box shadow: `0 6px 24px rgba(0,0,0,.8)` + subtle blue glow ring
- Default position: `bottom: 90px; right: 14px`
- `z-index: 2147483646` (one below the panel)

**Icon (`#pw-bubble-icon`):**
An inline SVG terminal icon (32×32px):
- Dark background rectangle (`fill="#0d1117"`, `stroke="#569cd6"`, `stroke-width="1.6"`, `rx="3"`)
- Teal chevron `▶` (polyline `6,8.5 11,13 6,17.5`, `stroke="#4ec9b0"`)
- Teal underline (line `x1="13" x2="19" y1="17.5" y2="17.5"`, `stroke="#4ec9b0"`)

**Error badge (`#pw-bubble-badge`):**
- Absolute positioned `top: -3px; right: -3px`
- Red gradient `linear-gradient(135deg, #f44747, #c0392b)`
- Shows count of errors + assert failures
- Hidden (`display: none`) when error count is 0
- Shows `99+` when count exceeds 99

**Drag behavior:**
- Tracks `mousedown`/`touchstart` → `mousemove`/`touchmove` → `mouseup`/`touchend`
- Drag threshold: 4px (smaller movements = tap, not drag)
- After dragging, uses `left`/`top` absolute positioning (overrides initial `right`/`bottom`)
- Clamped to viewport with 4px margin on all sides
- **Tap (not drag):** calls `expandFromBubble()` — shows panel, hides bubble

**Hover states:**
- `:hover` → stronger shadow + `transform: scale(1.06)`
- `:active` → `transform: scale(0.94)`

---

## 5. Internal State Machine

All state is module-private (IIFE closure). No globals except `window.__pwConsole`.

```js
var entries      = [];         // all entries ever created (trimmed at MAX_ENTRIES=10000)
var filtered     = [];         // current view after filter+search
var filterLevel  = 'all';      // active filter chip: 'all'|'log'|'info'|'warn'|'error'|'debug'
var searchText   = '';         // current search string
var searchRegex  = false;      // whether search is regex mode (reserved, not yet toggled)
var searchCase   = false;      // case-sensitive search (reserved)
var timers_      = {};         // active console.time() timers: label → performance.now()
var counters_    = {};         // console.count() counters: label → count
var groupDepth_  = 0;          // current nesting level from console.group()
var entryId_     = 0;          // auto-increment entry ID
var objId_       = 0;          // auto-increment object store ID
var $_;                        // last evaluated result (DevTools $_ equivalent)
var $refs_       = [u,u,u,u,u]; // $0-$4 DOM element references
var history_     = [];         // command history array (newest first)
var histIdx_     = -1;         // current history navigation position (-1 = not navigating)
var savedInput_  = '';         // saved input before history navigation
var autoScroll_  = true;       // whether new entries auto-scroll
var isVisible_   = false;      // whether panel is currently shown
var pendingRender_ = false;    // whether a RAF/setTimeout is scheduled for batch rendering
var pendingEntries_ = [];      // entries waiting to be flushed to DOM

var objStore_    = {};         // live object store: id → object reference
var promiseStore_= {};         // promise state store: id → {state, value, el}
var promiseId_   = 0;

// DOM refs (null until buildUI() runs)
var panelEl_, logListEl_, logAreaEl_, inputEl_, acDropEl_, newMsgEl_;
var bubbleEl_, bubbleBadgeEl_;
var acItems_ = [], acIdx_ = -1;  // autocomplete state
```

---

## 6. Console Hook System

Hooks are installed by `hookAll()`, called once during `init()`.

**Original methods are saved first:**
```js
var _orig = {};
['log','info','warn','error','debug','trace','clear','table',
 'group','groupCollapsed','groupEnd','count','countReset',
 'assert','time','timeLog','timeEnd','dir','dirxml'].forEach(function(m) {
  _orig[m] = console[m] ? console[m].bind(console) : function(){};
});
```

**Each console method is then replaced** with a function that:
1. Calls `createEntry(type, args, extra)` to capture the call
2. Calls the original `_orig.method` with the original arguments (non-destructive)

**Special cases:**

| Method | Extra Behavior |
|--------|---------------|
| `console.clear()` | Clears `entries`, `filtered`, `pendingEntries` arrays; empties DOM; creates a system entry `"Console was cleared"` |
| `console.table(data, cols)` | Stores `cols` in `extra.cols` for the table renderer |
| `console.group()` | Increments `groupDepth_` |
| `console.groupCollapsed()` | Increments `groupDepth_`; sets `extra.collapsed = true` |
| `console.groupEnd()` | Decrements `groupDepth_` (minimum 0) |
| `console.count(label)` | Increments `counters_[label]`; creates entry `"label: N"` |
| `console.countReset(label)` | Resets `counters_[label]` to 0 |
| `console.assert(cond, ...msg)` | Only creates an entry when `cond` is falsy; prefixes with `"Assertion failed: "` |
| `console.time(label)` | Records `timers_[label] = performance.now()` |
| `console.timeLog(label)` | Creates entry `"label: Xms"` without stopping the timer |
| `console.timeEnd(label)` | Creates entry `"label: Xms - timer ended"` then deletes the timer |
| `console.trace()` | Captures `(new Error()).stack` and stores in `extra.stack`; renders stack frames below the message |

---

## 7. Entry Lifecycle

### Creation: `createEntry(type, args, extra)`

```
1. Increment entryId_ → assign to entry
2. Push to entries[]
3. If entries.length > MAX_ENTRIES (10000): splice from start to TRIM_TO (9000)
4. Check if matches current filter → push to filtered[] if yes
5. Push to pendingEntries_ for batch DOM append
6. Schedule flushPendingEntries() via setTimeout(fn, 16ms) if not already scheduled
7. Call updateBadges() (updates warn/error counts in toolbar + bubble)
8. Call AndroidConsole.log(type, quickPreview(args)) — bridge notification
```

**Entry object shape:**
```js
{
  id:    Number,   // auto-increment
  type:  String,   // 'log'|'info'|'warn'|'error'|'debug'|'trace'|'table'|'group'|
                   // 'groupCollapsed'|'groupEnd'|'count'|'time'|'assert'|
                   // 'input'|'result'|'system'|'dir'|'dirxml'
  args:  Array,    // original arguments (live object references retained)
  ts:    Number,   // Date.now() at creation
  depth: Number,   // groupDepth_ at time of creation (for indentation)
  extra: Object    // optional: { cols, stack, collapsed }
}
```

### Batch DOM Rendering: `flushPendingEntries()`

Called after `BATCH_MS = 16ms` delay. Processes `pendingEntries_`, builds DOM fragment, appends to `#pw-ll`. If `autoScroll_` is true, scrolls `#pw-la` to bottom. Otherwise shows the `#pw-nm` "↓ New messages" badge.

### Full Re-render: `renderAll()`

Called when filter or search changes. Clears `#pw-ll` innerHTML, rebuilds all entries in `filtered[]` using a `DocumentFragment` for efficiency.

### Filter Check: `matchesFilter(entry)`

```
1. If filterLevel !== 'all': check entry.type === filterLevel
   (special: 'error' filter also matches 'assert')
2. If searchText is empty: pass
3. Otherwise: build a text preview of all args, check against searchText
   - If searchRegex: compile and test as RegExp
   - If not: case-insensitive includes() check
```

---

## 8. Value Inspector (Object Tree)

The core of the inspector is `buildVal(v, depth)` — returns a DOM element for any JavaScript value.

### Type Detection: `getType(v)`

Checks in order:
`null` → `undefined` → `number` → `string` → `boolean` → `bigint` → `symbol` → `function` → `array` → `error` → `date` → `regexp` → `map` → `set` → `weakmap` → `weakset` → `promise` → `arraybuffer` → `dataview` → `blob` → `file` → `filelist` → `headers` → `formdata` → `response` → `request` → `mediastream` → `element` → `node` → TypedArrays → `object`

### Primitive Rendering (inline colored spans):

| Type | CSS Class | Color |
|------|-----------|-------|
| `null` | `.pw-null` | `#808080` italic |
| `undefined` | `.pw-undef` | `#808080` italic |
| `string` | `.pw-str` | `#ce9178` orange (with quotes when nested) |
| `number` | `.pw-num` | `#b5cea8` green |
| `bigint` | `.pw-num` | `#b5cea8` + `n` suffix |
| `boolean` | `.pw-bool` | `#569cd6` blue |
| `symbol` | `.pw-sym` | `#4ec9b0` teal |
| `function` | `.pw-func` | `#dcdcaa` yellow, `ƒ name()` |
| `regexp` | `.pw-regex` | `#d16969` red |
| `date` | `.pw-date` | `#4ec9b0` teal |

**String color swatch:** if a string looks like a CSS color value (`#hex`, `rgba(`, `hsla(`), a 10×10px colored square `.pw-swatch` is prepended inline.

**Long strings (>200 chars):** truncated with `…` and a title showing full length. Clicking expands to full text.

### Expandable Objects/Arrays (depth ≤ 4):

When `buildVal()` encounters an object, array, Map, Set, or function at depth < 4:
1. Stores the object in `objStore_` via `storeObj(v)` → returns an ID
2. Creates a `.pw-expandable` span with `▶` arrow + preview text
3. Attaches a click listener via `addExpand(el, oid, t, depth)`:
   - **Expand:** changes `▶` → `▼`, creates `.pw-children` div, calls `buildChildren(obj, type, container, depth+1)`
   - **Collapse:** removes `.pw-children` div, changes `▼` → `▶`

**Preview text format (`buildPreviewText`):**
- Array: `(N) [first, second, …]` (up to 6 items)
- Map: `Map(N) {}`
- Set: `Set(N) {}`
- Object: `ClassName {key: val, key2: val2, …}` (up to 4 keys)

**Children rendering (`buildChildren`):**

| Type | Behavior |
|------|----------|
| Array / TypedArray | Shows index: value pairs, up to 100; `… N more` if longer |
| Map | Shows key → value pairs, up to 100 |
| Set | Shows index: value pairs, up to 100 |
| Function | Shows `name`, `length`, and source code (up to 600 chars in `<pre>`) |
| Object | Shows own property keys up to 100; `… N more` if longer |
| All | Appends `[[Prototype]]: ClassName` row if prototype is not plain Object/Array/Function |

**Depth limit:** at depth ≥ 4, falls back to `quickPreview()` text instead of expandable element.

---

## 9. Error Renderer

`buildErrorEl(err)` creates a block for Error objects:
```
ErrorName: error message
    at functionName (file.js:line:col)
    at ...
cause: <value>      (if err.cause exists)
errors: <value>     (if AggregateError)
```

Stack frames parsed by `parseStack(stack)`:
- Supports V8 format: `at fn (file:line:col)`
- Supports anonymous: `at file:line:col`
- Supports Firefox/Safari: `fn@file:line:col`

---

## 10. Promise Inspector

`buildPromiseEl(p)` creates a live-updating element:
```
Promise {<pending>}
     ↓ (after resolution)
Promise {<fulfilled>: value}
     or
Promise {<rejected>: reason}
```

Uses `Promise.resolve(p).then(...)` — works with any thenable. Updates the DOM element in-place when the promise settles, without re-creating the entry.

---

## 11. DOM Node Inspector

`buildDomEl(node)` renders an expandable node:
```
▶ <div#id.class>
    ↓ (when expanded)
    attr1: "value"
    attr2: "value"
    3 child nodes
    [[text]]: "inner text…"
```

Clicking the node label toggles attributes + child count + text content.

---

## 12. Format Specifier Support

`applyFmt(args)` processes `console.log('%s item costs %d', name, price)` style calls.

Supported specifiers:

| Specifier | Behavior |
|-----------|----------|
| `%s` | Converts next arg to string |
| `%d`, `%i` | `parseInt()` of next arg |
| `%f` | `parseFloat()` of next arg |
| `%o`, `%O` | Full `buildVal()` inspector for next arg |
| `%c` | Applies CSS string to the following text chunk (up to next `%c`) |

Any remaining args after all specifiers are appended space-separated.

---

## 13. Table Renderer

`buildTable(data, cols)` renders `console.table()` output.

**Features:**
- Accepts arrays or objects
- Object entries are converted to `{(index): key, ...values}` rows
- Auto-detects all column names from all rows
- Optional `cols` parameter filters to specific columns
- Renders as `<table class="pw-tbl">` with `<thead>` and `<tbody>`
- **Sortable columns:** clicking any `<th>` sorts all rows by that column (toggle asc/desc), shows `▲`/`▼` indicator
- Numeric values sorted numerically; strings sorted with `localeCompare`
- Index column (`(index)`) styled gray with `.pw-idx`

---

## 14. JavaScript Evaluator

`doEval(code)` runs arbitrary JavaScript typed by the user.

### Execution Flow:

```
1. addHist(code) — save to history
2. histIdx_ = -1 — reset history navigation
3. createEntry('input', [code]) — show the input in the log (syntax highlighted)
4. Try expression mode: wrap as (async function(){ return (code) })()
5. If that throws a SyntaxError, retry as statement mode: (async function(){ code })()
6. On success: store result as $_ ; createEntry('result', [result])
7. On error: createEntry('error', [err])
```

**Why async:** allows `await` at the top level of typed expressions.

**Why expression-first:** `1 + 2` needs `return` to produce a result value; pure statements like `let x = 5` would fail with `return` so the fallback removes it.

**`$_` variable:** always set to the last returned value (via `Object.defineProperty` in `injectHelpers()`).

---

## 15. Input History

`loadHist()` — loads from `localStorage['__pw_console_hist__']` at init.

`addHist(code)` — on each eval:
1. If code is already in history, remove it (dedup)
2. Unshift to beginning (most recent first)
3. Trim to `MAX_HISTORY = 500`
4. Persist to `localStorage`

**Navigation:**
- `Arrow Up` in textarea → `navHist(1)` → goes to older commands
- `Arrow Down` in textarea → `navHist(-1)` → goes to newer commands
- Before navigating: saves current input to `savedInput_`
- Returning to `histIdx_ = -1` restores `savedInput_`

---

## 16. Autocomplete Engine

`getCompletions(input)` runs on every keystroke in the textarea.

### Algorithm:

```
1. Find last `.` in the input string
2. If found: base = everything before dot, prefix = everything after
3. If not found: base = null, prefix = entire input
4. Eval base expression to get the object to inspect (or window if no base)
5. Walk prototype chain up to 4 levels deep
6. Collect all property names starting with prefix via Object.getOwnPropertyNames()
7. Sort alphabetically, return top 40 results with {k: name, t: typeof value}
```

### Dropdown rendering:

Each completion is a `.pw-aci` div. Functions get `.pw-acf` class which appends `()` via CSS `::after`.

**Selection:**
- Mouse click: `applyAC(val)` replaces the text after the last `.` with the selected completion
- `Tab` key: applies selected item (or adds 2 spaces if nothing selected)
- `Arrow Up/Down` while dropdown is open: navigate items (highlighted with `.sel` class)
- `Escape`: hides dropdown

---

## 17. Syntax Highlighter

`highlight(code)` produces HTML string with colored spans for input display.

Processes character-by-character with a state machine:

| Token Type | CSS Class | Color | Detection |
|------------|-----------|-------|-----------|
| Keywords | `.ph-kw` | `#569cd6` blue | `async`, `await`, `break`, `case`, `catch`, `class`, `const`, `continue`, `debugger`, `default`, `delete`, `do`, `else`, `export`, `extends`, `finally`, `for`, `from`, `function`, `if`, `import`, `in`, `instanceof`, `let`, `new`, `of`, `return`, `static`, `super`, `switch`, `this`, `throw`, `try`, `typeof`, `var`, `void`, `while`, `with`, `yield` |
| Builtins | `.ph-bi` | `#4ec9b0` teal | `true`, `false`, `null`, `undefined`, `NaN`, `Infinity`, `console`, `window`, `document`, `navigator`, `Math`, `JSON`, `Promise`, `Array`, `Object`, `String`, `Number`, `Boolean`, `Date`, `RegExp`, `Error`, `Map`, `Set`, `Symbol`, `Proxy`, `Reflect`, `fetch`, `performance`, `localStorage`, `sessionStorage`, `indexedDB`, `crypto` |
| Strings | `.ph-s` | `#ce9178` | `"..."`, `'...'`, `` `...` `` (with escape handling) |
| Numbers | `.ph-n` | `#b5cea8` | Digits + hex/octal/binary literals |
| Line comments | `.ph-c` | `#6a9955` green | `// ...` |
| Block comments | `.ph-c` | `#6a9955` green | `/* ... */` |

All output is HTML-escaped via `esc()` before wrapping in spans.

---

## 18. Search & Filter System

**Two independent axes:**

| Axis | State Variable | UI Element |
|------|---------------|------------|
| Type filter | `filterLevel` | Filter chips (All/Log/Info/Warn/Errors/Debug) |
| Text search | `searchText` | `#pw-srch` input |

**`refilterAll()`** rebuilds `filtered[]` from scratch: iterates all `entries[]` and keeps entries that pass `matchesFilter()`.

**`refilter1(entry)`** checks a single new entry and pushes to `filtered[]` if it matches — called during `createEntry()` to avoid rebuilding the entire array for every new log line.

---

## 19. Copy System

### `copyText(text)`
First tries `navigator.clipboard.writeText()`. Falls back to creating a hidden `<textarea>`, selecting it, and calling `document.execCommand('copy')`.

### `getEntryText(entry)` → plain text representation

Format: `[HH:MM:SS.mmm] [TYPE] message`

Special formats:
- `input` entries: `> code`
- `result` entries: `<- value` (JSON.stringify for objects)
- `table` entries: `[TIMESTAMP] [TABLE] (table)\n<JSON>`
- Errors: includes stack trace
- Trace entries: includes stack frames

### Copy All (`copyAllFiltered()`)
Joins `filtered.map(getEntryText)` with newlines and copies the result.

### Per-entry copy (`.pw-e-cp` button)
Copies `getEntryText(entry)` for just that one entry.

### Paste+Run button (`#pw-paste-run`)
```js
navigator.clipboard.readText()
  .then(text => {
    doEval(text.trim());
    inputEl_.value = '';
  })
  .catch(() => inputEl_.focus()); // fallback: focus for manual paste
```

---

## 20. Resize Handle

**Element:** `<div id="pw-rzh">` — 4px tall bar at the very top of the panel.

`setupResize(handle, panel)` attaches:
- `mousedown` / `touchstart`: records start Y position + current panel height
- `mousemove` / `touchmove`: `panel.style.height = clamp(150, 92vh, startHeight - (y - startY)) + 'px'`
- Dragging **up** makes the panel taller; dragging **down** makes it shorter

---

## 21. Error Capture (Global Errors)

`setupErrors()` is called during `init()`.

**`window.onerror` hook:**
```js
g.onerror = function(msg, src, line, col, err) {
  if (err) createEntry('error', [err]);           // Error object → full inspector
  else createEntry('error', ['msg @ src:line:col']); // string fallback
  return prev ? prev.apply(this, arguments) : false;
};
```

**`unhandledrejection` event:**
```js
g.addEventListener('unhandledrejection', function(ev) {
  var r = ev.reason;
  createEntry('error', [r instanceof Error ? r : 'Unhandled rejection: ' + quickPreview(r)]);
});
```

---

## 22. DevTools Helper Globals

`injectHelpers()` adds these to `window`:

| Global | Type | Behavior |
|--------|------|----------|
| `$_` | Property | Last evaluated result (getter on `window`) |
| `$0`–`$4` | Property | DOM element references (array `$refs_`) |
| `$` | Function | `(sel, ctx) => (ctx||document).querySelector(sel)` |
| `$$` | Function | `(sel, ctx) => Array.from((ctx||document).querySelectorAll(sel))` |
| `copy` | Function | Copy any value to clipboard (JSON.stringify for objects) |
| `keys` | Function | `Object.keys(o)` |
| `values` | Function | `Object.values(o)` |
| `dir` | Function | `console.dir(o)` |
| `clear` | Function | `console.clear()` |
| `inspect` | Function | `createEntry('log', [o]); show()` |
| `monitor` | Function | Returns a wrapper that logs when the function is called |
| `unmonitor` | Function | No-op (placeholder) |
| `getEventListeners` | Function | Returns `{}` (best-effort; not accessible in WebView) |

---

## 23. Public API (`window.__pwConsole`)

After `init()` runs, this object is set on `window`:

```js
g.__pwConsole = {
  show:       function(),          // Show the panel (exits bubble if visible)
  hide:       function(),          // Hide the panel (calls AndroidConsole.onHide)
  toggle:     function(),          // show() if hidden, hide() if visible
  collapse:   collapseToMini,      // Collapse to floating bubble
  expand:     expandFromBubble,    // Expand from bubble back to full panel
  eval:       doEval,              // Programmatically evaluate code
  getEntries: function() entries,  // Get all entry objects
  getFiltered:function() filtered, // Get currently filtered entries
  copyAll:    copyAllFiltered,     // Copy all visible entries to clipboard
  addEntry:   function(type, args) // Programmatically add an entry
};
```

**`hide()` full flow:**
```js
function hide() {
  if(panelEl_) panelEl_.classList.add('ph');   // display:none via CSS class
  isVisible_ = false;
  try {
    if(g.AndroidConsole && g.AndroidConsole.onHide)
      g.AndroidConsole.onHide();               // Notify Android to close console mode
  } catch(_) {}
}
```

---

## 24. Complete CSS Reference

All CSS is injected as a single `<style id="pw-css">` element in `document.head`. The styles array is joined with no separator to produce a single CSS string.

### Panel & Layout

```css
#pw-con {
  position: fixed; bottom: 0; left: 0; right: 0;
  height: 55vh; min-height: 180px; max-height: 92vh;
  z-index: 2147483647;
  display: flex; flex-direction: column;
  background: #1e1e1e;
  border-top: 1px solid #3c3c3c;
  box-shadow: 0 -4px 24px rgba(0,0,0,.6);
  font-family: 'Menlo','Monaco','Consolas','Courier New',monospace;
  font-size: 12px; color: #d4d4d4;
}
#pw-con.ph { display: none; }

#pw-rzh {
  height: 4px; background: #3c3c3c; cursor: ns-resize;
  flex-shrink: 0; touch-action: none;
}
#pw-rzh:hover, #pw-rzh:active { background: #569cd6; }
```

### Action Bar

```css
#pw-act {
  display: flex; align-items: center;
  background: #16161e; border-bottom: 1px solid #2a2a3a;
  height: 34px; flex-shrink: 0; padding: 0 8px; gap: 2px;
}
#pw-act-label {
  flex: 1; color: #569cd6; font-size: 10px; font-weight: 700;
  letter-spacing: .8px; text-transform: uppercase;
}
.pw-ab {
  background: none; border: none; cursor: pointer; padding: 5px 8px;
  border-radius: 5px; color: #6e7a8a; font-size: 15px; line-height: 1;
  font-family: inherit; transition: all .15s;
  display: flex; align-items: center; gap: 4px; white-space: nowrap;
}
.pw-ab:hover          { background: rgba(255,255,255,.08); }
.pw-ab-copy:hover     { color: #4ec9b0; background: rgba(78,201,176,.12); }
.pw-ab-copy.flash     { color: #4ec9b0; background: rgba(78,201,176,.18); }
.pw-ab-clr:hover      { color: #f44747; background: rgba(244,71,71,.12); }
.pw-ab-clr.flash      { color: #4ec9b0; background: rgba(78,201,176,.12); }
.pw-ab-back:hover     { color: #f44747; background: rgba(244,71,71,.12); }
.pw-ab-coll:hover     { color: #dca700; background: rgba(220,167,0,.12); }
.pw-ab-lbl            { font-size: 10px; font-weight: 600; letter-spacing: .3px; }
```

### Filter Toolbar

```css
#pw-tb {
  display: flex; align-items: center;
  background: #2d2d30; border-bottom: 1px solid #3c3c3c;
  height: 28px; flex-shrink: 0; padding: 0 4px; gap: 1px;
}
#pw-tb button {
  background: none; border: none; color: #858585;
  cursor: pointer; padding: 2px 7px; border-radius: 2px;
  font-size: 11px; white-space: nowrap;
}
#pw-tb button:hover   { background: rgba(255,255,255,.07); color: #d4d4d4; }
#pw-tb button.on      { color: #d4d4d4; border-bottom: 2px solid #569cd6; }
#pw-tb button.on.w    { border-color: #dca700; color: #dca700; }
#pw-tb button.on.e    { border-color: #f44747; color: #f44747; }
.pw-bdg               { font-size: 10px; padding: 1px 5px; border-radius: 8px; margin-left: 1px; }
#pw-bdg-w             { background: #3d2d00; color: #dca700; }
#pw-bdg-e             { background: #4a1515; color: #f44747; }
#pw-srch {
  background: #1e1e1e; border: 1px solid #3c3c3c; color: #d4d4d4;
  padding: 1px 6px; border-radius: 2px; font-size: 11px; width: 140px;
  margin-left: auto;
}
#pw-srch:focus        { outline: none; border-color: #569cd6; }
#pw-btn-cl            { color: #f44747 !important; margin-left: 3px; }
```

### Log Area

```css
#pw-la  { flex: 1; overflow-y: auto; overflow-x: hidden; position: relative; }
#pw-ll  { display: flex; flex-direction: column; }

.pw-e {
  display: flex; align-items: flex-start;
  padding: 2px 8px 2px 6px;
  border-bottom: 1px solid rgba(255,255,255,.035);
  min-height: 20px;
}
.pw-e:hover    { background: rgba(255,255,255,.04); }
.pw-e.ew       { background: rgba(255,204,0,.07); border-left: 2px solid #dca700; }
.pw-e.ee, .pw-e.ea { background: rgba(255,0,0,.07); border-left: 2px solid #f44747; }
.pw-e.ei       { border-left: 2px solid #569cd6; }
.pw-e.ed       { opacity: .65; }
.pw-e.einput   { border-left: 2px solid #569cd6; background: rgba(86,156,214,.06); }
.pw-e.eresult  { border-left: 2px solid #4ec9b0; background: rgba(78,201,176,.05); }
.pw-e.esystem  { color: #858585; font-style: italic; }
.pw-e.etrace   { border-left: 2px solid #c678dd; }
.pw-e.etime, .pw-e.ecount { color: #858585; }
.pw-e.egroup, .pw-e.egroupCollapsed { font-weight: 600; }

.pw-ico { flex-shrink: 0; width: 14px; font-size: 10px; margin-top: 2px; color: #858585; }
.pw-ts  { flex-shrink: 0; color: #858585; font-size: 10px; margin-top: 3px; padding: 0 5px 0 3px; }
.pw-ct  { flex: 1; word-break: break-word; white-space: pre-wrap; line-height: 1.45; min-width: 0; }

#pw-nm {
  position: absolute; bottom: 8px; right: 12px;
  background: #569cd6; color: #fff; padding: 3px 12px;
  border-radius: 10px; cursor: pointer; font-size: 11px; display: none;
  box-shadow: 0 2px 8px rgba(0,0,0,.4);
}
```

### Object Inspector Tree

```css
.pw-expandable   { cursor: pointer; display: inline-flex; align-items: baseline; gap: 2px; }
.pw-expandable:hover > .pw-arrow { color: #d4d4d4; }
.pw-arrow        { color: #858585; font-size: 9px; user-select: none; width: 8px; }
.pw-children     { margin-left: 14px; border-left: 1px solid #3c3c3c; padding-left: 2px; }
.pw-row          { display: flex; align-items: baseline; flex-wrap: wrap; gap: 2px; padding: 1px 2px; }
.pw-row:hover    { background: rgba(255,255,255,.04); }
.pw-key          { color: #9cdcfe; }   /* property names: light blue */
.pw-more         { color: #858585; font-style: italic; padding-left: 6px; }
.pw-muted        { color: #858585; }
.pw-src { font-size: 11px; color: #858585; white-space: pre-wrap; max-height: 180px; overflow: auto; }
.pw-preview      { color: #d4d4d4; }

/* Type colors */
.pw-str          { color: #ce9178; }   /* strings: orange */
.pw-num          { color: #b5cea8; }   /* numbers: green */
.pw-bool         { color: #569cd6; }   /* booleans: blue */
.pw-null, .pw-undef { color: #808080; font-style: italic; }
.pw-sym          { color: #4ec9b0; }   /* symbols: teal */
.pw-func         { color: #dcdcaa; }   /* functions: yellow */
.pw-regex        { color: #d16969; }   /* regex: red */
.pw-date         { color: #4ec9b0; }   /* dates: teal */
.pw-type         { color: #4ec9b0; }   /* typed values: teal */
.pw-promise      { color: #4ec9b0; }
.pw-p-pending    { font-style: italic; color: #858585; }
.pw-p-ok         { font-style: italic; color: #4ec9b0; }
.pw-p-err        { font-style: italic; color: #f44747; }
.pw-dom-tag      { color: #4ec9b0; }
.pw-err-msg      { color: #f44747; }
.pw-err-inline   { color: #f44747; }
.pw-stack, .pw-frame { color: #858585; font-size: 11px; }
.pw-frame        { padding-left: 10px; }
.pw-swatch {
  display: inline-block; width: 10px; height: 10px; border-radius: 2px;
  border: 1px solid rgba(255,255,255,.2); margin-right: 3px; vertical-align: middle;
}
```

### Table

```css
.pw-tbl-wrap   { overflow-x: auto; max-width: 100%; }
.pw-tbl        { border-collapse: collapse; font-size: 11px; }
.pw-tbl th     { background: #2d2d30; color: #d4d4d4; padding: 3px 8px; border: 1px solid #3c3c3c; cursor: pointer; }
.pw-tbl th:hover { background: #3c3f42; }
.pw-tbl td     { padding: 2px 8px; border: 1px solid #3c3c3c; color: #d4d4d4; }
.pw-tbl tr:nth-child(even) td { background: rgba(255,255,255,.02); }
.pw-idx        { color: #858585; background: #252526; }
```

### Input Bar

```css
#pw-ib  { display: flex; align-items: stretch; background: #252526; border-top: 1px solid #3c3c3c; flex-shrink: 0; }
#pw-prt { color: #569cd6; padding: 5px 6px; flex-shrink: 0; font-size: 14px; user-select: none; }
#pw-inp {
  flex: 1; background: transparent; border: none; color: #d4d4d4;
  font-family: 'Menlo','Monaco','Consolas','Courier New',monospace; font-size: 12px;
  padding: 5px 4px; resize: none; outline: none;
  min-height: 28px; max-height: 120px; line-height: 1.4;
  overflow-y: auto; caret-color: #fff;
}
#pw-paste-run {
  background: none; border: none; cursor: pointer; padding: 0 9px;
  color: #6e7a8a; display: flex; align-items: center; justify-content: center;
  border-left: 1px solid #3c3c3c; flex-shrink: 0; align-self: stretch;
  transition: color .15s, background .15s;
}
#pw-paste-run:hover  { color: #4ec9b0; background: rgba(78,201,176,.1); }
#pw-paste-run:active { background: rgba(78,201,176,.2); }
```

### Autocomplete Dropdown

```css
#pw-ac {
  position: absolute; bottom: 100%; left: 0;
  background: #2d2d30; border: 1px solid #3c3c3c;
  max-height: 160px; overflow-y: auto; z-index: 100;
  min-width: 200px; box-shadow: 0 -4px 12px rgba(0,0,0,.5);
}
.pw-aci              { padding: 3px 10px; cursor: pointer; color: #d4d4d4; font-size: 12px; }
.pw-aci:hover, .pw-aci.sel { background: #264f78; }
.pw-acf::after       { content: "()"; color: #858585; font-size: 10px; margin-left: 2px; }
```

### Per-Entry Copy Button

```css
.pw-e-cp {
  flex-shrink: 0; background: none; border: none; cursor: pointer;
  width: 20px; height: 20px; border-radius: 3px; color: transparent; font-size: 12px;
  display: flex; align-items: center; justify-content: center;
  transition: background .12s, color .12s; margin-left: 2px;
}
.pw-e:hover .pw-e-cp         { color: #555e6b; }
.pw-e-cp:hover               { background: rgba(78,201,176,.15) !important; color: #4ec9b0 !important; }
.pw-e-cp.pw-copied           { color: #4ec9b0 !important; background: rgba(78,201,176,.18) !important; }
```

### Collapse Bubble

```css
#pw-bubble {
  position: fixed; bottom: 90px; right: 14px; z-index: 2147483646;
  width: 50px; height: 50px; border-radius: 50%;
  background: linear-gradient(145deg, #1e2030, #2d2d40);
  border: 1.5px solid #3a3a5a;
  box-shadow: 0 6px 24px rgba(0,0,0,.8), 0 0 0 1px rgba(86,156,214,.15);
  display: none; align-items: center; justify-content: center;
  cursor: pointer; user-select: none; touch-action: none;
  transition: box-shadow .2s, transform .1s;
}
#pw-bubble:hover  { box-shadow: 0 8px 28px rgba(0,0,0,.9), 0 0 0 2px rgba(86,156,214,.4); transform: scale(1.06); }
#pw-bubble:active { transform: scale(.94); }
#pw-bubble-icon   { display: flex; align-items: center; justify-content: center; pointer-events: none; width: 32px; height: 32px; }
#pw-bubble-badge  {
  position: absolute; top: -3px; right: -3px;
  background: linear-gradient(135deg, #f44747, #c0392b); color: #fff;
  font-size: 9px; font-weight: 700; min-width: 16px; height: 16px;
  border-radius: 8px; display: none; align-items: center; justify-content: center;
  padding: 0 3px; box-shadow: 0 2px 6px rgba(0,0,0,.5);
}
```

### Syntax Highlighter

```css
.ph-kw { color: #569cd6; }   /* keywords */
.ph-s  { color: #ce9178; }   /* strings */
.ph-n  { color: #b5cea8; }   /* numbers */
.ph-c  { color: #6a9955; }   /* comments */
.ph-bi { color: #4ec9b0; }   /* builtins */
```

### Scrollbar Customization

```css
#pw-la::-webkit-scrollbar       { width: 6px; }
#pw-la::-webkit-scrollbar-track { background: #1e1e1e; }
#pw-la::-webkit-scrollbar-thumb { background: #3c3c3c; border-radius: 3px; }
#pw-inp::-webkit-scrollbar       { width: 4px; }
#pw-inp::-webkit-scrollbar-thumb { background: #3c3c3c; }
```

---

## 25. Constants Reference

| Constant | Value | Purpose |
|----------|-------|---------|
| `MAX_ENTRIES` | `10000` | Maximum entries before trimming |
| `TRIM_TO` | `9000` | Trim target when MAX_ENTRIES is exceeded |
| `MAX_HISTORY` | `500` | Maximum command history entries |
| `HISTORY_KEY` | `'__pw_console_hist__'` | localStorage key for history |
| `BATCH_MS` | `16` | ms delay for batch DOM rendering (~1 frame at 60fps) |

---

## 26. Integrating Into Any WebView App

### Step 1: Add the script as an asset

Copy `pw_console.js` into your Android project at:
```
app/src/main/assets/pw_console.js
```

### Step 2: Read and inject the script on every page load

In your `WebViewClient.onPageFinished()`:

```kotlin
override fun onPageFinished(view: WebView, url: String) {
    super.onPageFinished(view, url)
    injectConsoleHooks(view)
}

private fun injectConsoleHooks(view: WebView) {
    val js = try {
        assets.open("pw_console.js").bufferedReader().use { it.readText() }
    } catch (e: Exception) { null }

    if (js != null) {
        view.evaluateJavascript(js, null)
    }
}
```

### Step 3: Register the JavaScript bridge

In your `setupWebView()` or `onCreate()`, after creating the WebView:

```kotlin
// Required
webView.addJavascriptInterface(JsConsoleInterface(), "AndroidConsole")

// Enable JavaScript (required)
webView.settings.javaScriptEnabled = true
```

### Step 4: Implement the JsConsoleInterface

```kotlin
inner class JsConsoleInterface {

    // Called for every console.* method call
    @android.webkit.JavascriptInterface
    fun log(type: String, message: String) {
        // type: "log"|"info"|"warn"|"error"|"debug"|"trace"|"table"|etc.
        // message: string preview of the arguments
        runOnUiThread {
            // Update your badge / counter UI here
        }
    }

    // Called with running totals for badge display
    @android.webkit.JavascriptInterface
    fun updateBadge(total: Int, errors: Int, warns: Int) {
        runOnUiThread {
            // Update your error/warn badge UI here
        }
    }

    // Called when the user taps ✕ in the overlay
    // Use this to close any native "console mode" state
    @android.webkit.JavascriptInterface
    fun onHide() {
        runOnUiThread {
            // Close your native console mode UI here
        }
    }
}
```

### Step 5: Show / Hide the console from native code

```kotlin
// Show the console overlay
webView.evaluateJavascript("window.__pwConsole && window.__pwConsole.show()", null)

// Hide the console overlay
webView.evaluateJavascript("window.__pwConsole && window.__pwConsole.hide()", null)

// Toggle
webView.evaluateJavascript("window.__pwConsole && window.__pwConsole.toggle()", null)
```

### Step 6: Required WebView settings

```kotlin
webView.settings.apply {
    javaScriptEnabled = true
    domStorageEnabled = true    // required for localStorage (command history)
    // These are recommended but not strictly required:
    allowFileAccess = true
    allowContentAccess = true
}
```

### Step 7 (Optional): Trigger from a hardware key combo

```kotlin
override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
    // Example: Vol Up + Vol Down within 500ms opens the console
    if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) volUpMs = System.currentTimeMillis()
    if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
        if (System.currentTimeMillis() - volUpMs < 500) {
            webView.evaluateJavascript("window.__pwConsole && window.__pwConsole.toggle()", null)
            return true
        }
    }
    return super.onKeyDown(keyCode, event)
}
```

### What the script does NOT need

- No internet connection
- No external CDN or library
- No native Android UI components (the entire UI is inside the WebPage)
- No special permissions beyond those already granted to the WebView

### Clipboard Paste+Run note

`navigator.clipboard.readText()` requires the `HTTPS` origin or `localhost` in most browsers. On Android WebView with `http://` pages, it may be blocked. The paste button gracefully falls back to just focusing the input for manual paste.

---

*Documentation generated from `pw_console.js` v2.0 + `MainActivity.kt` integration — PW Live Android App*

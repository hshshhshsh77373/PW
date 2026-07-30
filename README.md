# PW Live – Android App

A full-featured Android WebView app wrapping [pw.live](https://www.pw.live/) — Bharat's trusted educational platform.

## Features

- 📱 **Full screen** – no status bar, edge-to-edge display
- ⬇️ **Downloads** – PDFs, videos, notes — all download to your phone
- ⬆️ **File uploads** – pick from gallery or take a photo
- 🔗 **External links** – open in your default browser
- 📹 **Camera & microphone** – for live classes and video
- 📍 **Location** – for region-based content
- 🔔 **Notifications** – push notification support
- 🎥 **Fullscreen video** – YouTube/video player goes fullscreen
- 🔄 **Pull to refresh** – swipe down to reload

## Getting the APK

Go to the [Releases](../../releases) page and download the latest APK.

### Installing on your phone
1. Download the `.apk` file
2. Go to **Settings → Security** → enable **Install from unknown sources**
3. Open the APK file → tap **Install**

## Building yourself

The APK is automatically built by GitHub Actions on every push.

To trigger a build manually: **Actions → Build & Release APK → Run workflow**

## Permissions required

| Permission | Why |
|---|---|
| Internet | Load pw.live |
| Camera | Photo uploads, live class camera |
| Microphone | Live classes, audio recording |
| Storage | Download PDFs/videos, file uploads |
| Location | Region-based content |
| Notifications | Class reminders, alerts |

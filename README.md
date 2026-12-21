<p align="center">
  <img src="docs/banner.png" alt="Hinter — Live apps behind your screen" width="100%" />
</p>

<p align="center">
  <a href="https://github.com/Grumb13/Hinter/releases"><img src="https://img.shields.io/github/v/release/Grumb13/Hinter?color=2CECA3&label=Release&style=flat-square" alt="Latest Release" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL--3.0--only-2CECA3?style=flat-square" alt="GPL-3.0-only License" /></a>
  <img src="https://img.shields.io/badge/Android-10%2B-3DDC84?style=flat-square" alt="Android 10+" />
  <a href="https://shizuku.rikka.app/"><img src="https://img.shields.io/badge/Requires-Shizuku-5C6BC0?style=flat-square" alt="Requires Shizuku" /></a>
</p>

# Hinter

**Live floating apps & games running behind your screen on Android.**

Hinter lets you tuck full Android apps and games into a sleek edge sidebar powered by private virtual displays. Keep apps alive in the background — even with the phone screen off — swipe them open with fluid **Liquid Drop** and **Iris Reveal** animations, or hand them straight back to full screen without restarting.

---

## Features

- **Edge Sidebar & Floating Panels** — Swipe inward from your chosen screen edge to open running apps or launch new ones without leaving what you are doing. Hold and drag to reposition the handle.
- **Liquid Drop & Iris Reveal Animations** — Fluid droplet morphing directly from/into the sidebar icon, with circular iris transitions when switching between open apps.
- **Anti-Sleep Mode** — Keep individual apps or games alive on their own virtual display even when your phone screen turns off, without keeping your main screen awake. On phones that keep the bubble's displays on the phone screen's own power (Samsung One UI on Android 17), the app's anti-sleep display is created through Android's VirtualDevice API instead, which gives it power of its own; this sets up a one-time "app streaming" companion association for the Shizuku shell. Only if that is refused is the moon greyed out.
- **Performance Settings (Android 13+)** — Frame-rate limits through Android Game Mode, for apps that declare themselves as games. Each one is a switch with a value: hidden games (on at 30 by default; 60 / 45 / 30 / 15), games kept running with the screen off (on at 30 by default; 60 / 45 / 30 / 15), and the game you watch when the phone is hot (off by default; 60 / 45 / 30). Every app can override them from its own menu in the bubble. Full screen never has a limit, and full speed returns the instant a limit no longer applies. A separate **Resolution in the bubble** switch (off by default = 100 %; 80 / 75 %) lets games draw fewer pixels in the panel; it needs no Game Mode, full screen always runs at 100 %, apps that would restart when moved to full screen keep 100 %, and each app can pick its own value in its menu (used the next time it is added).
- **Clean Non-Game Windows** — Optionally hides Android's secondary-display taskbar and extra status bar in regular apps while preserving full 60+ fps pacing for games.
- **Instant Full-Screen Handoff** — Move a running app seamlessly between Hinter and your main screen (foreground or background) without losing state.
- **Deep Visual Customization** — Graphite, AMOLED Black, Light, and Material You themes; independent frame, sidebar, accent, bottom bar, and status colors; corner radius, handle geometry, transparency, and live preview.
- **Built-in Diagnostics & Quick Settings Tile** — Live FPS rings, an "In the bubble now" list on the Status screen (each app's current frame rate and any frame-rate limit, refreshed with the rings' existing 10 s check while the screen is open), stall detection with self-healing display recovery, a hitch watch that logs why the panel paused (on by default, only while the panel is open), searchable/exportable logs, and a Quick Settings toggle.
- **Zero Telemetry, Zero Network Permission** — 100% local on-device. Hinter does not request `INTERNET` permission.
- **Private Logs by Default** — Hinter never logs what you type, and by default not where you tap. Tap positions are logged only while the troubleshooting switch "Log tap positions" is on (it turns itself off when the bubble stops), and an export leaves them out unless that switch is still on; the export's header says which. An exported log does name the apps you used in the bubble.

---

## Requirements

- **Android 10 (API 29) or higher** *(tested up to Android 17 / SDK 37)*
- **[Shizuku](https://shizuku.rikka.app/)** running (via Wireless Debugging or root)
- **"Draw over other apps"** overlay permission

> **Why Shizuku?** Creating trusted touch-enabled virtual displays, moving live tasks across displays, injecting touch input, and holding per-display wake locks require Android `shell` (ADB) or `root` privileges.

### What's new in 1.8.0

- The panel can follow an app's orientation requests. Choose **Fit to panel** or **Rotate within panel** for landscape video. Manual orientation choices still take priority. Protected video may remain black on a virtual display.
- Improved app switching, full-screen transitions and recovery after a Shizuku disconnect. Hinter also rechecks frame-rate limits for hidden games and handles temporary Anti-Sleep failures more reliably.
- On Android 13 and later, Hinter asks for notification permission through Android. Copying a log line now follows the same tap-position privacy setting as exporting logs.

### What's new in 1.7.1

If a tap fails or a panel stutters, export the log soon afterwards and include the approximate time in your report. Touch failures now show the action and separate queue and dispatch times without adding tap coordinates. Frame reports distinguish callback timing from frame timestamps, and FPS checks separate the requested limit from what the reader received. Each service start marks the app version.

### What's new in 1.7.0

Open the app menu to see which settings follow **Global** defaults and which are **Custom**. Expand a row to change it. Games can use a separate limit while another game is in the panel (15 fps by default). Panel power options include 60 Hz and steady performance on supported devices. Hidden apps can be muted independently. Hinter removes its limits when you move a game to full screen.

For troubleshooting, the device report and exported log include display and compatibility information. Reader rates describe frames received by the virtual display, not the game's internal rendering rate.

### Tested on

| Phone | Android | Notes |
|---|---|---|
| Google Pixel 11 Pro XL | 17 | Main test phone, including 1.7.0 beta 8. |
| Samsung Galaxy S25 Ultra (One UI) | 17 | Earlier versions tested. Samsung's game service can override frame-rate limits. One UI 9 testing for 1.8.0 is pending. |
| Android Emulator (Pixel profile) | 17 | Used for every release: gesture and 3-button navigation, several screen sizes. |

Other phones may work but are untested. Phone makers stop background apps in their own ways; the Status screen shows tips for Samsung, Xiaomi and OPPO/OnePlus/realme phones. If Hinter misbehaves on your phone, open a **[Device report](https://github.com/Grumb13/Hinter/issues/new?template=device_report.yml)** and attach the exported log (Logs → Export): its first lines and the `[Device]` line say what your phone offers Hinter.

---

## Installation

1. Install and start **[Shizuku](https://shizuku.rikka.app/)**.
2. Download the latest `Hinter-v*.apk` from **[GitHub Releases](https://github.com/Grumb13/Hinter/releases)**. Each release also lists a `.sha256` checksum.
3. Open **Hinter** and allow it in Shizuku. The bubble then switches on by itself (Hinter grants its own overlay permission through Shizuku); the round power button on the Status screen turns it off and on.
4. Swipe inward from the edge handle to add your first app.

*Tip: You can track automatic updates from GitHub Releases using **[Obtainium](https://github.com/ImranR98/Obtainium)** or **ShizuStore**.*

---

## Building from Source

Requires **JDK 21** and the **Android SDK** (`compileSdk = 37`).

```bash
# Run all unit tests
./gradlew testDebugUnitTest

# Build debug APK (installs side-by-side as "Hinter Debug", package dev.grumb13.hinter.debug)
./gradlew assembleDebug

# Build signed release APK (package dev.grumb13.hinter)
HINTER_RELEASE_KEYSTORE=/path/to/hinter-release.jks \
HINTER_RELEASE_STORE_PASSWORD=... \
HINTER_RELEASE_KEY_ALIAS=... \
HINTER_RELEASE_KEY_PASSWORD=... \
./gradlew assembleRelease
```

To build a release APK locally signed with the debug key for testing:

```bash
./gradlew assembleRelease -PsignReleaseWithDebug=true
```

---

## License & Attribution

Hinter is free and open-source software licensed under the **GNU General Public License v3.0 only (GPL-3.0-only)**. See [LICENSE](LICENSE) and [NOTICE](NOTICE).

Originally derived from [Extendroid](https://github.com/legendsayantan/Extendroid) by Sayantan Paul (`legendsayantan`), licensed under GPL-3.0, and extensively redesigned and rewritten into a standalone floating-sidebar application. Portions Copyright (C) 2025-2026 Sayantan Paul.

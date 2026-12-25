<p align="center">
  <img src="docs/banner.png" alt="Elsewhere — Live apps behind your screen" width="100%" />
</p>

<p align="center">
  <a href="https://github.com/Grumb13/Elsewhere/releases"><img src="https://img.shields.io/github/v/release/Grumb13/Elsewhere?color=2CECA3&label=Release&style=flat-square" alt="Latest Release" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL--3.0--only-2CECA3?style=flat-square" alt="GPL-3.0-only License" /></a>
  <img src="https://img.shields.io/badge/Android-10%2B-3DDC84?style=flat-square" alt="Android 10+" />
  <a href="https://shizuku.rikka.app/"><img src="https://img.shields.io/badge/Requires-Shizuku-5C6BC0?style=flat-square" alt="Requires Shizuku" /></a>
</p>

# Elsewhere

Elsewhere lets you tuck an Android app or game into a floating panel and keep using your phone. If a battle is playing out on its own, hide the game, reply to a message, then swipe in from the edge to see how it's going. You can also keep a game running with the screen off.

**[Download the APK](https://github.com/Grumb13/Elsewhere/releases/latest)** · [Getting started](#getting-started) · [What's new](CHANGELOG.md) · [Send feedback](#a-note-from-me)

You'll need **Android 10 or later** and **[Shizuku](https://shizuku.rikka.app/)**. You don't need root.

> **Which phones have I tested?** So far, I've only tested Elsewhere on phones running **Android 17**. I use a **Google Pixel 11 Pro XL** for most of my testing. I've also done some limited testing on a **Samsung Galaxy S25 Ultra with One UI 9**. Android 10 is the minimum version, but I haven't tested earlier Android versions on a physical phone.

## From full screen to the sidebar

Swipe in from the edge and tap **+**. If the app you want is already open, tap **Add** under **On screen now**. Otherwise, search for it or long-press an app to save it to Favorites.

| Add the app on screen | Keep a game awake | Switch to another app |
|:---:|:---:|:---:|
| [![App picker showing On screen now and Add for ImmGame](docs/screenshots/app-picker.webp)](docs/screenshots/app-picker.webp) | [![ImmGame in the floating panel with Awake selected](docs/screenshots/awake.webp)](docs/screenshots/awake.webp) | [![Clock open with the game still in the sidebar](docs/screenshots/switch-apps.webp)](docs/screenshots/switch-apps.webp) |

- **Hide** puts the panel away and leaves the app running. **Close** stops the app. Tap **Full** to move it back to full screen.
- **Awake** is the moon button. Turn it on for the apps you want to keep running when you lock your phone. It uses extra battery, so you can leave it off for everything else.
- **App** opens settings just for that app. You can mute it while hidden, change the panel size or choose how it handles rotation. For landscape video, try **Fit to panel** or **Rotate within panel**.
- **Capture** takes a screenshot of the app in the panel.

## When several apps are running

**Status** shows what's in the bubble, how often Elsewhere receives frames from each app and which limits are active. In the example below, the hidden game has a 30 fps limit while Clock only needs to update once a second. These numbers aren't a measurement of what your phone's screen actually displays.

| Running apps | Settings for one game | Defaults for all games |
|:---:|:---:|:---:|
| [![Status lists ImmGame at its 30 fps limit and Clock at 1 fps](docs/screenshots/status.webp)](docs/screenshots/status.webp) | [![ImmGame menu with panel size, orientation, frame rate and sound controls](docs/screenshots/app-controls.webp)](docs/screenshots/app-controls.webp) | [![Performance settings for hidden games, screen off, heat and resolution](docs/screenshots/performance.webp)](docs/screenshots/performance.webp) |

*Screenshots from Elsewhere 1.9.0 Debug on the Android 17 emulator. ImmGame is a test app. Tap any image to see it full size.*

If you play more than one game, you can give the one you're looking at priority. For example, set hidden games to **30 fps**, then drop them to **15 fps** while another game is open in the panel. You can also set separate limits for when the screen is off or the phone gets hot.

Frame-rate limits use Android's Game Mode on Android 13 and later. They only apply to apps Android recognizes as games, and some phones override them. On supported phones, you can also request **60 Hz** or **Steady performance** for the panel.

**Resolution in the bubble** lets a game draw fewer pixels at 80% or 75%. The change takes effect the next time you add the game. Elsewhere keeps apps at 100% if switching resolution would restart them. In full screen, Elsewhere removes its frame-rate limits and uses full resolution.

## Getting started

1. Install [Shizuku](https://shizuku.rikka.app/) and [start it](https://shizuku.rikka.app/guide/setup/). On Android 11 and later, you can use wireless debugging. On Android 10 without root, you'll need a computer.
2. Install the Elsewhere APK from [GitHub Releases](https://github.com/Grumb13/Elsewhere/releases). Each release includes a `.sha256` checksum.
3. Open Elsewhere and approve the Shizuku request. Elsewhere uses Shizuku to enable **Draw over other apps**. Check **Status** for three ticks: Shizuku, Permission and Overlay.
4. Swipe in from the edge. If the handle is in the way, hold and drag it when unlocked, or move it to the other side in **Appearance**. You can also change the colors, theme and transparency there.

The round power button on **Status** and the Quick Settings tile turn the bubble on or off. If you use [Obtainium](https://github.com/ImranR98/Obtainium) or ShizuStore, you can track releases there too.

### Why does Elsewhere need Shizuku?

Each app in the bubble runs on its own virtual display. Android normally reserves moving running apps between displays, forwarding touches and keeping a display awake for system tools. Shizuku gives Elsewhere the shell access it needs for those operations.

### If something doesn't work

- **Can't find On screen now?** Open the app you want in full screen first. In the picker, tap the sliders beside the search box and check that **On screen now** is enabled.
- **Black screen in media apps (known limitation).** I've seen some media apps show a black screen when playing video in Elsewhere's floating panel. Some streaming services block protected video on virtual displays. If this happens, tap **Full** to try watching in full screen instead.
- **An app stops when you lock the phone?** Check the moon for that app and **Tips for your phone** on the Status screen. On some phones Elsewhere needs a one-time *app streaming* association for the Shizuku shell to power the virtual display separately. If Android refuses it, Awake may be unavailable.

If something doesn't work on your phone, you're welcome to [send me a log with a device report](https://github.com/Grumb13/Elsewhere/issues/new?template=device_report.yml). Reports from other phones and Android versions are especially helpful.

## A note from me

I'm not a programmer or a software developer. I'm just a guy in my mid-thirties who started playing around with local AI and app development a few months ago.

Somewhere along the way, I started making apps for things I wanted to do in my own day-to-day life. Elsewhere is one of them. I wanted to be able to put a game away for a bit, use my phone for something else and come back to find the game still running.

I'm still learning as I go. I work on Elsewhere in my spare time, so I can't promise regular updates.

I'd love as much feedback as I can get. What do you use Elsewhere for? Which apps work well? What made you reach for the wrong button? [Open an issue](https://github.com/Grumb13/Elsewhere/issues/new/choose) and tell me. If you've already worked out a fix, [pull requests](https://github.com/Grumb13/Elsewhere/compare) are welcome too.

Even if a bug only happened once, tell me which app you were using, what you did just before it happened and roughly when. If you're comfortable sharing a log, use **Logs → Export** soon afterwards and attach it to the report.

**Read the log before posting it publicly.** Elsewhere doesn't request internet access or send telemetry. Exported logs name the apps you used in the bubble. Tap positions are off by default. If you enabled **Log tap positions**, turn it off before exporting so the file leaves them out. Check the first few lines to confirm.

---

## Building from Source

Requires **JDK 21** and the **Android SDK** (`compileSdk = 37`).

```bash
# Run all unit tests
./gradlew testDebugUnitTest

# Build debug APK (installs side-by-side as "Elsewhere Debug", package dev.grumb13.elsewhere.debug)
./gradlew assembleDebug

# Build signed release APK (package dev.grumb13.elsewhere)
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

Elsewhere is free and open-source software licensed under the **GNU General Public License v3.0 only (GPL-3.0-only)**. See [LICENSE](LICENSE) and [NOTICE](NOTICE).

Originally derived from [Extendroid](https://github.com/legendsayantan/Extendroid) by Sayantan Paul (`legendsayantan`), licensed under GPL-3.0, and extensively redesigned and rewritten into a standalone floating-sidebar application. Portions Copyright (C) 2025-2026 Sayantan Paul.

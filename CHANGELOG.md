# Changelog

All notable changes to **Elsewhere** (formerly Hinter) are documented in this file.

## [2.0.0] (103) — 2026-12-25

- **Rebranded to Elsewhere (`dev.grumb13.elsewhere`):** Updated app identity, `applicationId`, UI strings, log/screenshot export filenames, and documentation. Because `applicationId` changed from `dev.grumb13.hinter` to `dev.grumb13.elsewhere`, existing Hinter users should install Elsewhere fresh and grant Shizuku/overlay permissions once.

## [1.9.0] (102) — 2026-12-22

### Android 17 / Target SDK 37
- Upgraded `targetSdk` from `36` to `37` (`minSdk = 29`, `compileSdk = 37`).
- Hardened `HiddenApiBypass` initialization in `HinterApplication` so refused exemptions or linkage errors are logged safely without blocking app startup.
- Replaced reflective `ActivityOptions` construction in `ActivityHelper` with public `ActivityOptions.makeBasic().setLaunchDisplayId(...)` APIs.
- Consolidated `ServiceManager`, `IActivityManager`, `IActivityTaskManager`, and `IWindowManager` lookups with scoped, documented `@SuppressLint("PrivateApi")` annotations and stricter legacy `moveTaskToBack(int): boolean` matching.
- Added `SdkCompatibilityTest` and `HinterApplicationTest`, and pinned `BottomNavigationLayoutTest` to `Display.DEFAULT_DISPLAY`.

### Stability, Frame Pacing & Freeze Prevention
- **ADD_R focus/PAUSING race fix (`ActivityHelper`)**: Moves a running full-screen task to its virtual display *before* bringing the underlying task forward (`UNDER_R`), preventing Display 0 focus loss / mid-`PAUSING` stalls during reparenting.
- **Hidden FPS cap debounce (`BubbleController`)**: Debounced the hidden 30 FPS Game Mode override to `1.5 s` (while keeping hidden-app mute at `200 ms`) so quick close/reopen cycles do not flap Game Mode or interrupt frame rhythm.
- **UI-thread & IPC optimizations (`BubbleController`)**: Cached `isGameApp(pkg)` to eliminate repeated synchronous `PackageManager` Binder IPCs on the main thread, and deduplicated in-flight `hideTransientBars` IPCs on `shellIo`.
- **Lifecycle & teardown hardening (`ExtendService`, `Prefs`, `DisplayHelper`, `RootService`)**: Guarded `ExtendService.onRootProcessLost` against stale disconnects, synchronized `Prefs.awakePackages` cache reads/writes, and wrapped display teardown / orientation-watch cleanup in `try/finally`.
- **Freeze diagnostics (`FrameStats`, `AppPanelView`, `ExpandedWindow`)**: Added trailing silence reporting (frozen at `park()` so close animations are excluded) and surface identity (`surface=0x...`), plus negotiated `hz=` in display creation logs, with zero extra polling or PII.

## [1.8.0] (99)
- Previous stable release (`targetSdk = 36`).

# Changelog

All notable changes to **Hinter** are documented in this file.

## [1.9.0-beta2] (101) — Unreleased Release Candidate

- **Reverted explicit `setRequestedRefreshRate(60f)` (`DisplayHelper`)**: On Pixel / Android 17, `VirtualDisplayConfig.setRequestedRefreshRate(60f)` caused repeated 1,500 ms `drew nothing` stalls when repointing the virtual display from keep-alive `ImageReader` back to the panel `TextureView`. Restored the proven default virtual display creation path while keeping `hz=` logging.

## [1.9.0-beta1] (100) — Internal Test Build

### Android 17 / Target SDK 37
- Upgraded `targetSdk` from `36` to `37` (`minSdk = 29`, `compileSdk = 37`).
- Hardened `HiddenApiBypass` initialization in `HinterApplication` so refused exemptions or linkage errors are logged safely without blocking app startup.
- Replaced reflective `ActivityOptions` construction in `ActivityHelper` with public `ActivityOptions.makeBasic().setLaunchDisplayId(...)` APIs.
- Consolidated `ServiceManager`, `IActivityManager`, `IActivityTaskManager`, and `IWindowManager` lookups with scoped, documented `@SuppressLint("PrivateApi")` annotations and stricter legacy `moveTaskToBack(int): boolean` matching.
- Added `SdkCompatibilityTest` and `HinterApplicationTest`, and pinned `BottomNavigationLayoutTest` to `Display.DEFAULT_DISPLAY`.

### Stability, Frame Pacing & Freeze Prevention
- **ADD_R focus/PAUSING race fix (`ActivityHelper`)**: Moves a running full-screen task to its virtual display *before* bringing the underlying task forward (`UNDER_R`), preventing Display 0 focus loss / mid-`PAUSING` stalls during reparenting.
- **Consistent 60 Hz VirtualDisplay pacing (`DisplayHelper`)**: Requests `60f` Hz via `VirtualDisplayConfig.Builder.setRequestedRefreshRate(60f)` on Android 14+ (with automatic fallback) so Java `Display.getRefreshRate()` and SurfaceFlinger VSYNC pacing agree, and logs the negotiated `hz=` in the creation report.
- **UI-thread & IPC optimizations (`BubbleController`)**: Cached `isGameApp(pkg)` to eliminate repeated synchronous `PackageManager` Binder IPCs on the main thread, and deduplicated in-flight `hideTransientBars` IPCs on `shellIo`.
- **Lifecycle & teardown hardening (`ExtendService`, `Prefs`, `DisplayHelper`, `RootService`)**: Guarded `ExtendService.onRootProcessLost` against stale disconnects, synchronized `Prefs.awakePackages` cache reads/writes, and wrapped display teardown / orientation-watch cleanup in `try/finally`.
- **Freeze diagnostics (`FrameStats`, `AppPanelView`)**: Added trailing silence reporting (`trailing silence ... ms`) on panel close—including freezes occurring after fewer than 30 frames—and surface identity (`surface=0x...`) with zero extra polling or PII.

## [1.8.0] (99)
- Previous stable release (`targetSdk = 36`).

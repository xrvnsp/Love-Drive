# Changelog

All notable changes to **Love Drive** are documented here.

## [6.3] - 2026-12-22
### Added
- Soft vertical `LinearGradient` scrims and smooth 450ms alpha crossfade transitions between photos on the car surface (`LoveDriveFullSurfaceScreen`).
- Async background thumbnail decoding with `LruCache` in `MainActivity.PhotoAdapter` for jank-free photo grid scrolling.
- Android 15 (API 35) `enableEdgeToEdge()` and `WindowInsetsCompat` padding in `MainActivity`.
- Dynamic rounded version pill (`BuildConfig.VERSION_NAME`), scrollable `NestedScrollView` layout, live `Pause Car` / `Resume Car` toggle label, and empty-state photo card.
- `.gitignore`, `LICENSE` (MIT), and `CHANGELOG.md`.

### Changed
- Auto-hide simulator top bar, bottom dock, and card bezels in `HeadUnitPreviewActivity` when running on a real Android Auto Parked Mode (`CAR_LAUNCHER`) display.
- Switched `Theme.LoveDrive` to `Theme.Material3.Dark.NoActionBar` so Material dialogs remain dark even when the phone is in Light Mode.

### Removed
- Legacy `Photo-Only Mode (Hide Seekbar on Car)` switch from `activity_main.xml`.

## [6.2] - 2026-12-21
### Added
- Android 15+ Parked Mode (`CAR_LAUNCHER` + `android:appCategory="game"`) with `WindowInsets` cutout protection and `DD-2` pause-on-`onPause`.
- `visibleArea` / `stableArea` safe inset anchoring for top greeting and bottom 20 FPS scrolling Love Letter ticker.
- Thread-safe in-process phone-to-car live sync bus in `PhotoRepository`.
- `DO-1` optional hardware feature flags and `LS-C1` `configChanges` for display continuity; upgraded to `compileSdk = 35` / `targetSdk = 35`.

### Removed
- Unused `LoveDriveMediaService.kt` and `androidx.media:media` dependency.

## [6.1] - 2026-12-20
### Changed
- Switched `automotive_app_desc.xml` and `AndroidManifest.xml` to template-only (`CarAppService` + `NavigationTemplate` + `ACCESS_SURFACE`) to resolve MediaBrowserService vs. CarAppService conflicts on Android Auto.

## [5.x - 6.0]
### Added
- 20 FPS continuous scrolling Love Letter ticker on the fullscreen car surface.
- 1280×720 landscape Head Unit simulator with Split vs. Full Photo preview.
- Male-pitch TTS startup greeting, live anniversary countdown (Jan 21, 2024), and family birthday reminders.

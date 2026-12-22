# Changelog

All notable changes to **Love Drive** are documented here.

## [6.5] - 2026-12-22
### Added
- **60 FPS Hardware Canvas & Ken Burns Motion (`LoveDriveFullSurfaceScreen`):** Upgraded surface rendering to GPU-accelerated `lockHardwareCanvas()` (with CPU fallback) and smooth 60 FPS slow-zoom/pan motion across slides.
- **Direct Canvas Touch & Swipe Gestures (`onClick` / `onFling`):** Swipe left/right to switch photos, tap the left/right edges for prev/next, tap center to pause/resume, or tap the bottom ticker capsule to toggle the Love Letter.
- **Live "Now Playing" Music Pill (`NowPlayingListenerService`):** Reads active Spotify/YouTube Music `MediaSession` metadata via `NotificationListenerService` and renders a frosted glass pill on top of the fullscreen car canvas.
- **Phone-to-Car Surface Mirroring (`CarMirrorService`):** Android 14/15 compliant `MediaProjection` + `VirtualDisplay` foreground service that pipes the phone screen straight onto the Android Auto `NavigationTemplate` surface.
- **Built-in Sideload & ADB Setup Helper (`MainActivity`):** Detects live installer attribution (`com.android.vending` vs. direct sideload) and provides 1-tap copyable wireless/PC ADB commands.

## [6.4] - 2026-12-22
### Changed
- **Apple Music + Retro UI Restyle (Phone & Car):**
  - Floating frosted glass greeting & slide-counter pills and rounded Love Letter ticker capsule on the car surface.
  - Warm obsidian-plum ambient hero milestone card, unified controls card, non-clipping pill buttons, and 16dp Retro photo journal tiles.

## [6.3] - 2026-12-22
### Added
- Soft vertical `LinearGradient` scrims, 450ms alpha crossfade transitions, async `LruCache` thumbnail decoding, Android 15 `enableEdgeToEdge()`, auto-hide simulator chrome in parked mode, `.gitignore`, `LICENSE`, `CHANGELOG.md`, and auto-tagged GitHub Releases workflow.

## [6.2] - 2026-12-21
### Added
- Android 15+ Parked Mode (`CAR_LAUNCHER`), `visibleArea` safe insets, live phone-to-car sync bus, `DO-1` hardware flags, `LS-C1` `configChanges`, and API 35 targeting.

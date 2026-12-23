# ❤️ Love Drive — Fullscreen Android Auto Photo, HUD & Mirror Canvas

**Love Drive** is a personal Kotlin Android Auto app built for the **Hyundai Exter (`1280×720`)** head unit and **Samsung Galaxy S24 Ultra** (Android 15). It turns the car display into a 60 FPS, full-bleed memory frame with an Apple Music + Retro glass UI, Ken Burns photo motion, scrolling love letter ticker, live Spotify/YouTube Music Now Playing pill, night-drive auto-dimming, live clock & GPS speed HUD, and phone-to-car screen mirroring—supporting both **Driving Mode** (`CarAppService` surface canvas) and **Parked Mode** (Android 15+ `CAR_LAUNCHER`).

[![Version](https://img.shields.io/badge/Version-v6.7-e91e63?style=for-the-badge)](https://github.com/xrvnsp/Love-Drive/releases/latest)
[![Android](https://img.shields.io/badge/Android-API%2035%20%2F%20Kotlin-3ddc84?style=for-the-badge&logo=android&logoColor=white)](https://github.com/xrvnsp/Love-Drive)
[![Download Latest APK](https://img.shields.io/badge/Download-LoveDrive--debug.apk-2563eb?style=for-the-badge&logo=github)](https://github.com/xrvnsp/Love-Drive/releases/latest/download/LoveDrive-debug.apk)

---

## 📸 Screenshots

### Fullscreen Car Canvas (v6.6 — `1280×720` Concept Preview)
*Edge-to-edge blur-fit photo canvas with Night-Drive Auto-Dimming, floating glass greeting & Now Playing pills, live Clock + GPS Speed HUD (`🌙 7:42 PM · 48 km/h`), and rounded Love Letter ticker capsule.*

![Love Drive v6.6 Car Canvas Preview](docs/screenshots/car-canvas-v6.6.jpg)

### Before vs. Phone Companion UI

| Before: Standard Android Auto Media Limit (Hyundai Exter) | Phone Companion UI (Galaxy S24 Ultra) |
| :---: | :---: |
| ![Standard Android Auto Media Limitation](docs/screenshots/before-media-limit.jpg) | ![Love Drive Phone Companion UI](docs/screenshots/phone-ui.jpg) |
| *Standard `MediaBrowserService` apps trap photos inside a tiny square thumbnail with fixed playback controls.* | *Apple Music + Retro obsidian-plum hero card, anniversary/birthday counters, live toggles, and Memories Roll.* |

---

## 🔓 Android Auto Limitations & How Love Drive Bypasses Them

Android Auto tightly locks down third-party apps to rigid templates (`MediaBrowserService`, `ListTemplate`, `PaneTemplate`), blocking custom layouts, fullscreen photos, animations, gestures, and arbitrary overlays. **Love Drive** is engineered for personal sideloading and uses **six targeted workarounds** to unlock a true fullscreen experience on stock, non-rooted head units:

| # | Android Auto Restriction | Love Drive Bypass / Workaround | Implementation |
| :---: | :--- | :--- | :--- |
| **1** | **Tiny square thumbnails & no custom views** in standard Media/Template apps | Registers as a `NAVIGATION` `CarAppService` with `<uses name="template" />`, which is the only Android Auto category granted a raw `Surface` via `NavigationTemplate` + `SurfaceCallback`. | `LoveDriveCarAppService.kt`, `LoveDriveFullSurfaceScreen.kt`, `automotive_app_desc.xml` |
| **2** | **Throttled template refreshes & no animations** (step-count / refresh caps) | Draws directly onto the `Surface` at **60 FPS** using GPU-accelerated `surface.lockHardwareCanvas()` (with automatic CPU `lockCanvas()` fallback), enabling Ken Burns slow-zoom/pan, 450ms crossfades, and smooth pixel-level ticker scrolling. | `LoveDriveFullSurfaceScreen.kt` |
| **3** | **Restricted touch UI** (max 4 template buttons, no custom hit targets) | Hooks raw `SurfaceCallback.onClick(x, y)` and `onFling(velocityX, velocityY)` gestures directly on the car surface: swipe left/right for prev/next photo, tap left/right edges to skip, tap center to pause/resume, tap the bottom capsule to toggle the Love Letter. | `LoveDriveFullSurfaceScreen.kt` |
| **4** | **No cross-app music metadata** inside Navigation apps | Runs a `NotificationListenerService` backed by `MediaSessionManager` to read live track/artist state from Spotify, YouTube Music, or other players and paints a floating frosted-glass **Now Playing** pill directly onto the canvas. | `NowPlayingListenerService.kt` |
| **5** | **No arbitrary screen projection / mirroring** on non-rooted phones | Uses an Android 14/15-compliant `foregroundServiceType="mediaProjection"` service (`MediaProjection` + `VirtualDisplay`) to pipe the phone display straight onto the Android Auto `Surface`. | `CarMirrorService.kt` |
| **6** | **Sideloaded `CarAppService` apps hidden** in modern Android Auto | Pairs Android Auto Developer Mode (**Unknown sources**) with Play Store installer attribution (`adb install -r -i com.android.vending`) and an in-app **⚙️ ADB** diagnostics helper that verifies live installer attribution and copies exact ADB commands. Also registers `CAR_LAUNCHER` (`appCategory="game"`) for Android 15+ native Parked Mode. | `MainActivity.kt`, `HeadUnitPreviewActivity.kt`, `AndroidManifest.xml` |

### What Is *Not* Bypassed (Honest Limits)
- **Play Store distribution:** Using `NAVIGATION` for a photo/HUD/mirror surface is strictly for **personal sideloading**—it will not pass public Google Play Android Auto review.
- **Host-controlled safe areas:** Android Auto still owns the system dock/status bars; Love Drive respects `onVisibleAreaChanged` / `onStableAreaChanged` so pills and text never get clipped.
- **MediaProjection consent:** Android 14/15 requires user consent per session unless granted once via ADB (`adb shell appops set com.lovedrive.auto PROJECT_MEDIA allow`).

---

## ✨ Key Features (v6.7)

- **Automatic GitHub Releases Updater (`GitHubUpdater`):** Checks `releases/latest` on launch (3-hour cooldown) and on tap of the top-right version pill, downloads `LoveDrive-debug.apk` with live progress, verifies APK ZIP headers (`PK\x03\x04`), and launches Android's installer via `FileProvider`.
- **Fullscreen 60 FPS Car Canvas:** Uncropped multi-pass blur-fit photos with Ken Burns motion, 450ms alpha crossfades, and soft vertical `LinearGradient` scrims.
- **Night-Drive Auto-Dimming:** Automatically detects `carContext.isDarkMode` (headlights on) or local night hours (`18:00–06:00`) and applies a cabin-safe warm obsidian dim scrim (`Color.argb(96, 6, 4, 12)`) with softened text luminance.
- **Live Clock & GPS Speed HUD Pill:** Minimal frosted-glass pill (`h:mm a` + live `km/h` via native `LocationManager.GPS_PROVIDER`, `< 2 km/h` drift clamped to `0`, 10s stale-fix expiry) with `🌙` night indicator and automatic clock-only fallback if location permission is declined.
- **Live "Now Playing" Pill:** Floating Spotify / YouTube Music track pill rendered directly over the car canvas.
- **Phone-to-Car Surface Mirroring:** 1-tap `MediaProjection` mirror toggle from the phone companion app.
- **Personalization Engine:** Time-aware greetings (*Morning / Afternoon / Evening / Night*), male-pitch TTS startup greeting, live **Days Together** & anniversary countdown (Jan 21, 2024), family & friends birthday alerts, and a live-synced scrolling Love Letter ticker.
- **Apple Music + Retro Phone UI & 1280×720 Simulator:** Warm obsidian-plum hero card, `16dp` rounded photo journal tiles, non-clipping pill buttons tuned for wide custom fonts, live phone-to-car sync bus, and an in-app `1280×720` simulator that auto-hides chrome in Android 15+ `CAR_LAUNCHER` parked mode.

---

## 🏗️ Architecture

```text
LoveDrive (API 35 / Android 15 · Kotlin 1.9.24 · Gradle 8.7)
├── MainActivity.kt                  # Phone companion: photo picker, letter editor, HUD/dim/mirror toggles, ADB helper
├── HeadUnitPreviewActivity.kt       # 1280×720 simulator + Android 15+ CAR_LAUNCHER parked mode
├── LoveDriveCarAppService.kt        # Driving-mode CarAppService entry point (NAVIGATION category)
├── LoveDriveFullSurfaceScreen.kt    # 60 FPS hardware SurfaceCallback renderer, gestures, night dim, HUD & pills
├── PhotoRepository.kt               # Blur-fit bitmap pipeline, EXIF rotation, settings, stats, live sync bus
├── SpeedHudHelper.kt                # Native LocationManager GPS speed reader (zero Play Services bloat)
├── NowPlayingListenerService.kt     # NotificationListenerService + MediaSessionManager track reader
├── CarMirrorService.kt              # Android 14/15 MediaProjection + VirtualDisplay surface mirror service
├── GitHubUpdater.kt                 # Automatic GitHub Releases check, APK downloader & FileProvider installer
└── VoiceGreetingHelper.kt           # Male-pitch TTS time-of-day startup greeting
```

### Android for Cars Quality & Manifest Highlights
- **Template-only Driving Descriptor:** `res/xml/automotive_app_desc.xml` declares `<uses name="template" />` to avoid `MediaBrowserService` conflicts.
- **`DO-1` Hardware Compatibility:** Declares `wifi`, `screen.portrait`, `screen.landscape`, `camera`, and `location.gps` with `android:required="false"`.
- **`LS-C1` Display Continuity:** Configures `android:configChanges="screenSize|smallestScreenSize|orientation|screenLayout|density"` across activities.
- **`AR-1` / `AR-2` Safe Insets:** Respects `visibleArea` / `stableArea` on the car surface and `WindowInsetsCompat` (`systemBars | displayCutout`) in parked mode.

---

## 🚀 Automated Build & Sideloading

Every push to `main` triggers `.github/workflows/build-apk.yml` (JDK 17 + Gradle 8.7), reads `versionName` from `app/build.gradle.kts`, extracts matching release notes from `CHANGELOG.md`, builds `app-debug.apk`, creates/updates a versioned Git tag & GitHub Release, and uploads both `LoveDrive-debug.apk` and `LoveDrive-v<version>-debug.apk`.

### Installing on Android Auto (Sideloaded)
1. Enable **Developer Mode** in Android Auto on your phone (*Settings → tap Version 10 times → 3-dot menu → Developer settings → enable **Unknown sources***).
2. Download [`LoveDrive-debug.apk`](https://github.com/xrvnsp/Love-Drive/releases/latest/download/LoveDrive-debug.apk).
3. Install with Play Store installer attribution so Android Auto shows the `CarAppService` icon in the car launcher:
   ```bash
   adb install -r -i com.android.vending LoveDrive-debug.apk
   ```
4. *(Optional)* Grant persistent screen-mirroring permission so Android 14/15 doesn't re-prompt on every mirror session:
   ```bash
   adb shell appops set com.lovedrive.auto PROJECT_MEDIA allow
   ```
5. Open **Love Drive** on your phone to add photos, customize your Love Letter, grant Notification Access (for the Now Playing pill) and Location (for GPS `km/h`), and connect to your car.

---

## 🛠️ Tech Stack

- **Language:** Kotlin 1.9.24
- **SDK:** `compileSdk = 35`, `targetSdk = 35`, `minSdk = 26`
- **Libraries:** `androidx.car.app:app:1.4.0`, `androidx.car.app:app-projected:1.4.0`, `androidx.appcompat`, Material Components 3, ViewBinding
- **CI/CD:** GitHub Actions (`gradle assembleDebug` + auto-tagged `gh release create/upload --latest`)
- **License:** [MIT](LICENSE)

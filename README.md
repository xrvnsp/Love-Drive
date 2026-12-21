# ❤️ Love Drive — Fullscreen Android Auto Photo & Love Letter Canvas

**Love Drive** is a custom Kotlin Android Auto app built for the **Hyundai Exter (`1280×720`)** head unit and **Samsung Galaxy S24 Ultra** (Android 15). It transforms the car display into a personalized, full-bleed memory frame with a continuous 20 FPS scrolling love letter ticker, live anniversary countdown, family birthday reminders, and startup voice greetings—while supporting both **Driving Mode** (`CarAppService` surface canvas) and **Parked Mode** (Android 15+ `CAR_LAUNCHER`).

[![Download Latest APK](https://img.shields.io/badge/Download-LoveDrive--debug.apk-e91e63?style=for-the-badge&logo=android)](https://github.com/xrvnsp/Love-Drive/releases/latest/download/LoveDrive-debug.apk)

---

## ✨ Key Features

- **True Fullscreen Head-Unit Canvas (Driving Mode):** Uses Android for Cars App Library (`CarAppService` + `NavigationTemplate` + `SurfaceCallback`) to render uncropped, multi-pass blur-fit photos edge-to-edge on the car screen—bypassing the tiny square thumbnail limitation of standard Android Auto media apps.
- **20 FPS News-Style Love Letter Ticker:** Smooth pixel-level horizontal scrolling ribbon anchored inside Android Auto's `visibleArea` / `stableArea` safe insets so system bars and the `ActionStrip` never clip the text.
- **Android 15+ Parked Mode (`CAR_LAUNCHER`):** Dedicated full-screen native Android Activity (`HeadUnitPreviewActivity`) registered with `android.intent.category.CAR_LAUNCHER` and `android:appCategory="game"`, complete with `WindowInsets` cutout protection and `DD-2` pause-on-drive lifecycle handling.
- **Live Phone-to-Car Sync:** Thread-safe in-process sync bus (`PhotoRepository`) immediately pushes photo additions/deletions, Love Letter edits, slide interval changes, and Play/Pause toggles from the phone UI to the active car surface.
- **Personalization Engine:**
  - Time-aware greetings (*Morning / Afternoon / Evening / Night*) + male TTS startup voice greeting (*"Every drive begins with love."*).
  - Live **Days Together** counter and countdown to the next wedding anniversary (Jan 21, 2024).
  - Built-in family & friends birthday tracker with automatic on-screen highlights.
- **1280×720 Landscape Head-Unit Simulator:** Test Split vs. Full Photo layouts and the scrolling Love Letter directly on the phone before connecting to the car.

---

## 🏗️ Architecture

```
LoveDrive (API 35 / Android 15 · Kotlin · Gradle 8.7)
├── MainActivity.kt                  # Phone companion: photo picker, letter editor, settings, live sync
├── HeadUnitPreviewActivity.kt       # 1280×720 simulator + Android 15+ CAR_LAUNCHER parked mode
├── LoveDriveCarAppService.kt        # Driving-mode CarAppService entry point (NAVIGATION category)
├── LoveDriveFullSurfaceScreen.kt    # 20 FPS SurfaceCallback renderer with visibleArea safe insets
├── PhotoRepository.kt               # Blur-fit bitmap pipeline, EXIF rotation, stats, live sync bus
└── VoiceGreetingHelper.kt           # Male-pitch TTS time-of-day startup greeting
```

### Android for Cars Quality & Manifest Highlights
- **Template-only Driving Descriptor:** `res/xml/automotive_app_desc.xml` declares `<uses name="template" />` to prevent MediaBrowserService conflicts.
- **`DO-1` Hardware Compatibility:** Declares `wifi`, `screen.portrait`, `screen.landscape`, and `camera` with `android:required="false"` and guards `requestedOrientation` at runtime.
- **`LS-C1` Display Continuity:** Configures `android:configChanges="screenSize|smallestScreenSize|orientation|screenLayout|density"` across activities.
- **`AR-1` / `AR-2` Safe Insets:** Respects `onVisibleAreaChanged` / `onStableAreaChanged` on the car surface and `WindowInsetsCompat` (`systemBars | displayCutout`) in parked mode.

---

## 🚀 Automated Build & Sideloading

Every push to `main` triggers `.github/workflows/build-apk.yml` (JDK 17 + Gradle 8.7), compiles `app-debug.apk`, and publishes `LoveDrive-debug.apk` to the [`latest` GitHub Release](https://github.com/xrvnsp/Love-Drive/releases/latest/download/LoveDrive-debug.apk).

### Installing on Android Auto (Sideloaded)
1. Uninstall any older version of Love Drive first so Android Auto clears cached service registrations.
2. Enable **Developer Mode** in Android Auto on your phone (*Settings → tap Version 10 times → 3-dot menu → Developer settings → enable **Unknown sources***).
3. Install `LoveDrive-debug.apk` (note: newer Android Auto versions may require installing via a recognized installer such as `adb install -i com.android.vending` or Play Internal Testing for sideloaded `CarAppService` apps to appear in the launcher).
4. Open **Love Drive** on your phone to pick photos and customize your Love Letter, then connect to your car head unit.

---

## 🛠️ Tech Stack

- **Language:** Kotlin 1.9.24
- **SDK:** `compileSdk = 35`, `targetSdk = 35`, `minSdk = 26`
- **Libraries:** `androidx.car.app:app:1.4.0`, `androidx.car.app:app-projected:1.4.0`, `androidx.appcompat`, Material Components, ViewBinding
- **CI/CD:** GitHub Actions (`gradle assembleDebug` + `gh release upload --clobber`)

<p align="center">
  <img src="icon.png" alt="HeadSync Icon" width="88" />
</p>

<h1 align="center">HeadSync v2.0</h1>

<p align="center">
  <strong>6-DOF Android Head Tracking Sensor for Falcon BMS, DCS World, MSFS, X-Plane &amp; Sim Racing</strong>
</p>

<p align="center">
  <a href="https://ramihendi.github.io/HeadSync/">Live Webpage</a> &middot;
  <a href="https://github.com/RamiHendi/HeadSync/releases/latest">Download v2.0 APK</a> &middot;
  <a href="https://ramihendi.itch.io/headsync">Support on Itch.io</a>
</p>

---

## What's New in v2.0

HeadSync v2.0 is a ground-up performance and cockpit-usability upgrade built to hold a locked **30 FPS** even on older mid-range Android hardware (verified on a 2018 Nokia 6.1 / Snapdragon 630).

- **Dual-Engine Tracking:**
  - **Fast 30fps (Google ML Kit):** Zero-copy `YUV_420_888` pipeline delivering 28–30 FPS on Snapdragon 630.
  - **Precision (Google MediaPipe 478-Point):** Zero-allocation `RGBA_8888` bitmap reuse with GPU delegate and automatic CPU fallback.
- **30 FPS Hardware Lock:** Camera2 `CONTROL_AE_TARGET_FPS_RANGE` lock paired with a `320x240` analysis stream prevents indoor auto-exposure from throttling the sensor to 15 FPS.
- **Dynamic-`dt` One Euro Filter:** Computes true inter-frame `dt` so head tracking stays rock-steady on MFDs/DED instruments with snappy zero-lag response when checking six.
- **Cockpit Blackout (`Hide Cam`):** Unbinds the preview surface and blacks out the display during sorties to save battery, thermals, and GPU overhead.
- **Sortie Persistence:** Holds `FLAG_KEEP_SCREEN_ON`, Foreground Service `PARTIAL_WAKE_LOCK`, and `WIFI_MODE_FULL_LOW_LATENCY` while tracking — and restores normal screen lock settings immediately when you press `Stop`.
- **Thread-Safe Instant `Center`:** Synchronized 6-DOF recalibration with angle wrap-around (`[-180°, +180°]`), immediate zero-pose UDP packet, and haptic/HUD feedback.

### Verified Benchmark (Nokia 6.1 — Snapdragon 630 / Adreno 508)

| Mode | Camera FPS | Tracking FPS | Pipeline |
| --- | --- | --- | --- |
| v1.0 Beta (Legacy) | ~15 FPS | ~15 FPS | 640×480 YUV→Bitmap + MediaPipe GPU |
| v2.0 Precision (`GPU`) | 30 FPS | 21–22 FPS | 320×240 RGBA reuse + MediaPipe GPU |
| **v2.0 Fast (`Fast 30fps`)** | **30 FPS** | **28–30 FPS** | **320×240 zero-copy YUV + ML Kit** |

---

## Preflight Setup (OpenTrack + Falcon BMS)

1. Install **[OpenTrack](https://github.com/opentrack/opentrack/releases/)** on your PC.
2. In OpenTrack:
   - **Input:** `UDP over network` → Settings → Port `4242`.
   - **Output:** `freetrack 2.0 Enhanced` (with TrackIR enabled — works directly with **Falcon BMS**, **DCS World**, and **MSFS**).
   - Click **Start**.
3. On your Android phone:
   - Connect to the same local Wi-Fi network (or enable **USB Tethering** for minimal latency).
   - Launch **HeadSync**, enter your PC's local IPv4 address and port `4242`.
   - Leave **Fast 30fps** ON for 30 FPS (or toggle OFF for 478-point MediaPipe Precision mode).
   - Optionally enable **Hide Cam** to black out the screen while flying.
   - Tap **START**, look at the center of your monitor, and tap **CENTER**.

---

## Building Locally

### Requirements
- JDK 17+ (Gradle wrapper auto-provisions the Gradle Daemon JVM defined in `gradle/gradle-daemon-jvm.properties`).
- Android SDK (`platforms;android-37.0`, `build-tools;37.0.0`).

### Debug Build
```bash
./gradlew assembleDebug
```

### Signed Release Build
Create a gitignored `keystore.properties` in the repository root:
```properties
storeFile=keystore/headsync-release.jks
storePassword=YOUR_STORE_PASSWORD
keyAlias=headsync
keyPassword=YOUR_KEY_PASSWORD
```
Then build:
```bash
./gradlew assembleRelease
```
Output APK: `app/build/outputs/apk/release/app-release.apk`.

---

## Manual GitHub Release Action

This repository includes a manual GitHub Actions workflow at [`.github/workflows/build-release.yml`](.github/workflows/build-release.yml) triggered via **Actions → Build Release APK → Run workflow**.

### Required Repository Secrets (Settings → Secrets and variables → Actions)

| Secret Name | Value |
| --- | --- |
| `SIGNING_KEYSTORE_BASE64` | Base64-encoded contents of `keystore/headsync-release.jks` |
| `SIGNING_STORE_PASSWORD` | Keystore password |
| `SIGNING_KEY_ALIAS` | Key alias (`headsync`) |
| `SIGNING_KEY_PASSWORD` | Key password |

To encode your local keystore to Base64 on Windows PowerShell:
```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("keystore\headsync-release.jks")) | Set-Clipboard
```

### Workflow Inputs
- `version_name` (default `v2.0`): Tag and APK filename suffix (`HeadSync-v2.0.apk`).
- `publish_release` (default `true`): Creates or updates a GitHub Release with auto-generated release notes. If `publish_release` is `true` and signing secrets are missing, the workflow fails fast rather than publishing an un-installable unsigned APK. Set `publish_release` to `false` to run an unsigned artifact-only test build.

---

## License & Author

Released under the [MIT License](LICENSE).
Created by **Rami Hendi (ReBeL)** — [Website](https://ramihendi.github.io/HeadSync/) &middot; [Itch.io](https://ramihendi.itch.io/headsync) &middot; [GitHub](https://github.com/RamiHendi/)

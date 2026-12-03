# Building the WiCam Android app

## Requirements

- **Android Studio** Koala (2024.1) or newer, **or** a command-line JDK 17+ with
  the Android SDK.
- Android SDK **Platform 35** and **Build-Tools 35** (Android Studio installs
  these on first sync).
- A device running **Android 8.0 (API 26)** or newer with a camera. A physical
  device is strongly recommended — the emulator's fake camera and software
  encoder don't represent real latency/quality.

The project pins its toolchain via the Gradle wrapper (Gradle 8.9), Android
Gradle Plugin 8.7.3, and Kotlin 2.0.21. You do not need to install Gradle
globally — use the `./gradlew` wrapper included in `android/`.

## Option 1 — Android Studio (easiest)

1. **File → Open** and select the `android/` folder.
2. Let Gradle sync (it downloads the SDK bits and dependencies).
3. Plug in your phone with **USB debugging** enabled.
4. Press **Run ▶**.

## Option 2 — Command line

```bash
cd android

# Build a debug APK:
./gradlew assembleDebug
# → app/build/outputs/apk/debug/app-debug.apk

# Install onto a connected device:
./gradlew installDebug

# Run the unit tests (RTP packetizer, pairing, etc.):
./gradlew test

# Build a release APK (unsigned; configure signing for distribution):
./gradlew assembleRelease
```

If the SDK location isn't auto-detected, create `android/local.properties`:
```properties
sdk.dir=/absolute/path/to/Android/sdk
```
or set `ANDROID_HOME` / `ANDROID_SDK_ROOT`.

## Network note (restricted CI/build environments)

The build downloads dependencies from **Google's Maven** (`dl.google.com`),
**Maven Central** (`repo.maven.apache.org`), the **Gradle Plugin Portal**, and
the Gradle distribution (`services.gradle.org`). In a locked-down build
environment these hosts must be allowlisted; otherwise dependency resolution
fails with `Could not resolve …`. On a normal developer machine or standard CI
(GitHub Actions `ubuntu-latest` with `android-actions/setup-android`) this works
out of the box.

## First run on the phone

1. Launch **WiCam**; grant the **Camera** (and, on Android 13+, **Notifications**)
   permission.
2. You'll see the live preview immediately.
3. Pick a quality; press **Start streaming**.
4. The **Stream URL** and a pairing **QR + PIN** appear. Use these on the PC
   (WiCam desktop app or OBS). Both devices must be on the same Wi-Fi.

## Permissions used

- `CAMERA` — capture.
- `INTERNET`, `ACCESS_WIFI_STATE`, `ACCESS_NETWORK_STATE`,
  `CHANGE_WIFI_MULTICAST_STATE` — LAN streaming + mDNS.
- `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_CAMERA`, `WAKE_LOCK` — keep capture
  alive while streaming.
- `POST_NOTIFICATIONS` (Android 13+) — the foreground-service notification.

No internet/cloud permissions beyond LAN sockets are used.

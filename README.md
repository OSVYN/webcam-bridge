# WiCam — Android → Windows Wireless Webcam

Turn an Android phone into a low-latency wireless webcam for a Windows PC over
your local Wi-Fi network. No cloud, no account, no subscription. Open-source,
self-hosted, LAN-only by default.

WiCam captures real camera frames with **CameraX**, encodes them with the
phone's **hardware H.264 encoder (MediaCodec)**, and streams them over
**RTSP/RTP**. On the PC a **PySide6** app receives and previews the stream and
can expose it to **OBS Studio** and other apps as a camera source.

```
 ┌─────────────────────────────┐        Wi-Fi (LAN only)        ┌──────────────────────────────┐
 │ Android app (Kotlin/Compose)│  ── RTSP/RTP  H.264 ──────────▶│ Windows app (Python/PySide6) │
 │ CameraX ▶ MediaCodec(H.264) │     rtsp://phone:8554/<cred>   │ PyAV decode ▶ live preview   │
 │ ▶ RTSP server + mDNS        │  ◀─ control (quality) 8555 ──  │          ▶ virtual camera    │
 └─────────────────────────────┘                                └──────────────────────────────┘
                                                                  OBS Studio reads the same
                                                                  rtsp:// URL directly (no app)
```

## Why RTSP (and not WebRTC / SRT)

The deciding requirement is **OBS Studio integration**: OBS's built-in *Media
Source* accepts an `rtsp://…` URL with no extra software, so the phone becomes
an OBS source natively. RTSP is also its own signaling (no signaling server
like WebRTC needs), works fully offline on a LAN, and lets the H.264 stream
pass through to the PC **without transcoding**. Full rationale and the
trade-off table are in [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md).

## Features

**Android**
- Live CameraX preview; front/rear switch (while streaming)
- Hardware H.264 (MediaCodec), Constrained Baseline (no B-frames → correct RTP timing), low-latency mode on Android 11+
- Quality presets: 480p30, 720p30, 1080p30, and 1080p60 *(offered only where the device supports it)*
- Tap-to-focus, manual focus (where supported), exposure compensation, torch
- Foreground service so capture survives backgrounding
- mDNS advertisement for auto-discovery; QR + PIN pairing
- Dark, minimal Compose UI

**Windows**
- Auto-discovery (mDNS) + manual IP/PIN connect
- Live preview; bitrate / resolution / FPS / stream-delay estimate; connection-quality indicator
- Change capture quality on the phone from the desktop (control channel)
- Automatic reconnect after Wi-Fi interruptions; TCP (reliable) or UDP (lowest latency) transport
- Fullscreen preview
- Optional **virtual camera** output for Zoom/Teams/Chrome (via OBS Virtual Camera — see below)
- Dark, modern PySide6 UI

## OBS Studio — two integration paths

- **Method A (works immediately): direct RTSP source.** Add a *Media Source* in
  OBS with `rtsp://<phone-ip>:8554/<credential>`. No driver, no extra app.
- **Method B: virtual webcam device.** The desktop app can push decoded frames
  into the **OBS Virtual Camera** device via `pyvirtualcam`, so WiCam appears as
  a selectable webcam in any app. **This requires OBS Studio (≥ 26.1) to be
  installed** — that is what registers the virtual-camera device on Windows.
  WiCam does **not** create a camera device by itself. Full steps in
  [`docs/OBS_INTEGRATION.md`](docs/OBS_INTEGRATION.md).

## Repository layout

```
webcam-bridge/
├── android/     # Kotlin + Jetpack Compose + CameraX app (Gradle)
├── windows/     # Python + PySide6 + PyAV desktop app
├── docs/        # architecture, protocol, OBS, build & troubleshooting guides
├── scripts/     # Windows install/run scripts, dev setup
└── README.md
```

## Quick start

### Windows desktop app
```bat
cd windows
py -3.11 -m venv .venv
.venv\Scripts\activate
pip install -r requirements.txt
python -m wicam
```
Or run `scripts\install_windows.ps1` then `scripts\run_windows.bat`.

### Android app
Open `android/` in Android Studio (Koala or newer) and Run, or from a shell:
```bash
cd android
./gradlew assembleDebug        # APK at app/build/outputs/apk/debug/
./gradlew installDebug         # install onto a connected device
```
Both devices must be on the **same Wi-Fi network**. Full instructions:
[`docs/BUILD_ANDROID.md`](docs/BUILD_ANDROID.md).

## Security model (LAN only)

- No cloud, no account, no analytics. All traffic stays on your local network.
- Optional pairing: the phone shows a **QR code** (encodes IP/port/token) and a
  **6-digit PIN**. The RTSP path carries the credential
  (`rtsp://ip:8554/<token-or-pin>`); the phone accepts either. Clients without
  it are rejected at DESCRIBE/SETUP.
- RTP itself is not encrypted — this is light pairing for a trusted LAN, not
  protection against a hostile network. Never port-forward 8554/8555 to the
  internet. See [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md#security).

## What has been tested

Honesty matters for a streaming stack. As of this build:

- ✅ **Windows app**: 22 unit/integration tests pass, including a real
  PyAV decode pipeline test; the full PySide6 GUI was smoke-tested headlessly
  (construct, connect flow, fullscreen, live frame render, teardown).
- ✅ **Android streaming core**: RTP/H.264 packetizer (RFC 6184 FU-A,
  sequence/marker bits), NAL splitting, and pairing have JVM unit tests.
- ⚠️ **End-to-end phone→PC streaming** and **1080p60 capture** require real
  hardware (an Android device + a camera + a PC) and must be verified on your
  devices — they cannot be exercised in a headless CI container. The
  troubleshooting guide covers first-run checks.

## License

MIT — see [`LICENSE`](LICENSE).

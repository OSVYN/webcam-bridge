# WiCam Desktop (Windows)

Receives the phone's H.264 RTSP stream, shows a live preview, reports stats, and
optionally exposes the feed as a virtual camera for OBS / video calls.

## Requirements

- **Python 3.11+** (tested on 3.11–3.13)
- Windows 10/11 (the app also runs on Linux/macOS for development; the virtual
  camera is Windows-focused)
- For the **virtual camera** feature: **OBS Studio ≥ 26.1** installed (see
  [`../docs/OBS_INTEGRATION.md`](../docs/OBS_INTEGRATION.md))

FFmpeg is **not** a separate install — video decoding uses **PyAV**, which
bundles FFmpeg in its wheel.

## Install & run

```bat
cd windows
py -3.11 -m venv .venv
.venv\Scripts\activate
pip install -r requirements.txt
python -m wicam
```

Or use the scripts in [`../scripts`](../scripts):
- `install_windows.ps1` — creates the venv and installs dependencies.
- `run_windows.bat` — activates the venv and launches the app.

## Usage

1. Make sure your phone (running the WiCam Android app) and this PC are on the
   **same Wi-Fi**.
2. Start streaming on the phone.
3. In the desktop app, either pick the phone from **Devices on your network**
   (mDNS) or type its **IP** + **PIN** under *Manual connection*.
4. Click **Connect**. The preview appears; stats populate.
5. Optional: tick **Output to virtual camera** to use it in other apps.
6. `F11` toggles fullscreen.

## Development

```bat
pip install -r requirements-dev.txt
python -m pytest
```

The tests cover config/URL parsing, discovery TXT decoding, stats math, the
control client (against a fake phone server), and a **real PyAV decode**
integration test. The GUI can be smoke-tested headlessly with
`QT_QPA_PLATFORM=offscreen`.

## Package layout

```
wicam/
├── app.py              # entry point (python -m wicam)
├── config.py           # settings + connection model + wicam:// URL parsing
├── discovery.py        # mDNS/zeroconf device discovery
├── stream/
│   ├── receiver.py     # PyAV RTSP receiver (decode, reconnect)
│   ├── stats.py        # fps / bitrate / delay tracking
│   └── control.py      # quality/bitrate control client
├── virtualcam/
│   └── virtual_camera.py   # pyvirtualcam worker (Method B)
└── ui/
    ├── main_window.py  # wiring + threading
    ├── connection_panel.py
    ├── video_widget.py
    └── theme.py
```

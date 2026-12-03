# WiCam Troubleshooting

## The PC can't find or reach the phone

- **Same network?** Both devices must be on the **same Wi-Fi** (and the same
  subnet / VLAN). Guest networks and "AP/client isolation" block device-to-
  device traffic — disable client isolation on the router, or use a different
  network.
- **Manual connect:** if mDNS discovery shows nothing, read the phone's **Wi-Fi
  IP** from the app and type it in the desktop's *Manual connection* box with
  port **8554** and the **PIN**.
- **Firewall:** on Windows, allow Python through the firewall (Private
  networks). Ports: 8554 (RTSP/RTP), 8555 (control), 5353/UDP (mDNS).
- **Quick reachability test:**
  `ffplay -rtsp_transport tcp rtsp://<phone-ip>:8554/<credential>`
  If ffplay shows video but the app doesn't, file a bug with logs.

## Video is laggy / stutters / high latency

- Prefer **TCP** transport for reliability, **UDP** for lowest latency (desktop
  Settings → Transport). On a congested Wi-Fi, TCP is usually smoother.
- Lower the quality (e.g. 720p30 instead of 1080p60). 60 fps needs a strong
  phone and clean Wi-Fi.
- Move closer to the access point; 5 GHz Wi-Fi is far better than 2.4 GHz for
  video.
- Close other bandwidth-heavy apps. The desktop shows **bitrate**, **FPS**, and
  a **stream-delay estimate** to help diagnose.

## "503 Service Unavailable" on connect

The phone's encoder hasn't produced SPS/PPS yet (first moment of streaming).
The desktop retries automatically; if a third-party player fails, reconnect
after a second.

## 1080p60 doesn't work / looks like 30 fps

1080p60 depends on the **phone's camera and H.264 encoder**. If the device
can't sustain it, the app falls back to what the hardware delivers. Use a 30 fps
mode. This is expected and documented — 60 fps is never guaranteed.

## Front/rear switch or torch does nothing

- Torch only appears if the selected camera **has a flash unit** (most front
  cameras don't).
- Manual focus only appears where the camera reports a minimum focus distance;
  otherwise use **tap-to-focus** on the preview.

## Virtual camera (Method B) won't start

- You must install **OBS Studio ≥ 26.1** and click **Start Virtual Camera** once
  so the "OBS Virtual Camera" device is registered on Windows. WiCam cannot
  create a camera device by itself.
- The desktop app shows the exact error if no backend is found. See
  [`OBS_INTEGRATION.md`](OBS_INTEGRATION.md#method-b--virtual-camera-device-wicam-as-a-webcam-everywhere).
- Alternatively install the **Unity Capture** backend.

## OBS Media Source shows nothing

- Uncheck **Local File**, put the RTSP URL in **Input**, set **Input Format** to
  `rtsp`.
- Verify the URL with `ffplay` first (above).
- Make sure pairing credential in the URL matches the phone (or turn pairing off
  on the phone to test).

## Reconnects after every Wi-Fi hiccup

That's the auto-reconnect feature working. To change its behavior, toggle
**Auto-reconnect** in desktop Settings.

## Desktop app: `ImportError: libEGL.so.1` (Linux only)

PySide6 needs system GL libraries. On Debian/Ubuntu:
`sudo apt-get install -y libegl1 libgl1 libxkbcommon0 libglib2.0-0 fontconfig`.
(This affects running the desktop app on Linux; the target platform is Windows,
where the PySide6 wheel bundles what it needs.)

## Desktop app: no module named `av` / `PySide6`

Activate the virtualenv and reinstall: `pip install -r windows/requirements.txt`.

## Phone stops streaming when screen locks

The app runs a **foreground service** to keep capture alive, and keeps the
screen on while the app is open. Aggressive battery optimizers (some OEM skins)
may still kill it — exclude WiCam from battery optimization in system settings.

# OBS Studio Integration

WiCam supports two ways to get the phone camera into OBS and other apps.

---

## Method A — Direct RTSP source (recommended, zero extra software)

OBS's built-in **Media Source** can read an RTSP URL directly.

1. Start streaming in the WiCam Android app. Note the **Stream URL** shown on
   the phone, e.g. `rtsp://192.168.1.50:8554/ab12cd34ef`.
2. In OBS: **Sources → + → Media Source → Create new → OK**.
3. **Uncheck "Local File."**
4. In **Input**, paste the RTSP URL.
5. In **Input Format**, type `rtsp`.
6. Recommended **extra options** for low latency / reliability — add to the
   "Input" advanced settings or append nothing and rely on defaults. If your
   OBS build shows a *Reconnect Delay* and *Network Buffering*, set buffering to
   a low value (e.g. 1 MB). For forcing TCP, some builds let you set
   `rtsp_transport=tcp`.
7. Click **OK**. The phone camera appears as a source you can add to any scene.

Tips:
- If the image is late or stuttery, try **UDP** (lower latency) via the WiCam
  desktop transport setting for previewing, and for OBS add
  `rtsp_transport=tcp` if you see artifacts (packet loss).
- Enable **"Close file when inactive"** off, and **"Restart playback when
  source becomes active"** on, so re-showing the source reconnects cleanly.

This path does **not** use the WiCam desktop app at all — OBS talks to the phone
directly. You can run both the desktop preview and OBS against the same phone
simultaneously (the RTSP server supports multiple clients).

---

## Method B — Virtual camera device ("WiCam as a webcam everywhere")

To select the phone as a **webcam** in Zoom, Teams, Google Meet, Chrome, etc.,
you need a Windows virtual-camera **device**. WiCam feeds frames into the
**OBS Virtual Camera** device using `pyvirtualcam`.

### Important, honest note

`pyvirtualcam` does **not** create a camera device by itself, and neither does
the WiCam desktop preview. On Windows it writes frames into an **existing**
virtual-camera backend. The practical one is the **OBS Virtual Camera**, which
is installed and registered when you:

1. Install **OBS Studio ≥ 26.1**.
2. Open OBS once and click **Start Virtual Camera**, then **Stop Virtual
   Camera**. (This registers the DirectShow/Media-Foundation device named
   "OBS Virtual Camera" on your system. You can then close OBS.)

After that one-time setup:

1. In the WiCam **desktop app**, connect to your phone (preview shows video).
2. Tick **"Output to virtual camera (needs OBS)"** in Settings.
   - On success the panel shows `Active: 'OBS Virtual Camera' — select it in
     your app.`
   - If no backend is found, WiCam shows setup guidance instead of pretending a
     device exists.
3. In Zoom/Teams/Meet/Chrome, pick **"OBS Virtual Camera"** as the camera.

### Which path should I use?

| Want to… | Use |
|---|---|
| Composite the phone into a stream/recording | **Method A** (direct RTSP in OBS) |
| Use the phone as a webcam in video calls | **Method B** (virtual camera) |
| Both | Run both — the phone serves multiple clients |

### Alternative backends

`pyvirtualcam` also supports **Unity Capture** on Windows. If you prefer not to
install OBS, install the Unity Capture filter; `pyvirtualcam` will use it
automatically. (OBS is the simplest and most common choice.)

---

## Verifying it works

- **Method A:** the image shows in OBS's preview within ~1–2 s of adding the
  source. If not, test the URL first with
  `ffplay -rtsp_transport tcp rtsp://<phone-ip>:8554/<credential>`.
- **Method B:** open the Windows **Camera** app or
  `https://webcamtests.com` and select "OBS Virtual Camera" — you should see the
  phone feed.

# WiCam Architecture & Technical Decisions

## 1. Goal and constraints

Stream the phone's **real camera frames** (not a screen mirror) to a Windows PC
over **local Wi-Fi**, with low latency, hardware H.264 encoding, no transcoding
on the PC, and first-class **OBS Studio** support — all offline, no cloud.

## 2. Protocol choice: RTSP + H.264/RTP

We evaluated WebRTC, RTSP, and SRT.

| Criterion | WebRTC | **RTSP/RTP (chosen)** | SRT |
|---|---|---|---|
| Latency on LAN | Lowest (~50–100 ms) | Low (~120–200 ms) | Low |
| OBS native source | ✗ needs a browser-source bridge | ✅ Media Source takes `rtsp://` | ✗ needs a plugin |
| FFmpeg/PyAV reads it directly | partial (aiortc) | ✅ native | ✅ native |
| Separate signaling server | ✅ required (SDP exchange) | ✗ RTSP *is* signaling | ✗ |
| H.264 passthrough (no transcode) | hard (often VP8/VP9) | ✅ | ✅ |
| Implementation complexity | High | Medium | Medium |

**Decision: RTSP.** OBS integration (requirement #3) is the deciding factor:
OBS reads an `rtsp://` URL directly. RTSP needs no signaling server, runs fully
offline, and passes H.264 through untranscoded. WebRTC would shave latency but
cannot feed OBS without a browser-source bridge that re-adds latency, and needs
signaling infrastructure. SRT has no native OBS source either.

Transport: **RTP over interleaved TCP by default** (reliable, no UDP-port or
firewall negotiation, works through most Wi-Fi AP client isolation quirks) with
**UDP selectable** for the lowest latency. FFmpeg/PyAV default to UDP for RTSP,
so the server implements both.

## 3. Android pipeline

```
CameraX                         MediaCodec (HW H.264)         RTSP/RTP
┌────────────────────┐          ┌───────────────────┐        ┌────────────────────────┐
│ Preview  ──────────┼─▶ screen │ byte-buffer input │        │ RtpH264Packetizer       │
│ ImageAnalysis ─────┼─▶ YUV ──▶│ COLOR_FormatYUV420 │ Annex-B│  (RFC 6184, FU-A)       │
│ (YUV_420_888)      │          │ Flexible           ├───────▶│ RtspServer (OPTIONS..   │
└────────────────────┘          └───────────────────┘        │  DESCRIBE/SETUP/PLAY)   │
                                                              └────────────────────────┘
```

Key decisions:

- **Camera → encoder via `ImageAnalysis` byte-buffers**, copied into
  `MediaCodec.getInputImage()` with stride-aware plane copying. This is
  deterministic and avoids a fragile GLES surface fan-out. The cost is one CPU
  YUV copy per frame, which is fine for 720p/1080p30. (A GLES zero-copy path is
  a future optimization; the code is structured so the encoder is isolated.)
- **Encoder created at the *actual* frame size.** CameraX resolution is a
  *request*, not a guarantee, so the encoder is started lazily from the first
  frame's real dimensions — preventing any size/stride mismatch.
- **Constrained Baseline profile → no B-frames.** With no frame reordering,
  PTS == DTS, so the RTP 90 kHz timestamp mapping is correct and simple. It also
  maximizes decoder compatibility.
- **Low latency:** `KEY_LOW_LATENCY` on Android 11+, short GOP (2 s), CBR,
  `TCP_NODELAY` on the server socket, and an **IDR on client connect**
  (`PARAMETER_KEY_REQUEST_SYNC_FRAME`) so new viewers lock on immediately.
- **1080p60 is capability-gated.** It is offered in the UI but depends on the
  device's camera + encoder; it is never promised. 30 fps modes are the safe
  defaults.
- **Foreground service** owns the pipeline and is a `LifecycleOwner`, so CameraX
  keeps running when the UI is backgrounded.

See [`PROTOCOL.md`](PROTOCOL.md) for the exact RTSP/RTP wire format.

## 4. Windows pipeline

```
Discovery (mDNS)                 PyAV (libav/FFmpeg)              Outputs
┌───────────────┐   rtsp://      ┌─────────────────────┐   ┌─▶ PySide6 live preview
│ _wicam._tcp   ├───────────────▶│ demux H.264 packets │   │
│ or manual IP  │                │ (measure bitrate)   ├───┤
└───────────────┘                │ decode → RGB frames ├───┴─▶ pyvirtualcam ─▶ OBS Virtual Camera
                                 └─────────────────────┘        (Method B)
```

- **PyAV (FFmpeg bindings), not a subprocess.** PyAV exposes compressed packet
  sizes (→ **real** network bitrate), PTS (→ stream-delay estimate), and decoded
  frames as ndarrays — no fragile stderr parsing, no process management. "Use
  FFmpeg for video processing; OpenCV only where necessary" is satisfied: PyAV
  *is* FFmpeg, and OpenCV is not needed.
- **Decode once.** The decode exists only for the live preview and the virtual
  camera. OBS Method A reads the `rtsp://` URL itself and doesn't go through this
  app at all — so there is no double work for the OBS-direct path.
- **Threading:** the receiver runs on its own thread; frames reach the GUI via a
  thread-safe Qt signal and the virtual camera via its own worker thread so the
  blocking `send()`/`sleep_until_next_frame()` never stalls the UI.
- **Reconnect:** on EOF/error the receiver backs off and reconnects while the
  user hasn't explicitly disconnected.

## 5. Discovery & pairing

- The phone advertises `_wicam._tcp.` via Android NSD with TXT records
  (`path`=`/token`, `name`, `v`). The desktop browses with `zeroconf`.
- Pairing (optional, on by default): the phone shows a **QR** encoding
  `wicam://connect?ip=…&port=…&token=…&pin=…&name=…` and a **6-digit PIN**.
- The RTSP path carries the credential. The phone accepts **either the token
  (from the QR) or the PIN (typed on the desktop)**, so both flows work.

## 6. Control channel

A tiny line-based TCP protocol on **port 8555** lets the desktop change the
phone's capture quality/bitrate while streaming (`WICAM QUALITY 720p30`,
`WICAM BITRATE 4000`, `WICAM PING`). The phone owns capture quality; this is how
the desktop "change quality" control reaches it.

## 7. Security

- **LAN only.** No cloud, no account, no analytics, no outbound connections.
- Pairing is a **light gate** against other devices on the same Wi-Fi casually
  connecting — not transport security. RTP is not encrypted.
- **Do not expose ports 8554/8555 to the internet.** No UPnP/port-forwarding is
  performed or recommended.
- Incoming RTSP requests are validated: unknown methods are rejected, and
  DESCRIBE/SETUP/PLAY require a valid credential when pairing is enabled. The
  control channel only accepts a small known command set.

## 8. Ports

| Port | Proto | Purpose |
|---|---|---|
| 8554 | TCP (RTSP; RTP interleaved) / UDP (RTP) | Video stream |
| 8555 | TCP | Quality/bitrate control |
| 5353 | UDP (mDNS) | Service discovery |

# WiCam Wire Protocol

This document describes the exact on-the-wire formats so the stream is
interoperable with standard tools (FFmpeg, VLC, OBS) and so the implementation
can be audited.

## 1. RTSP (RFC 2326 subset)

The phone runs an RTSP server on TCP **8554**. Supported methods:

| Method | Purpose |
|---|---|
| `OPTIONS` | Capability probe. Returns the `Public:` method list. |
| `DESCRIBE` | Returns the SDP (see §2). Requires a valid credential if pairing is on. |
| `SETUP` | Negotiates transport (interleaved TCP or UDP). Returns a `Session` id. |
| `PLAY` | Starts the RTP flow. Triggers an IDR so the client locks on fast. |
| `PAUSE` | Stops the RTP flow without tearing down. |
| `TEARDOWN` | Ends the session. |
| `GET_PARAMETER` / `SET_PARAMETER` | Keep-alive / no-op. |

Credential: the request URL path segment, e.g.
`rtsp://192.168.1.50:8554/ab12cd34ef`. The server accepts either the opaque
**token** (from the pairing QR) or the **PIN**. With pairing off, any path is
accepted.

### Transport negotiation (SETUP)

- **Interleaved TCP (default, reliable):**
  `Transport: RTP/AVP/TCP;unicast;interleaved=0-1`
  RTP travels on the RTSP TCP connection, framed as
  `0x24 <channel:1> <length:2 BE> <RTP packet>`. RTP uses channel 0, RTCP 1.
- **UDP (lowest latency):**
  `Transport: RTP/AVP;unicast;client_port=5000-5001`
  The server replies with its own `server_port` pair and sends RTP to the
  client's RTP port.

## 2. SDP (DESCRIBE body)

```
v=0
o=- 0 0 IN IP4 <phone-ip>
s=WiCam
c=IN IP4 <phone-ip>
t=0 0
a=tool:WiCam
m=video 0 RTP/AVP 96
a=rtpmap:96 H264/90000
a=fmtp:96 packetization-mode=1;profile-level-id=<hex>;sprop-parameter-sets=<SPS b64>,<PPS b64>
a=control:trackID=0
```

- `profile-level-id` is the 3 bytes of the SPS after its NAL header
  (profile_idc, constraint flags, level_idc), hex-encoded.
- `sprop-parameter-sets` carries the base64 SPS and PPS so a decoder can
  initialize before the first in-band parameter sets arrive.

## 3. RTP (RFC 3550) + H.264 payload (RFC 6184)

- Payload type **96**, clock rate **90 000 Hz**.
- 12-byte header: V=2, P=0, X=0, CC=0; M (marker) set on the **last packet of an
  access unit**; sequence number increments per packet; timestamp =
  `presentation_time_us × 90 / 1000` (mod 2³²); constant random SSRC per session.

### Packetization (packetization-mode = 1)

The encoder emits Annex-B (`00 00 00 01` start codes). Each access unit is split
into NAL units:

- **Single NAL unit packet** when the NAL fits in one RTP payload (≤ ~1400 B):
  the NAL (including its 1-byte header) is the RTP payload as-is.
- **FU-A fragmentation** (NAL type 28) when it doesn't:
  - *FU indicator* byte = original `F|NRI` bits with type = 28.
  - *FU header* byte = `S|E|R` + original NAL type; `S`=1 on the first fragment,
    `E`=1 on the last.
  - Fragment payload = NAL bytes **excluding** the original 1-byte header.
  - The RTP marker bit is set on the last fragment of the last NAL of the AU.

SPS/PPS (types 7/8) are delivered both via `sprop-parameter-sets` and in-band
before each IDR (they are part of the codec-config access unit the encoder
emits, and are re-sent on the IDR requested at client connect).

## 4. mDNS / DNS-SD

- Service type: `_wicam._tcp.` on port 8554.
- TXT records: `path=/<token>` (or `/`), `name=<device model>`, `v=1`.

## 5. Control channel (WiCam-specific)

Line-based TCP on **8555**, UTF-8, `\n`-terminated. One request → one response.

| Request | Response |
|---|---|
| `WICAM PING` | `PONG` |
| `WICAM QUALITY <480p30\|720p30\|1080p30\|1080p60>` | `OK` / `ERR unknown_quality` |
| `WICAM BITRATE <kbps>` | `OK` / `ERR bad_bitrate` / `ERR bitrate_out_of_range` |

Anything not matching `WICAM <known-command>` is rejected, so the channel cannot
be used as a generic relay.

## 6. Interop quick test

```bash
# Play the stream with ffplay (TCP transport, low latency):
ffplay -rtsp_transport tcp -fflags nobuffer -flags low_delay \
       rtsp://<phone-ip>:8554/<credential>

# Or VLC:
vlc rtsp://<phone-ip>:8554/<credential>
```

"""Client for the phone's lightweight TCP control channel.

Lets the desktop request a capture-quality or bitrate change on the phone while
streaming. Best-effort with a short timeout; failures are reported, never fatal.
"""
from __future__ import annotations

import socket

# Desktop-side quality tokens must match ControlServer.qualityToken on Android.
QUALITY_TOKENS = {
    "480p · 30 fps": "480p30",
    "720p · 30 fps": "720p30",
    "1080p · 30 fps": "1080p30",
    "1080p · 60 fps": "1080p60",
}


def _send_line(host: str, port: int, line: str, timeout: float = 3.0) -> str:
    with socket.create_connection((host, port), timeout=timeout) as sock:
        sock.settimeout(timeout)
        sock.sendall((line + "\n").encode("utf-8"))
        data = sock.recv(256)
    return data.decode("utf-8", errors="replace").strip()


def set_quality(host: str, port: int, quality_token: str) -> tuple[bool, str]:
    """Requests a capture quality. Returns (ok, message)."""
    try:
        resp = _send_line(host, port, f"WICAM QUALITY {quality_token}")
        return resp == "OK", resp
    except OSError as exc:
        return False, f"{type(exc).__name__}: {exc}"


def set_bitrate(host: str, port: int, kbps: int) -> tuple[bool, str]:
    try:
        resp = _send_line(host, port, f"WICAM BITRATE {int(kbps)}")
        return resp == "OK", resp
    except OSError as exc:
        return False, f"{type(exc).__name__}: {exc}"


def ping(host: str, port: int) -> bool:
    try:
        return _send_line(host, port, "WICAM PING") == "PONG"
    except OSError:
        return False

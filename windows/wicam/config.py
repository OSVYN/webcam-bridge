"""Persistent application configuration and the connection model.

The config is stored as JSON under the user's home directory so settings
(last device, transport, virtual-camera preference) survive restarts.
"""
from __future__ import annotations

import json
import os
from dataclasses import dataclass, asdict, field
from pathlib import Path
from typing import Optional
from urllib.parse import urlparse, parse_qs

DEFAULT_RTSP_PORT = 8554
DEFAULT_CONTROL_PORT = 8555
CONFIG_PATH = Path(os.path.expanduser("~")) / ".wicam" / "config.json"


@dataclass
class ConnectionInfo:
    """Everything needed to connect to a phone and build its RTSP URL."""
    host: str = ""
    port: int = DEFAULT_RTSP_PORT
    credential: str = ""          # token or PIN placed in the RTSP path
    control_port: int = DEFAULT_CONTROL_PORT
    name: str = ""

    def rtsp_url(self) -> str:
        """Builds the rtsp:// URL. Credential (if any) becomes the path segment."""
        path = f"/{self.credential}" if self.credential else "/"
        return f"rtsp://{self.host}:{self.port}{path}"

    def is_valid(self) -> bool:
        return bool(self.host) and 0 < self.port < 65536

    @staticmethod
    def from_wicam_uri(uri: str) -> Optional["ConnectionInfo"]:
        """Parses a `wicam://connect?ip=..&port=..&token=..&pin=..&name=..` URI
        (the payload encoded in the phone's pairing QR code).

        The token is preferred as the path credential; the PIN is accepted by
        the phone as an alternative, so either works.
        """
        try:
            parsed = urlparse(uri)
            if parsed.scheme != "wicam":
                return None
            q = parse_qs(parsed.query)
            ip = q.get("ip", [""])[0]
            if not ip:
                return None
            port = int(q.get("port", [str(DEFAULT_RTSP_PORT)])[0] or DEFAULT_RTSP_PORT)
            token = q.get("token", [""])[0]
            pin = q.get("pin", [""])[0]
            name = q.get("name", [""])[0]
            return ConnectionInfo(
                host=ip,
                port=port,
                credential=token or pin,
                name=name,
            )
        except (ValueError, KeyError):
            return None


@dataclass
class AppConfig:
    last_connection: ConnectionInfo = field(default_factory=ConnectionInfo)
    rtsp_transport: str = "tcp"        # "tcp" (reliable) or "udp" (lowest latency)
    auto_reconnect: bool = True
    enable_virtual_camera: bool = False
    virtual_camera_fps: int = 30
    start_fullscreen: bool = False

    def save(self, path: Path = CONFIG_PATH) -> None:
        path.parent.mkdir(parents=True, exist_ok=True)
        with open(path, "w", encoding="utf-8") as fh:
            json.dump(self._to_dict(), fh, indent=2)

    def _to_dict(self) -> dict:
        d = asdict(self)
        return d

    @classmethod
    def load(cls, path: Path = CONFIG_PATH) -> "AppConfig":
        if not path.exists():
            return cls()
        try:
            with open(path, "r", encoding="utf-8") as fh:
                data = json.load(fh)
            conn = ConnectionInfo(**data.get("last_connection", {}))
            return cls(
                last_connection=conn,
                rtsp_transport=data.get("rtsp_transport", "tcp"),
                auto_reconnect=data.get("auto_reconnect", True),
                enable_virtual_camera=data.get("enable_virtual_camera", False),
                virtual_camera_fps=data.get("virtual_camera_fps", 30),
                start_fullscreen=data.get("start_fullscreen", False),
            )
        except (json.JSONDecodeError, TypeError, ValueError):
            return cls()

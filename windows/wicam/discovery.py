"""mDNS / DNS-SD discovery of WiCam phones on the local network.

The Android app advertises `_wicam._tcp.` with TXT records carrying the stream
path (token) and a human-readable name. This module browses for that service
and reports discovered devices as :class:`ConnectionInfo` objects.
"""
from __future__ import annotations

import threading
from typing import Callable, Dict, List

from zeroconf import ServiceBrowser, ServiceListener, Zeroconf

from .config import ConnectionInfo

SERVICE_TYPE = "_wicam._tcp.local."


def _decode_txt(properties: dict, key: str, default: str = "") -> str:
    """TXT properties arrive as bytes->bytes; decode defensively."""
    raw = properties.get(key.encode("utf-8"))
    if raw is None:
        return default
    if isinstance(raw, bytes):
        try:
            return raw.decode("utf-8")
        except UnicodeDecodeError:
            return default
    return str(raw)


class DeviceDiscovery(ServiceListener):
    """Browses for WiCam services and invokes a callback on changes.

    The callback runs on a Zeroconf background thread; UI code should marshal
    onto the GUI thread (the Qt layer does this via a queued signal).
    """

    def __init__(self, on_change: Callable[[List[ConnectionInfo]], None]):
        self._on_change = on_change
        self._devices: Dict[str, ConnectionInfo] = {}
        self._lock = threading.Lock()
        self._zc: Zeroconf | None = None
        self._browser: ServiceBrowser | None = None

    def start(self) -> None:
        if self._zc is not None:
            return
        self._zc = Zeroconf()
        self._browser = ServiceBrowser(self._zc, SERVICE_TYPE, self)

    def stop(self) -> None:
        if self._browser is not None:
            self._browser.cancel()
            self._browser = None
        if self._zc is not None:
            self._zc.close()
            self._zc = None
        with self._lock:
            self._devices.clear()

    def devices(self) -> List[ConnectionInfo]:
        with self._lock:
            return list(self._devices.values())

    # ---- ServiceListener callbacks --------------------------------------

    def add_service(self, zc: Zeroconf, type_: str, name: str) -> None:
        self._resolve(zc, type_, name)

    def update_service(self, zc: Zeroconf, type_: str, name: str) -> None:
        self._resolve(zc, type_, name)

    def remove_service(self, zc: Zeroconf, type_: str, name: str) -> None:
        with self._lock:
            self._devices.pop(name, None)
        self._emit()

    def _resolve(self, zc: Zeroconf, type_: str, name: str) -> None:
        info = zc.get_service_info(type_, name, timeout=2000)
        if info is None:
            return
        addresses = info.parsed_addresses()
        if not addresses:
            return
        # Prefer IPv4.
        host = next((a for a in addresses if ":" not in a), addresses[0])
        props = info.properties or {}
        path = _decode_txt(props, "path", "/")
        credential = path.lstrip("/")
        display = _decode_txt(props, "name", name.split(".")[0])

        conn = ConnectionInfo(
            host=host,
            port=info.port or 8554,
            credential=credential,
            name=display,
        )
        with self._lock:
            self._devices[name] = conn
        self._emit()

    def _emit(self) -> None:
        self._on_change(self.devices())

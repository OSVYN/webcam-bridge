"""Rolling stream statistics: FPS, network bitrate, and a stream-delay estimate.

Thread-safe; the receiver thread feeds samples and the UI thread reads
snapshots.
"""
from __future__ import annotations

import threading
import time
from dataclasses import dataclass


@dataclass
class StatsSnapshot:
    fps: float = 0.0
    bitrate_kbps: float = 0.0
    width: int = 0
    height: int = 0
    delay_ms: float = 0.0          # how far behind real-time the latest frame is (est.)
    quality: str = "—"             # Excellent / Good / Fair / Poor
    reconnects: int = 0


class StreamStats:
    def __init__(self, window_seconds: float = 1.0):
        self._window = window_seconds
        self._lock = threading.Lock()
        self._frame_times: list[float] = []
        self._byte_samples: list[tuple[float, int]] = []  # (time, bytes)
        self._width = 0
        self._height = 0
        self._delay_ms = 0.0
        self._reconnects = 0
        # Baselines for the delay estimate.
        self._wall_start: float | None = None
        self._media_start: float | None = None

    def reset_stream(self) -> None:
        with self._lock:
            self._frame_times.clear()
            self._byte_samples.clear()
            self._wall_start = None
            self._media_start = None
            self._delay_ms = 0.0

    def record_packet_bytes(self, nbytes: int) -> None:
        now = time.monotonic()
        with self._lock:
            self._byte_samples.append((now, nbytes))
            self._trim(now)

    def record_frame(self, width: int, height: int, media_time: float | None) -> None:
        now = time.monotonic()
        with self._lock:
            self._frame_times.append(now)
            self._width = width
            self._height = height
            if media_time is not None:
                if self._wall_start is None:
                    self._wall_start = now
                    self._media_start = media_time
                else:
                    wall_elapsed = now - self._wall_start
                    media_elapsed = media_time - (self._media_start or 0.0)
                    # Positive => we are behind real time (buffering / drift).
                    self._delay_ms = max(0.0, (wall_elapsed - media_elapsed) * 1000.0)
            self._trim(now)

    def record_reconnect(self) -> None:
        with self._lock:
            self._reconnects += 1

    def _trim(self, now: float) -> None:
        cutoff = now - self._window
        self._frame_times = [t for t in self._frame_times if t >= cutoff]
        self._byte_samples = [(t, b) for (t, b) in self._byte_samples if t >= cutoff]

    def snapshot(self) -> StatsSnapshot:
        now = time.monotonic()
        with self._lock:
            self._trim(now)
            fps = len(self._frame_times) / self._window
            total_bytes = sum(b for _, b in self._byte_samples)
            bitrate_kbps = (total_bytes * 8 / 1000.0) / self._window
            quality = self._quality(fps, self._reconnects)
            return StatsSnapshot(
                fps=round(fps, 1),
                bitrate_kbps=round(bitrate_kbps, 1),
                width=self._width,
                height=self._height,
                delay_ms=round(self._delay_ms, 1),
                quality=quality,
                reconnects=self._reconnects,
            )

    @staticmethod
    def _quality(fps: float, reconnects: int) -> str:
        if fps <= 0.5:
            return "—"
        if fps >= 25 and reconnects == 0:
            return "Excellent"
        if fps >= 20:
            return "Good"
        if fps >= 12:
            return "Fair"
        return "Poor"

"""RTSP/H.264 stream receiver built on PyAV (libav* / FFmpeg bindings).

Design goals:
  * Decode H.264 once (for the live preview and the virtual camera) and never
    re-encode. OBS Studio reads the same rtsp:// URL directly (Method A), so
    this decode path exists only to show a preview and to feed the virtual
    camera (Method B).
  * Measure *real* network bitrate from compressed packet sizes (PyAV exposes
    them), FPS from decoded-frame cadence, and a stream-delay estimate from
    media PTS vs wall clock.
  * Survive transient Wi-Fi drops: on error/EOF, back off and reconnect while
    the user has not explicitly disconnected.

This module is framework-agnostic (plain callbacks) so it can be unit-tested
without Qt. The Qt layer adapts the callbacks to signals.
"""
from __future__ import annotations

import threading
import time
from enum import Enum
from typing import Callable, Optional

import av  # PyAV
import numpy as np

from .stats import StreamStats, StatsSnapshot


class ConnectionState(str, Enum):
    IDLE = "idle"
    CONNECTING = "connecting"
    CONNECTED = "connected"
    RECONNECTING = "reconnecting"
    DISCONNECTED = "disconnected"
    ERROR = "error"


FrameCallback = Callable[[np.ndarray], None]
StateCallback = Callable[[ConnectionState, str], None]


class StreamReceiver:
    def __init__(
        self,
        frame_callback: FrameCallback,
        state_callback: StateCallback,
        *,
        transport: str = "tcp",
        auto_reconnect: bool = True,
        reconnect_backoff_s: float = 1.5,
        open_timeout_s: float = 8.0,
    ):
        self._frame_cb = frame_callback
        self._state_cb = state_callback
        self._transport = transport
        self._auto_reconnect = auto_reconnect
        self._backoff = reconnect_backoff_s
        self._open_timeout = open_timeout_s

        self.stats = StreamStats()
        self._thread: Optional[threading.Thread] = None
        self._stop_event = threading.Event()
        self._url: str = ""
        self._state = ConnectionState.IDLE

    @property
    def state(self) -> ConnectionState:
        return self._state

    def snapshot(self) -> StatsSnapshot:
        return self.stats.snapshot()

    def start(self, url: str) -> None:
        self.stop()
        self._url = url
        self._stop_event.clear()
        self._thread = threading.Thread(target=self._run, name="wicam-receiver", daemon=True)
        self._thread.start()

    def stop(self) -> None:
        self._stop_event.set()
        t = self._thread
        if t is not None and t.is_alive() and t is not threading.current_thread():
            t.join(timeout=3.0)
        self._thread = None
        if self._state not in (ConnectionState.IDLE,):
            self._set_state(ConnectionState.DISCONNECTED, "Disconnected")

    # ---- worker ---------------------------------------------------------

    def _set_state(self, state: ConnectionState, message: str = "") -> None:
        self._state = state
        try:
            self._state_cb(state, message)
        except Exception:
            pass

    def _av_options(self) -> dict:
        # Low-latency reader options. `rtsp_transport` selects TCP (reliable,
        # default) or UDP (lowest latency). `max_delay`/`fflags nobuffer`/
        # `flags low_delay` keep buffering minimal.
        opts = {
            "rtsp_transport": self._transport,
            "max_delay": "500000",          # 0.5s in microseconds
            "fflags": "nobuffer",
            "flags": "low_delay",
            "reorder_queue_size": "0",
            "stimeout": str(int(self._open_timeout * 1_000_000)),  # socket timeout (us)
        }
        return opts

    def _run(self) -> None:
        while not self._stop_event.is_set():
            try:
                self._set_state(ConnectionState.CONNECTING, f"Connecting to {self._url}")
                self._open_and_read()
                # Clean EOF.
                if self._stop_event.is_set():
                    break
            except Exception as exc:  # noqa: BLE001 - we want to catch all av errors
                if self._stop_event.is_set():
                    break
                self._set_state(ConnectionState.ERROR, f"{type(exc).__name__}: {exc}")

            if not self._auto_reconnect or self._stop_event.is_set():
                break
            self.stats.record_reconnect()
            self._set_state(ConnectionState.RECONNECTING, "Reconnecting…")
            # Interruptible backoff.
            self._stop_event.wait(self._backoff)

        if not self._stop_event.is_set():
            self._set_state(ConnectionState.DISCONNECTED, "Stream ended")

    def _open_and_read(self) -> None:
        container = av.open(self._url, options=self._av_options(), timeout=self._open_timeout)
        try:
            video_stream = container.streams.video[0]
            video_stream.thread_type = "AUTO"
            self.stats.reset_stream()
            self._set_state(ConnectionState.CONNECTED, "Connected")

            for packet in container.demux(video_stream):
                if self._stop_event.is_set():
                    break
                if packet.size:
                    self.stats.record_packet_bytes(packet.size)
                for frame in packet.decode():
                    if self._stop_event.is_set():
                        break
                    img = frame.to_ndarray(format="rgb24")
                    h, w = img.shape[0], img.shape[1]
                    media_time = float(frame.time) if frame.time is not None else None
                    self.stats.record_frame(w, h, media_time)
                    try:
                        self._frame_cb(img)
                    except Exception:
                        pass
        finally:
            container.close()

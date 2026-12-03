"""Windows virtual-camera output (Method B) via pyvirtualcam.

IMPORTANT / HONEST NOTE
-----------------------
pyvirtualcam does NOT create a camera device by itself. On Windows it writes
frames into an *existing* virtual-camera backend — in practice the
**OBS Virtual Camera**, which is installed and registered when you install
OBS Studio (>= 26.1) and click "Start Virtual Camera" once. Other supported
backends are Unity Capture.

So the chain is:
    WiCam (this app)  --RGB frames-->  pyvirtualcam  -->  "OBS Virtual Camera"
                                                            device
    ... which then appears as a webcam named "OBS Virtual Camera" in Zoom,
    Teams, Chrome, etc.

If no backend is installed, creating the camera raises RuntimeError, which the
UI surfaces with setup guidance. This module never pretends a device exists
when it does not.
"""
from __future__ import annotations

import logging
import threading
from typing import Callable, Optional

import numpy as np

logger = logging.getLogger(__name__)


class VirtualCameraError(RuntimeError):
    pass


class VirtualCamera:
    def __init__(self) -> None:
        self._cam = None
        self._width = 0
        self._height = 0
        self._fps = 30
        self._device_name: str = ""

    @property
    def is_running(self) -> bool:
        return self._cam is not None

    @property
    def device_name(self) -> str:
        return self._device_name

    def start(self, width: int, height: int, fps: int = 30) -> None:
        """(Re)starts the virtual camera at the given dimensions.

        Raises VirtualCameraError if no backend is available (e.g. OBS not
        installed), with a message suitable for display.
        """
        try:
            import pyvirtualcam  # imported lazily so the app runs without it
        except ImportError as exc:
            raise VirtualCameraError(
                "pyvirtualcam is not installed. Install it with "
                "`pip install pyvirtualcam`."
            ) from exc

        self.stop()
        try:
            # fmt=RGB matches the frames produced by the receiver.
            self._cam = pyvirtualcam.Camera(
                width=width,
                height=height,
                fps=fps,
                fmt=pyvirtualcam.PixelFormat.RGB,
            )
        except Exception as exc:  # pyvirtualcam raises RuntimeError on no backend
            raise VirtualCameraError(
                "Could not start a virtual camera. Install OBS Studio (>= 26.1) "
                "and click 'Start Virtual Camera' once so the 'OBS Virtual "
                "Camera' device is registered, then try again.\n"
                f"Underlying error: {exc}"
            ) from exc

        self._width = width
        self._height = height
        self._fps = fps
        self._device_name = getattr(self._cam, "device", "virtual camera")
        logger.info("virtual camera started: %s %dx%d@%d",
                    self._device_name, width, height, fps)

    def send(self, frame_rgb: np.ndarray) -> None:
        """Sends one RGB frame. Recreates the device if the size changed."""
        if self._cam is None:
            return
        h, w = frame_rgb.shape[0], frame_rgb.shape[1]
        if w != self._width or h != self._height:
            # Source resolution changed (e.g. the phone switched quality).
            self.start(w, h, self._fps)
        try:
            self._cam.send(frame_rgb)
            self._cam.sleep_until_next_frame()
        except Exception as exc:  # noqa: BLE001
            logger.warning("virtual camera send failed: %s", exc)

    def stop(self) -> None:
        if self._cam is not None:
            try:
                self._cam.close()
            except Exception:  # noqa: BLE001
                pass
            self._cam = None
            self._device_name = ""


class VirtualCameraWorker:
    """Runs a :class:`VirtualCamera` on its own thread.

    The receiver thread calls :meth:`submit` with the latest frame (cheap,
    non-blocking); the worker thread performs the blocking
    ``send()`` + ``sleep_until_next_frame()`` so neither the GUI nor the
    receiver is stalled. It always sends the *latest* frame, dropping stale
    ones to stay real-time.
    """

    def __init__(self, fps: int = 30,
                 on_error: Optional[Callable[[str], None]] = None,
                 on_started: Optional[Callable[[str], None]] = None):
        self._fps = fps
        self._on_error = on_error
        self._on_started = on_started
        self._cam = VirtualCamera()
        self._latest: Optional[np.ndarray] = None
        self._lock = threading.Lock()
        self._frame_available = threading.Event()
        self._stop = threading.Event()
        self._thread: Optional[threading.Thread] = None

    @property
    def is_running(self) -> bool:
        return self._thread is not None and self._thread.is_alive()

    def start(self) -> None:
        if self.is_running:
            return
        self._stop.clear()
        self._thread = threading.Thread(target=self._run, name="wicam-vcam", daemon=True)
        self._thread.start()

    def submit(self, frame_rgb: np.ndarray) -> None:
        with self._lock:
            self._latest = frame_rgb
        self._frame_available.set()

    def _run(self) -> None:
        started = False
        while not self._stop.is_set():
            if not self._frame_available.wait(timeout=0.5):
                continue
            self._frame_available.clear()
            with self._lock:
                frame = self._latest
            if frame is None:
                continue
            try:
                if not self._cam.is_running:
                    self._cam.start(frame.shape[1], frame.shape[0], self._fps)
                    started = True
                    if self._on_started:
                        self._on_started(self._cam.device_name)
                self._cam.send(frame)
            except VirtualCameraError as exc:
                if self._on_error:
                    self._on_error(str(exc))
                break
            except Exception as exc:  # noqa: BLE001
                if self._on_error:
                    self._on_error(str(exc))
                break
        self._cam.stop()

    def stop(self) -> None:
        self._stop.set()
        self._frame_available.set()
        t = self._thread
        if t is not None and t.is_alive() and t is not threading.current_thread():
            t.join(timeout=2.0)
        self._thread = None

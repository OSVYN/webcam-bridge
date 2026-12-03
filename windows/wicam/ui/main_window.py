"""Main application window: preview + control panel, wiring all subsystems."""
from __future__ import annotations

import threading

from PySide6.QtCore import QObject, Qt, QTimer, Signal, Slot
from PySide6.QtGui import QKeySequence, QShortcut
from PySide6.QtWidgets import (
    QHBoxLayout,
    QLabel,
    QMainWindow,
    QScrollArea,
    QVBoxLayout,
    QWidget,
)

from ..config import AppConfig, ConnectionInfo, DEFAULT_CONTROL_PORT
from ..discovery import DeviceDiscovery
from ..stream import control
from ..stream.receiver import ConnectionState, StreamReceiver
from ..virtualcam.virtual_camera import VirtualCameraWorker
from .connection_panel import ConnectionPanel
from .theme import STYLESHEET
from .video_widget import VideoWidget


class _Bridge(QObject):
    """Marshals callbacks from background threads onto the GUI thread."""
    frame_ready = Signal(object)
    state_changed = Signal(object, str)
    devices_changed = Signal(object)
    control_result = Signal(bool, str)
    vcam_error = Signal(str)
    vcam_started = Signal(str)


class MainWindow(QMainWindow):
    def __init__(self, config: AppConfig):
        super().__init__()
        self.config = config
        self.setWindowTitle("WiCam")
        self.resize(1180, 680)
        self.setStyleSheet(STYLESHEET)

        self._bridge = _Bridge()
        self._vcam_worker: VirtualCameraWorker | None = None
        self._current_conn: ConnectionInfo | None = None
        self._panel_container: QWidget | None = None

        self.receiver = StreamReceiver(
            frame_callback=self._on_frame_threadsafe,
            state_callback=lambda s, m: self._bridge.state_changed.emit(s, m),
            transport=config.rtsp_transport,
            auto_reconnect=config.auto_reconnect,
        )
        self.discovery = DeviceDiscovery(
            on_change=lambda devices: self._bridge.devices_changed.emit(devices)
        )

        self._build_ui()
        self._connect_signals()

        self.discovery.start()
        if config.last_connection.is_valid():
            self.panel.set_connection_info(config.last_connection)

        # Poll stats for the UI.
        self._stats_timer = QTimer(self)
        self._stats_timer.timeout.connect(self._refresh_stats)
        self._stats_timer.start(500)

        if config.start_fullscreen:
            self._toggle_fullscreen()

    # ---- UI --------------------------------------------------------------

    def _build_ui(self) -> None:
        central = QWidget()
        layout = QHBoxLayout(central)
        layout.setContentsMargins(16, 16, 16, 16)
        layout.setSpacing(16)

        # Left: title + video preview.
        left = QVBoxLayout()
        left.setSpacing(10)
        title = QLabel("WiCam")
        title.setObjectName("Title")
        left.addWidget(title)
        self.video = VideoWidget()
        left.addWidget(self.video, 1)
        left_container = QWidget()
        left_container.setLayout(left)
        layout.addWidget(left_container, 1)

        # Right: scrollable control panel.
        self.panel = ConnectionPanel()
        scroll = QScrollArea()
        scroll.setWidgetResizable(True)
        scroll.setFixedWidth(360)
        scroll.setFrameShape(QScrollArea.Shape.NoFrame)
        scroll.setWidget(self.panel)
        scroll.setHorizontalScrollBarPolicy(Qt.ScrollBarPolicy.ScrollBarAlwaysOff)
        self._panel_container = scroll
        layout.addWidget(scroll)

        self.setCentralWidget(central)

        # Initialise settings widgets from config.
        self.panel.transport_combo.setCurrentText(self.config.rtsp_transport)
        self.panel.reconnect_check.setChecked(self.config.auto_reconnect)
        self.panel.vcam_check.setChecked(self.config.enable_virtual_camera)

        QShortcut(QKeySequence(Qt.Key.Key_F11), self, activated=self._toggle_fullscreen)
        QShortcut(QKeySequence(Qt.Key.Key_Escape), self, activated=self._exit_fullscreen)

    def _connect_signals(self) -> None:
        self._bridge.frame_ready.connect(self.video.set_frame)
        self._bridge.state_changed.connect(self._on_state)
        self._bridge.devices_changed.connect(self._on_devices)
        self._bridge.control_result.connect(self._on_control_result)
        self._bridge.vcam_error.connect(self._on_vcam_error)
        self._bridge.vcam_started.connect(
            lambda name: self.panel.set_vcam_status(f"Active: '{name}' — select it in your app.")
        )

        self.panel.connect_requested.connect(self._connect)
        self.panel.disconnect_requested.connect(self._disconnect)
        self.panel.refresh_requested.connect(self._refresh_discovery)
        self.panel.quality_change_requested.connect(self._request_quality)
        self.panel.transport_changed.connect(self._on_transport_changed)
        self.panel.autoreconnect_changed.connect(self._on_autoreconnect_changed)
        self.panel.virtualcam_toggled.connect(self._on_vcam_toggled)
        self.panel.fullscreen_requested.connect(self._toggle_fullscreen)

    # ---- threadsafe frame fan-out ---------------------------------------

    def _on_frame_threadsafe(self, frame) -> None:
        # Runs on the receiver thread. Emit to the GUI preview and feed the
        # virtual camera worker directly (cheap, non-blocking).
        self._bridge.frame_ready.emit(frame)
        worker = self._vcam_worker
        if worker is not None and worker.is_running:
            worker.submit(frame)

    # ---- connection actions ---------------------------------------------

    @Slot(object)
    def _connect(self, info: ConnectionInfo) -> None:
        self._current_conn = info
        self.config.last_connection = info
        self.receiver.start(info.rtsp_url())

    @Slot()
    def _disconnect(self) -> None:
        self.receiver.stop()
        self.video.clear()

    @Slot()
    def _refresh_discovery(self) -> None:
        self.discovery.stop()
        self.discovery.start()

    @Slot(object, str)
    def _on_state(self, state: ConnectionState, message: str) -> None:
        self.panel.set_state(state, message)
        if state in (ConnectionState.DISCONNECTED, ConnectionState.IDLE):
            self.video.clear()

    @Slot(object)
    def _on_devices(self, devices) -> None:
        self.panel.set_discovered(devices)

    def _refresh_stats(self) -> None:
        self.panel.set_stats(self.receiver.snapshot())

    # ---- quality control -------------------------------------------------

    @Slot(str)
    def _request_quality(self, token: str) -> None:
        conn = self._current_conn
        if conn is None:
            self.panel.set_state(self.receiver.state, "Connect first to change quality")
            return
        host = conn.host
        port = conn.control_port or DEFAULT_CONTROL_PORT

        def worker():
            ok, msg = control.set_quality(host, port, token)
            self._bridge.control_result.emit(ok, msg)

        threading.Thread(target=worker, daemon=True).start()

    @Slot(bool, str)
    def _on_control_result(self, ok: bool, msg: str) -> None:
        if ok:
            self.panel.set_state(self.receiver.state, "Quality change sent to phone")
        else:
            self.panel.set_state(self.receiver.state, f"Quality change failed: {msg}")

    # ---- settings --------------------------------------------------------

    @Slot(str)
    def _on_transport_changed(self, transport: str) -> None:
        self.config.rtsp_transport = transport
        self.receiver._transport = transport  # applied on next (re)connect
        if self.receiver.state in (ConnectionState.CONNECTED, ConnectionState.RECONNECTING):
            # Reconnect to apply immediately.
            if self._current_conn:
                self.receiver.start(self._current_conn.rtsp_url())

    @Slot(bool)
    def _on_autoreconnect_changed(self, enabled: bool) -> None:
        self.config.auto_reconnect = enabled
        self.receiver._auto_reconnect = enabled

    @Slot(bool)
    def _on_vcam_toggled(self, enabled: bool) -> None:
        self.config.enable_virtual_camera = enabled
        if enabled:
            self.panel.set_vcam_status("Starting virtual camera…")
            self._vcam_worker = VirtualCameraWorker(
                fps=self.config.virtual_camera_fps,
                on_error=lambda m: self._bridge.vcam_error.emit(m),
                on_started=lambda name: self._bridge.vcam_started.emit(name),
            )
            self._vcam_worker.start()
        else:
            if self._vcam_worker is not None:
                self._vcam_worker.stop()
                self._vcam_worker = None
            self.panel.set_vcam_status("")

    @Slot(str)
    def _on_vcam_error(self, message: str) -> None:
        self.panel.vcam_check.setChecked(False)
        self.panel.set_vcam_status(message)
        if self._vcam_worker is not None:
            self._vcam_worker.stop()
            self._vcam_worker = None

    # ---- fullscreen ------------------------------------------------------

    def _toggle_fullscreen(self) -> None:
        if self.isFullScreen():
            self._exit_fullscreen()
        else:
            if self._panel_container:
                self._panel_container.hide()
            self.showFullScreen()

    def _exit_fullscreen(self) -> None:
        if self.isFullScreen():
            if self._panel_container:
                self._panel_container.show()
            self.showNormal()

    # ---- lifecycle -------------------------------------------------------

    def closeEvent(self, event) -> None:  # noqa: N802
        try:
            self.receiver.stop()
            self.discovery.stop()
            if self._vcam_worker is not None:
                self._vcam_worker.stop()
            self.config.save()
        finally:
            super().closeEvent(event)

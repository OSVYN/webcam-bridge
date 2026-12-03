"""Right-hand control panel: discovery, manual connect, stats, settings."""
from __future__ import annotations

from typing import List, Optional

from PySide6.QtCore import Qt, Signal
from PySide6.QtWidgets import (
    QCheckBox,
    QComboBox,
    QFrame,
    QHBoxLayout,
    QLabel,
    QLineEdit,
    QListWidget,
    QListWidgetItem,
    QPushButton,
    QSpinBox,
    QVBoxLayout,
    QWidget,
)

from ..config import ConnectionInfo, DEFAULT_RTSP_PORT
from ..stream.control import QUALITY_TOKENS
from ..stream.receiver import ConnectionState
from ..stream.stats import StatsSnapshot
from .theme import AMBER, BLUE, GREEN, RED, TEXT_SECONDARY


def _card(title: str) -> tuple[QFrame, QVBoxLayout]:
    frame = QFrame()
    frame.setObjectName("Card")
    layout = QVBoxLayout(frame)
    layout.setContentsMargins(14, 14, 14, 14)
    layout.setSpacing(8)
    label = QLabel(title)
    label.setObjectName("SectionTitle")
    layout.addWidget(label)
    return frame, layout


class ConnectionPanel(QWidget):
    connect_requested = Signal(object)        # ConnectionInfo
    disconnect_requested = Signal()
    refresh_requested = Signal()
    quality_change_requested = Signal(str)    # quality token
    transport_changed = Signal(str)           # "tcp" | "udp"
    autoreconnect_changed = Signal(bool)
    virtualcam_toggled = Signal(bool)
    fullscreen_requested = Signal()

    def __init__(self, parent=None):
        super().__init__(parent)
        self._discovered: List[ConnectionInfo] = []
        self._connected = False
        self._build()

    def _build(self) -> None:
        root = QVBoxLayout(self)
        root.setContentsMargins(0, 0, 0, 0)
        root.setSpacing(12)

        # ---- Discovered devices ----
        dev_card, dev_layout = _card("Devices on your network")
        self.device_list = QListWidget()
        self.device_list.itemSelectionChanged.connect(self._on_device_selected)
        dev_layout.addWidget(self.device_list)
        refresh_btn = QPushButton("Refresh")
        refresh_btn.clicked.connect(self.refresh_requested.emit)
        dev_layout.addWidget(refresh_btn)
        root.addWidget(dev_card)

        # ---- Manual connection ----
        man_card, man_layout = _card("Manual connection")
        row = QHBoxLayout()
        self.host_edit = QLineEdit()
        self.host_edit.setPlaceholderText("192.168.1.50")
        self.port_spin = QSpinBox()
        self.port_spin.setRange(1, 65535)
        self.port_spin.setValue(DEFAULT_RTSP_PORT)
        self.port_spin.setFixedWidth(84)
        row.addWidget(self.host_edit, 1)
        row.addWidget(self.port_spin)
        man_layout.addLayout(row)
        self.pin_edit = QLineEdit()
        self.pin_edit.setPlaceholderText("PIN (from the phone, if pairing is on)")
        self.pin_edit.setMaxLength(32)
        man_layout.addWidget(self.pin_edit)
        root.addWidget(man_card)

        # ---- Connect / disconnect ----
        self.connect_btn = QPushButton("Connect")
        self.connect_btn.setObjectName("Primary")
        self.connect_btn.clicked.connect(self._on_connect_clicked)
        root.addWidget(self.connect_btn)

        # ---- Status ----
        status_card, status_layout = _card("Status")
        self.status_label = QLabel("Idle")
        self.status_label.setWordWrap(True)
        self.quality_indicator = QLabel("Connection quality: —")
        self.quality_indicator.setObjectName("Secondary")
        status_layout.addWidget(self.status_label)
        status_layout.addWidget(self.quality_indicator)
        root.addWidget(status_card)

        # ---- Live stats ----
        stats_card, stats_layout = _card("Live stats")
        self.res_label = self._stat_row(stats_layout, "Resolution", "—")
        self.fps_label = self._stat_row(stats_layout, "FPS", "—")
        self.bitrate_label = self._stat_row(stats_layout, "Bitrate", "—")
        self.delay_label = self._stat_row(stats_layout, "Stream delay (est.)", "—")
        root.addWidget(stats_card)

        # ---- Quality (sent to the phone) ----
        q_card, q_layout = _card("Capture quality (controls the phone)")
        self.quality_combo = QComboBox()
        for label in QUALITY_TOKENS:
            self.quality_combo.addItem(label)
        self.quality_combo.setCurrentText("720p · 30 fps")
        self.quality_combo.currentTextChanged.connect(self._on_quality_changed)
        q_layout.addWidget(self.quality_combo)
        hint = QLabel("Requires the phone's control channel (same Wi-Fi).")
        hint.setObjectName("Secondary")
        hint.setWordWrap(True)
        q_layout.addWidget(hint)
        root.addWidget(q_card)

        # ---- Settings ----
        set_card, set_layout = _card("Settings")
        tr_row = QHBoxLayout()
        tr_row.addWidget(QLabel("Transport"))
        self.transport_combo = QComboBox()
        self.transport_combo.addItems(["tcp", "udp"])
        self.transport_combo.currentTextChanged.connect(self.transport_changed.emit)
        tr_row.addWidget(self.transport_combo, 1)
        set_layout.addLayout(tr_row)

        self.reconnect_check = QCheckBox("Auto-reconnect after Wi-Fi drops")
        self.reconnect_check.setChecked(True)
        self.reconnect_check.toggled.connect(self.autoreconnect_changed.emit)
        set_layout.addWidget(self.reconnect_check)

        self.vcam_check = QCheckBox("Output to virtual camera (needs OBS)")
        self.vcam_check.toggled.connect(self.virtualcam_toggled.emit)
        set_layout.addWidget(self.vcam_check)
        self.vcam_status = QLabel("")
        self.vcam_status.setObjectName("Secondary")
        self.vcam_status.setWordWrap(True)
        set_layout.addWidget(self.vcam_status)

        self.fullscreen_btn = QPushButton("Fullscreen preview (F11)")
        self.fullscreen_btn.clicked.connect(self.fullscreen_requested.emit)
        set_layout.addWidget(self.fullscreen_btn)
        root.addWidget(set_card)

        root.addStretch(1)

    def _stat_row(self, layout: QVBoxLayout, label: str, value: str) -> QLabel:
        row = QHBoxLayout()
        lbl = QLabel(label)
        lbl.setObjectName("Secondary")
        val = QLabel(value)
        val.setObjectName("Mono")
        val.setAlignment(Qt.AlignmentFlag.AlignRight)
        row.addWidget(lbl)
        row.addStretch(1)
        row.addWidget(val)
        layout.addLayout(row)
        return val

    # ---- external updates ----------------------------------------------

    def set_discovered(self, devices: List[ConnectionInfo]) -> None:
        self._discovered = devices
        self.device_list.clear()
        for d in devices:
            text = f"{d.name or d.host}  ·  {d.host}:{d.port}"
            item = QListWidgetItem(text)
            item.setData(Qt.ItemDataRole.UserRole, d)
            self.device_list.addItem(item)

    def set_state(self, state: ConnectionState, message: str) -> None:
        colors = {
            ConnectionState.CONNECTED: GREEN,
            ConnectionState.CONNECTING: AMBER,
            ConnectionState.RECONNECTING: AMBER,
            ConnectionState.ERROR: RED,
            ConnectionState.DISCONNECTED: TEXT_SECONDARY,
            ConnectionState.IDLE: TEXT_SECONDARY,
        }
        color = colors.get(state, TEXT_SECONDARY)
        self.status_label.setText(f"<b style='color:{color}'>{state.value.title()}</b> — {message}")
        self._connected = state in (ConnectionState.CONNECTED, ConnectionState.CONNECTING,
                                    ConnectionState.RECONNECTING)
        self.connect_btn.setText("Disconnect" if self._connected else "Connect")
        self.connect_btn.setObjectName("Danger" if self._connected else "Primary")
        self.connect_btn.style().unpolish(self.connect_btn)
        self.connect_btn.style().polish(self.connect_btn)

    def set_stats(self, s: StatsSnapshot) -> None:
        self.res_label.setText(f"{s.width}×{s.height}" if s.width else "—")
        self.fps_label.setText(f"{s.fps:.1f}" if s.fps else "—")
        self.bitrate_label.setText(f"{s.bitrate_kbps:.0f} kbps" if s.bitrate_kbps else "—")
        self.delay_label.setText(f"{s.delay_ms:.0f} ms" if s.width else "—")
        self.quality_indicator.setText(f"Connection quality: {s.quality}")

    def set_vcam_status(self, text: str) -> None:
        self.vcam_status.setText(text)

    def set_connection_info(self, info: ConnectionInfo) -> None:
        self.host_edit.setText(info.host)
        self.port_spin.setValue(info.port)

    # ---- internal handlers ---------------------------------------------

    def _on_device_selected(self) -> None:
        item = self.device_list.currentItem()
        if item is None:
            return
        info: ConnectionInfo = item.data(Qt.ItemDataRole.UserRole)
        self.host_edit.setText(info.host)
        self.port_spin.setValue(info.port)
        # Credential comes from the TXT record (token); keep any typed PIN too.

    def _current_connection_info(self) -> Optional[ConnectionInfo]:
        host = self.host_edit.text().strip()
        if not host:
            return None
        # Prefer a selected device (carries the token) but override host/port
        # with the (possibly edited) fields and fall back to a typed PIN.
        credential = ""
        item = self.device_list.currentItem()
        if item is not None:
            sel: ConnectionInfo = item.data(Qt.ItemDataRole.UserRole)
            if sel.host == host:
                credential = sel.credential
        typed_pin = self.pin_edit.text().strip()
        if typed_pin:
            credential = typed_pin
        return ConnectionInfo(host=host, port=self.port_spin.value(), credential=credential)

    def _on_connect_clicked(self) -> None:
        if self._connected:
            self.disconnect_requested.emit()
            return
        info = self._current_connection_info()
        if info is not None and info.is_valid():
            self.connect_requested.emit(info)
        else:
            self.status_label.setText(f"<b style='color:{RED}'>Error</b> — enter a host/IP address")

    def _on_quality_changed(self, label: str) -> None:
        token = QUALITY_TOKENS.get(label)
        if token:
            self.quality_change_requested.emit(token)

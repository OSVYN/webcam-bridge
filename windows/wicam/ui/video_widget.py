"""Live preview widget. Paints the latest decoded RGB frame, letterboxed."""
from __future__ import annotations

import numpy as np
from PySide6.QtCore import QRect, Qt, Slot
from PySide6.QtGui import QColor, QImage, QPainter
from PySide6.QtWidgets import QWidget

from .theme import TEXT_SECONDARY


class VideoWidget(QWidget):
    def __init__(self, parent=None):
        super().__init__(parent)
        self._image: QImage | None = None
        self._placeholder = "No video — connect to a WiCam phone"
        self.setMinimumSize(480, 270)
        self.setAttribute(Qt.WidgetAttribute.WA_OpaquePaintEvent, True)

    @Slot(object)
    def set_frame(self, frame_rgb: np.ndarray) -> None:
        # Ensure contiguous memory and own the buffer via .copy() so the QImage
        # remains valid after the source ndarray is garbage-collected.
        arr = np.ascontiguousarray(frame_rgb)
        h, w = arr.shape[0], arr.shape[1]
        bytes_per_line = arr.strides[0]
        self._image = QImage(arr.data, w, h, bytes_per_line, QImage.Format.Format_RGB888).copy()
        self.update()

    def clear(self) -> None:
        self._image = None
        self.update()

    def paintEvent(self, event) -> None:  # noqa: N802 (Qt override)
        painter = QPainter(self)
        painter.fillRect(self.rect(), QColor("#000000"))
        if self._image is None or self._image.isNull():
            painter.setPen(QColor(TEXT_SECONDARY))
            painter.drawText(self.rect(), Qt.AlignmentFlag.AlignCenter, self._placeholder)
            painter.end()
            return

        # Letterbox: preserve aspect ratio centred within the widget.
        target = self.rect()
        img_w, img_h = self._image.width(), self._image.height()
        if img_w == 0 or img_h == 0:
            painter.end()
            return
        scale = min(target.width() / img_w, target.height() / img_h)
        draw_w = int(img_w * scale)
        draw_h = int(img_h * scale)
        x = target.x() + (target.width() - draw_w) // 2
        y = target.y() + (target.height() - draw_h) // 2
        painter.drawImage(QRect(x, y, draw_w, draw_h), self._image)
        painter.end()

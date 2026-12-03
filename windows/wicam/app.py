"""Application entry point."""
from __future__ import annotations

import sys

from PySide6.QtWidgets import QApplication

from .config import AppConfig
from .ui.main_window import MainWindow
from .util.logging_setup import setup_logging


def main() -> int:
    setup_logging()
    config = AppConfig.load()

    app = QApplication(sys.argv)
    app.setApplicationName("WiCam")
    app.setApplicationDisplayName("WiCam")

    window = MainWindow(config)
    window.show()
    return app.exec()


if __name__ == "__main__":
    sys.exit(main())

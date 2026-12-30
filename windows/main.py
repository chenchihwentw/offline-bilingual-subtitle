"""Entry point for Offline Bilingual Subtitle — Windows Desktop Edition."""

from __future__ import annotations

import sys

from PySide6.QtWidgets import QApplication

from app.controller import SubtitleController
from app.main_window import DARK_STYLESHEET, MainWindow


def main() -> int:
    app = QApplication(sys.argv)
    app.setApplicationName("Offline Bilingual Subtitle")
    app.setStyleSheet(DARK_STYLESHEET)

    controller = SubtitleController()
    window = MainWindow(controller)
    window.show()
    return app.exec()


if __name__ == "__main__":
    raise SystemExit(main())

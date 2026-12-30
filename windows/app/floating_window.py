"""Frameless Always-on-Top translucent Floating Subtitle Window for Windows.

Features:
- Always on top over YouTube, Netflix, Zoom, Teams, games, or any desktop window
- Draggable top bar, resizable bottom-right grip (remembers position & size)
- Scrollable multi-sentence history (last 20 sentences) with flicker-free auto-scroll to bottom
- Bilingual / Translation-Only toggle (Translation-Only hides raw source & live draft cleanly)
- Font size (3 levels) & opacity (3 levels) toggles
- Follows App UI Language immediately
"""

from __future__ import annotations

import html

from PySide6.QtCore import QPoint, Qt, Signal
from PySide6.QtGui import QColor, QMouseEvent, QPainter, QPainterPath, QPen
from PySide6.QtWidgets import (
    QHBoxLayout,
    QLabel,
    QPushButton,
    QSizeGrip,
    QTextBrowser,
    QVBoxLayout,
    QWidget,
)

from app.controller import SubtitleController


class FloatingSubtitleWindow(QWidget):
    request_show_main = Signal()

    def __init__(self, controller: SubtitleController) -> None:
        super().__init__(
            None,
            Qt.WindowType.FramelessWindowHint
            | Qt.WindowType.WindowStaysOnTopHint
            | Qt.WindowType.Tool,
        )
        self.controller = controller
        self.setAttribute(Qt.WidgetAttribute.WA_TranslucentBackground, True)
        self.setMinimumSize(380, 120)

        self.translation_only: bool = bool(controller.get_config_value("overlay_trans_only", False))
        self.font_level: int = int(controller.get_config_value("overlay_font_level", 1))
        self.opacity_level: int = int(controller.get_config_value("overlay_opacity_level", 0))
        self._drag_offset: QPoint | None = None
        self._auto_scroll = True

        self._build_ui()
        self._restore_geometry()
        self._apply_style()
        self.refresh_texts()

        controller.entries_changed.connect(self.render_feed)
        controller.draft_changed.connect(self.render_feed)
        controller.language_changed.connect(self.refresh_texts)
        controller.listening_changed.connect(self.render_feed)

    def _build_ui(self) -> None:
        root = QVBoxLayout(self)
        root.setContentsMargins(14, 10, 14, 8)
        root.setSpacing(6)

        # Top draggable bar
        self.top_bar = QWidget(self)
        self.top_bar.setCursor(Qt.CursorShape.SizeAllCursor)
        top_layout = QHBoxLayout(self.top_bar)
        top_layout.setContentsMargins(0, 0, 0, 0)
        top_layout.setSpacing(6)

        self.badge_label = QLabel("")
        self.badge_label.setStyleSheet("color: #94A3B8; font-size: 12px; font-weight: 700; background: transparent;")
        top_layout.addWidget(self.badge_label, 1)

        def make_chip(text: str, color: str = "#CBD5E1") -> QPushButton:
            btn = QPushButton(text)
            btn.setCursor(Qt.CursorShape.PointingHandCursor)
            btn.setFixedHeight(24)
            btn.setStyleSheet(
                f"QPushButton {{ background: rgba(30,41,59,150); color: {color}; "
                "border: 1px solid rgba(148,163,184,45); border-radius: 7px; padding: 0 9px; "
                "font-size: 11px; font-weight: 700; }"
                "QPushButton:hover { background: rgba(56,189,248,60); color: white; }"
            )
            return btn

        self.btn_bilingual = make_chip("", "#7DD3FC")
        self.btn_bilingual.clicked.connect(self._toggle_bilingual)
        top_layout.addWidget(self.btn_bilingual)

        self.btn_font = make_chip("Aa")
        self.btn_font.clicked.connect(self._cycle_font)
        top_layout.addWidget(self.btn_font)

        self.btn_opacity = make_chip("◐")
        self.btn_opacity.clicked.connect(self._cycle_opacity)
        top_layout.addWidget(self.btn_opacity)

        self.btn_main = make_chip("↗")
        self.btn_main.clicked.connect(self.request_show_main.emit)
        top_layout.addWidget(self.btn_main)

        self.btn_close = make_chip("✕", "#FCA5A5")
        self.btn_close.clicked.connect(self.hide)
        top_layout.addWidget(self.btn_close)

        root.addWidget(self.top_bar)

        # Scrollable multi-sentence feed
        self.feed = QTextBrowser(self)
        self.feed.setOpenLinks(False)
        self.feed.setFrameShape(QTextBrowser.Shape.NoFrame)
        self.feed.setVerticalScrollBarPolicy(Qt.ScrollBarPolicy.ScrollBarAsNeeded)
        self.feed.setHorizontalScrollBarPolicy(Qt.ScrollBarPolicy.ScrollBarAlwaysOff)
        self.feed.setStyleSheet(
            "QTextBrowser { background: transparent; border: none; padding: 0px; }"
            "QScrollBar:vertical { background: transparent; width: 6px; }"
            "QScrollBar::handle:vertical { background: rgba(148,163,184,100); border-radius: 3px; min-height: 24px; }"
            "QScrollBar::add-line:vertical, QScrollBar::sub-line:vertical { height: 0px; }"
        )
        sb = self.feed.verticalScrollBar()
        sb.valueChanged.connect(self._on_scroll_changed)
        root.addWidget(self.feed, 1)

        # Bottom-right resize grip row
        grip_row = QHBoxLayout()
        grip_row.setContentsMargins(0, 0, 0, 0)
        grip_row.addStretch(1)
        grip = QSizeGrip(self)
        grip.setFixedSize(16, 16)
        grip.setStyleSheet("background: transparent;")
        grip_row.addWidget(grip)
        root.addLayout(grip_row)

    def _on_scroll_changed(self, value: int) -> None:
        sb = self.feed.verticalScrollBar()
        self._auto_scroll = (sb.maximum() - value) <= 16

    def _toggle_bilingual(self) -> None:
        self.translation_only = not self.translation_only
        self.controller.persist_config({"overlay_trans_only": self.translation_only})
        self.refresh_texts()

    def _cycle_font(self) -> None:
        self.font_level = (self.font_level + 1) % 3
        self.controller.persist_config({"overlay_font_level": self.font_level})
        self.render_feed()

    def _cycle_opacity(self) -> None:
        self.opacity_level = (self.opacity_level + 1) % 3
        self.controller.persist_config({"overlay_opacity_level": self.opacity_level})
        self._apply_style()

    def _apply_style(self) -> None:
        self.update()

    def paintEvent(self, event) -> None:  # noqa: N802
        alpha, stroke_alpha = {
            0: (212, 125),  # Standard translucent
            1: (244, 175),  # Deep high-contrast
            2: (125, 55),   # Minimal film overlay
        }.get(self.opacity_level, (212, 125))

        painter = QPainter(self)
        painter.setRenderHint(QPainter.RenderHint.Antialiasing)
        rect = self.rect().adjusted(1, 1, -1, -1)
        path = QPainterPath()
        path.addRoundedRect(rect, 16, 16)
        painter.fillPath(path, QColor(11, 15, 23, alpha))
        painter.setPen(QPen(QColor(56, 189, 248, stroke_alpha), 1.3))
        painter.drawPath(path)

    def mousePressEvent(self, event: QMouseEvent) -> None:  # noqa: N802
        if event.button() == Qt.MouseButton.LeftButton:
            self._drag_offset = event.globalPosition().toPoint() - self.frameGeometry().topLeft()
            event.accept()

    def mouseMoveEvent(self, event: QMouseEvent) -> None:  # noqa: N802
        if self._drag_offset is not None and event.buttons() & Qt.MouseButton.LeftButton:
            self.move(event.globalPosition().toPoint() - self._drag_offset)
            event.accept()

    def mouseReleaseEvent(self, event: QMouseEvent) -> None:  # noqa: N802
        if self._drag_offset is not None:
            self._drag_offset = None
            self._save_geometry()
            event.accept()

    def resizeEvent(self, event) -> None:  # noqa: N802
        super().resizeEvent(event)
        self._save_geometry()

    def _restore_geometry(self) -> None:
        geom = self.controller.get_config_value("overlay_geometry")
        if isinstance(geom, list) and len(geom) == 4:
            x, y, w, h = [int(v) for v in geom]
            self.setGeometry(x, y, max(380, w), max(120, h))
        else:
            screen = self.screen()
            if screen is not None:
                avail = screen.availableGeometry()
                w = min(820, int(avail.width() * 0.62))
                h = 200
                x = avail.x() + (avail.width() - w) // 2
                y = avail.y() + avail.height() - h - 48
                self.setGeometry(x, y, w, h)
            else:
                self.resize(760, 200)

    def _save_geometry(self) -> None:
        g = self.geometry()
        self.controller.persist_config({"overlay_geometry": [g.x(), g.y(), g.width(), g.height()]})

    def refresh_texts(self) -> None:
        i18n = self.controller.i18n
        self.setWindowTitle(i18n.t("app_title"))
        self.top_bar.setToolTip(i18n.t("overlay_tooltip_drag"))
        self.badge_label.setText(self.controller.mode_summary())
        self.btn_bilingual.setText(
            i18n.t("btn_trans_only") if self.translation_only else i18n.t("btn_bilingual")
        )
        self.render_feed()

    def render_feed(self) -> None:
        i18n = self.controller.i18n
        self.badge_label.setText(self.controller.mode_summary())

        base_px = {0: 16, 1: 20, 2: 25}.get(self.font_level, 20)
        sub_px = max(12, int(round(base_px * 0.80)))

        entries = self.controller.get_entries_snapshot()[-20:]
        draft = self.controller.draft_text.strip()
        is_record_only = self.controller.is_record_only

        blocks: list[str] = []
        if not entries and not draft:
            blocks.append(
                f"<div style='color:#94A3B8; font-size:{sub_px}px; line-height:1.45;'>"
                f"{html.escape(i18n.t('status_waiting_audio'))}</div>"
            )
        else:
            last_idx = len(entries) - 1
            has_pending_trans_only = False

            for idx, item in enumerate(entries):
                is_newest = idx == last_idx
                src_color = "#F1F5F9" if is_newest else "#94A3B8"
                tr_color = "#7DD3FC" if is_newest else "#5BB5E5"

                if is_record_only or item.is_record_only:
                    if item.source_text:
                        weight = "700" if is_newest else "500"
                        blocks.append(
                            f"<div style='color:{src_color}; font-size:{base_px}px; font-weight:{weight}; "
                            f"margin-bottom:8px; line-height:1.38;'>{html.escape(item.source_text)}</div>"
                        )
                elif self.translation_only:
                    if item.translated_text:
                        cursor = " ▍" if item.is_translating else ""
                        blocks.append(
                            f"<div style='color:{tr_color}; font-size:{base_px}px; font-weight:700; "
                            f"margin-bottom:8px; line-height:1.38;'>{html.escape(item.translated_text)}{cursor}</div>"
                        )
                    elif item.is_translating:
                        has_pending_trans_only = True
                else:
                    parts: list[str] = []
                    if item.source_text:
                        parts.append(
                            f"<div style='color:{src_color}; font-size:{sub_px}px; line-height:1.32;'>"
                            f"{html.escape(item.source_text)}</div>"
                        )
                    if item.translated_text:
                        cursor = " ▍" if item.is_translating else ""
                        parts.append(
                            f"<div style='color:{tr_color}; font-size:{base_px}px; font-weight:700; "
                            f"line-height:1.38;'>{html.escape(item.translated_text)}{cursor}</div>"
                        )
                    elif item.is_translating:
                        parts.append(
                            f"<div style='color:#7D93AC; font-size:{sub_px}px; font-style:italic;'>"
                            f"{html.escape(i18n.t('status_translating'))}</div>"
                        )
                    blocks.append(f"<div style='margin-bottom:10px;'>{''.join(parts)}</div>")

            if self.translation_only and not is_record_only:
                if has_pending_trans_only:
                    blocks.append(
                        f"<div style='color:#94A3B8; font-size:{sub_px}px; font-style:italic;'>"
                        f"… {html.escape(i18n.t('status_translating'))}</div>"
                    )
                elif draft:
                    blocks.append(
                        f"<div style='color:#94A3B8; font-size:{sub_px}px; font-style:italic;'>"
                        f"● {html.escape(i18n.t('status_listening_live'))}</div>"
                    )
            elif draft:
                blocks.append(
                    f"<div style='color:#9AA4B2; font-size:{sub_px}px; font-style:italic;'>"
                    f"● {html.escape(draft)}</div>"
                )

        sb = self.feed.verticalScrollBar()
        was_at_bottom = self._auto_scroll
        prev_val = sb.value()

        doc_html = (
            "<html><body style='margin:0; padding:2px 0; "
            "font-family:\"Microsoft JhengHei UI\",\"Microsoft YaHei UI\",\"Segoe UI\",sans-serif;'>"
            + "".join(blocks)
            + "</body></html>"
        )
        self.feed.setHtml(doc_html)
        if was_at_bottom:
            sb.setValue(sb.maximum())
        else:
            sb.setValue(min(prev_val, sb.maximum()))

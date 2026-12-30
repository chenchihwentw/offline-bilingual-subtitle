"""Main Windows Desktop Window & Settings/Edit Dialogs (PySide6)."""

from __future__ import annotations

from datetime import datetime
from pathlib import Path

from PySide6.QtCore import Qt, QTimer
from PySide6.QtWidgets import (
    QApplication,
    QComboBox,
    QDialog,
    QFileDialog,
    QFormLayout,
    QFrame,
    QHBoxLayout,
    QLabel,
    QLineEdit,
    QMainWindow,
    QMessageBox,
    QProgressBar,
    QPushButton,
    QScrollArea,
    QSpinBox,
    QTextEdit,
    QVBoxLayout,
    QWidget,
)

from app.controller import SubtitleController
from app.exporter import format_srt, format_txt
from app.floating_window import FloatingSubtitleWindow
from app.i18n import UI_LANGUAGES
from app.models import (
    AudioInputMode,
    ExportContentOption,
    MicSensitivity,
    SourceLanguageOption,
    SubtitleEntry,
    TargetLanguage,
)

DARK_STYLESHEET = """
QMainWindow, QDialog {
    background-color: #0B0F17;
    color: #F1F5F9;
    font-family: "Microsoft JhengHei UI", "Microsoft YaHei UI", "Segoe UI", sans-serif;
}
QLabel {
    color: #F1F5F9;
}
QFrame#Card {
    background-color: #141B29;
    border: 1px solid #243044;
    border-radius: 14px;
}
QFrame#SubtitleCard {
    background-color: #141B29;
    border: 1px solid #222D40;
    border-radius: 12px;
}
QComboBox, QLineEdit, QSpinBox, QTextEdit {
    background-color: #1B2436;
    color: #F1F5F9;
    border: 1px solid #2D3B55;
    border-radius: 8px;
    padding: 5px 10px;
}
QComboBox::drop-down {
    border: none;
    width: 24px;
}
QComboBox QAbstractItemView {
    background-color: #1B2436;
    color: #F1F5F9;
    selection-background-color: #2563EB;
}
QPushButton {
    background-color: #1E293B;
    color: #E2E8F0;
    border: 1px solid #334155;
    border-radius: 9px;
    padding: 6px 14px;
    font-weight: 600;
}
QPushButton:hover {
    background-color: #28354C;
    border-color: #38BDF8;
}
QPushButton:disabled {
    color: #64748B;
    background-color: #151C2A;
    border-color: #1E293B;
}
QPushButton#PrimaryBtn {
    background-color: #0EA5E9;
    color: #04131E;
    border: none;
    font-weight: 700;
    font-size: 14px;
    padding: 9px 22px;
}
QPushButton#PrimaryBtn:hover {
    background-color: #38BDF8;
}
QPushButton#StopBtn {
    background-color: #DC2626;
    color: #FFFFFF;
    border: none;
    font-weight: 700;
    font-size: 14px;
    padding: 9px 22px;
}
QPushButton#StopBtn:hover {
    background-color: #EF4444;
}
QPushButton#ToggleActive {
    background-color: rgba(56, 189, 248, 45);
    color: #7DD3FC;
    border: 1px solid #38BDF8;
    font-weight: 700;
}
QPushButton#RecordActive {
    background-color: rgba(34, 197, 94, 42);
    color: #86EFAC;
    border: 1px solid #22C55E;
    font-weight: 700;
}
QPushButton#MiniBtn {
    background-color: rgba(30, 41, 59, 140);
    color: #94A3B8;
    border: 1px solid #2B3950;
    border-radius: 6px;
    padding: 2px 8px;
    font-size: 11px;
}
QPushButton#MiniBtn:hover {
    color: #F8FAFC;
    border-color: #38BDF8;
}
QScrollArea {
    background: transparent;
    border: none;
}
QScrollBar:vertical {
    background: #0E1420;
    width: 8px;
}
QScrollBar::handle:vertical {
    background: #334155;
    border-radius: 4px;
    min-height: 28px;
}
QScrollBar::add-line:vertical, QScrollBar::sub-line:vertical {
    height: 0px;
}
QProgressBar {
    background-color: #1B2436;
    border: 1px solid #28354C;
    border-radius: 5px;
    text-align: center;
}
QProgressBar::chunk {
    background-color: #38BDF8;
    border-radius: 4px;
}
"""


class SettingsDialog(QDialog):
    def __init__(self, controller: SubtitleController, parent: QWidget | None = None) -> None:
        super().__init__(parent)
        self.controller = controller
        i18n = controller.i18n
        self.setWindowTitle(i18n.t("settings_title"))
        self.setMinimumWidth(560)

        layout = QVBoxLayout(self)
        form = QFormLayout()
        form.setSpacing(10)

        self.lang_combo = QComboBox()
        for code, native in UI_LANGUAGES:
            self.lang_combo.addItem(native, code)
        idx = self.lang_combo.findData(i18n.lang)
        if idx >= 0:
            self.lang_combo.setCurrentIndex(idx)
        form.addRow(i18n.t("settings_ui_lang"), self.lang_combo)

        # LLM Model selector + Browse
        llm_row = QHBoxLayout()
        self.llm_combo = QComboBox()
        self.llm_combo.setEditable(True)
        for p in controller.available_llm_models:
            self.llm_combo.addItem(f"{p.name}  ({p.stat().st_size / (1024*1024):.0f} MB)", str(p))
        if controller.selected_llm_path:
            cur_idx = self.llm_combo.findData(controller.selected_llm_path)
            if cur_idx >= 0:
                self.llm_combo.setCurrentIndex(cur_idx)
            else:
                self.llm_combo.setEditText(controller.selected_llm_path)
        btn_browse_llm = QPushButton(i18n.t("settings_browse"))
        btn_browse_llm.clicked.connect(self._browse_llm)
        llm_row.addWidget(self.llm_combo, 1)
        llm_row.addWidget(btn_browse_llm)
        form.addRow(i18n.t("settings_llm_model"), llm_row)

        # llama-server.exe path
        exe_row = QHBoxLayout()
        self.exe_edit = QLineEdit(str(controller.llama_exe or controller.custom_llama_exe or ""))
        btn_browse_exe = QPushButton(i18n.t("settings_browse"))
        btn_browse_exe.clicked.connect(self._browse_exe)
        exe_row.addWidget(self.exe_edit, 1)
        exe_row.addWidget(btn_browse_exe)
        form.addRow(i18n.t("settings_llama_exe"), exe_row)

        # ASR directory
        asr_row = QHBoxLayout()
        self.asr_edit = QLineEdit(str(controller.custom_asr_dir or controller.asr_paths.root_dir))
        btn_browse_asr = QPushButton(i18n.t("settings_browse"))
        btn_browse_asr.clicked.connect(self._browse_asr)
        asr_row.addWidget(self.asr_edit, 1)
        asr_row.addWidget(btn_browse_asr)
        form.addRow(i18n.t("settings_asr_dir"), asr_row)

        # Sensitivity
        self.sens_combo = QComboBox()
        for sens in MicSensitivity:
            self.sens_combo.addItem(i18n.sensitivity_label(sens), sens.value)
        s_idx = self.sens_combo.findData(controller.sensitivity.value)
        if s_idx >= 0:
            self.sens_combo.setCurrentIndex(s_idx)
        form.addRow(i18n.t("settings_sensitivity"), self.sens_combo)

        # CPU Threads
        self.threads_spin = QSpinBox()
        self.threads_spin.setRange(1, 32)
        self.threads_spin.setValue(controller.threads)
        form.addRow(i18n.t("settings_threads"), self.threads_spin)

        layout.addLayout(form)

        btn_row = QHBoxLayout()
        btn_row.addStretch(1)
        btn_cancel = QPushButton(i18n.t("settings_cancel"))
        btn_cancel.clicked.connect(self.reject)
        btn_apply = QPushButton(i18n.t("settings_apply"))
        btn_apply.setObjectName("PrimaryBtn")
        btn_apply.clicked.connect(self._on_apply)
        btn_row.addWidget(btn_cancel)
        btn_row.addWidget(btn_apply)
        layout.addLayout(btn_row)

    def _browse_llm(self) -> None:
        path, _ = QFileDialog.getOpenFileName(self, "Select GGUF Model", "", "GGUF Models (*.gguf)")
        if path:
            self.llm_combo.addItem(Path(path).name, path)
            self.llm_combo.setCurrentIndex(self.llm_combo.count() - 1)

    def _browse_exe(self) -> None:
        path, _ = QFileDialog.getOpenFileName(self, "Select llama-server.exe", "", "Executable (*.exe)")
        if path:
            self.exe_edit.setText(path)

    def _browse_asr(self) -> None:
        path = QFileDialog.getExistingDirectory(self, "Select ASR Models Folder")
        if path:
            self.asr_edit.setText(path)

    def _on_apply(self) -> None:
        llm_data = self.llm_combo.currentData()
        llm_path = str(llm_data) if llm_data else self.llm_combo.currentText().strip()
        self.controller.apply_settings(
            ui_lang=str(self.lang_combo.currentData()),
            llm_model=llm_path,
            llama_exe=self.exe_edit.text().strip(),
            asr_dir=self.asr_edit.text().strip(),
            sensitivity=MicSensitivity(str(self.sens_combo.currentData())),
            threads=int(self.threads_spin.value()),
        )
        self.accept()


class EditSourceDialog(QDialog):
    def __init__(self, entry: SubtitleEntry, controller: SubtitleController, parent: QWidget | None = None) -> None:
        super().__init__(parent)
        self.controller = controller
        self.entry = entry
        i18n = controller.i18n
        self.setWindowTitle(i18n.t("edit_title"))
        self.setMinimumWidth(460)

        layout = QVBoxLayout(self)
        self.editor = QTextEdit()
        self.editor.setPlainText(entry.source_text)
        self.editor.setMinimumHeight(100)
        layout.addWidget(self.editor)

        row = QHBoxLayout()
        row.addStretch(1)
        btn_cancel = QPushButton(i18n.t("settings_cancel"))
        btn_cancel.clicked.connect(self.reject)
        btn_save_only = QPushButton(i18n.t("edit_save_only"))
        btn_save_only.clicked.connect(lambda: self._commit(False))
        btn_retrans = QPushButton(i18n.t("edit_save_retranslate"))
        btn_retrans.setObjectName("PrimaryBtn")
        btn_retrans.clicked.connect(lambda: self._commit(True))
        row.addWidget(btn_cancel)
        row.addWidget(btn_save_only)
        row.addWidget(btn_retrans)
        layout.addLayout(row)

    def _commit(self, retranslate: bool) -> None:
        self.controller.edit_entry_source(self.entry.id, self.editor.toPlainText(), retranslate=retranslate)
        self.accept()


class MainWindow(QMainWindow):
    def __init__(self, controller: SubtitleController) -> None:
        super().__init__()
        self.controller = controller
        self.overlay = FloatingSubtitleWindow(controller)
        self.overlay.request_show_main.connect(self._bring_to_front)

        self._updating_combos = False
        self._toast_timer = QTimer(self)
        self._toast_timer.setSingleShot(True)
        self._toast_timer.timeout.connect(lambda: self.toast_label.setVisible(False))

        self.resize(860, 720)
        self._build_ui()
        self._connect_signals()
        self._refresh_all_labels()
        self._refresh_engine_badges()

        controller.initialize_engines_async()

    def _build_ui(self) -> None:
        central = QWidget(self)
        self.setCentralWidget(central)
        root = QVBoxLayout(central)
        root.setContentsMargins(16, 14, 16, 14)
        root.setSpacing(10)

        # Header row
        header = QHBoxLayout()
        self.title_label = QLabel()
        self.title_label.setStyleSheet("font-size: 19px; font-weight: 800; color: #F8FAFC;")
        self.offline_badge = QLabel()
        self.offline_badge.setStyleSheet(
            "background: rgba(34,197,94,35); color: #86EFAC; border: 1px solid #22C55E; "
            "border-radius: 10px; padding: 2px 9px; font-size: 11px; font-weight: 700;"
        )
        header.addWidget(self.title_label)
        header.addWidget(self.offline_badge)
        header.addStretch(1)

        self.btn_overlay = QPushButton()
        self.btn_overlay.clicked.connect(self._toggle_overlay)
        header.addWidget(self.btn_overlay)

        self.btn_settings = QPushButton()
        self.btn_settings.clicked.connect(self._open_settings)
        header.addWidget(self.btn_settings)
        root.addLayout(header)

        # Language Selector Card
        lang_card = QFrame()
        lang_card.setObjectName("Card")
        lang_layout = QHBoxLayout(lang_card)
        lang_layout.setContentsMargins(12, 10, 12, 10)
        lang_layout.setSpacing(8)

        self.src_caption = QLabel()
        self.src_caption.setStyleSheet("color: #94A3B8; font-size: 12px; font-weight: 600;")
        self.src_combo = QComboBox()
        self.src_combo.setMinimumWidth(140)
        self.src_combo.currentIndexChanged.connect(self._on_src_changed)

        self.btn_bidi = QPushButton()
        self.btn_bidi.clicked.connect(self.controller.toggle_bidirectional)

        self.tgt_caption = QLabel()
        self.tgt_caption.setStyleSheet("color: #94A3B8; font-size: 12px; font-weight: 600;")
        self.tgt_combo = QComboBox()
        self.tgt_combo.setMinimumWidth(150)
        self.tgt_combo.currentIndexChanged.connect(self._on_tgt_changed)

        self.btn_record_only = QPushButton()
        self.btn_record_only.clicked.connect(self.controller.toggle_record_only)

        lang_layout.addWidget(self.src_caption)
        lang_layout.addWidget(self.src_combo, 1)
        lang_layout.addWidget(self.btn_bidi)
        lang_layout.addWidget(self.tgt_caption)
        lang_layout.addWidget(self.tgt_combo, 1)
        lang_layout.addWidget(self.btn_record_only)
        root.addWidget(lang_card)

        # Audio Source Card (System Audio Loopback vs Microphone + Device Picker)
        audio_card = QFrame()
        audio_card.setObjectName("Card")
        audio_v = QVBoxLayout(audio_card)
        audio_v.setContentsMargins(12, 10, 12, 8)
        audio_v.setSpacing(6)

        audio_row = QHBoxLayout()
        audio_row.setSpacing(8)
        self.btn_mode_sys = QPushButton()
        self.btn_mode_sys.clicked.connect(lambda: self.controller.set_audio_mode(AudioInputMode.SYSTEM_AUDIO))
        self.btn_mode_mic = QPushButton()
        self.btn_mode_mic.clicked.connect(lambda: self.controller.set_audio_mode(AudioInputMode.MICROPHONE))

        self.device_combo = QComboBox()
        self.device_combo.currentIndexChanged.connect(self._on_device_changed)

        btn_refresh_dev = QPushButton("↻")
        btn_refresh_dev.setFixedWidth(36)
        btn_refresh_dev.clicked.connect(self._refresh_device_combo)

        audio_row.addWidget(self.btn_mode_sys)
        audio_row.addWidget(self.btn_mode_mic)
        audio_row.addWidget(self.device_combo, 1)
        audio_row.addWidget(btn_refresh_dev)
        audio_v.addLayout(audio_row)

        self.audio_hint = QLabel()
        self.audio_hint.setStyleSheet("color: #94A3B8; font-size: 11px;")
        self.audio_hint.setWordWrap(True)
        audio_v.addWidget(self.audio_hint)
        root.addWidget(audio_card)

        # Engine status pill row
        info_row = QHBoxLayout()
        self.engine_info_label = QLabel()
        self.engine_info_label.setStyleSheet("color: #7DD3FC; font-size: 11px;")
        self.status_label = QLabel()
        self.status_label.setStyleSheet("color: #CBD5E1; font-size: 12px;")
        info_row.addWidget(self.status_label, 1)
        info_row.addWidget(self.engine_info_label)
        root.addLayout(info_row)

        # Scrollable Subtitle Cards area
        self.scroll_area = QScrollArea()
        self.scroll_area.setWidgetResizable(True)
        self.cards_container = QWidget()
        self.cards_container.setStyleSheet("background: transparent;")
        self.cards_layout = QVBoxLayout(self.cards_container)
        self.cards_layout.setContentsMargins(0, 4, 4, 4)
        self.cards_layout.setSpacing(8)
        self.cards_layout.addStretch(1)
        self.scroll_area.setWidget(self.cards_container)
        root.addWidget(self.scroll_area, 1)

        # Live draft box
        self.draft_label = QLabel()
        self.draft_label.setWordWrap(True)
        self.draft_label.setVisible(False)
        self.draft_label.setStyleSheet(
            "background: #141B29; color: #94A3B8; border: 1px dashed #334155; "
            "border-radius: 10px; padding: 8px 12px; font-style: italic; font-size: 13px;"
        )
        root.addWidget(self.draft_label)

        # Toast banner
        self.toast_label = QLabel()
        self.toast_label.setVisible(False)
        self.toast_label.setAlignment(Qt.AlignmentFlag.AlignCenter)
        self.toast_label.setStyleSheet(
            "background: rgba(14,165,233,55); color: #E0F2FE; border: 1px solid #38BDF8; "
            "border-radius: 8px; padding: 5px 12px; font-size: 12px; font-weight: 600;"
        )
        root.addWidget(self.toast_label)

        # Audio level meter + bottom controls
        meter_row = QHBoxLayout()
        self.meter_bar = QProgressBar()
        self.meter_bar.setRange(0, 100)
        self.meter_bar.setValue(0)
        self.meter_bar.setTextVisible(False)
        self.meter_bar.setFixedHeight(8)
        self.db_label = QLabel("-60 dB")
        self.db_label.setFixedWidth(54)
        self.db_label.setAlignment(Qt.AlignmentFlag.AlignRight | Qt.AlignmentFlag.AlignVCenter)
        self.db_label.setStyleSheet("color: #94A3B8; font-size: 11px;")
        meter_row.addWidget(self.meter_bar, 1)
        meter_row.addWidget(self.db_label)
        root.addLayout(meter_row)

        bottom = QHBoxLayout()
        bottom.setSpacing(8)
        self.btn_start_stop = QPushButton()
        self.btn_start_stop.setObjectName("PrimaryBtn")
        self.btn_start_stop.clicked.connect(self._on_start_stop)

        self.btn_copy_all = QPushButton()
        self.btn_copy_all.clicked.connect(self._copy_all)
        self.btn_export_srt = QPushButton()
        self.btn_export_srt.clicked.connect(lambda: self._export_file("srt"))
        self.btn_export_txt = QPushButton()
        self.btn_export_txt.clicked.connect(lambda: self._export_file("txt"))
        self.btn_clear = QPushButton()
        self.btn_clear.clicked.connect(self.controller.clear_subtitles)

        bottom.addWidget(self.btn_start_stop)
        bottom.addStretch(1)
        bottom.addWidget(self.btn_copy_all)
        bottom.addWidget(self.btn_export_srt)
        bottom.addWidget(self.btn_export_txt)
        bottom.addWidget(self.btn_clear)
        root.addLayout(bottom)

    def _connect_signals(self) -> None:
        c = self.controller
        c.entries_changed.connect(self._rebuild_cards)
        c.draft_changed.connect(self._on_draft_changed)
        c.meter_changed.connect(self._on_meter_changed)
        c.listening_changed.connect(self._on_listening_changed)
        c.status_changed.connect(self.status_label.setText)
        c.engines_changed.connect(self._refresh_engine_badges)
        c.language_changed.connect(self._refresh_all_labels)
        c.error_occurred.connect(self._on_error)

    def _refresh_all_labels(self) -> None:
        i18n = self.controller.i18n
        self.setWindowTitle(i18n.t("app_title"))
        self.title_label.setText(i18n.t("app_title"))
        self.offline_badge.setText(i18n.t("offline_badge"))
        self.btn_settings.setText(f"⚙ {i18n.t('btn_settings')}")
        self._update_overlay_button_text()

        self.src_caption.setText(i18n.t("src_label"))
        self.tgt_caption.setText(i18n.t("tgt_label"))
        self.btn_bidi.setText(f"↔ {i18n.t('bidi_btn')}" if self.controller.effective_bidirectional else f"→ {i18n.t('bidi_btn')}")
        self.btn_bidi.setObjectName("ToggleActive" if self.controller.effective_bidirectional else "")
        self.btn_bidi.style().unpolish(self.btn_bidi)
        self.btn_bidi.style().polish(self.btn_bidi)

        self.btn_record_only.setText(i18n.t("record_only_btn"))
        self.btn_record_only.setObjectName("RecordActive" if self.controller.is_record_only else "")
        self.btn_record_only.style().unpolish(self.btn_record_only)
        self.btn_record_only.style().polish(self.btn_record_only)

        self._updating_combos = True
        self.src_combo.clear()
        for opt in SourceLanguageOption:
            self.src_combo.addItem(i18n.source_label(opt), opt.value)
        s_idx = self.src_combo.findData(self.controller.source_option.value)
        if s_idx >= 0:
            self.src_combo.setCurrentIndex(s_idx)

        self.tgt_combo.clear()
        for tgt in TargetLanguage:
            self.tgt_combo.addItem(i18n.target_label(tgt), tgt.value)
        t_idx = self.tgt_combo.findData(self.controller.target_language.value)
        if t_idx >= 0:
            self.tgt_combo.setCurrentIndex(t_idx)
        self._updating_combos = False

        self.btn_mode_sys.setText(f"🔊 {i18n.t('mode_system_audio')}")
        self.btn_mode_mic.setText(f"🎙 {i18n.t('mode_microphone')}")
        is_sys = self.controller.audio_mode == AudioInputMode.SYSTEM_AUDIO
        self.btn_mode_sys.setObjectName("ToggleActive" if is_sys else "")
        self.btn_mode_mic.setObjectName("ToggleActive" if not is_sys else "")
        for b in (self.btn_mode_sys, self.btn_mode_mic):
            b.style().unpolish(b)
            b.style().polish(b)

        self.audio_hint.setText(i18n.t("hint_system_audio"))
        self.audio_hint.setVisible(is_sys)
        self._refresh_device_combo()

        self.btn_copy_all.setText(i18n.t("btn_copy_all"))
        self.btn_export_srt.setText(i18n.t("btn_export_srt"))
        self.btn_export_txt.setText(i18n.t("btn_export_txt"))
        self.btn_clear.setText(i18n.t("btn_clear"))
        self._on_listening_changed(self.controller.is_listening)
        self._rebuild_cards()

    def _refresh_device_combo(self) -> None:
        self.controller.refresh_audio_devices()
        self._updating_combos = True
        self.device_combo.clear()
        self.device_combo.addItem(self.controller.i18n.t("device_auto"), None)
        devs = (
            self.controller.loopback_devices
            if self.controller.audio_mode == AudioInputMode.SYSTEM_AUDIO
            else self.controller.mic_devices
        )
        for d in devs:
            suffix = " ★" if d.is_default else ""
            self.device_combo.addItem(f"{d.name}{suffix}", d.index)
        if self.controller.selected_device_index is not None:
            idx = self.device_combo.findData(self.controller.selected_device_index)
            if idx >= 0:
                self.device_combo.setCurrentIndex(idx)
        self._updating_combos = False

    def _refresh_engine_badges(self) -> None:
        asr_str = f"ASR: {self.controller.asr_label}" if self.controller.asr_ready else "ASR: —"
        llm_str = f"LLM: {self.controller.translator.model_name}" if self.controller.llm_ready else "LLM: —"
        self.engine_info_label.setText(f"{asr_str}   |   {llm_str}")
        self.btn_start_stop.setEnabled(self.controller.asr_ready or self.controller.is_listening)

    def _on_src_changed(self, _idx: int) -> None:
        if self._updating_combos:
            return
        val = self.src_combo.currentData()
        if val:
            self.controller.set_source_option(SourceLanguageOption(val))

    def _on_tgt_changed(self, _idx: int) -> None:
        if self._updating_combos:
            return
        val = self.tgt_combo.currentData()
        if val:
            self.controller.set_target_language(TargetLanguage(val))

    def _on_device_changed(self, _idx: int) -> None:
        if self._updating_combos:
            return
        self.controller.set_device_index(self.device_combo.currentData())

    def _on_start_stop(self) -> None:
        if not self.controller.is_listening and self.controller.audio_mode == AudioInputMode.SYSTEM_AUDIO:
            if not self.overlay.isVisible():
                self.overlay.show()
                self._update_overlay_button_text()
        self.controller.toggle_listening()

    def _on_listening_changed(self, listening: bool) -> None:
        i18n = self.controller.i18n
        self.btn_start_stop.setText(f"⏹ {i18n.t('btn_stop')}" if listening else f"▶ {i18n.t('btn_start')}")
        self.btn_start_stop.setObjectName("StopBtn" if listening else "PrimaryBtn")
        self.btn_start_stop.style().unpolish(self.btn_start_stop)
        self.btn_start_stop.style().polish(self.btn_start_stop)
        self._rebuild_cards()

    def _on_draft_changed(self, text: str) -> None:
        cleaned = text.strip()
        if cleaned:
            self.draft_label.setText(f"● {cleaned}")
            self.draft_label.setVisible(True)
        else:
            self.draft_label.setVisible(False)

    def _on_meter_changed(self, level: float, db: float) -> None:
        self.meter_bar.setValue(int(round(level * 100)))
        self.db_label.setText(f"{db:.0f} dB")

    def _on_error(self, message: str) -> None:
        self.status_label.setText(message)
        self._show_toast(message, duration_ms=4500)

    def _toggle_overlay(self) -> None:
        if self.overlay.isVisible():
            self.overlay.hide()
        else:
            self.overlay.show()
            self.overlay.raise_()
        self._update_overlay_button_text()

    def _update_overlay_button_text(self) -> None:
        i18n = self.controller.i18n
        key = "btn_overlay_hide" if self.overlay.isVisible() else "btn_overlay_show"
        self.btn_overlay.setText(f"🗗 {i18n.t(key)}")

    def _bring_to_front(self) -> None:
        self.showNormal()
        self.raise_()
        self.activateWindow()

    def _open_settings(self) -> None:
        dlg = SettingsDialog(self.controller, self)
        dlg.exec()

    def _show_toast(self, text: str, duration_ms: int = 2400) -> None:
        self.toast_label.setText(text)
        self.toast_label.setVisible(True)
        self._toast_timer.start(duration_ms)

    def _copy_all(self) -> None:
        entries = self.controller.get_entries_snapshot()
        if not entries:
            return
        opt = ExportContentOption.SOURCE_ONLY if self.controller.is_record_only else ExportContentOption.BILINGUAL
        text = format_txt(entries, self.controller.i18n, option=opt, include_timestamps=True)
        QApplication.clipboard().setText(text)
        self._show_toast(self.controller.i18n.t("toast_copied"))

    def _export_file(self, fmt: str) -> None:
        entries = self.controller.get_entries_snapshot()
        if not entries:
            return
        opt = ExportContentOption.SOURCE_ONLY if self.controller.is_record_only else ExportContentOption.BILINGUAL
        ts = datetime.now().strftime("%Y%m%d_%H%M%S")
        default_name = f"bilingual_subtitle_{ts}.{fmt}"
        flt = "SubRip (*.srt)" if fmt == "srt" else "Text (*.txt)"
        path, _ = QFileDialog.getSaveFileName(self, f"Export {fmt.upper()}", default_name, flt)
        if not path:
            return
        content = (
            format_srt(entries, option=opt)
            if fmt == "srt"
            else format_txt(entries, self.controller.i18n, option=opt, include_timestamps=True)
        )
        Path(path).write_text(content, encoding="utf-8")
        self._show_toast(self.controller.i18n.t("toast_exported", path=path), duration_ms=3500)

    def _rebuild_cards(self) -> None:
        sb = self.scroll_area.verticalScrollBar()
        was_at_bottom = (sb.maximum() - sb.value()) <= 24

        # Clear existing card widgets (keep final stretch)
        while self.cards_layout.count() > 1:
            item = self.cards_layout.takeAt(0)
            w = item.widget()
            if w is not None:
                w.deleteLater()

        entries = self.controller.get_entries_snapshot()
        i18n = self.controller.i18n
        can_edit = not self.controller.is_listening

        for entry in entries[-120:]:
            card = QFrame()
            card.setObjectName("SubtitleCard")
            cl = QVBoxLayout(card)
            cl.setContentsMargins(12, 9, 12, 9)
            cl.setSpacing(4)

            meta = QHBoxLayout()
            ts = datetime.fromtimestamp(entry.timestamp).strftime("%H:%M:%S")
            src_c = i18n.spoken_code(entry.source_language)
            tgt_c = i18n.target_code(entry.target_language)
            badge = src_c if entry.is_record_only else f"{src_c} → {tgt_c}"
            meta_lbl = QLabel(f"{ts}  ·  {badge}")
            meta_lbl.setStyleSheet("color: #64748B; font-size: 11px; font-weight: 600;")
            meta.addWidget(meta_lbl)
            meta.addStretch(1)

            if can_edit:
                b_edit = QPushButton(i18n.t("btn_edit"))
                b_edit.setObjectName("MiniBtn")
                b_edit.clicked.connect(lambda _=False, e=entry: EditSourceDialog(e, self.controller, self).exec())
                meta.addWidget(b_edit)

            if self.controller.llm_ready and not entry.is_translating:
                b_retry = QPushButton(i18n.t("btn_retranslate"))
                b_retry.setObjectName("MiniBtn")
                b_retry.clicked.connect(lambda _=False, eid=entry.id: self.controller.retry_translation(eid))
                meta.addWidget(b_retry)

            b_copy = QPushButton(i18n.t("btn_copy"))
            b_copy.setObjectName("MiniBtn")
            b_copy.clicked.connect(lambda _=False, e=entry: self._copy_single(e))
            meta.addWidget(b_copy)
            cl.addLayout(meta)

            src_lbl = QLabel(entry.source_text)
            src_lbl.setWordWrap(True)
            src_lbl.setTextInteractionFlags(Qt.TextInteractionFlag.TextSelectableByMouse)
            src_lbl.setStyleSheet(
                "color: #F1F5F9; font-size: 14px;" if entry.is_record_only else "color: #CBD5E1; font-size: 13px;"
            )
            cl.addWidget(src_lbl)

            if not entry.is_record_only:
                if entry.translated_text:
                    cursor = " ▍" if entry.is_translating else ""
                    tr_lbl = QLabel(f"{entry.translated_text}{cursor}")
                    tr_lbl.setWordWrap(True)
                    tr_lbl.setTextInteractionFlags(Qt.TextInteractionFlag.TextSelectableByMouse)
                    tr_lbl.setStyleSheet("color: #7DD3FC; font-size: 16px; font-weight: 700;")
                    cl.addWidget(tr_lbl)
                elif entry.is_translating:
                    tr_lbl = QLabel(i18n.t("status_translating"))
                    tr_lbl.setStyleSheet("color: #7D93AC; font-size: 13px; font-style: italic;")
                    cl.addWidget(tr_lbl)

            self.cards_layout.insertWidget(self.cards_layout.count() - 1, card)

        if was_at_bottom:
            QTimer.singleShot(0, lambda: sb.setValue(sb.maximum()))

    def _copy_single(self, entry: SubtitleEntry) -> None:
        text = entry.source_text if (entry.is_record_only or not entry.translated_text) else f"{entry.source_text}\n{entry.translated_text}"
        QApplication.clipboard().setText(text)
        self._show_toast(self.controller.i18n.t("toast_copied"))

    def closeEvent(self, event) -> None:  # noqa: N802
        self.overlay.close()
        self.controller.shutdown()
        super().closeEvent(event)

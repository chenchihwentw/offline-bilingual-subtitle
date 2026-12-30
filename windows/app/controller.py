"""Qt coordinator bridging Windows WASAPI audio, sherpa-onnx ASR, and llama-server LLM."""

from __future__ import annotations

from collections import deque
from dataclasses import dataclass
import os
from pathlib import Path
import queue
import threading
from typing import Any

import numpy as np
from PySide6.QtCore import QObject, Signal

from app.asr_engine import AsrFinalResult, SherpaAsrEngine
from app.audio_capture import WindowsAudioCapturer, list_audio_devices
from app.i18n import I18n
from app.llm_translator import LocalLlamaTranslator
from app.models import (
    AudioDeviceInfo,
    AudioInputMode,
    ContextPair,
    MicSensitivity,
    SourceLanguageOption,
    SpokenLanguage,
    SubtitleEntry,
    TargetLanguage,
)
from app.paths import (
    AsrPaths,
    discover_asr_paths,
    discover_gguf_models,
    discover_llama_server_exe,
    load_config,
    save_config,
)


@dataclass
class _TranslationTask:
    entry_id: int
    source_text: str
    source_lang: SpokenLanguage
    target_lang: TargetLanguage
    is_retry: bool = False


class SubtitleController(QObject):
    """Main application state & background worker coordinator."""

    entries_changed = Signal()
    draft_changed = Signal(str)
    meter_changed = Signal(float, float)
    listening_changed = Signal(bool)
    status_changed = Signal(str)
    engines_changed = Signal()
    language_changed = Signal()
    error_occurred = Signal(str)

    def __init__(self) -> None:
        super().__init__()
        self._cfg: dict[str, Any] = load_config()
        self.i18n = I18n(str(self._cfg.get("ui_lang", "zh-Hant")))

        self.source_option = self._parse_enum(
            SourceLanguageOption, self._cfg.get("source_option"), SourceLanguageOption.AUTO
        )
        self.target_language = self._parse_enum(
            TargetLanguage, self._cfg.get("target_language"), TargetLanguage.ZH_TW
        )
        self.last_translation_target = self._parse_enum(
            TargetLanguage,
            self._cfg.get("last_translation_target"),
            TargetLanguage.ZH_TW if self.target_language.is_record_only else self.target_language,
        )
        if self.last_translation_target.is_record_only:
            self.last_translation_target = TargetLanguage.ZH_TW
        self.is_bidirectional = bool(self._cfg.get("is_bidirectional", False))
        self.audio_mode = self._parse_enum(
            AudioInputMode, self._cfg.get("audio_mode"), AudioInputMode.SYSTEM_AUDIO
        )
        self.sensitivity = self._parse_enum(
            MicSensitivity, self._cfg.get("sensitivity"), MicSensitivity.HIGH
        )
        default_threads = max(2, min(6, (os.cpu_count() or 4) // 2))
        self.threads = int(self._cfg.get("threads", default_threads))

        self.custom_asr_dir: str = str(self._cfg.get("asr_dir", ""))
        self.custom_llama_exe: str = str(self._cfg.get("llama_exe", ""))
        self.selected_llm_path: str = str(self._cfg.get("llm_model", ""))
        self.selected_device_index: int | None = None

        self.asr_paths: AsrPaths = discover_asr_paths(self.custom_asr_dir or None)
        self.llama_exe: Path | None = discover_llama_server_exe(self.custom_llama_exe or None)
        self.available_llm_models: list[Path] = discover_gguf_models(self.selected_llm_path or None)
        if (not self.selected_llm_path or not Path(self.selected_llm_path).is_file()) and self.available_llm_models:
            self.selected_llm_path = str(self.available_llm_models[0])

        self.loopback_devices: list[AudioDeviceInfo] = []
        self.mic_devices: list[AudioDeviceInfo] = []
        self.refresh_audio_devices()

        self.asr_engine = SherpaAsrEngine()
        self.translator = LocalLlamaTranslator()
        self.capturer = WindowsAudioCapturer()
        self.capturer.set_sensitivity(self.sensitivity)

        self.asr_ready = False
        self.asr_label = ""
        self.llm_ready = False
        self.llm_loading = False
        self.asr_loading = False
        self.is_listening = False

        self.entries: list[SubtitleEntry] = []
        self.draft_text: str = ""
        self._next_id = 1
        self._last_foreign_target = TargetLanguage.EN
        self._recent_context: deque[ContextPair] = deque(maxlen=1)
        self._entries_lock = threading.Lock()

        self._audio_q: queue.Queue[np.ndarray | None] = queue.Queue(maxsize=96)
        self._llm_q: queue.Queue[_TranslationTask | None] = queue.Queue()
        self._shutdown = False

        self._asr_worker = threading.Thread(target=self._asr_loop, name="AsrWorker", daemon=True)
        self._llm_worker = threading.Thread(target=self._llm_loop, name="LlmWorker", daemon=True)
        self._asr_worker.start()
        self._llm_worker.start()

    @staticmethod
    def _parse_enum(cls, value, default):
        try:
            return cls(value)
        except Exception:
            return default

    @property
    def is_record_only(self) -> bool:
        return self.target_language.is_record_only

    @property
    def effective_bidirectional(self) -> bool:
        return self.is_bidirectional and not self.is_record_only and self.asr_paths.has_sensevoice

    def mode_summary(self) -> str:
        src = self.i18n.source_label(self.source_option)
        if self.is_record_only:
            return f"{src} · {self.i18n.t('record_only_btn')}"
        tgt = self.i18n.target_code(self.target_language)
        if self.effective_bidirectional:
            return f"{src} ↔ {tgt}"
        return f"{src} → {tgt}"

    def persist_config(self, extra: dict[str, Any] | None = None) -> None:
        self._cfg.update({
            "ui_lang": self.i18n.lang,
            "source_option": self.source_option.value,
            "target_language": self.target_language.value,
            "last_translation_target": self.last_translation_target.value,
            "is_bidirectional": self.is_bidirectional,
            "audio_mode": self.audio_mode.value,
            "sensitivity": self.sensitivity.value,
            "threads": self.threads,
            "asr_dir": self.custom_asr_dir,
            "llama_exe": self.custom_llama_exe,
            "llm_model": self.selected_llm_path,
        })
        if extra:
            self._cfg.update(extra)
        save_config(self._cfg)

    def get_config_value(self, key: str, default: Any = None) -> Any:
        return self._cfg.get(key, default)

    def refresh_audio_devices(self) -> None:
        try:
            self.loopback_devices, self.mic_devices = list_audio_devices()
        except Exception:
            self.loopback_devices, self.mic_devices = [], []

    def initialize_engines_async(self) -> None:
        threading.Thread(target=self._init_asr_thread, name="InitAsr", daemon=True).start()
        threading.Thread(target=self._init_llm_thread, name="InitLlm", daemon=True).start()

    def _init_asr_thread(self) -> None:
        self.asr_loading = True
        self.asr_ready = False
        self.status_changed.emit(self.i18n.t("status_loading_asr"))
        self.engines_changed.emit()
        try:
            self.asr_paths = discover_asr_paths(self.custom_asr_dir or None)
            if not self.asr_paths.has_vad or not (self.asr_paths.has_sensevoice or self.asr_paths.has_moonshine):
                self.asr_label = ""
                self.asr_ready = False
                self.status_changed.emit(self.i18n.t("status_no_asr"))
                return
            label = self.asr_engine.initialize(
                paths=self.asr_paths,
                source_option=self.source_option,
                is_bidirectional=self.is_bidirectional,
                is_record_only=self.is_record_only,
                sensitivity=self.sensitivity,
                threads=self.threads,
            )
            self.asr_label = label
            self.asr_ready = True
            self._emit_idle_or_listening_status()
        except Exception as exc:
            self.asr_ready = False
            self.error_occurred.emit(f"ASR init failed: {exc}")
        finally:
            self.asr_loading = False
            self.engines_changed.emit()

    def _init_llm_thread(self) -> None:
        self.llm_loading = True
        self.llm_ready = False
        self.engines_changed.emit()
        try:
            self.llama_exe = discover_llama_server_exe(self.custom_llama_exe or None)
            self.available_llm_models = discover_gguf_models(self.selected_llm_path or None)
            if (not self.selected_llm_path or not Path(self.selected_llm_path).is_file()) and self.available_llm_models:
                self.selected_llm_path = str(self.available_llm_models[0])

            if self.llama_exe is None or not self.selected_llm_path or not Path(self.selected_llm_path).is_file():
                self.llm_ready = False
                if self.asr_ready:
                    self.status_changed.emit(self.i18n.t("status_no_llm"))
                return

            self.status_changed.emit(self.i18n.t("status_loading_llm"))
            self.translator.load_model(
                server_exe=self.llama_exe,
                model_path=Path(self.selected_llm_path),
                threads=self.threads,
                n_ctx=2048,
            )
            self.llm_ready = True
            self._emit_idle_or_listening_status()
            self._enqueue_untranslated()
        except Exception as exc:
            self.llm_ready = False
            self.error_occurred.emit(f"LLM init failed: {exc}")
        finally:
            self.llm_loading = False
            self.engines_changed.emit()

    def _emit_idle_or_listening_status(self) -> None:
        if self.is_listening:
            key = "status_listening_sys" if self.audio_mode == AudioInputMode.SYSTEM_AUDIO else "status_listening_mic"
            self.status_changed.emit(self.i18n.t(key))
        elif self.asr_ready:
            self.status_changed.emit(self.i18n.t("status_ready"))

    # MARK: - Language & Settings Controls

    def set_ui_language(self, lang: str) -> None:
        self.i18n.set_lang(lang)
        self.persist_config()
        self.language_changed.emit()
        self._emit_idle_or_listening_status()

    def set_source_option(self, option: SourceLanguageOption) -> None:
        if option == self.source_option:
            return
        self.source_option = option
        if not self.target_language.is_record_only and not self.is_bidirectional:
            if option.fixed_spoken is not None and self.target_language.matches_spoken(option.fixed_spoken):
                self.target_language = (
                    TargetLanguage.ZH_TW if option.fixed_spoken == SpokenLanguage.EN else TargetLanguage.EN
                )
                self.last_translation_target = self.target_language
        self._recent_context.clear()
        self.persist_config()
        self.language_changed.emit()
        threading.Thread(target=self._init_asr_thread, name="ReloadAsr", daemon=True).start()

    def set_target_language(self, target: TargetLanguage) -> None:
        if target == self.target_language:
            return
        was_record_only = self.target_language.is_record_only
        self.target_language = target
        if not target.is_record_only:
            self.last_translation_target = target
        self._recent_context.clear()
        self.persist_config()
        self.language_changed.emit()
        if was_record_only != target.is_record_only and self.is_bidirectional:
            threading.Thread(target=self._init_asr_thread, name="ReloadAsr", daemon=True).start()

    def toggle_bidirectional(self) -> None:
        if self.is_record_only or not self.asr_paths.has_sensevoice:
            return
        self.is_bidirectional = not self.is_bidirectional
        self._recent_context.clear()
        self.persist_config()
        self.language_changed.emit()
        threading.Thread(target=self._init_asr_thread, name="ReloadAsr", daemon=True).start()

    def toggle_record_only(self) -> None:
        if self.is_record_only:
            self.set_target_language(self.last_translation_target)
        else:
            self.set_target_language(TargetLanguage.NONE)

    def set_audio_mode(self, mode: AudioInputMode) -> None:
        if mode == self.audio_mode:
            return
        was_listening = self.is_listening
        if was_listening:
            self.stop_listening()
        self.audio_mode = mode
        self.selected_device_index = None
        self.persist_config()
        self.language_changed.emit()
        if was_listening:
            self.start_listening()

    def set_device_index(self, device_index: int | None) -> None:
        self.selected_device_index = device_index
        if self.is_listening:
            self.stop_listening()
            self.start_listening()

    def apply_settings(
        self,
        ui_lang: str,
        llm_model: str,
        llama_exe: str,
        asr_dir: str,
        sensitivity: MicSensitivity,
        threads: int,
    ) -> None:
        lang_changed = ui_lang != self.i18n.lang
        asr_changed = asr_dir != self.custom_asr_dir or threads != self.threads
        llm_changed = llm_model != self.selected_llm_path or llama_exe != self.custom_llama_exe or threads != self.threads
        sens_changed = sensitivity != self.sensitivity

        self.i18n.set_lang(ui_lang)
        self.selected_llm_path = llm_model
        self.custom_llama_exe = llama_exe
        self.custom_asr_dir = asr_dir
        self.sensitivity = sensitivity
        self.threads = max(1, threads)
        self.capturer.set_sensitivity(sensitivity)
        self.persist_config()

        if lang_changed:
            self.language_changed.emit()

        if asr_changed:
            threading.Thread(target=self._init_asr_thread, name="ReloadAsr", daemon=True).start()
        elif sens_changed:
            threading.Thread(target=lambda: self.asr_engine.update_sensitivity(sensitivity), daemon=True).start()

        if llm_changed:
            threading.Thread(target=self._init_llm_thread, name="ReloadLlm", daemon=True).start()

    # MARK: - Listening Lifecycle

    def toggle_listening(self) -> None:
        if self.is_listening:
            self.stop_listening()
        else:
            self.start_listening()

    def start_listening(self) -> None:
        if self.is_listening:
            return
        if not self.asr_ready:
            self.error_occurred.emit(self.i18n.t("status_no_asr"))
            return

        self.asr_engine.reset_session()
        self.draft_text = ""
        self.draft_changed.emit("")
        while not self._audio_q.empty():
            try:
                self._audio_q.get_nowait()
            except queue.Empty:
                break

        self.is_listening = True
        self.listening_changed.emit(True)
        self._emit_idle_or_listening_status()

        def _on_chunk(chunk: np.ndarray) -> None:
            try:
                self._audio_q.put_nowait(chunk)
            except queue.Full:
                try:
                    self._audio_q.get_nowait()
                    self._audio_q.put_nowait(chunk)
                except Exception:
                    pass

        def _on_meter(level: float, db: float) -> None:
            self.meter_changed.emit(level, db)

        def _on_error(err: str) -> None:
            self.is_listening = False
            self.listening_changed.emit(False)
            self.meter_changed.emit(0.0, -60.0)
            self.error_occurred.emit(err)

        self.capturer.start(
            mode=self.audio_mode,
            device_index=self.selected_device_index,
            on_chunk=_on_chunk,
            on_meter=_on_meter,
            on_error=_on_error,
        )

    def stop_listening(self) -> None:
        if not self.is_listening:
            return
        self.capturer.stop()
        self.is_listening = False
        self.listening_changed.emit(False)
        self.meter_changed.emit(0.0, -60.0)
        self._emit_idle_or_listening_status()

        def _flush() -> None:
            self.asr_engine.flush_remaining(
                on_draft_cleared=self._on_asr_draft_cleared,
                on_final=self._on_asr_final,
            )

        threading.Thread(target=_flush, name="AsrFlush", daemon=True).start()

    def clear_subtitles(self) -> None:
        self.translator.cancel_current()
        while not self._llm_q.empty():
            try:
                self._llm_q.get_nowait()
            except queue.Empty:
                break
        self._recent_context.clear()
        self.asr_engine.reset_session()
        with self._entries_lock:
            self.entries.clear()
        self.draft_text = ""
        self.draft_changed.emit("")
        self.entries_changed.emit()

    def retry_translation(self, entry_id: int) -> None:
        with self._entries_lock:
            entry = next((e for e in self.entries if e.id == entry_id), None)
            if entry is None or entry.is_translating:
                return
            target = self.last_translation_target if entry.is_record_only else entry.target_language
            if target.is_record_only or not self.llm_ready:
                return
            entry.target_language = target
            entry.translated_text = ""
            entry.is_translating = True
            entry.translation_failed = False
            task = _TranslationTask(
                entry_id=entry.id,
                source_text=entry.source_text,
                source_lang=entry.source_language,
                target_lang=target,
                is_retry=True,
            )
        self.entries_changed.emit()
        self._llm_q.put(task)

    def edit_entry_source(self, entry_id: int, new_text: str, retranslate: bool) -> None:
        cleaned = new_text.strip()
        if not cleaned or self.is_listening:
            return
        task: _TranslationTask | None = None
        with self._entries_lock:
            entry = next((e for e in self.entries if e.id == entry_id), None)
            if entry is None:
                return
            entry.source_text = cleaned
            target = self.last_translation_target if (entry.is_record_only and retranslate) else entry.target_language
            if retranslate and not target.is_record_only and self.llm_ready:
                entry.target_language = target
                entry.translated_text = ""
                entry.is_translating = True
                entry.translation_failed = False
                task = _TranslationTask(
                    entry_id=entry.id,
                    source_text=cleaned,
                    source_lang=entry.source_language,
                    target_lang=target,
                    is_retry=True,
                )
        self.entries_changed.emit()
        if task is not None:
            self._llm_q.put(task)

    def get_entries_snapshot(self) -> list[SubtitleEntry]:
        with self._entries_lock:
            return list(self.entries)

    # MARK: - Internal Workers

    def _asr_loop(self) -> None:
        while not self._shutdown:
            try:
                chunk = self._audio_q.get(timeout=0.3)
            except queue.Empty:
                continue
            if chunk is None:
                break
            if not self.asr_ready:
                continue
            try:
                self.asr_engine.process_chunk(
                    chunk,
                    on_draft=self._on_asr_draft,
                    on_final=self._on_asr_final,
                )
            except Exception as exc:
                self.error_occurred.emit(f"ASR error: {exc}")

    def _on_asr_draft(self, text: str) -> None:
        self.draft_text = text
        self.draft_changed.emit(text)

    def _on_asr_draft_cleared(self) -> None:
        self.draft_text = ""
        self.draft_changed.emit("")

    def _resolve_target(self, spoken: SpokenLanguage) -> TargetLanguage:
        cfg_tgt = self.target_language
        if cfg_tgt.is_record_only:
            return TargetLanguage.NONE

        if self.effective_bidirectional:
            if cfg_tgt.matches_spoken(spoken):
                fixed = self.source_option.fixed_spoken
                if fixed is not None:
                    paired = fixed.to_target_language(prefer_simplified=(self.i18n.lang == "zh-Hans"))
                    if not paired.matches_spoken(spoken):
                        return paired
                return TargetLanguage.EN if self._last_foreign_target.matches_spoken(spoken) else self._last_foreign_target
            else:
                if not (spoken == SpokenLanguage.YUE and cfg_tgt.matches_spoken(SpokenLanguage.ZH)):
                    self._last_foreign_target = spoken.to_target_language(prefer_simplified=(self.i18n.lang == "zh-Hans"))
                return cfg_tgt

        if cfg_tgt.matches_spoken(spoken):
            allow_script = (
                self.source_option == SourceLanguageOption.ZH
                and spoken == SpokenLanguage.ZH
                and cfg_tgt == TargetLanguage.ZH_TW
            )
            if not allow_script:
                return TargetLanguage.NONE
        return cfg_tgt

    def _on_asr_final(self, result: AsrFinalResult) -> None:
        cleaned = result.text.strip()
        if not cleaned:
            return
        if result.spoken_language in (SpokenLanguage.ZH, SpokenLanguage.YUE):
            display_target = TargetLanguage.ZH_CN if self.i18n.lang == "zh-Hans" else TargetLanguage.ZH_TW
            cleaned = self.translator.convert_chinese(cleaned, display_target)

        target = self._resolve_target(result.spoken_language)
        should_translate = (not target.is_record_only) and (self.llm_ready or self.llm_loading)

        with self._entries_lock:
            entry = SubtitleEntry(
                id=self._next_id,
                source_text=cleaned,
                source_language=result.spoken_language,
                target_language=target,
                is_translating=should_translate,
            )
            self._next_id += 1
            self.entries.append(entry)

        self.draft_text = ""
        self.draft_changed.emit("")
        self.entries_changed.emit()

        if should_translate and self.llm_ready:
            self._llm_q.put(
                _TranslationTask(
                    entry_id=entry.id,
                    source_text=cleaned,
                    source_lang=result.spoken_language,
                    target_lang=target,
                )
            )

    def _enqueue_untranslated(self) -> None:
        tasks: list[_TranslationTask] = []
        with self._entries_lock:
            for e in self.entries:
                if not e.is_record_only and not e.translated_text:
                    e.is_translating = True
                    e.translation_failed = False
                    tasks.append(
                        _TranslationTask(
                            entry_id=e.id,
                            source_text=e.source_text,
                            source_lang=e.source_language,
                            target_lang=e.target_language,
                        )
                    )
        if tasks:
            self.entries_changed.emit()
            for t in tasks:
                self._llm_q.put(t)

    def _llm_loop(self) -> None:
        while not self._shutdown:
            try:
                task = self._llm_q.get(timeout=0.3)
            except queue.Empty:
                continue
            if task is None:
                break
            if task.target_lang.is_record_only or not self.llm_ready:
                self._update_entry_translation(task.entry_id, "", False, False)
                continue

            is_backlogged = (not task.is_retry) and (self._llm_q.qsize() >= 1)
            history = [] if is_backlogged else list(self._recent_context)

            try:
                final_tr = self.translator.translate_streaming(
                    source_text=task.source_text,
                    source_lang=task.source_lang,
                    target_lang=task.target_lang,
                    recent_history=history,
                    on_token=lambda acc, eid=task.entry_id: self._update_entry_translation(eid, acc, True, False),
                    temperature_override=0.25 if task.is_retry else None,
                    allow_leak_retry=not is_backlogged,
                )
                failed = not bool(final_tr.strip())
                self._update_entry_translation(task.entry_id, final_tr, False, failed)
                if not failed and not task.is_retry:
                    self._recent_context.append(
                        ContextPair(
                            source_text=task.source_text,
                            translated_text=final_tr,
                            source_language=task.source_lang,
                            target_language=task.target_lang,
                        )
                    )
            except Exception:
                self._update_entry_translation(task.entry_id, "", False, True)

    def _update_entry_translation(self, entry_id: int, text: str, is_translating: bool, failed: bool) -> None:
        with self._entries_lock:
            entry = next((e for e in self.entries if e.id == entry_id), None)
            if entry is None:
                return
            if text or not is_translating:
                entry.translated_text = text
            entry.is_translating = is_translating
            entry.translation_failed = failed
        self.entries_changed.emit()

    def shutdown(self) -> None:
        self._shutdown = True
        self.capturer.stop()
        self.translator.stop()
        try:
            self._audio_q.put_nowait(None)
        except Exception:
            pass
        try:
            self._llm_q.put_nowait(None)
        except Exception:
            pass

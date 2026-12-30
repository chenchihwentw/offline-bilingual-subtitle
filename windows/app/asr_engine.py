"""Offline ASR Engine using sherpa-onnx (Silero VAD + SenseVoice-Small 5-lang / Moonshine-EN)."""

from __future__ import annotations

from dataclasses import dataclass
import re
import threading
import time
from typing import Callable

import numpy as np
import sherpa_onnx

from app.models import AsrBackend, MicSensitivity, SourceLanguageOption, SpokenLanguage
from app.paths import AsrPaths

SAMPLE_RATE = 16000
PRE_ROLL_SAMPLES = int(SAMPLE_RATE * 0.35)
MIN_DRAFT_SAMPLES = int(SAMPLE_RATE * 0.45)
LONG_SPEECH_SAMPLES = int(SAMPLE_RATE * 3.0)
MAX_DRAFT_SAMPLES = int(SAMPLE_RATE * 10.0)
STALE_SPEECH_FINALIZE_SAMPLES = int(SAMPLE_RATE * 0.95)
PAD_SILENCE_SAMPLES = int(SAMPLE_RATE * 0.25)

TAG_PATTERN = re.compile(r"<\|[^|]+\|>")
WHITESPACE_PATTERN = re.compile(r"\s+")


@dataclass
class AsrFinalResult:
    text: str
    spoken_language: SpokenLanguage


class SherpaAsrEngine:
    """Thread-safe sherpa-onnx VAD + OfflineRecognizer wrapper mirroring Android/iOS behavior."""

    def __init__(self) -> None:
        self._lock = threading.RLock()
        self._vad: sherpa_onnx.VoiceActivityDetector | None = None
        self._recognizer: sherpa_onnx.OfflineRecognizer | None = None
        self._backend: AsrBackend = AsrBackend.SENSE_VOICE
        self._fixed_lang: SpokenLanguage | None = None
        self._sensevoice_lang: str = "auto"
        self._asr_paths: AsrPaths | None = None
        self._sensitivity: MicSensitivity = MicSensitivity.HIGH
        self._threads: int = 4

        self._pre_roll = np.zeros(0, dtype=np.float32)
        self._active_chunks: list[np.ndarray] = []
        self._active_samples: int = 0
        self._in_speech = False
        self._silence_after_speech = 0
        self._last_draft_time = 0.0
        self._last_draft_samples = 0
        self._last_draft_text = ""
        self._last_draft_lang: SpokenLanguage = SpokenLanguage.EN
        self._consecutive_short_draft = 0

    @property
    def is_initialized(self) -> bool:
        with self._lock:
            return self._vad is not None and self._recognizer is not None

    def initialize(
        self,
        paths: AsrPaths,
        source_option: SourceLanguageOption,
        is_bidirectional: bool,
        is_record_only: bool,
        sensitivity: MicSensitivity,
        threads: int = 4,
    ) -> str:
        with self._lock:
            if not paths.has_vad or paths.silero_vad is None:
                raise FileNotFoundError("silero_vad.onnx not found")

            self._asr_paths = paths
            self._sensitivity = sensitivity
            self._threads = max(1, threads)

            # Decide backend
            if is_bidirectional and not is_record_only and paths.has_sensevoice:
                backend = AsrBackend.SENSE_VOICE
                sv_lang = "auto"
                fixed_lang = None
            elif source_option.backend == AsrBackend.MOONSHINE_EN and paths.has_moonshine:
                backend = AsrBackend.MOONSHINE_EN
                sv_lang = ""
                fixed_lang = SpokenLanguage.EN
            elif paths.has_sensevoice:
                backend = AsrBackend.SENSE_VOICE
                sv_lang = source_option.sensevoice_lang or "auto"
                fixed_lang = source_option.fixed_spoken
            elif paths.has_moonshine:
                backend = AsrBackend.MOONSHINE_EN
                sv_lang = ""
                fixed_lang = SpokenLanguage.EN
            else:
                raise FileNotFoundError("Neither SenseVoice nor Moonshine ASR models were found")

            self._configure_vad_locked(str(paths.silero_vad), sensitivity)

            if backend == AsrBackend.MOONSHINE_EN:
                self._recognizer = sherpa_onnx.OfflineRecognizer.from_moonshine(
                    preprocessor=str(paths.moonshine_pre),
                    encoder=str(paths.moonshine_enc),
                    uncached_decoder=str(paths.moonshine_uncached),
                    cached_decoder=str(paths.moonshine_cached),
                    tokens=str(paths.moonshine_tokens),
                    num_threads=self._threads,
                    decoding_method="greedy_search",
                    provider="cpu",
                )
                label = "Moonshine-Medium-EN"
            else:
                self._recognizer = sherpa_onnx.OfflineRecognizer.from_sense_voice(
                    model=str(paths.sensevoice_model),
                    tokens=str(paths.sensevoice_tokens),
                    num_threads=self._threads,
                    language=sv_lang,
                    use_itn=True,
                    decoding_method="greedy_search",
                    provider="cpu",
                )
                label = f"SenseVoice-Small ({sv_lang})"

            self._backend = backend
            self._sensevoice_lang = sv_lang
            self._fixed_lang = fixed_lang
            self._reset_buffers_locked()
            return label

    def update_sensitivity(self, sensitivity: MicSensitivity) -> None:
        with self._lock:
            self._sensitivity = sensitivity
            if self._asr_paths and self._asr_paths.silero_vad and self._asr_paths.silero_vad.is_file():
                self._configure_vad_locked(str(self._asr_paths.silero_vad), sensitivity)
                self._reset_buffers_locked()

    def _configure_vad_locked(self, vad_path: str, sensitivity: MicSensitivity) -> None:
        vad_cfg = sherpa_onnx.VadModelConfig()
        vad_cfg.silero_vad.model = vad_path
        vad_cfg.silero_vad.threshold = sensitivity.vad_threshold
        vad_cfg.silero_vad.min_silence_duration = 0.55
        vad_cfg.silero_vad.min_speech_duration = sensitivity.min_speech_duration
        vad_cfg.silero_vad.window_size = 512
        vad_cfg.silero_vad.max_speech_duration = 8.0
        vad_cfg.sample_rate = SAMPLE_RATE
        vad_cfg.num_threads = 1
        vad_cfg.provider = "cpu"
        self._vad = sherpa_onnx.VoiceActivityDetector(vad_cfg, buffer_size_in_seconds=30.0)

    def reset_session(self) -> None:
        with self._lock:
            if self._vad is not None:
                self._vad.reset()
            self._reset_buffers_locked()

    def _reset_buffers_locked(self) -> None:
        self._pre_roll = np.zeros(0, dtype=np.float32)
        self._active_chunks.clear()
        self._active_samples = 0
        self._in_speech = False
        self._silence_after_speech = 0
        self._last_draft_time = 0.0
        self._last_draft_samples = 0
        self._last_draft_text = ""
        self._consecutive_short_draft = 0

    def process_chunk(
        self,
        chunk: np.ndarray,
        on_draft: Callable[[str], None],
        on_final: Callable[[AsrFinalResult], None],
    ) -> None:
        with self._lock:
            vad = self._vad
            if vad is None or self._recognizer is None or len(chunk) == 0:
                return

            vad.accept_waveform(chunk)
            speaking = vad.is_speech_detected()
            latest_speaking = speaking
            emitted_final = False

            if speaking:
                self._silence_after_speech = 0
            elif self._in_speech:
                self._silence_after_speech += len(chunk)

            if speaking and not self._in_speech:
                self._in_speech = True
                self._silence_after_speech = 0
                self._consecutive_short_draft = 0
                self._last_draft_time = 0.0
                self._active_chunks.clear()
                self._active_samples = 0
                if len(self._pre_roll) > 0:
                    self._active_chunks.append(self._pre_roll.copy())
                    self._active_samples += len(self._pre_roll)

            if self._in_speech:
                self._active_chunks.append(chunk)
                self._active_samples += len(chunk)

            # Update rolling pre-roll buffer
            if len(self._pre_roll) == 0:
                merged = chunk
            else:
                merged = np.concatenate((self._pre_roll, chunk))
            if len(merged) > PRE_ROLL_SAMPLES:
                self._pre_roll = merged[-PRE_ROLL_SAMPLES:].copy()
            else:
                self._pre_roll = merged.copy()

            # Drain finalized VAD segments immediately
            while not vad.empty():
                seg_samples = np.asarray(vad.front.samples, dtype=np.float32)
                vad.pop()
                decoded = self._decode_locked(self._pad_silence(seg_samples))
                final_res = self._resolve_final_locked(decoded)
                self._clear_draft_locked()
                latest_speaking = vad.is_speech_detected()
                emitted_final = True

                if final_res is not None:
                    on_final(final_res)
                else:
                    on_draft("")

                if latest_speaking:
                    self._in_speech = True
                    self._last_draft_time = 0.0
                    if len(self._pre_roll) > 0:
                        self._active_chunks.append(self._pre_roll.copy())
                        self._active_samples += len(self._pre_roll)

            # Force finalize long uninterrupted speech (>10s)
            if self._in_speech and self._active_samples >= MAX_DRAFT_SAMPLES:
                buf = self._concat_active_locked()
                decoded = self._decode_locked(self._pad_silence(buf))
                final_res = self._resolve_final_locked(decoded)
                vad.reset()
                self._clear_draft_locked()
                emitted_final = True
                if final_res is not None:
                    on_final(final_res)
                else:
                    on_draft("")

            # Recover stale speech if VAD dropped without emitting segment
            if self._in_speech and not speaking and self._silence_after_speech >= STALE_SPEECH_FINALIZE_SAMPLES:
                buf = self._concat_active_locked()
                decoded = self._decode_locked(self._pad_silence(buf))
                final_res = self._resolve_final_locked(decoded)
                self._clear_draft_locked()
                emitted_final = True
                if final_res is not None:
                    on_final(final_res)
                else:
                    on_draft("")

            if emitted_final and not self._in_speech:
                return

            # Throttled live draft update
            now = time.monotonic()
            interval = 0.36 if self._active_samples >= LONG_SPEECH_SAMPLES else 0.24
            if (
                self._in_speech
                and self._active_samples >= MIN_DRAFT_SAMPLES
                and self._active_samples > self._last_draft_samples
                and (self._last_draft_time == 0.0 or (now - self._last_draft_time) >= interval)
            ):
                snapshot = self._pad_silence(self._concat_active_locked())
                decoded = self._decode_locked(snapshot)
                self._last_draft_time = time.monotonic()
                self._last_draft_samples = self._active_samples
                if decoded is not None and decoded.text != self._last_draft_text:
                    is_shrink = len(self._last_draft_text) >= 12 and len(decoded.text) < int(len(self._last_draft_text) * 0.45)
                    if is_shrink and self._consecutive_short_draft < 1:
                        self._consecutive_short_draft += 1
                    else:
                        self._consecutive_short_draft = 0
                        self._last_draft_text = decoded.text
                        self._last_draft_lang = decoded.spoken_language
                        on_draft(decoded.text)

    def flush_remaining(
        self,
        on_draft_cleared: Callable[[], None],
        on_final: Callable[[AsrFinalResult], None],
    ) -> None:
        with self._lock:
            vad = self._vad
            if vad is None or self._recognizer is None:
                return
            vad.flush()
            emitted = False
            while not vad.empty():
                seg_samples = np.asarray(vad.front.samples, dtype=np.float32)
                vad.pop()
                decoded = self._decode_locked(self._pad_silence(seg_samples))
                final_res = self._resolve_final_locked(decoded)
                if final_res is not None:
                    emitted = True
                    on_final(final_res)

            if not emitted and self._active_samples >= MIN_DRAFT_SAMPLES:
                buf = self._concat_active_locked()
                decoded = self._decode_locked(self._pad_silence(buf))
                final_res = self._resolve_final_locked(decoded)
                if final_res is not None:
                    on_final(final_res)

            vad.reset()
            self._reset_buffers_locked()
            on_draft_cleared()

    def _clear_draft_locked(self) -> None:
        self._active_chunks.clear()
        self._active_samples = 0
        self._in_speech = False
        self._silence_after_speech = 0
        self._last_draft_samples = 0
        self._last_draft_text = ""
        self._consecutive_short_draft = 0

    def _concat_active_locked(self) -> np.ndarray:
        if not self._active_chunks:
            return np.zeros(0, dtype=np.float32)
        if len(self._active_chunks) == 1:
            return self._active_chunks[0]
        return np.concatenate(self._active_chunks)

    @staticmethod
    def _pad_silence(samples: np.ndarray) -> np.ndarray:
        if len(samples) == 0:
            return samples
        pad = np.zeros(PAD_SILENCE_SAMPLES, dtype=np.float32)
        return np.concatenate((pad, samples, pad))

    def _resolve_final_locked(self, seg_decoded: AsrFinalResult | None) -> AsrFinalResult | None:
        if seg_decoded is not None and seg_decoded.text:
            return seg_decoded
        if self._last_draft_text:
            return AsrFinalResult(text=self._last_draft_text, spoken_language=self._last_draft_lang)
        return None

    def _decode_locked(self, samples: np.ndarray) -> AsrFinalResult | None:
        rec = self._recognizer
        if rec is None or len(samples) < 800:
            return None
        stream = rec.create_stream()
        stream.accept_waveform(SAMPLE_RATE, samples)
        rec.decode_stream(stream)
        raw_text = (stream.result.text or "").strip()
        cleaned = TAG_PATTERN.sub("", raw_text)
        cleaned = WHITESPACE_PATTERN.sub(" ", cleaned).strip()
        if not cleaned or self._is_noise_only(cleaned):
            return None

        raw_lang = (getattr(stream.result, "lang", "") or "").lower().strip()
        spoken = self._detect_spoken_language(raw_lang, cleaned)
        return AsrFinalResult(text=cleaned, spoken_language=spoken)

    def _detect_spoken_language(self, raw_lang: str, text: str) -> SpokenLanguage:
        if self._fixed_lang is not None:
            return self._fixed_lang
        if "ja" in raw_lang:
            return SpokenLanguage.JA
        if "ko" in raw_lang:
            return SpokenLanguage.KO
        if "yue" in raw_lang:
            return SpokenLanguage.YUE
        if "en" in raw_lang:
            return SpokenLanguage.EN
        if "zh" in raw_lang:
            return SpokenLanguage.ZH

        # Script fallback
        if any(0x3040 <= ord(ch) <= 0x30FF for ch in text):
            return SpokenLanguage.JA
        if any(0xAC00 <= ord(ch) <= 0xD7AF for ch in text):
            return SpokenLanguage.KO
        if any(0x4E00 <= ord(ch) <= 0x9FFF for ch in text):
            return SpokenLanguage.ZH
        return SpokenLanguage.EN

    @staticmethod
    def _is_noise_only(text: str) -> bool:
        stripped = re.sub(r"[\s.,!?;:'\"()\[\]\-…，。！？、；：「」『』（）]", "", text)
        return len(stripped) == 0

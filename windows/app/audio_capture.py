"""Windows WASAPI Loopback (System Audio) & Microphone capture via PyAudioWPatch -> 16 kHz Mono Float32."""

from __future__ import annotations

import math
import threading
import time
from typing import Callable

import numpy as np
import pyaudiowpatch as pyaudio

from app.models import AudioDeviceInfo, AudioInputMode, MicSensitivity

TARGET_SAMPLE_RATE = 16000


def list_audio_devices() -> tuple[list[AudioDeviceInfo], list[AudioDeviceInfo]]:
    """Returns (loopback_devices, mic_devices)."""
    loopbacks: list[AudioDeviceInfo] = []
    mics: list[AudioDeviceInfo] = []

    p = pyaudio.PyAudio()
    try:
        default_loopback_idx: int | None = None
        try:
            wasapi_info = p.get_host_api_info_by_type(pyaudio.paWASAPI)
            default_speakers = p.get_device_info_by_index(wasapi_info["defaultOutputDevice"])
            if not default_speakers.get("isLoopbackDevice", False):
                for lb in p.get_loopback_device_info_generator():
                    if default_speakers["name"] in lb["name"]:
                        default_loopback_idx = int(lb["index"])
                        break
            else:
                default_loopback_idx = int(default_speakers["index"])
        except Exception:
            pass

        default_mic_idx: int | None = None
        try:
            default_mic_idx = int(p.get_default_input_device_info()["index"])
        except Exception:
            pass

        try:
            for lb in p.get_loopback_device_info_generator():
                idx = int(lb["index"])
                loopbacks.append(
                    AudioDeviceInfo(
                        index=idx,
                        name=str(lb["name"]),
                        is_loopback=True,
                        channels=max(1, int(lb.get("maxInputChannels", 2))),
                        default_sample_rate=int(lb.get("defaultSampleRate", 48000)),
                        is_default=(idx == default_loopback_idx),
                    )
                )
        except Exception:
            pass

        # Sort default loopback first
        loopbacks.sort(key=lambda d: (not d.is_default, d.name.lower()))

        seen_mic_names: set[str] = set()
        for i in range(p.get_device_count()):
            info = p.get_device_info_by_index(i)
            if info.get("isLoopbackDevice", False):
                continue
            max_in = int(info.get("maxInputChannels", 0))
            if max_in <= 0:
                continue
            name = str(info["name"])
            if name in seen_mic_names:
                continue
            seen_mic_names.add(name)
            mics.append(
                AudioDeviceInfo(
                    index=i,
                    name=name,
                    is_loopback=False,
                    channels=max(1, min(2, max_in)),
                    default_sample_rate=int(info.get("defaultSampleRate", 48000)),
                    is_default=(i == default_mic_idx),
                )
            )
        mics.sort(key=lambda d: (not d.is_default, d.name.lower()))
    finally:
        p.terminate()

    return loopbacks, mics


class WindowsAudioCapturer:
    """Captures either Windows system output (WASAPI Loopback) or Microphone at 16 kHz Mono Float32."""

    def __init__(self) -> None:
        self._stop_event = threading.Event()
        self._thread: threading.Thread | None = None
        self._lock = threading.Lock()
        self._sensitivity = MicSensitivity.HIGH
        self._is_running = False

    @property
    def is_running(self) -> bool:
        return self._is_running

    def set_sensitivity(self, sensitivity: MicSensitivity) -> None:
        self._sensitivity = sensitivity

    def start(
        self,
        mode: AudioInputMode,
        device_index: int | None,
        on_chunk: Callable[[np.ndarray], None],
        on_meter: Callable[[float, float], None],
        on_error: Callable[[str], None],
    ) -> None:
        self.stop()
        self._stop_event.clear()
        self._is_running = True
        self._thread = threading.Thread(
            target=self._run_loop,
            args=(mode, device_index, on_chunk, on_meter, on_error),
            name="WindowsAudioCaptureThread",
            daemon=True,
        )
        self._thread.start()

    def stop(self) -> None:
        self._stop_event.set()
        t = self._thread
        if t is not None and t.is_alive():
            t.join(timeout=2.0)
        self._thread = None
        self._is_running = False

    def _run_loop(
        self,
        mode: AudioInputMode,
        device_index: int | None,
        on_chunk: Callable[[np.ndarray], None],
        on_meter: Callable[[float, float], None],
        on_error: Callable[[str], None],
    ) -> None:
        p = pyaudio.PyAudio()
        stream = None
        try:
            dev_info = self._resolve_device(p, mode, device_index)
            in_rate = int(dev_info.get("defaultSampleRate", 48000))
            channels = max(1, int(dev_info.get("maxInputChannels", 2)))
            if mode == AudioInputMode.MICROPHONE:
                channels = min(2, channels)

            frames_per_buffer = max(512, int(in_rate * 0.064))
            stream = p.open(
                format=pyaudio.paFloat32,
                channels=channels,
                rate=in_rate,
                input=True,
                input_device_index=int(dev_info["index"]),
                frames_per_buffer=frames_per_buffer,
            )

            last_meter_t = 0.0
            while not self._stop_event.is_set():
                try:
                    raw = stream.read(frames_per_buffer, exception_on_overflow=False)
                except Exception as read_err:
                    if self._stop_event.is_set():
                        break
                    # WASAPI loopback returns momentarily empty/error if audio device reconfigures
                    time.sleep(0.05)
                    continue

                if not raw:
                    continue

                samples = np.frombuffer(raw, dtype=np.float32)
                if channels > 1:
                    usable = (len(samples) // channels) * channels
                    if usable <= 0:
                        continue
                    mono = samples[:usable].reshape(-1, channels).mean(axis=1)
                else:
                    mono = samples

                if in_rate != TARGET_SAMPLE_RATE and len(mono) > 1:
                    out_len = max(1, int(round(len(mono) * TARGET_SAMPLE_RATE / in_rate)))
                    x_old = np.linspace(0.0, 1.0, num=len(mono), endpoint=False)
                    x_new = np.linspace(0.0, 1.0, num=out_len, endpoint=False)
                    pcm16k = np.interp(x_new, x_old, mono).astype(np.float32)
                else:
                    pcm16k = mono.astype(np.float32, copy=True)

                # Soft-limiting gain: gentle for system audio, sensitivity-driven for mic
                if mode == AudioInputMode.SYSTEM_AUDIO:
                    gain = 1.35
                    knee = 0.75
                else:
                    gain = self._sensitivity.gain
                    knee = 0.65

                amplified = pcm16k * gain
                abs_a = np.abs(amplified)
                over = abs_a > knee
                if np.any(over):
                    headroom = 1.0 - knee
                    excess = (abs_a[over] - knee) / headroom
                    amplified[over] = np.sign(amplified[over]) * (knee + headroom * np.tanh(excess))
                pcm16k = np.clip(amplified, -1.0, 1.0).astype(np.float32)

                on_chunk(pcm16k)

                now = time.monotonic()
                if now - last_meter_t >= 0.064:
                    last_meter_t = now
                    rms = float(np.sqrt(np.mean(pcm16k * pcm16k))) if len(pcm16k) > 0 else 0.0
                    db = max(-60.0, min(0.0, 20.0 * math.log10(rms))) if rms > 1e-6 else -60.0
                    level = max(0.0, min(1.0, (db + 52.0) / 46.0))
                    on_meter(level, db)
        except Exception as exc:
            if not self._stop_event.is_set():
                on_error(str(exc))
        finally:
            self._is_running = False
            if stream is not None:
                try:
                    stream.stop_stream()
                    stream.close()
                except Exception:
                    pass
            p.terminate()

    @staticmethod
    def _resolve_device(p: pyaudio.PyAudio, mode: AudioInputMode, device_index: int | None) -> dict:
        if device_index is not None:
            return p.get_device_info_by_index(device_index)
        if mode == AudioInputMode.SYSTEM_AUDIO:
            wasapi = p.get_host_api_info_by_type(pyaudio.paWASAPI)
            default_out = p.get_device_info_by_index(wasapi["defaultOutputDevice"])
            if default_out.get("isLoopbackDevice", False):
                return default_out
            for lb in p.get_loopback_device_info_generator():
                if default_out["name"] in lb["name"]:
                    return lb
            for lb in p.get_loopback_device_info_generator():
                return lb
            raise RuntimeError("No Windows WASAPI Loopback output device found.")
        return p.get_default_input_device_info()

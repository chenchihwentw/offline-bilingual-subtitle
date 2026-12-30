"""Core data models mirroring Android & iOS 5x5 multilingual subtitle architecture."""

from __future__ import annotations

from dataclasses import dataclass, field
from enum import Enum
import time


class SpokenLanguage(str, Enum):
    EN = "en"
    ZH = "zh"
    JA = "ja"
    KO = "ko"
    YUE = "yue"

    @property
    def prompt_name_zh(self) -> str:
        return {
            SpokenLanguage.EN: "英文",
            SpokenLanguage.ZH: "中文",
            SpokenLanguage.JA: "日文",
            SpokenLanguage.KO: "韓文",
            SpokenLanguage.YUE: "粵語",
        }[self]

    @property
    def prompt_name_cn(self) -> str:
        return {
            SpokenLanguage.EN: "英语",
            SpokenLanguage.ZH: "中文",
            SpokenLanguage.JA: "日语",
            SpokenLanguage.KO: "韩语",
            SpokenLanguage.YUE: "粤语",
        }[self]

    @property
    def prompt_name_en(self) -> str:
        return {
            SpokenLanguage.EN: "English",
            SpokenLanguage.ZH: "Chinese",
            SpokenLanguage.JA: "Japanese",
            SpokenLanguage.KO: "Korean",
            SpokenLanguage.YUE: "Cantonese",
        }[self]

    def to_target_language(self, prefer_simplified: bool = False) -> "TargetLanguage":
        if self == SpokenLanguage.EN:
            return TargetLanguage.EN
        if self in (SpokenLanguage.ZH, SpokenLanguage.YUE):
            return TargetLanguage.ZH_CN if prefer_simplified else TargetLanguage.ZH_TW
        if self == SpokenLanguage.JA:
            return TargetLanguage.JA
        return TargetLanguage.KO


class AsrBackend(str, Enum):
    MOONSHINE_EN = "moonshine_en"
    SENSE_VOICE = "sense_voice"


class SourceLanguageOption(str, Enum):
    AUTO = "auto"
    EN_PRO = "en_pro"
    EN_FAST = "en_fast"
    ZH = "zh"
    JA = "ja"
    KO = "ko"
    YUE = "yue"

    @property
    def backend(self) -> AsrBackend:
        return AsrBackend.MOONSHINE_EN if self == SourceLanguageOption.EN_PRO else AsrBackend.SENSE_VOICE

    @property
    def sensevoice_lang(self) -> str:
        return {
            SourceLanguageOption.AUTO: "auto",
            SourceLanguageOption.EN_PRO: "",
            SourceLanguageOption.EN_FAST: "en",
            SourceLanguageOption.ZH: "zh",
            SourceLanguageOption.JA: "ja",
            SourceLanguageOption.KO: "ko",
            SourceLanguageOption.YUE: "yue",
        }[self]

    @property
    def fixed_spoken(self) -> SpokenLanguage | None:
        return {
            SourceLanguageOption.AUTO: None,
            SourceLanguageOption.EN_PRO: SpokenLanguage.EN,
            SourceLanguageOption.EN_FAST: SpokenLanguage.EN,
            SourceLanguageOption.ZH: SpokenLanguage.ZH,
            SourceLanguageOption.JA: SpokenLanguage.JA,
            SourceLanguageOption.KO: SpokenLanguage.KO,
            SourceLanguageOption.YUE: SpokenLanguage.YUE,
        }[self]


class TargetLanguage(str, Enum):
    NONE = "none"
    ZH_TW = "zh_tw"
    ZH_CN = "zh_cn"
    EN = "en"
    JA = "ja"
    KO = "ko"

    @property
    def is_record_only(self) -> bool:
        return self == TargetLanguage.NONE

    def matches_spoken(self, spoken: SpokenLanguage) -> bool:
        if self in (TargetLanguage.ZH_TW, TargetLanguage.ZH_CN):
            return spoken == SpokenLanguage.ZH
        if self == TargetLanguage.EN:
            return spoken == SpokenLanguage.EN
        if self == TargetLanguage.JA:
            return spoken == SpokenLanguage.JA
        if self == TargetLanguage.KO:
            return spoken == SpokenLanguage.KO
        return False


class AudioInputMode(str, Enum):
    SYSTEM_AUDIO = "system_audio"
    MICROPHONE = "microphone"


class MicSensitivity(str, Enum):
    NORMAL = "normal"
    HIGH = "high"
    ULTRA = "ultra"

    @property
    def gain(self) -> float:
        return {
            MicSensitivity.NORMAL: 1.5,
            MicSensitivity.HIGH: 2.6,
            MicSensitivity.ULTRA: 4.2,
        }[self]

    @property
    def vad_threshold(self) -> float:
        return {
            MicSensitivity.NORMAL: 0.28,
            MicSensitivity.HIGH: 0.18,
            MicSensitivity.ULTRA: 0.11,
        }[self]

    @property
    def min_speech_duration(self) -> float:
        return {
            MicSensitivity.NORMAL: 0.18,
            MicSensitivity.HIGH: 0.14,
            MicSensitivity.ULTRA: 0.12,
        }[self]


class LlmModelFamily(str, Enum):
    HY_MT2 = "hy_mt2"
    QWEN3_5 = "qwen3_5"
    QWEN3_SMALL = "qwen3_small"

    @classmethod
    def from_filename(cls, name: str) -> "LlmModelFamily":
        lower = name.lower()
        if "hy-mt" in lower or "hymt" in lower or "hunyuan" in lower:
            return cls.HY_MT2
        if "qwen3.5" in lower or "qwen35" in lower or "qwen3_5" in lower:
            return cls.QWEN3_5
        return cls.QWEN3_SMALL


class ExportContentOption(str, Enum):
    BILINGUAL = "bilingual"
    SOURCE_ONLY = "source_only"
    TRANSLATION_ONLY = "translation_only"


@dataclass
class ContextPair:
    source_text: str
    translated_text: str
    source_language: SpokenLanguage
    target_language: TargetLanguage


@dataclass
class SubtitleEntry:
    id: int
    source_text: str
    source_language: SpokenLanguage
    target_language: TargetLanguage
    translated_text: str = ""
    is_translating: bool = False
    translation_failed: bool = False
    timestamp: float = field(default_factory=time.time)

    @property
    def is_record_only(self) -> bool:
        return self.target_language.is_record_only


@dataclass
class AudioDeviceInfo:
    index: int
    name: str
    is_loopback: bool
    channels: int
    default_sample_rate: int
    is_default: bool = False

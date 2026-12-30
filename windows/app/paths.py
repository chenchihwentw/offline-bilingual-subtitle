"""Automatic discovery of ASR models, GGUF translation models, llama-server.exe, and persisted config."""

from __future__ import annotations

from dataclasses import dataclass
import json
from pathlib import Path
from typing import Any


WINDOWS_ROOT = Path(__file__).resolve().parent.parent
REPO_ROOT = WINDOWS_ROOT.parent
CONFIG_PATH = WINDOWS_ROOT / "config.json"


@dataclass
class AsrPaths:
    root_dir: Path
    silero_vad: Path | None = None
    sensevoice_model: Path | None = None
    sensevoice_tokens: Path | None = None
    moonshine_pre: Path | None = None
    moonshine_enc: Path | None = None
    moonshine_uncached: Path | None = None
    moonshine_cached: Path | None = None
    moonshine_tokens: Path | None = None

    @property
    def has_vad(self) -> bool:
        return self.silero_vad is not None and self.silero_vad.is_file()

    @property
    def has_sensevoice(self) -> bool:
        return (
            self.sensevoice_model is not None
            and self.sensevoice_model.is_file()
            and self.sensevoice_tokens is not None
            and self.sensevoice_tokens.is_file()
        )

    @property
    def has_moonshine(self) -> bool:
        files = [
            self.moonshine_pre,
            self.moonshine_enc,
            self.moonshine_uncached,
            self.moonshine_cached,
            self.moonshine_tokens,
        ]
        return all(p is not None and p.is_file() for p in files)


def load_config() -> dict[str, Any]:
    if CONFIG_PATH.is_file():
        try:
            return json.loads(CONFIG_PATH.read_text(encoding="utf-8"))
        except Exception:
            pass
    return {}


def save_config(data: dict[str, Any]) -> None:
    try:
        CONFIG_PATH.write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding="utf-8")
    except Exception:
        pass


def candidate_asr_dirs(custom_dir: str | None = None) -> list[Path]:
    dirs: list[Path] = []
    if custom_dir:
        dirs.append(Path(custom_dir))
    dirs.extend([
        WINDOWS_ROOT / "models" / "asr",
        REPO_ROOT / "app" / "src" / "main" / "assets" / "asr",
    ])
    seen: set[Path] = set()
    out: list[Path] = []
    for d in dirs:
        try:
            resolved = d.resolve()
        except Exception:
            resolved = d
        if resolved not in seen and d.is_dir():
            seen.add(resolved)
            out.append(d)
    return out


def discover_asr_paths(custom_dir: str | None = None) -> AsrPaths:
    for base in candidate_asr_dirs(custom_dir):
        vad = base / "silero_vad.onnx"
        sv_dir = base / "sensevoice"
        sv_model = sv_dir / "model.int8.onnx"
        if not sv_model.is_file():
            sv_model = sv_dir / "model.onnx"
        sv_tokens = sv_dir / "tokens.txt"

        ms_dir = base / "moonshine"
        ms_pre = ms_dir / "preprocess.onnx"
        ms_enc = ms_dir / "encode.int8.onnx"
        ms_unc = ms_dir / "uncached_decode.int8.onnx"
        ms_cac = ms_dir / "cached_decode.int8.onnx"
        ms_tok = ms_dir / "tokens.txt"

        paths = AsrPaths(
            root_dir=base,
            silero_vad=vad if vad.is_file() else None,
            sensevoice_model=sv_model if sv_model.is_file() else None,
            sensevoice_tokens=sv_tokens if sv_tokens.is_file() else None,
            moonshine_pre=ms_pre if ms_pre.is_file() else None,
            moonshine_enc=ms_enc if ms_enc.is_file() else None,
            moonshine_uncached=ms_unc if ms_unc.is_file() else None,
            moonshine_cached=ms_cac if ms_cac.is_file() else None,
            moonshine_tokens=ms_tok if ms_tok.is_file() else None,
        )
        if paths.has_vad and (paths.has_sensevoice or paths.has_moonshine):
            return paths
    return AsrPaths(root_dir=WINDOWS_ROOT / "models" / "asr")


def discover_llama_server_exe(custom_path: str | None = None) -> Path | None:
    candidates: list[Path] = []
    if custom_path:
        candidates.append(Path(custom_path))
    candidates.extend([
        WINDOWS_ROOT / "bin" / "llama-cpp" / "llama-server.exe",
        WINDOWS_ROOT / "bin" / "llama-server.exe",
        REPO_ROOT.parent.parent / "aiauto" / "subtitle_prompt_lab" / "bin" / "llama-cpp" / "llama-server.exe",
        Path(r"I:\proj\aiauto\subtitle_prompt_lab\bin\llama-cpp\llama-server.exe"),
    ])
    for c in candidates:
        if c.is_file():
            return c
    return None


def discover_gguf_models(custom_model: str | None = None) -> list[Path]:
    search_dirs: list[Path] = [
        WINDOWS_ROOT / "models" / "llm",
        WINDOWS_ROOT / "models",
        REPO_ROOT.parent.parent / "aiauto" / "subtitle_prompt_lab" / "models",
        Path(r"I:\proj\aiauto\subtitle_prompt_lab\models"),
        Path(r"I:\proj\transfer download"),
        Path(r"I:\proj\transfer download\llm"),
    ]
    found: dict[Path, Path] = {}
    if custom_model:
        p = Path(custom_model)
        if p.is_file() and p.suffix.lower() == ".gguf":
            found[p.resolve()] = p
        elif p.is_dir():
            search_dirs.insert(0, p)

    for d in search_dirs:
        if not d.is_dir():
            continue
        for f in d.glob("*.gguf"):
            if f.is_file():
                found[f.resolve()] = f

    def sort_key(path: Path) -> tuple[int, str]:
        name = path.name.lower()
        # Preferred default ranking: Hy-MT2-Q4/Q3 -> Qwen3.5-0.8B -> Qwen3-1.7B -> Qwen3-0.6B -> others
        if "hy-mt2" in name and "q4_k_m" in name:
            return (0, name)
        if "hy-mt2" in name and "q3_k_m" in name:
            return (1, name)
        if "qwen3.5-0.8b" in name:
            return (2, name)
        if "qwen3-1.7b-q4_k_m" in name:
            return (3, name)
        if "qwen3-0.6b" in name:
            return (4, name)
        return (5, name)

    return sorted(found.values(), key=sort_key)

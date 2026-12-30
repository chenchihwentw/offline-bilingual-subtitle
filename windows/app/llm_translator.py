"""Local offline LLM translator backed by managed `llama-server.exe` on 127.0.0.1.

Implements the exact 3-family prompts from Android & iOS:
- Hy-MT2-1.8B: native `<｜hy_User｜>` concise stream template
- Qwen3.5-0.8B: English streaming prompt + 2-shot + `<think>\n\n</think>\n\n`
- Qwen3-0.6B/1.7B: 1-shot neutral `<text>` boundary + `/no_think`
"""

from __future__ import annotations

import atexit
import json
import re
import socket
import subprocess
import threading
import time
from pathlib import Path
from typing import Callable

import opencc
import requests

from app.models import ContextPair, LlmModelFamily, SpokenLanguage, TargetLanguage

HY_BOS = "<\uff5chy_begin\u2581of\u2581sentence\uff5c>"
HY_USER = "<\uff5chy_User\uff5c>"
HY_ASSISTANT = "<\uff5chy_Assistant\uff5c>"

THINK_BLOCK_RE = re.compile(r"<think>.*?</think>", re.S)
UNCLOSED_THINK_RE = re.compile(r"<think>.*", re.S)

QWEN35_FEW_SHOT: dict[tuple[SpokenLanguage, TargetLanguage], list[tuple[str, str]]] = {
    (SpokenLanguage.EN, TargetLanguage.ZH_TW): [
        ("Could you open the window a little bit?", "你可以把窗戶打開一點嗎？"),
        ("Well, I think tomorrow we might", "嗯，我想明天我們可能會…"),
    ],
    (SpokenLanguage.JA, TargetLanguage.ZH_TW): [
        ("すみません、お水をいただけますか？", "不好意思，可以給我一杯水嗎？"),
        ("あの、来週の予定なんですけど", "那個，關於下週的行程…"),
    ],
    (SpokenLanguage.KO, TargetLanguage.ZH_TW): [
        ("오늘 날씨가 정말 좋네요.", "今天天氣真的很好呢。"),
        ("잠깐만요, 혹시 여기", "等一下，請問這裡…"),
    ],
    (SpokenLanguage.YUE, TargetLanguage.ZH_TW): [
        ("唔該幫我攞杯水過嚟。", "麻煩幫我拿一杯水過來。"),
        ("佢頭先話聽日應該會", "他剛剛說明天應該會…"),
    ],
    (SpokenLanguage.EN, TargetLanguage.ZH_CN): [
        ("Could you open the window a little bit?", "你可以把窗户打开一点吗？"),
        ("Well, I think tomorrow we might", "嗯，我想明天我们可能会…"),
    ],
    (SpokenLanguage.JA, TargetLanguage.ZH_CN): [
        ("すみません、お水をいただけますか？", "不好意思，可以给我一杯水吗？"),
        ("あの、来週の予定なんですけど", "那个，关于下周的安排…"),
    ],
    (SpokenLanguage.KO, TargetLanguage.ZH_CN): [
        ("오늘 날씨가 정말 좋네요.", "今天天气真的很好呢。"),
        ("잠깐만요, 혹시 여기", "等一下，请问这里…"),
    ],
    (SpokenLanguage.YUE, TargetLanguage.ZH_CN): [
        ("唔該幫我攞杯水過嚟。", "麻烦帮我拿一杯水过来。"),
        ("佢頭先話聽日應該會", "他刚刚说明天应该会…"),
    ],
    (SpokenLanguage.ZH, TargetLanguage.EN): [
        ("不好意思，請問這附近有地鐵站嗎？", "Excuse me, is there a subway station nearby?"),
        ("那個，我明天下午可能要", "Um, tomorrow afternoon I might need to..."),
    ],
    (SpokenLanguage.JA, TargetLanguage.EN): [
        ("すみません、お水をいただけますか？", "Excuse me, could I have some water?"),
        ("あの、来週の予定なんですけど", "Um, about next week's schedule..."),
    ],
    (SpokenLanguage.KO, TargetLanguage.EN): [
        ("오늘 날씨가 정말 좋네요.", "The weather is really nice today."),
        ("잠깐만요, 혹시 여기", "Hold on, by any chance is this..."),
    ],
    (SpokenLanguage.ZH, TargetLanguage.JA): [
        ("不好意思，請問洗手間在哪裡？", "すみません、お手洗いはどちらですか？"),
        ("我想明天早一點出發", "明日は少し早めに出発しようと…"),
    ],
    (SpokenLanguage.EN, TargetLanguage.JA): [
        ("Excuse me, could I have a glass of water?", "すみません、お水をいただけますか？"),
        ("Well, I think tomorrow we might", "えっと、明日はたぶん…"),
    ],
    (SpokenLanguage.KO, TargetLanguage.JA): [
        ("오늘 날씨가 정말 좋네요.", "今日は本当にいい天気ですね。"),
        ("잠깐만요, 혹시 여기", "すみません、もしかしてここは…"),
    ],
    (SpokenLanguage.ZH, TargetLanguage.KO): [
        ("不好意思，請問這裡可以刷卡嗎？", "실례지만 여기서 카드 결제되나요?"),
        ("我們大概下午三點左右會", "저희는 오후 세 시쯤에…"),
    ],
    (SpokenLanguage.EN, TargetLanguage.KO): [
        ("Excuse me, could I have some water?", "실례지만 물 좀 주실 수 있나요?"),
        ("Well, I think tomorrow we might", "음, 내일은 아마…"),
    ],
    (SpokenLanguage.JA, TargetLanguage.KO): [
        ("すみません、お水をいただけますか？", "실례지만 물 좀 주실 수 있나요?"),
        ("あの、来週の予定なんですけど", "저기, 다음 주 일정 말인데요…"),
    ],
}


def _find_free_port() -> int:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        s.bind(("127.0.0.1", 0))
        return int(s.getsockname()[1])


class LocalLlamaTranslator:
    """Spawns and talks to a local `llama-server.exe` over 127.0.0.1 with SSE streaming."""

    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._proc: subprocess.Popen | None = None
        self._port: int = 0
        self._model_path: Path | None = None
        self._family: LlmModelFamily = LlmModelFamily.QWEN3_5
        self._is_qwen3: bool = True
        self._cancel_event = threading.Event()
        self._cc_s2tw = opencc.OpenCC("s2twp")
        self._cc_t2s = opencc.OpenCC("t2s")
        atexit.register(self.stop)

    @property
    def is_loaded(self) -> bool:
        return self._proc is not None and self._proc.poll() is None

    @property
    def model_name(self) -> str | None:
        return self._model_path.name if self._model_path else None

    def load_model(self, server_exe: Path, model_path: Path, threads: int = 4, n_ctx: int = 2048) -> None:
        self.stop()
        if not server_exe.is_file():
            raise FileNotFoundError(f"llama-server.exe not found: {server_exe}")
        if not model_path.is_file():
            raise FileNotFoundError(f"GGUF model not found: {model_path}")

        port = _find_free_port()
        cmd = [
            str(server_exe),
            "-m",
            str(model_path),
            "--host",
            "127.0.0.1",
            "--port",
            str(port),
            "-c",
            str(n_ctx),
            "-t",
            str(max(1, threads)),
            "-tb",
            str(max(1, threads)),
            "--parallel",
            "1",
            "--log-disable",
        ]
        creationflags = getattr(subprocess, "CREATE_NO_WINDOW", 0)
        proc = subprocess.Popen(
            cmd,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
            creationflags=creationflags,
        )

        deadline = time.time() + 90.0
        health_url = f"http://127.0.0.1:{port}/health"
        ready = False
        while time.time() < deadline:
            if proc.poll() is not None:
                raise RuntimeError(f"llama-server exited early (code={proc.returncode})")
            try:
                r = requests.get(health_url, timeout=1.5)
                if r.status_code == 200 and r.json().get("status") == "ok":
                    ready = True
                    break
            except Exception:
                pass
            time.sleep(0.25)

        if not ready:
            try:
                proc.terminate()
            except Exception:
                pass
            raise TimeoutError("Timed out starting llama-server.exe")

        with self._lock:
            self._proc = proc
            self._port = port
            self._model_path = model_path
            self._family = LlmModelFamily.from_filename(model_path.name)
            self._is_qwen3 = "qwen3" in model_path.name.lower()

    def stop(self) -> None:
        self._cancel_event.set()
        with self._lock:
            proc = self._proc
            self._proc = None
            self._port = 0
        if proc is not None:
            try:
                proc.terminate()
                proc.wait(timeout=3.0)
            except Exception:
                try:
                    proc.kill()
                except Exception:
                    pass

    def cancel_current(self) -> None:
        self._cancel_event.set()

    def convert_chinese(self, text: str, target: TargetLanguage) -> str:
        if target == TargetLanguage.ZH_TW:
            return self._cc_s2tw.convert(text)
        if target == TargetLanguage.ZH_CN:
            return self._cc_t2s.convert(text)
        return text

    def translate_streaming(
        self,
        source_text: str,
        source_lang: SpokenLanguage,
        target_lang: TargetLanguage,
        recent_history: list[ContextPair],
        on_token: Callable[[str], None],
        temperature_override: float | None = None,
        allow_leak_retry: bool = True,
    ) -> str:
        if target_lang.is_record_only:
            return ""
        cleaned = source_text.strip()
        if not cleaned:
            return ""
        if not self.is_loaded:
            raise RuntimeError("LLM server not loaded")

        self._cancel_event.clear()

        # Pre-convert Chinese source script for cleaner translation
        prompt_source = cleaned
        if source_lang in (SpokenLanguage.ZH, SpokenLanguage.YUE):
            prompt_source = self._cc_t2s.convert(cleaned) if target_lang == TargetLanguage.ZH_CN else self._cc_s2tw.convert(cleaned)

        max_tokens = min(160, max(48, len(cleaned) * 3))
        prompt = self._build_prompt(
            source_text=prompt_source,
            source_lang=source_lang,
            target_lang=target_lang,
            recent_history=recent_history,
            strict_retry=False,
        )
        temp = 0.0 if temperature_override is None else temperature_override
        raw_out = self._call_completion_sse(prompt, max_tokens=max_tokens, temperature=temp, on_token=on_token)
        out = self._clean_output(raw_out)

        if not self._cancel_event.is_set() and (
            not out or (allow_leak_retry and self._has_script_leakage(out, source_lang, target_lang, cleaned))
        ):
            retry_prompt = self._build_prompt(
                source_text=prompt_source,
                source_lang=source_lang,
                target_lang=target_lang,
                recent_history=[],
                strict_retry=True,
            )
            retry_temp = 0.25 if temp <= 0.05 else min(0.55, temp + 0.15)
            retry_raw = self._call_completion_sse(
                retry_prompt, max_tokens=max_tokens, temperature=retry_temp, on_token=on_token
            )
            retry_clean = self._clean_output(retry_raw)
            if retry_clean:
                out = retry_clean

        if target_lang in (TargetLanguage.ZH_TW, TargetLanguage.ZH_CN):
            out = self.convert_chinese(out, target_lang)
        return out

    def _call_completion_sse(
        self,
        prompt: str,
        max_tokens: int,
        temperature: float,
        on_token: Callable[[str], None],
    ) -> str:
        port = self._port
        if port <= 0:
            raise RuntimeError("LLM server stopped")

        stop_seqs = (
            ["<\uff5chy_place\u2581holder\u2581no\u25812\uff5c>", "<\uff5chy_User\uff5c>", "\n\n"]
            if self._family == LlmModelFamily.HY_MT2
            else ["<|im_end|>", "<|endoftext|>", "\n\n"]
        )
        top_p = 0.6 if self._family == LlmModelFamily.HY_MT2 else 0.8
        payload = {
            "prompt": prompt,
            "n_predict": max_tokens,
            "temperature": temperature,
            "top_p": top_p,
            "top_k": 20,
            "repeat_penalty": 1.05,
            "stop": stop_seqs,
            "stream": True,
            "cache_prompt": True,
        }

        acc = ""
        last_emit = 0.0
        with requests.post(
            f"http://127.0.0.1:{port}/completion",
            json=payload,
            stream=True,
            timeout=(5.0, 60.0),
        ) as resp:
            resp.raise_for_status()
            for raw_bytes in resp.iter_lines(decode_unicode=False):
                if self._cancel_event.is_set():
                    break
                if not raw_bytes:
                    continue
                raw_line = raw_bytes.decode("utf-8", errors="replace")
                if not raw_line.startswith("data:"):
                    continue
                data_str = raw_line[5:].strip()
                if not data_str:
                    continue
                try:
                    obj = json.loads(data_str)
                except Exception:
                    continue
                piece = obj.get("content", "")
                if piece:
                    acc += piece
                    now = time.monotonic()
                    if now - last_emit >= 0.06:
                        last_emit = now
                        preview = self._clean_output(acc)
                        if preview:
                            on_token(preview)
                if obj.get("stop"):
                    break
        return acc

    def _build_prompt(
        self,
        source_text: str,
        source_lang: SpokenLanguage,
        target_lang: TargetLanguage,
        recent_history: list[ContextPair],
        strict_retry: bool,
    ) -> str:
        last_ctx = next(
            (c for c in reversed(recent_history) if c.target_language == target_lang and c.source_text and c.translated_text),
            None,
        )

        if self._family == LlmModelFamily.HY_MT2:
            is_zh_pair = source_lang in (SpokenLanguage.ZH, SpokenLanguage.YUE) or target_lang in (
                TargetLanguage.ZH_TW,
                TargetLanguage.ZH_CN,
            )
            if is_zh_pair:
                tgt_zh = {
                    TargetLanguage.ZH_TW: "繁体中文",
                    TargetLanguage.ZH_CN: "简体中文",
                    TargetLanguage.EN: "英语",
                    TargetLanguage.JA: "日语",
                    TargetLanguage.KO: "韩语",
                }[target_lang]
                ctx_block = f"前文参考：{last_ctx.source_text} -> {last_ctx.translated_text}\n" if last_ctx else ""
                strict_note = "严格仅输出目标语言译文，不可残留原文。" if strict_retry else ""
                user_msg = (
                    f"{ctx_block}请将以下实时口语片段准确、简洁地翻译为{tgt_zh}。"
                    f"只输出译文本身，不要补全未说出的内容，不要解释。{strict_note}\n\n{source_text}"
                )
            else:
                tgt_en = {
                    TargetLanguage.ZH_TW: "Traditional Chinese",
                    TargetLanguage.ZH_CN: "Simplified Chinese",
                    TargetLanguage.EN: "English",
                    TargetLanguage.JA: "Japanese",
                    TargetLanguage.KO: "Korean",
                }[target_lang]
                ctx_block = f"Previous context: {last_ctx.source_text} -> {last_ctx.translated_text}\n" if last_ctx else ""
                strict_note = " Output strictly in the target language only." if strict_retry else ""
                user_msg = (
                    f"{ctx_block}Translate the following live spoken segment into {tgt_en} accurately and concisely. "
                    f"Output ONLY the translation, do not complete unfinished thoughts or explain.{strict_note}\n\n{source_text}"
                )
            return f"{HY_BOS}{HY_USER}{user_msg}{HY_ASSISTANT}"

        tgt_desc = {
            TargetLanguage.ZH_TW: "natural spoken Taiwanese Traditional Chinese (繁體中文)",
            TargetLanguage.ZH_CN: "natural spoken Simplified Chinese (简体中文)",
            TargetLanguage.EN: "natural conversational English",
            TargetLanguage.JA: "natural polite spoken Japanese (です/ます)",
            TargetLanguage.KO: "natural polite spoken Korean (해요체)",
        }[target_lang]

        if self._family == LlmModelFamily.QWEN3_5:
            sys_msg = (
                f"You are a live speech interpreter. Translate every input from {source_lang.prompt_name_en} into {tgt_desc}. "
                "Output ONLY the translation with no notes, no quotes, and do not complete unfinished phrases."
            )
            if strict_retry:
                sys_msg += " CRITICAL: Never repeat the source language; output strictly in the target language."
            shots = QWEN35_FEW_SHOT.get((source_lang, target_lang), [])
            parts = [f"<|im_start|>system\n{sys_msg}<|im_end|>\n"]
            for s_in, s_out in shots:
                parts.append(f"<|im_start|>user\n{s_in}<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n{s_out}<|im_end|>\n")
            if last_ctx is not None:
                parts.append(
                    f"<|im_start|>user\n{last_ctx.source_text}<|im_end|>\n"
                    f"<|im_start|>assistant\n<think>\n\n</think>\n\n{last_ctx.translated_text}<|im_end|>\n"
                )
            parts.append(f"<|im_start|>user\n{source_text}<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n")
            return "".join(parts)

        # Qwen3-0.6B / 1.7B clean 1-shot + /no_think
        sys_msg = (
            f"You are a live interpreter translating {source_lang.prompt_name_en} speech into {tgt_desc}. "
            "Translate ONLY the text inside <text>...</text>. Output ONLY the translation."
        )
        if strict_retry:
            sys_msg += " Never leave source script untranslated."
        shots = QWEN35_FEW_SHOT.get((source_lang, target_lang), [])[:1]
        parts = [f"<|im_start|>system\n{sys_msg}<|im_end|>\n"]
        for s_in, s_out in shots:
            parts.append(
                f"<|im_start|>user\n<text>{s_in}</text> /no_think<|im_end|>\n"
                f"<|im_start|>assistant\n<think>\n\n</think>\n\n{s_out}<|im_end|>\n"
            )
        parts.append(
            f"<|im_start|>user\n<text>{source_text}</text> /no_think<|im_end|>\n"
            "<|im_start|>assistant\n<think>\n\n</think>\n\n"
        )
        return "".join(parts)

    @staticmethod
    def _clean_output(raw: str) -> str:
        s = THINK_BLOCK_RE.sub("", raw)
        s = UNCLOSED_THINK_RE.sub("", s)
        s = s.replace("<text>", "").replace("</text>", "").strip()
        if len(s) >= 2 and ((s[0] == '"' and s[-1] == '"') or (s[0] == "「" and s[-1] == "」")):
            s = s[1:-1].strip()
        return s

    @staticmethod
    def _has_script_leakage(output: str, src: SpokenLanguage, tgt: TargetLanguage, source_text: str) -> bool:
        if not output:
            return True
        if output.lower().strip() == source_text.lower().strip() and len(source_text) > 4:
            return True
        if tgt in (TargetLanguage.ZH_TW, TargetLanguage.ZH_CN):
            kana = sum(1 for c in output if 0x3040 <= ord(c) <= 0x30FF)
            hangul = sum(1 for c in output if 0xAC00 <= ord(c) <= 0xD7AF)
            if src == SpokenLanguage.JA and kana >= 3:
                return True
            if src == SpokenLanguage.KO and hangul >= 3:
                return True
        return False

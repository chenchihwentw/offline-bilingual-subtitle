"""Export subtitles as TXT or standard SubRip (.srt) files."""

from __future__ import annotations

from datetime import datetime

from app.i18n import I18n
from app.models import ExportContentOption, SubtitleEntry


def format_txt(
    entries: list[SubtitleEntry],
    i18n: I18n,
    option: ExportContentOption = ExportContentOption.BILINGUAL,
    include_timestamps: bool = True,
) -> str:
    blocks: list[str] = []
    for entry in entries:
        ts = datetime.fromtimestamp(entry.timestamp).strftime("%H:%M:%S")
        src_code = i18n.spoken_code(entry.source_language)
        tgt_code = i18n.target_code(entry.target_language)

        if option == ExportContentOption.SOURCE_ONLY:
            blocks.append(f"[{ts}] ({src_code}) {entry.source_text}" if include_timestamps else entry.source_text)
        elif option == ExportContentOption.TRANSLATION_ONLY:
            tr = entry.translated_text.strip()
            if not tr:
                continue
            blocks.append(f"[{ts}] ({tgt_code}) {tr}" if include_timestamps else tr)
        else:
            lines: list[str] = []
            if include_timestamps:
                badge = src_code if entry.is_record_only else f"{src_code} → {tgt_code}"
                lines.append(f"[{ts}] ({badge})")
            lines.append(entry.source_text)
            if not entry.is_record_only and entry.translated_text.strip():
                lines.append(entry.translated_text.strip())
            blocks.append("\n".join(lines))
    sep = "\n\n" if option == ExportContentOption.BILINGUAL else "\n"
    return sep.join(blocks)


def format_srt(
    entries: list[SubtitleEntry],
    option: ExportContentOption = ExportContentOption.BILINGUAL,
) -> str:
    if not entries:
        return ""
    base_ts = entries[0].timestamp

    def fmt_time(sec: float) -> str:
        ms_total = max(0, int(round(sec * 1000)))
        h = ms_total // 3_600_000
        m = (ms_total % 3_600_000) // 60_000
        s = (ms_total % 60_000) // 1_000
        ms = ms_total % 1_000
        return f"{h:02d}:{m:02d}:{s:02d},{ms:03d}"

    blocks: list[str] = []
    idx = 1
    for i, entry in enumerate(entries):
        if option == ExportContentOption.SOURCE_ONLY:
            body = entry.source_text.strip()
        elif option == ExportContentOption.TRANSLATION_ONLY:
            body = entry.translated_text.strip()
        else:
            src = entry.source_text.strip()
            tr = entry.translated_text.strip()
            body = src if (entry.is_record_only or not tr) else f"{src}\n{tr}"
        if not body:
            continue

        start = max(0.0, entry.timestamp - base_ts)
        if i + 1 < len(entries):
            next_start = max(start + 1.5, entries[i + 1].timestamp - base_ts)
            end = max(start + 1.2, min(next_start - 0.1, start + 5.0))
        else:
            end = start + 4.0
        blocks.append(f"{idx}\n{fmt_time(start)} --> {fmt_time(end)}\n{body}")
        idx += 1
    return "\n\n".join(blocks)

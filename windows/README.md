# Offline Bilingual Subtitle — Windows 桌面版

100% 本地離線運作的 Windows 即時雙語字幕與翻譯軟體（支援 **電腦系統聲音內錄 WASAPI Loopback** 與 **外部麥克風**，免虛擬聲卡、無 DRM 靜音限制）。

## 核心功能
- **電腦系統聲音即時字幕（WASAPI Loopback）**：直接擷取 YouTube、Netflix、Zoom、Teams、Google Meet、瀏覽器影片或遊戲聲音，戴耳機也能用。
- **置頂半透明懸浮字幕窗**：可拖曳移動、右下角拉動調整寬高（自動記憶位置尺寸）、滾輪回看近期 20 句、切換「雙語／僅譯」（僅譯模式徹底隱藏原文）、字號與透明度三段切換。
- **5×5 多語種與雙向互譯**：支援 `SenseVoice-Small`（中／英／日／韓／粵自動偵測）與 `Moonshine-Medium-EN`（高精度英文），搭配本地 `llama-server.exe`（支援 `Hy-MT2-1.8B`、`Qwen3.5-0.8B`、`Qwen3-0.6B/1.7B` 三套實測最佳化 Prompt）。
- **純記錄與匯出**：支援一鍵不翻譯純記錄、單句複製、停止後編輯原文重譯、匯出 `.srt` 與 `.txt`。
- **5 語系介面即時切換**：繁體中文、简体中文、English、日本語、한국어。

## 快速啟動
直接雙擊 `windows\run.bat`，或在終端機執行：
```powershell
cd windows
.\.venv\Scripts\python.exe main.py
```

## 模型自動偵測路徑
程式啟動時會自動搜尋以下路徑（也可在「⚙ 設定」內手動指定）：
1. **ASR 模型**：`windows/models/asr/` 或倉庫的 `app/src/main/assets/asr/`（含 `silero_vad.onnx`、`sensevoice/`、`moonshine/`）。
2. **GGUF 翻譯模型**：`windows/models/llm/` 以及本機常見模型目錄。
3. **llama-server.exe**：`windows/bin/llama-cpp/llama-server.exe` 或本機 `subtitle_prompt_lab/bin/llama-cpp/llama-server.exe`。

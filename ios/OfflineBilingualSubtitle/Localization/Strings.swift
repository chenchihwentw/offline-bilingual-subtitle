import Foundation

/// App 全部介面文字。三種語言共用同一個結構，漏翻任何一條都無法編譯。
/// 規則：介面文字跟 App 語言；語言選單裡的語言名稱用各自的寫法（見 UILanguage.endonym）。
struct Strings {
    // MARK: 標題列
    let appTitle: String
    let offlineBadge: String
    let settings: String

    // MARK: 翻譯方向
    let captionFrom: String
    let captionTo: String
    let chinese: String
    let english: String
    let japanese: String
    let korean: String
    let cantonese: String
    let sourceAuto: String
    let sourceEnPro: String
    let sourceEnFast: String
    let targetZhTw: String
    let targetZhCn: String
    let targetRecordOnlyFull: String
    let targetRecordOnlyShort: String
    let codeEn: String
    let codeZh: String
    let codeZhTw: String
    let codeZhCn: String
    let codeJa: String
    let codeKo: String
    let codeYue: String
    let bidirectionalBadge: String
    let bidirectionalToggle: String
    let recordOnlyShort: String
    let recordOnlyHint: String
    let autoSource: String
    let autoTarget: String
    let directionMenu: String
    let directionZhToEn: String
    let directionEnToZh: String
    let directionAuto: String
    let swapLanguages: String
    let needsSenseVoice: String
    let needsMoonshine: String
    let badgeZhToEn: String
    let badgeEnToZh: String

    // MARK: 狀態列
    let statusListening: (_ from: String, _ to: String) -> String
    let statusListeningBidirectional: (_ from: String, _ to: String) -> String
    let statusListeningRecordOnly: (_ from: String) -> String
    let statusListeningAuto: String
    let statusPendingTranslations: (_ count: Int) -> String
    let statusReady: String
    let statusPaused: String
    let statusInterrupted: String
    let statusNoInput: String
    let statusLoading: String
    let statusNeedsModel: String

    // MARK: 控制列
    let micStart: String
    let micStop: String
    let captionSizeLabel: (_ size: String) -> String
    let sizeSmall: String
    let sizeMedium: String
    let sizeLarge: String
    let transcript: String
    let copyAll: String
    let share: String
    let selectCaptions: String
    let exportOptions: String
    let exportDialogTitle: String
    let exportScopeHeader: String
    let exportAllCount: (_ count: Int) -> String
    let exportSelectedCount: (_ count: Int) -> String
    let exportContentHeader: String
    let exportBilingual: String
    let exportSourceOnly: String
    let exportTranslationOnly: String
    let exportIncludeTimestamps: String
    let selectedProgress: (_ selected: Int, _ total: Int) -> String
    let selectAll: String
    let deselectAll: String
    let copyAction: String
    let exportShareAction: String
    let clearCaptions: String
    let clearConfirmTitle: String
    let clearConfirmMessage: String
    let cancel: String
    let copiedTranscript: String
    let copiedSentence: String
    let jumpToLatest: String

    // MARK: 字幕
    let translating: String
    let retranslate: String
    let translateSentence: String
    let noTranslationOutput: String
    let copySentence: String
    let noTranslationModel: String
    let translationFailed: (_ reason: String) -> String
    let emptyTitle: String
    let emptyListeningTitle: String
    let emptyLine1: String
    let emptyLine2: String
    let draftBadge: String

    // MARK: 提示橫幅
    let loadingSpeechModel: String
    let loadingTranslationModel: String
    let loadingTranslationDetail: String
    let importingModel: String
    let speechModelMissing: String
    let speechModelMissingVad: (_ path: String) -> String
    let speechModelMissingEngine: (_ path: String) -> String
    let speechModelFailed: String
    let translationModelMissing: String
    let translationModelMissingDetail: String
    let translationModelsTooLarge: (_ count: Int, _ budget: String) -> String
    let translationModelFailed: String
    let rescan: String
    let importModel: String
    let retry: String
    let dismiss: String
    let openSettings: String

    // MARK: 錯誤訊息
    let micDenied: (_ appName: String) -> String
    let micNeeded: (_ appName: String) -> String
    let speechNotReady: String
    let recordOnlyNeedsTarget: String
    let noLlmForRetry: String
    let cannotStartListening: (_ reason: String) -> String
    let cannotResumeListening: (_ reason: String) -> String
    let notEnoughMemory: (_ model: String, _ need: String, _ budget: String) -> String
    let importFailed: (_ reason: String) -> String
    let importedAndLoaded: (_ model: String) -> String
    let errInvalidModelPath: String
    let errGgufLoad: String
    let errLlamaContext: String
    let errVadInit: String
    let errMoonshineInit: String
    let errSenseVoiceInit: String
    let errMissingVad: String
    let errMissingMoonshine: String
    let errMissingSenseVoice: String
    let errMicFormat: String
    let errAudioConverter: String
    let errTranslatorNotLoaded: String
    let errInference: (_ code: Int) -> String

    // MARK: 設定
    let settingsTitle: String
    let done: String
    let sectionLanguage: String
    let appLanguage: String
    let followSystem: String
    let phoneIsSetTo: (_ language: String) -> String
    let appLanguageFooter: String
    let chineseScript: String
    let scriptAuto: String
    let scriptHans: String
    let scriptHant: String
    let scriptNow: (_ script: String) -> String
    let scriptAutoHint: String
    let scriptManualHint: String
    let preview: String
    let sectionPreferences: String
    let englishRecognition: String
    let accuracyFirst: String
    let speedFirst: String
    let accuracyHint: String
    let accuracyHintMissing: String
    let speedHint: String
    let micSensitivityTitle: String
    let sensitivityNormal: String
    let sensitivityHigh: String
    let sensitivityUltra: String
    let sensitivityHint: String
    let sectionModels: String
    let memoryInfo: (_ budget: String) -> String
    let deviceFullMode: (_ ramGB: Int) -> String
    let deviceCompactMode: (_ ramGB: Int) -> String
    let modelVad: String
    let modelVadSub: String
    let modelSenseVoice: String
    let modelSenseVoiceSub: String
    let modelMoonshine: String
    let modelMoonshineSub: String
    let translationModels: String
    let noTranslationModelFile: String
    let statusReadyBadge: String
    let statusInUse: String
    let statusMissing: String
    let statusTooLarge: String
    let importGguf: String
    let rescanModels: String
    let howToAddModels: String
    let howToAddModelsBody: (_ path: String) -> String
    let versionFooter: (_ version: String) -> String

    // MARK: 逐字稿與說明檔
    let notTranslatedYet: String
    let filesPath: (_ appName: String, _ folder: String) -> String
    let readmeFileName: String
    let readmeBody: String

    // MARK: 手機內部聲音（ReplayKit 螢幕廣播 + 畫中畫 PiP 懸浮字幕）
    let audioModeMic: String
    let audioModeInternal: String
    let pipHint: String
    let pipStartBroadcast: String
    let pipBroadcastConnected: String
    let pipOpenWindow: String
    let pipCloseWindow: String
    let pipBilingualBadge: String
    let pipTransOnlyBadge: String
    let pipWaitingBroadcast: String
    let pipWaitingAudio: String
    let pipListeningLive: String
    let pipStatusWaiting: String
    let pipStatusConnected: String
    let pipFreeLimitBanner: String
}

extension Strings {
    static func `for`(_ language: UILanguage) -> Strings {
        switch language {
        case .zhHant: return .zhHant
        case .zhHans: return .zhHans
        case .en: return .en
        case .ja: return .ja
        case .ko: return .ko
        }
    }

    static let zhHant = Strings(
        appTitle: "離線雙語字幕",
        offlineBadge: "離線運作",
        settings: "設定",
        captionFrom: "聽",
        captionTo: "翻成",
        chinese: "中文",
        english: "英文",
        japanese: "日文",
        korean: "韓文",
        cantonese: "粵語",
        sourceAuto: "多語自動",
        sourceEnPro: "英文 專業",
        sourceEnFast: "英文 極速",
        targetZhTw: "繁體中文",
        targetZhCn: "簡體中文",
        targetRecordOnlyFull: "不翻譯（純記錄）",
        targetRecordOnlyShort: "純記錄",
        codeEn: "EN",
        codeZh: "中",
        codeZhTw: "繁中",
        codeZhCn: "簡中",
        codeJa: "日",
        codeKo: "韓",
        codeYue: "粵",
        bidirectionalBadge: "雙向",
        bidirectionalToggle: "雙向面對面互譯",
        recordOnlyShort: "純記錄",
        recordOnlyHint: "純記錄模式（不啟動翻譯）",
        autoSource: "中英自動",
        autoTarget: "互相翻譯",
        directionMenu: "選擇翻譯方向",
        directionZhToEn: "中文 → 英文",
        directionEnToZh: "英文 → 中文",
        directionAuto: "自動辨識中英，互相翻譯",
        swapLanguages: "交換語言方向",
        needsSenseVoice: "需要 SenseVoice 語音模型",
        needsMoonshine: "需要 Moonshine 英文模型",
        badgeZhToEn: "中 → 英",
        badgeEnToZh: "英 → 中",
        statusListening: { "正在聽 · \($0) → \($1)" },
        statusListeningBidirectional: { "正在雙向聽 · \($0) ↔ \($1)" },
        statusListeningRecordOnly: { "正在純記錄 · \($0)" },
        statusListeningAuto: "正在聽 · 多語自動",
        statusPendingTranslations: { "待譯 \($0) 句" },
        statusReady: "準備好了 · 點麥克風開始",
        statusPaused: "已暫停 · 點麥克風繼續",
        statusInterrupted: "收音因來電暫停，結束後自動繼續",
        statusNoInput: "麥克風沒有收到聲音",
        statusLoading: "模型載入中…",
        statusNeedsModel: "需要先放入語音模型",
        micStart: "開始收音",
        micStop: "暫停收音",
        captionSizeLabel: { "字幕字級：\($0)" },
        sizeSmall: "小",
        sizeMedium: "中",
        sizeLarge: "大",
        transcript: "逐字稿",
        copyAll: "複製全部",
        share: "分享",
        selectCaptions: "勾選句子…",
        exportOptions: "選擇複製與匯出…",
        exportDialogTitle: "選擇複製與匯出",
        exportScopeHeader: "匯出範圍",
        exportAllCount: { "全部（\($0) 句）" },
        exportSelectedCount: { "僅已勾選（\($0) 句）" },
        exportContentHeader: "匯出內容",
        exportBilingual: "雙語完整",
        exportSourceOnly: "僅原文（純記錄）",
        exportTranslationOnly: "僅譯文",
        exportIncludeTimestamps: "包含時間戳記（[HH:mm:ss]）",
        selectedProgress: { "已選 \($0) / \($1) 句" },
        selectAll: "全選",
        deselectAll: "取消全選",
        copyAction: "複製",
        exportShareAction: "匯出／分享",
        clearCaptions: "清除字幕",
        clearConfirmTitle: "要清除所有字幕嗎？",
        clearConfirmMessage: "清除後無法復原。",
        cancel: "取消",
        copiedTranscript: "已複製雙語逐字稿",
        copiedSentence: "已複製該句內容",
        jumpToLatest: "回到最新",
        translating: "翻譯中…",
        retranslate: "重新翻譯",
        translateSentence: "翻譯此句",
        noTranslationOutput: "未能取得翻譯",
        copySentence: "複製此句",
        noTranslationModel: "放入翻譯模型後就會顯示譯文",
        translationFailed: { "翻譯失敗：\($0)" },
        emptyTitle: "按下麥克風，開始即時字幕",
        emptyListeningTitle: "正在聽，請開始說話",
        emptyLine1: "聽到的話先出原文，接著出譯文。",
        emptyLine2: "全程在手機上運算，聲音不會離開手機。",
        draftBadge: "聽",
        loadingSpeechModel: "正在載入語音辨識模型",
        loadingTranslationModel: "正在載入翻譯模型",
        loadingTranslationDetail: "先顯示原文，載入完成後自動補上翻譯",
        importingModel: "正在匯入翻譯模型",
        speechModelMissing: "還沒有語音模型",
        speechModelMissingVad: { "請用「檔案」App 把 silero_vad.onnx 放進「\($0)」，再按重新掃描。" },
        speechModelMissingEngine: { "請把 sensevoice 或 moonshine 模型資料夾放進「\($0)」，再按重新掃描。" },
        speechModelFailed: "語音辨識載入失敗",
        translationModelMissing: "還沒有翻譯模型",
        translationModelMissingDetail: "請匯入 .gguf 翻譯模型（建議 Qwen3-1.7B-Q4_K_M）。",
        translationModelsTooLarge: { "找到 \($0) 個 .gguf，但都超出這支手機給 App 的記憶體（約 \($1)）。請改用較小的模型，例如 Qwen3-1.7B-Q4_K_M。" },
        translationModelFailed: "翻譯模型載入失敗",
        rescan: "重新掃描",
        importModel: "匯入",
        retry: "重試",
        dismiss: "關閉",
        openSettings: "前往設定",
        micDenied: { "麥克風權限已關閉。請到 iPhone「設定 › \($0)」開啟麥克風。" },
        micNeeded: { "需要麥克風權限才能顯示即時字幕。可以到 iPhone「設定 › \($0)」開啟。" },
        speechNotReady: "語音辨識還沒準備好，請先確認模型檔案。",
        recordOnlyNeedsTarget: "純記錄模式不需翻譯；請先選擇目標譯文再開啟雙向互譯。",
        noLlmForRetry: "請先匯入本地 .gguf 翻譯模型後再翻譯。",
        cannotStartListening: { "無法開始收音：\($0)" },
        cannotResumeListening: { "收音中斷後無法自動恢復：\($0)。請再按一次麥克風。" },
        notEnoughMemory: { "記憶體不足：\($0) 連同語音辨識約需 \($1)，超過這支手機給 App 的上限（約 \($2)），載入會被系統關閉。請改用較小的模型，例如 Qwen3-1.7B-Q4_K_M。" },
        importFailed: { "模型匯入失敗：\($0)" },
        importedAndLoaded: { "已匯入並載入 \($0)" },
        errInvalidModelPath: "模型路徑無效",
        errGgufLoad: "無法載入這個 GGUF 模型（請確認檔案完整、記憶體足夠）",
        errLlamaContext: "無法建立翻譯環境（可能記憶體不足）",
        errVadInit: "語音偵測模型初始化失敗",
        errMoonshineInit: "Moonshine 模型初始化失敗",
        errSenseVoiceInit: "SenseVoice 模型初始化失敗",
        errMissingVad: "找不到 silero_vad.onnx",
        errMissingMoonshine: "找不到完整的 Moonshine 模型檔",
        errMissingSenseVoice: "找不到 SenseVoice 的 model.int8.onnx 與 tokens.txt",
        errMicFormat: "無法讀取麥克風，請確認麥克風沒有被其他 App 佔用",
        errAudioConverter: "無法建立 16kHz 音訊轉換",
        errTranslatorNotLoaded: "翻譯模型尚未載入",
        errInference: { "翻譯推論失敗（代碼 \($0)）" },
        settingsTitle: "設定",
        done: "完成",
        sectionLanguage: "語言",
        appLanguage: "App 語言",
        followSystem: "跟隨系統",
        phoneIsSetTo: { "手機目前是：\($0)" },
        appLanguageFooter: "只改 App 介面文字，不影響聽和翻譯的語言。",
        chineseScript: "譯文",
        scriptAuto: "自動",
        scriptHans: "簡體",
        scriptHant: "繁體",
        scriptNow: { "目前：\($0)" },
        scriptAutoHint: "自動：跟著 App 語言；英文介面則看手機系統語言。",
        scriptManualHint: "只影響字幕和翻譯裡的中文，不改介面文字。",
        preview: "預覽：",
        sectionPreferences: "翻譯偏好",
        englishRecognition: "英文辨識方式",
        accuracyFirst: "準確優先",
        speedFirst: "速度優先",
        accuracyHint: "英文用高精度辨識（Moonshine），反應稍慢。",
        accuracyHintMissing: "還沒有 Moonshine 模型，目前先用 SenseVoice 辨識英文。",
        speedHint: "一律用 SenseVoice，反應最快、最省電。",
        micSensitivityTitle: "收音靈敏度",
        sensitivityNormal: "標準",
        sensitivityHigh: "高靈敏",
        sensitivityUltra: "超高靈敏",
        sensitivityHint: "小聲說話或遠距收音時，選「高靈敏」或「超高靈敏」可提升人聲捕捉；環境吵雜時改「標準」。",
        sectionModels: "離線模型",
        memoryInfo: { "這支手機可給 App 使用約 \($0) 記憶體，放不下的模型會自動停用。" },
        deviceFullMode: { "Metal GPU · 完整模式（\($0)GB RAM）" },
        deviceCompactMode: { "Metal GPU · 省記憶體模式（\($0)GB RAM）" },
        modelVad: "語音偵測 · Silero VAD",
        modelVadSub: "必要",
        modelSenseVoice: "語音辨識 · SenseVoice",
        modelSenseVoiceSub: "中英日韓粵 · 中文和自動模式必要",
        modelMoonshine: "英文高精度辨識 · Moonshine",
        modelMoonshineSub: "選用 · 準確優先時用於英文",
        translationModels: "翻譯模型",
        noTranslationModelFile: "還沒有 .gguf 翻譯模型。",
        statusReadyBadge: "已就緒",
        statusInUse: "使用中",
        statusMissing: "未放入",
        statusTooLarge: "超出記憶體",
        importGguf: "從「檔案」匯入 .gguf",
        rescanModels: "重新掃描模型",
        howToAddModels: "如何放入模型",
        howToAddModelsBody: { "用「檔案」App 打開「\($0)」，把語音模型放進 asr 資料夾、翻譯模型放進 llm 資料夾，再按「重新掃描模型」。" },
        versionFooter: { "版本 \($0) · 全程離線，不收集資料" },
        notTranslatedYet: "（尚未翻譯）",
        filesPath: { app, folder in "我的 iPhone › \(app)" + (folder.isEmpty ? "" : " › \(folder)") },
        readmeFileName: "模型放置說明.txt",
        readmeBody: """
        請將模型檔案放入對應資料夾（與 Android 版通用）：

        1. asr/silero_vad.onnx（必要）
        2. asr/sensevoice/（中文、英文與中英自動）：model.int8.onnx、tokens.txt
        3. asr/moonshine/（選用，英文準確優先）：preprocess.onnx、encode.int8.onnx、uncached_decode.int8.onnx、cached_decode.int8.onnx、tokens.txt
        4. llm/（翻譯模型 .gguf）：8GB 以上 iPhone 建議 Qwen3-1.7B-Q4_K_M.gguf；8GB 以下建議 Qwen3-0.6B-Q4_K_M.gguf

        放好後回到 App，在「設定 › 離線模型」按「重新掃描模型」。
        """,
        audioModeMic: "外部麥克風",
        audioModeInternal: "手機聲音（畫中畫）",
        pipHint: "先點「開始螢幕廣播」擷取 YouTube／網頁影片聲音，再切回影片自動浮出離線畫中畫字幕（DRM 保護 App 依系統規定靜音）",
        pipStartBroadcast: "1. 開始螢幕廣播",
        pipBroadcastConnected: "已連線接收手機聲音（點此停止）",
        pipOpenWindow: "2. 開啟畫中畫浮窗",
        pipCloseWindow: "關閉畫中畫浮窗",
        pipBilingualBadge: "雙語",
        pipTransOnlyBadge: "僅譯",
        pipWaitingBroadcast: "請回主畫面點「開始螢幕廣播」並選擇本 App",
        pipWaitingAudio: "已連線，等待影片播放聲音…",
        pipListeningLive: "聆聽語音中…",
        pipStatusWaiting: "等待螢幕廣播連線…",
        pipStatusConnected: "手機內音已連線（畫中畫就緒）",
        pipFreeLimitBanner: "今日 10 分鐘免費額度已用完，升級 Pro 不限時長"
    )

    static let zhHans = Strings(
        appTitle: "离线双语字幕",
        offlineBadge: "离线运作",
        settings: "设置",
        captionFrom: "听",
        captionTo: "翻译成",
        chinese: "中文",
        english: "英文",
        japanese: "日文",
        korean: "韩文",
        cantonese: "粤语",
        sourceAuto: "多语自动",
        sourceEnPro: "英文 专业",
        sourceEnFast: "英文 极速",
        targetZhTw: "繁体中文",
        targetZhCn: "简体中文",
        targetRecordOnlyFull: "不翻译（纯记录）",
        targetRecordOnlyShort: "纯记录",
        codeEn: "EN",
        codeZh: "中",
        codeZhTw: "繁中",
        codeZhCn: "简中",
        codeJa: "日",
        codeKo: "韩",
        codeYue: "粤",
        bidirectionalBadge: "双向",
        bidirectionalToggle: "双向面对面互译",
        recordOnlyShort: "纯记录",
        recordOnlyHint: "纯记录模式（不启动翻译）",
        autoSource: "中英自动",
        autoTarget: "互相翻译",
        directionMenu: "选择翻译方向",
        directionZhToEn: "中文 → 英文",
        directionEnToZh: "英文 → 中文",
        directionAuto: "自动识别中英，互相翻译",
        swapLanguages: "交换语言方向",
        needsSenseVoice: "需要 SenseVoice 语音模型",
        needsMoonshine: "需要 Moonshine 英文模型",
        badgeZhToEn: "中 → 英",
        badgeEnToZh: "英 → 中",
        statusListening: { "正在听 · \($0) → \($1)" },
        statusListeningBidirectional: { "正在双向听 · \($0) ↔ \($1)" },
        statusListeningRecordOnly: { "正在纯记录 · \($0)" },
        statusListeningAuto: "正在听 · 多语自动",
        statusPendingTranslations: { "待译 \($0) 句" },
        statusReady: "准备好了 · 点麦克风开始",
        statusPaused: "已暂停 · 点麦克风继续",
        statusInterrupted: "收音因来电暂停，结束后自动继续",
        statusNoInput: "麦克风没有收到声音",
        statusLoading: "模型加载中…",
        statusNeedsModel: "需要先放入语音模型",
        micStart: "开始收音",
        micStop: "暂停收音",
        captionSizeLabel: { "字幕字号：\($0)" },
        sizeSmall: "小",
        sizeMedium: "中",
        sizeLarge: "大",
        transcript: "逐字稿",
        copyAll: "复制全部",
        share: "分享",
        selectCaptions: "勾选句子…",
        exportOptions: "选择复制与导出…",
        exportDialogTitle: "选择复制与导出",
        exportScopeHeader: "导出范围",
        exportAllCount: { "全部（\($0) 句）" },
        exportSelectedCount: { "仅已勾选（\($0) 句）" },
        exportContentHeader: "导出内容",
        exportBilingual: "双语完整",
        exportSourceOnly: "仅原文（纯记录）",
        exportTranslationOnly: "仅译文",
        exportIncludeTimestamps: "包含时间戳（[HH:mm:ss]）",
        selectedProgress: { "已选 \($0) / \($1) 句" },
        selectAll: "全选",
        deselectAll: "取消全选",
        copyAction: "复制",
        exportShareAction: "导出／分享",
        clearCaptions: "清除字幕",
        clearConfirmTitle: "要清除所有字幕吗？",
        clearConfirmMessage: "清除后无法恢复。",
        cancel: "取消",
        copiedTranscript: "已复制双语逐字稿",
        copiedSentence: "已复制该句内容",
        jumpToLatest: "回到最新",
        translating: "翻译中…",
        retranslate: "重新翻译",
        translateSentence: "翻译此句",
        noTranslationOutput: "未能取得翻译",
        copySentence: "复制此句",
        noTranslationModel: "放入翻译模型后就会显示译文",
        translationFailed: { "翻译失败：\($0)" },
        emptyTitle: "按下麦克风，开始即时字幕",
        emptyListeningTitle: "正在听，请开始说话",
        emptyLine1: "听到的话先出原文，接着出译文。",
        emptyLine2: "全程在手机上运算，声音不会离开手机。",
        draftBadge: "听",
        loadingSpeechModel: "正在加载语音识别模型",
        loadingTranslationModel: "正在加载翻译模型",
        loadingTranslationDetail: "先显示原文，加载完成后自动补上翻译",
        importingModel: "正在导入翻译模型",
        speechModelMissing: "还没有语音模型",
        speechModelMissingVad: { "请用“文件”App 把 silero_vad.onnx 放进“\($0)”，再点重新扫描。" },
        speechModelMissingEngine: { "请把 sensevoice 或 moonshine 模型文件夹放进“\($0)”，再点重新扫描。" },
        speechModelFailed: "语音识别加载失败",
        translationModelMissing: "还没有翻译模型",
        translationModelMissingDetail: "请导入 .gguf 翻译模型（建议 Qwen3-1.7B-Q4_K_M）。",
        translationModelsTooLarge: { "找到 \($0) 个 .gguf，但都超出这部手机给 App 的内存（约 \($1)）。请改用较小的模型，例如 Qwen3-1.7B-Q4_K_M。" },
        translationModelFailed: "翻译模型加载失败",
        rescan: "重新扫描",
        importModel: "导入",
        retry: "重试",
        dismiss: "关闭",
        openSettings: "前往设置",
        micDenied: { "麦克风权限已关闭。请到 iPhone“设置 › \($0)”打开麦克风。" },
        micNeeded: { "需要麦克风权限才能显示即时字幕。可以到 iPhone“设置 › \($0)”打开。" },
        speechNotReady: "语音识别还没准备好，请先确认模型文件。",
        recordOnlyNeedsTarget: "纯记录模式不需翻译；请先选择目标译文再开启双向互译。",
        noLlmForRetry: "请先导入本地 .gguf 翻译模型后再翻译。",
        cannotStartListening: { "无法开始收音：\($0)" },
        cannotResumeListening: { "收音中断后无法自动恢复：\($0)。请再点一次麦克风。" },
        notEnoughMemory: { "内存不足：\($0) 连同语音识别约需 \($1)，超过这部手机给 App 的上限（约 \($2)），加载会被系统关闭。请改用较小的模型，例如 Qwen3-1.7B-Q4_K_M。" },
        importFailed: { "模型导入失败：\($0)" },
        importedAndLoaded: { "已导入并加载 \($0)" },
        errInvalidModelPath: "模型路径无效",
        errGgufLoad: "无法加载这个 GGUF 模型（请确认文件完整、内存足够）",
        errLlamaContext: "无法建立翻译环境（可能内存不足）",
        errVadInit: "语音检测模型初始化失败",
        errMoonshineInit: "Moonshine 模型初始化失败",
        errSenseVoiceInit: "SenseVoice 模型初始化失败",
        errMissingVad: "找不到 silero_vad.onnx",
        errMissingMoonshine: "找不到完整的 Moonshine 模型文件",
        errMissingSenseVoice: "找不到 SenseVoice 的 model.int8.onnx 和 tokens.txt",
        errMicFormat: "无法读取麦克风，请确认麦克风没有被其他 App 占用",
        errAudioConverter: "无法建立 16kHz 音频转换",
        errTranslatorNotLoaded: "翻译模型尚未加载",
        errInference: { "翻译推理失败（代码 \($0)）" },
        settingsTitle: "设置",
        done: "完成",
        sectionLanguage: "语言",
        appLanguage: "App 语言",
        followSystem: "跟随系统",
        phoneIsSetTo: { "手机目前是：\($0)" },
        appLanguageFooter: "只改 App 界面文字，不影响听和翻译的语言。",
        chineseScript: "译文",
        scriptAuto: "自动",
        scriptHans: "简体",
        scriptHant: "繁体",
        scriptNow: { "当前：\($0)" },
        scriptAutoHint: "自动：跟着 App 语言；英文界面则看手机系统语言。",
        scriptManualHint: "只影响字幕和翻译里的中文，不改界面文字。",
        preview: "预览：",
        sectionPreferences: "翻译偏好",
        englishRecognition: "英文识别方式",
        accuracyFirst: "准确优先",
        speedFirst: "速度优先",
        accuracyHint: "英文用高精度识别（Moonshine），反应稍慢。",
        accuracyHintMissing: "还没有 Moonshine 模型，目前先用 SenseVoice 识别英文。",
        speedHint: "一律用 SenseVoice，反应最快、最省电。",
        micSensitivityTitle: "收音灵敏度",
        sensitivityNormal: "标准",
        sensitivityHigh: "高灵敏",
        sensitivityUltra: "超高灵敏",
        sensitivityHint: "小声说话或远距收音时，选“高灵敏”或“超高灵敏”可提升人声捕捉；环境吵杂时改“标准”。",
        sectionModels: "离线模型",
        memoryInfo: { "这部手机可给 App 使用约 \($0) 内存，放不下的模型会自动停用。" },
        deviceFullMode: { "Metal GPU · 完整模式（\($0)GB RAM）" },
        deviceCompactMode: { "Metal GPU · 省内存模式（\($0)GB RAM）" },
        modelVad: "语音检测 · Silero VAD",
        modelVadSub: "必要",
        modelSenseVoice: "语音识别 · SenseVoice",
        modelSenseVoiceSub: "中英日韩粤 · 中文和自动模式必要",
        modelMoonshine: "英文高精度识别 · Moonshine",
        modelMoonshineSub: "可选 · 准确优先时用于英文",
        translationModels: "翻译模型",
        noTranslationModelFile: "还没有 .gguf 翻译模型。",
        statusReadyBadge: "已就绪",
        statusInUse: "使用中",
        statusMissing: "未放入",
        statusTooLarge: "超出内存",
        importGguf: "从“文件”导入 .gguf",
        rescanModels: "重新扫描模型",
        howToAddModels: "如何放入模型",
        howToAddModelsBody: { "用“文件”App 打开“\($0)”，把语音模型放进 asr 文件夹、翻译模型放进 llm 文件夹，再点“重新扫描模型”。" },
        versionFooter: { "版本 \($0) · 全程离线，不收集数据" },
        notTranslatedYet: "（尚未翻译）",
        filesPath: { app, folder in "我的 iPhone › \(app)" + (folder.isEmpty ? "" : " › \(folder)") },
        readmeFileName: "模型放置说明.txt",
        readmeBody: """
        请将模型文件放入对应文件夹（与 Android 版通用）：

        1. asr/silero_vad.onnx（必要）
        2. asr/sensevoice/（中文、英文与中英自动）：model.int8.onnx、tokens.txt
        3. asr/moonshine/（可选，英文准确优先）：preprocess.onnx、encode.int8.onnx、uncached_decode.int8.onnx、cached_decode.int8.onnx、tokens.txt
        4. llm/（翻译模型 .gguf）：8GB 以上 iPhone 建议 Qwen3-1.7B-Q4_K_M.gguf；8GB 以下建议 Qwen3-0.6B-Q4_K_M.gguf

        放好后回到 App，在“设置 › 离线模型”点“重新扫描模型”。
        """,
        audioModeMic: "外部麦克风",
        audioModeInternal: "手机声音（画中画）",
        pipHint: "先点“开始屏幕广播”采集 YouTube／网页视频声音，再切回视频自动浮出离线画中画字幕（受 DRM 保护的应用按系统规范静音）",
        pipStartBroadcast: "1. 开始屏幕广播",
        pipBroadcastConnected: "已连接接收手机声音（点此停止）",
        pipOpenWindow: "2. 开启画中画浮窗",
        pipCloseWindow: "关闭画中画浮窗",
        pipBilingualBadge: "双语",
        pipTransOnlyBadge: "仅译",
        pipWaitingBroadcast: "请回主界面点“开始屏幕广播”并选择本 App",
        pipWaitingAudio: "已连接，等待视频播放声音…",
        pipListeningLive: "聆听语音中…",
        pipStatusWaiting: "等待屏幕广播连接…",
        pipStatusConnected: "手机内音已连接（画中画就绪）",
        pipFreeLimitBanner: "今日 10 分钟免费额度已用完，升级 Pro 不限时"
    )

    static let en = Strings(
        appTitle: "Offline Captions",
        offlineBadge: "Offline",
        settings: "Settings",
        captionFrom: "From",
        captionTo: "To",
        chinese: "Chinese",
        english: "English",
        japanese: "Japanese",
        korean: "Korean",
        cantonese: "Cantonese",
        sourceAuto: "Auto",
        sourceEnPro: "English Pro",
        sourceEnFast: "English Fast",
        targetZhTw: "Trad. Chinese",
        targetZhCn: "Simp. Chinese",
        targetRecordOnlyFull: "No translation (Record)",
        targetRecordOnlyShort: "Record",
        codeEn: "EN",
        codeZh: "ZH",
        codeZhTw: "ZH-TW",
        codeZhCn: "ZH-CN",
        codeJa: "JA",
        codeKo: "KO",
        codeYue: "YUE",
        bidirectionalBadge: "2-Way",
        bidirectionalToggle: "Two-way conversation",
        recordOnlyShort: "Record",
        recordOnlyHint: "Record-only mode (no translation)",
        autoSource: "Auto",
        autoTarget: "Both ways",
        directionMenu: "Choose translation direction",
        directionZhToEn: "Chinese → English",
        directionEnToZh: "English → Chinese",
        directionAuto: "Auto-detect Chinese and English",
        swapLanguages: "Swap languages",
        needsSenseVoice: "Requires the SenseVoice speech model",
        needsMoonshine: "Requires the Moonshine English model",
        badgeZhToEn: "ZH → EN",
        badgeEnToZh: "EN → ZH",
        statusListening: { "Listening · \($0) → \($1)" },
        statusListeningBidirectional: { "Listening 2-way · \($0) ↔ \($1)" },
        statusListeningRecordOnly: { "Recording · \($0)" },
        statusListeningAuto: "Listening · Auto",
        statusPendingTranslations: { "\($0) queued" },
        statusReady: "Ready · tap the mic to start",
        statusPaused: "Paused · tap the mic to resume",
        statusInterrupted: "Paused for a call. Resumes automatically.",
        statusNoInput: "The mic isn't picking up any sound",
        statusLoading: "Loading models…",
        statusNeedsModel: "Add a speech model first",
        micStart: "Start listening",
        micStop: "Pause listening",
        captionSizeLabel: { "Caption size: \($0)" },
        sizeSmall: "S",
        sizeMedium: "M",
        sizeLarge: "L",
        transcript: "Transcript",
        copyAll: "Copy all",
        share: "Share",
        selectCaptions: "Select captions…",
        exportOptions: "Copy & Export options…",
        exportDialogTitle: "Copy & Export",
        exportScopeHeader: "Scope",
        exportAllCount: { "All (\($0))" },
        exportSelectedCount: { "Selected (\($0))" },
        exportContentHeader: "Content",
        exportBilingual: "Bilingual",
        exportSourceOnly: "Original only",
        exportTranslationOnly: "Translation only",
        exportIncludeTimestamps: "Include timestamps ([HH:mm:ss])",
        selectedProgress: { "\($0) / \($1) selected" },
        selectAll: "Select all",
        deselectAll: "Deselect all",
        copyAction: "Copy",
        exportShareAction: "Export / Share",
        clearCaptions: "Clear captions",
        clearConfirmTitle: "Clear all captions?",
        clearConfirmMessage: "This can't be undone.",
        cancel: "Cancel",
        copiedTranscript: "Copied the bilingual transcript",
        copiedSentence: "Copied sentence",
        jumpToLatest: "Jump to latest",
        translating: "Translating…",
        retranslate: "Retry",
        translateSentence: "Translate",
        noTranslationOutput: "No translation yet",
        copySentence: "Copy sentence",
        noTranslationModel: "Add a translation model to see translations",
        translationFailed: { "Translation failed: \($0)" },
        emptyTitle: "Tap the mic to start live captions",
        emptyListeningTitle: "Listening. Start speaking.",
        emptyLine1: "See the original first, then the translation.",
        emptyLine2: "Everything runs on your phone. Audio never leaves it.",
        draftBadge: "Live",
        loadingSpeechModel: "Loading speech recognition",
        loadingTranslationModel: "Loading translation model",
        loadingTranslationDetail: "Original text shows first; translations fill in once loaded",
        importingModel: "Importing translation model",
        speechModelMissing: "Speech model missing",
        speechModelMissingVad: { "Use the Files app to put silero_vad.onnx in “\($0)”, then tap Rescan." },
        speechModelMissingEngine: { "Put the sensevoice or moonshine model folder in “\($0)”, then tap Rescan." },
        speechModelFailed: "Couldn't load speech recognition",
        translationModelMissing: "Translation model missing",
        translationModelMissingDetail: "Import a .gguf translation model (Qwen3-1.7B-Q4_K_M recommended).",
        translationModelsTooLarge: { "Found \($0) .gguf file(s), but none fit in the memory this phone gives the app (about \($1)). Use a smaller model, such as Qwen3-1.7B-Q4_K_M." },
        translationModelFailed: "Couldn't load the translation model",
        rescan: "Rescan",
        importModel: "Import",
        retry: "Retry",
        dismiss: "Dismiss",
        openSettings: "Open Settings",
        micDenied: { "Microphone access is off. Turn it on in Settings › \($0)." },
        micNeeded: { "Live captions need microphone access. You can turn it on in Settings › \($0)." },
        speechNotReady: "Speech recognition isn't ready yet. Check the model files first.",
        recordOnlyNeedsTarget: "Select a target language first to enable two-way translation.",
        noLlmForRetry: "Import a local .gguf translation model first.",
        cannotStartListening: { "Couldn't start listening: \($0)" },
        cannotResumeListening: { "Listening couldn't resume after the interruption: \($0). Tap the mic again." },
        notEnoughMemory: { "Not enough memory: \($0) needs about \($1) together with speech recognition, more than this phone gives the app (about \($2)). iOS would close the app. Use a smaller model, such as Qwen3-1.7B-Q4_K_M." },
        importFailed: { "Couldn't import the model: \($0)" },
        importedAndLoaded: { "Imported and loaded \($0)" },
        errInvalidModelPath: "The model path isn't valid",
        errGgufLoad: "Couldn't load this GGUF model (check that the file is complete and there's enough memory)",
        errLlamaContext: "Couldn't set up translation (possibly out of memory)",
        errVadInit: "Couldn't start the voice detection model",
        errMoonshineInit: "Couldn't start the Moonshine model",
        errSenseVoiceInit: "Couldn't start the SenseVoice model",
        errMissingVad: "silero_vad.onnx is missing",
        errMissingMoonshine: "Some Moonshine model files are missing",
        errMissingSenseVoice: "SenseVoice's model.int8.onnx and tokens.txt are missing",
        errMicFormat: "Couldn't read the microphone. Make sure no other app is using it.",
        errAudioConverter: "Couldn't set up 16 kHz audio conversion",
        errTranslatorNotLoaded: "The translation model isn't loaded",
        errInference: { "Translation failed (code \($0))" },
        settingsTitle: "Settings",
        done: "Done",
        sectionLanguage: "Language",
        appLanguage: "App language",
        followSystem: "Follow system",
        phoneIsSetTo: { "Phone is set to: \($0)" },
        appLanguageFooter: "Changes the app's interface only, not the languages it hears and translates.",
        chineseScript: "Chinese script",
        scriptAuto: "Auto",
        scriptHans: "Simplified",
        scriptHant: "Traditional",
        scriptNow: { "Now: \($0)" },
        scriptAutoHint: "Auto follows the app language; with English, it follows the phone's system language.",
        scriptManualHint: "Only changes Chinese in captions and translations, not the interface.",
        preview: "Preview: ",
        sectionPreferences: "Preferences",
        englishRecognition: "English recognition",
        accuracyFirst: "Accuracy",
        speedFirst: "Speed",
        accuracyHint: "High-accuracy English recognition (Moonshine). Slightly slower.",
        accuracyHintMissing: "Moonshine isn't installed, so SenseVoice recognizes English for now.",
        speedHint: "Always uses SenseVoice: fastest response, lowest battery use.",
        micSensitivityTitle: "Mic sensitivity",
        sensitivityNormal: "Normal",
        sensitivityHigh: "High",
        sensitivityUltra: "Ultra",
        sensitivityHint: "Use High or Ultra for soft or distant voices; switch to Normal in noisy rooms.",
        sectionModels: "Offline models",
        memoryInfo: { "This phone gives the app about \($0) of memory. Models that don't fit are turned off automatically." },
        deviceFullMode: { "Metal GPU · Full mode (\($0)GB RAM)" },
        deviceCompactMode: { "Metal GPU · Memory saver (\($0)GB RAM)" },
        modelVad: "Voice detection · Silero VAD",
        modelVadSub: "Required",
        modelSenseVoice: "Speech · SenseVoice",
        modelSenseVoiceSub: "ZH, EN, JA, KO, Cantonese · needed for Chinese and Auto",
        modelMoonshine: "Accurate English · Moonshine",
        modelMoonshineSub: "Optional · for English in Accuracy mode",
        translationModels: "Translation models",
        noTranslationModelFile: "No .gguf translation model yet.",
        statusReadyBadge: "Ready",
        statusInUse: "In use",
        statusMissing: "Not added",
        statusTooLarge: "Too large",
        importGguf: "Import .gguf from Files",
        rescanModels: "Rescan models",
        howToAddModels: "How to add models",
        howToAddModelsBody: { "Open “\($0)” in the Files app. Put speech models in the asr folder and translation models in the llm folder, then tap Rescan models." },
        versionFooter: { "Version \($0) · Fully offline, no data collected" },
        notTranslatedYet: "(not translated yet)",
        filesPath: { app, folder in "On My iPhone › \(app)" + (folder.isEmpty ? "" : " › \(folder)") },
        readmeFileName: "Model setup guide.txt",
        readmeBody: """
        Put the model files in these folders (same layout as the Android app):

        1. asr/silero_vad.onnx (required)
        2. asr/sensevoice/ (Chinese, English and Auto): model.int8.onnx, tokens.txt
        3. asr/moonshine/ (optional, accurate English): preprocess.onnx, encode.int8.onnx, uncached_decode.int8.onnx, cached_decode.int8.onnx, tokens.txt
        4. llm/ (translation model .gguf): Qwen3-1.7B-Q4_K_M.gguf for iPhones with 8GB or more; Qwen3-0.6B-Q4_K_M.gguf below 8GB

        Then open the app and tap Settings › Offline models › Rescan models.
        """,
        audioModeMic: "Microphone",
        audioModeInternal: "Device Audio (PiP)",
        pipHint: "Tap Start Screen Broadcast to capture YouTube or web video audio, then switch apps to float offline Picture-in-Picture captions (DRM apps stay silent per iOS policy).",
        pipStartBroadcast: "1. Start Broadcast",
        pipBroadcastConnected: "Audio Connected (Tap to Stop)",
        pipOpenWindow: "2. Open PiP Captions",
        pipCloseWindow: "Close PiP Captions",
        pipBilingualBadge: "Both",
        pipTransOnlyBadge: "Trans",
        pipWaitingBroadcast: "Tap Start Broadcast in the app and pick Offline Captions",
        pipWaitingAudio: "Connected — waiting for video audio…",
        pipListeningLive: "Listening…",
        pipStatusWaiting: "Waiting for screen broadcast…",
        pipStatusConnected: "Device audio connected (PiP ready)",
        pipFreeLimitBanner: "Daily 10-min free quota reached. Upgrade to Pro for unlimited use."
    )

    static let ja = Strings(
        appTitle: "オフライン字幕",
        offlineBadge: "オフライン",
        settings: "設定",
        captionFrom: "音声",
        captionTo: "訳文",
        chinese: "中国語",
        english: "英語",
        japanese: "日本語",
        korean: "韓国語",
        cantonese: "広東語",
        sourceAuto: "多言語自動",
        sourceEnPro: "英語 (高精度)",
        sourceEnFast: "英語 (高速)",
        targetZhTw: "繁体字中国語",
        targetZhCn: "簡体字中国語",
        targetRecordOnlyFull: "翻訳なし (記録のみ)",
        targetRecordOnlyShort: "記録のみ",
        codeEn: "英",
        codeZh: "中",
        codeZhTw: "繁中",
        codeZhCn: "簡中",
        codeJa: "日",
        codeKo: "韓",
        codeYue: "広東",
        bidirectionalBadge: "双方向",
        bidirectionalToggle: "対面双方向通訳",
        recordOnlyShort: "記録のみ",
        recordOnlyHint: "文字起こし専用モード（翻訳オフ）",
        autoSource: "自動",
        autoTarget: "双方向",
        directionMenu: "翻訳方向を選択",
        directionZhToEn: "中国語 → 英語",
        directionEnToZh: "英語 → 中国語",
        directionAuto: "自動判別",
        swapLanguages: "言語を切り替え",
        needsSenseVoice: "SenseVoice モデルが必要です",
        needsMoonshine: "Moonshine 英語モデルが必要です",
        badgeZhToEn: "中 → 英",
        badgeEnToZh: "英 → 中",
        statusListening: { "聞き取り中 · \($0) → \($1)" },
        statusListeningBidirectional: { "双方向通訳中 · \($0) ↔ \($1)" },
        statusListeningRecordOnly: { "記録中 · \($0)" },
        statusListeningAuto: "聞き取り中 · 自動",
        statusPendingTranslations: { "翻訳待ち \($0) 件" },
        statusReady: "準備完了 · マイクを押して開始",
        statusPaused: "一時停止中 · マイクで再開",
        statusInterrupted: "通話等により中断しました。終了後に自動再開します。",
        statusNoInput: "マイクから音声が検出されません",
        statusLoading: "モデルを読み込み中…",
        statusNeedsModel: "音声モデルを追加してください",
        micStart: "聞き取り開始",
        micStop: "一時停止",
        captionSizeLabel: { "字幕サイズ: \($0)" },
        sizeSmall: "小",
        sizeMedium: "中",
        sizeLarge: "大",
        transcript: "記録",
        copyAll: "すべてコピー",
        share: "共有",
        selectCaptions: "文を選択…",
        exportOptions: "コピーと書き出し…",
        exportDialogTitle: "コピーと書き出し",
        exportScopeHeader: "対象範囲",
        exportAllCount: { "すべて (\($0) 件)" },
        exportSelectedCount: { "選択のみ (\($0) 件)" },
        exportContentHeader: "出力内容",
        exportBilingual: "二言語（原文＋訳文）",
        exportSourceOnly: "原文のみ",
        exportTranslationOnly: "訳文のみ",
        exportIncludeTimestamps: "時刻を含める ([HH:mm:ss])",
        selectedProgress: { "\($0) / \($1) 件を選択" },
        selectAll: "全選択",
        deselectAll: "選択解除",
        copyAction: "コピー",
        exportShareAction: "ファイル書き出し",
        clearCaptions: "字幕をクリア",
        clearConfirmTitle: "すべての字幕を削除しますか？",
        clearConfirmMessage: "この操作は取り消せません。",
        cancel: "キャンセル",
        copiedTranscript: "記録をコピーしました",
        copiedSentence: "この文をコピーしました",
        jumpToLatest: "最新へ",
        translating: "翻訳中…",
        retranslate: "再翻訳",
        translateSentence: "この文を翻訳",
        noTranslationOutput: "未翻訳",
        copySentence: "コピー",
        noTranslationModel: "翻訳するにはモデルをダウンロードしてください",
        translationFailed: { "翻訳失敗: \($0)" },
        emptyTitle: "マイクを押してライブ字幕を開始",
        emptyListeningTitle: "聞き取り中。話しかけてください。",
        emptyLine1: "原文を表示し、続けてオフライン翻訳します。",
        emptyLine2: "すべて端末内で完結し、音声は外部に送信されません。",
        draftBadge: "認識中",
        loadingSpeechModel: "音声モデルを読み込み中",
        loadingTranslationModel: "翻訳モデルを読み込み中",
        loadingTranslationDetail: "原文を先に表示し、読み込み完了後に翻訳します",
        importingModel: "翻訳モデルを読み込み中",
        speechModelMissing: "音声モデルがありません",
        speechModelMissingVad: { "「ファイル」App で silero_vad.onnx を「\($0)」に入れて再スキャンしてください。" },
        speechModelMissingEngine: { "モデル管理から SenseVoice をダウンロードするか、「\($0)」に配置してください。" },
        speechModelFailed: "音声認識モデルを読み込めませんでした",
        translationModelMissing: "翻訳モデルがありません",
        translationModelMissingDetail: "モデル管理から Qwen3 モデルを取得するか、.gguf を読み込んでください。",
        translationModelsTooLarge: { "\($0) 件の .gguf を検出しましたが、この端末のメモリ上限（約 \($1)）を超えています。軽量モデルをご利用ください。" },
        translationModelFailed: "翻訳モデルを読み込めませんでした",
        rescan: "再スキャン",
        importModel: "読み込み",
        retry: "再試行",
        dismiss: "閉じる",
        openSettings: "設定を開く",
        micDenied: { "マイクがオフです。「設定 › \($0)」で許可してください。" },
        micNeeded: { "ライブ字幕にはマイク権限が必要です。「設定 › \($0)」で許可してください。" },
        speechNotReady: "音声認識の準備が完了していません。",
        recordOnlyNeedsTarget: "双方向通訳を有効にするには翻訳先言語を選択してください。",
        noLlmForRetry: "先に翻訳モデル (.gguf) を読み込んでください。",
        cannotStartListening: { "聞き取りを開始できませんでした: \($0)" },
        cannotResumeListening: { "中断後に再開できませんでした: \($0)。もう一度マイクを押してください。" },
        notEnoughMemory: { "メモリ不足：\($0) の読み込みには約 \($1) 必要ですが、上限は約 \($2) です。より軽量なモデルをご利用ください。" },
        importFailed: { "モデルを読み込めませんでした: \($0)" },
        importedAndLoaded: { "\($0) を読み込みました" },
        errInvalidModelPath: "モデルパスが無効です",
        errGgufLoad: "GGUF モデルを読み込めませんでした（ファイル破損またはメモリ不足）",
        errLlamaContext: "翻訳コンテキストを初期化できませんでした",
        errVadInit: "音声検出モデルを初期化できませんでした",
        errMoonshineInit: "Moonshine モデルを初期化できませんでした",
        errSenseVoiceInit: "SenseVoice モデルを初期化できませんでした",
        errMissingVad: "silero_vad.onnx が見つかりません",
        errMissingMoonshine: "Moonshine モデルファイルが不足しています",
        errMissingSenseVoice: "SenseVoice の model.int8.onnx と tokens.txt が不足しています",
        errMicFormat: "マイク入力を取得できませんでした。他アプリの使用を確認してください。",
        errAudioConverter: "16 kHz 音声変換を初期化できませんでした",
        errTranslatorNotLoaded: "翻訳モデルが読み込まれていません",
        errInference: { "翻訳に失敗しました (コード \($0))" },
        settingsTitle: "設定",
        done: "完了",
        sectionLanguage: "言語",
        appLanguage: "表示言語",
        followSystem: "システムに従う",
        phoneIsSetTo: { "端末の設定: \($0)" },
        appLanguageFooter: "アプリの表示言語のみを変更します。認識・翻訳の言語設定には影響しません。",
        chineseScript: "中国語の字体",
        scriptAuto: "自動",
        scriptHans: "簡体字",
        scriptHant: "繁体字",
        scriptNow: { "現在: \($0)" },
        scriptAutoHint: "自動は表示言語または端末の中国語設定に従います。",
        scriptManualHint: "字幕内の中国語の簡繁表記のみを変更します。",
        preview: "プレビュー: ",
        sectionPreferences: "環境設定",
        englishRecognition: "英語の認識エンジン",
        accuracyFirst: "精度優先",
        speedFirst: "速度優先",
        accuracyHint: "高精度英語認識 (Moonshine) を使用します。",
        accuracyHintMissing: "Moonshine 未導入のため SenseVoice で認識します。",
        speedHint: "SenseVoice を使用し、高速・低消費電力で動作します。",
        micSensitivityTitle: "マイク感度",
        sensitivityNormal: "標準",
        sensitivityHigh: "高感度",
        sensitivityUltra: "超高",
        sensitivityHint: "小さな声や距離がある場合は高感度・超高を選択してください。",
        sectionModels: "オフラインモデル",
        memoryInfo: { "この端末で利用可能なメモリ上限は約 \($0) です。上限を超えるモデルは自動で無効になります。" },
        deviceFullMode: { "Metal GPU · フルモード (\($0)GB RAM)" },
        deviceCompactMode: { "Metal GPU · 省メモリモード (\($0)GB RAM)" },
        modelVad: "音声検出 · Silero VAD",
        modelVadSub: "必須",
        modelSenseVoice: "多言語認識 · SenseVoice",
        modelSenseVoiceSub: "日・英・中・韓・広東語対応",
        modelMoonshine: "高精度英語 · Moonshine",
        modelMoonshineSub: "オプション · 英語精度優先モード用",
        translationModels: "導入済み翻訳モデル",
        noTranslationModelFile: "翻訳モデル (.gguf) はまだありません。",
        statusReadyBadge: "準備完了",
        statusInUse: "使用中",
        statusMissing: "未導入",
        statusTooLarge: "容量超過",
        importGguf: "ファイルから .gguf を読み込む",
        rescanModels: "モデルを再スキャン",
        howToAddModels: "手動でモデルを追加する方法",
        howToAddModelsBody: { "「ファイル」App で「\($0)」を開き、音声モデルは asr、翻訳モデルは llm フォルダに入れて「モデルを再スキャン」を押してください。" },
        versionFooter: { "バージョン \($0) · 完全オフライン・データ収集なし" },
        notTranslatedYet: "(未翻訳)",
        filesPath: { app, folder in "この iPhone 内 › \(app)" + (folder.isEmpty ? "" : " › \(folder)") },
        readmeFileName: "モデル配置ガイド.txt",
        readmeBody: """
        オフラインモデルの配置場所：
        1. asr/silero_vad.onnx
        2. asr/sensevoice/ (model.int8.onnx, tokens.txt)
        3. asr/moonshine/ (preprocess.onnx, encode.int8.onnx, uncached_decode.int8.onnx, cached_decode.int8.onnx, tokens.txt)
        4. llm/ (Qwen3-0.6B-Q4_K_M.gguf / Qwen3-1.7B-Q4_K_M.gguf)
        """,
        audioModeMic: "外部マイク",
        audioModeInternal: "端末音声（PiP）",
        pipHint: "「画面ブロードキャスト開始」で YouTube や動画の音声を取得し、他アプリへ切り替えるとピクチャ・イン・ピクチャで字幕が表示されます（DRM保護アプリは無音）",
        pipStartBroadcast: "1. ブロードキャスト開始",
        pipBroadcastConnected: "端末音声を接続中（タップで停止）",
        pipOpenWindow: "2. PiP 字幕を開く",
        pipCloseWindow: "PiP 字幕を閉じる",
        pipBilingualBadge: "二言語",
        pipTransOnlyBadge: "訳のみ",
        pipWaitingBroadcast: "アプリで「ブロードキャスト開始」を押して本アプリを選択してください",
        pipWaitingAudio: "接続済み・動画の音声を待機中…",
        pipListeningLive: "音声を認識中…",
        pipStatusWaiting: "ブロードキャスト接続待ち…",
        pipStatusConnected: "端末音声接続中（PiP 待機完了）",
        pipFreeLimitBanner: "本日の無料枠（10分）に達しました。Pro で無制限に解除"
    )

    static let ko = Strings(
        appTitle: "오프라인 자막",
        offlineBadge: "오프라인",
        settings: "설정",
        captionFrom: "음성",
        captionTo: "번역",
        chinese: "중국어",
        english: "영어",
        japanese: "일본어",
        korean: "한국어",
        cantonese: "광둥어",
        sourceAuto: "다국어 자동",
        sourceEnPro: "영어 (고정밀)",
        sourceEnFast: "영어 (고속)",
        targetZhTw: "중국어 번체",
        targetZhCn: "중국어 간체",
        targetRecordOnlyFull: "번역 안 함 (기록만)",
        targetRecordOnlyShort: "기록만",
        codeEn: "영",
        codeZh: "중",
        codeZhTw: "번체",
        codeZhCn: "간체",
        codeJa: "일",
        codeKo: "한",
        codeYue: "광둥",
        bidirectionalBadge: "양방향",
        bidirectionalToggle: "대면 양방향 통역",
        recordOnlyShort: "기록만",
        recordOnlyHint: "기록 전용 모드 (번역 꺼짐)",
        autoSource: "자동",
        autoTarget: "양방향",
        directionMenu: "번역 방향 선택",
        directionZhToEn: "중국어 → 영어",
        directionEnToZh: "영어 → 중국어",
        directionAuto: "자동 감지",
        swapLanguages: "언어 전환",
        needsSenseVoice: "SenseVoice 모델이 필요합니다",
        needsMoonshine: "Moonshine 영어 모델이 필요합니다",
        badgeZhToEn: "중 → 영",
        badgeEnToZh: "영 → 중",
        statusListening: { "듣는 중 · \($0) → \($1)" },
        statusListeningBidirectional: { "양방향 통역 · \($0) ↔ \($1)" },
        statusListeningRecordOnly: { "기록 중 · \($0)" },
        statusListeningAuto: "듣는 중 · 자동",
        statusPendingTranslations: { "대기 \($0)문장" },
        statusReady: "준비 완료 · 마이크를 눌러 시작",
        statusPaused: "일시정지 · 마이크를 눌러 재개",
        statusInterrupted: "통화 등으로 중단되었습니다. 종료 후 자동 재개됩니다.",
        statusNoInput: "마이크에서 소리가 감지되지 않습니다",
        statusLoading: "모델 불러오는 중…",
        statusNeedsModel: "음성 모델을 먼저 추가하세요",
        micStart: "듣기 시작",
        micStop: "일시정지",
        captionSizeLabel: { "자막 크기: \($0)" },
        sizeSmall: "소",
        sizeMedium: "중",
        sizeLarge: "대",
        transcript: "기록",
        copyAll: "전체 복사",
        share: "공유",
        selectCaptions: "문장 선택…",
        exportOptions: "복사 및 내보내기…",
        exportDialogTitle: "복사 및 내보내기",
        exportScopeHeader: "대상 범위",
        exportAllCount: { "전체 (\($0)문장)" },
        exportSelectedCount: { "선택 항목 (\($0)문장)" },
        exportContentHeader: "출력 내용",
        exportBilingual: "이중 언어 (원문+번역)",
        exportSourceOnly: "원문만",
        exportTranslationOnly: "번역만",
        exportIncludeTimestamps: "타임스탬프 포함 ([HH:mm:ss])",
        selectedProgress: { "\($0) / \($1) 선택됨" },
        selectAll: "전체 선택",
        deselectAll: "선택 해제",
        copyAction: "복사",
        exportShareAction: "파일 내보내기",
        clearCaptions: "자막 지우기",
        clearConfirmTitle: "모든 자막을 지울까요?",
        clearConfirmMessage: "이 작업은 되돌릴 수 없습니다.",
        cancel: "취소",
        copiedTranscript: "기록을 복사했습니다",
        copiedSentence: "문장을 복사했습니다",
        jumpToLatest: "최신으로",
        translating: "번역 중…",
        retranslate: "다시 번역",
        translateSentence: "이 문장 번역",
        noTranslationOutput: "미번역",
        copySentence: "복사",
        noTranslationModel: "번역하려면 모델을 다운로드하세요",
        translationFailed: { "번역 실패: \($0)" },
        emptyTitle: "마이크를 눌러 실시간 자막 시작",
        emptyListeningTitle: "듣고 있습니다. 말씀해 주세요.",
        emptyLine1: "원문이 먼저 표시되고 곧이어 번역됩니다.",
        emptyLine2: "모든 처리는 기기 내에서 오프라인으로 실행됩니다.",
        draftBadge: "인식 중",
        loadingSpeechModel: "음성 모델 불러오는 중",
        loadingTranslationModel: "번역 모델 불러오는 중",
        loadingTranslationDetail: "원문이 먼저 표시되며 완료 후 자동 번역됩니다",
        importingModel: "번역 모델 가져오는 중",
        speechModelMissing: "음성 모델 없음",
        speechModelMissingVad: { "'파일' 앱에서 silero_vad.onnx를 '\($0)'에 넣고 다시 스캔하세요." },
        speechModelMissingEngine: { "모델 관리에서 SenseVoice를 다운로드하거나 '\($0)'에 넣으세요." },
        speechModelFailed: "음성 인식 모델을 불러올 수 없습니다",
        translationModelMissing: "번역 모델 없음",
        translationModelMissingDetail: "모델 관리에서 Qwen3 모델을 다운로드하거나 .gguf를 가져오세요.",
        translationModelsTooLarge: { "\($0)개의 .gguf 파일을 찾았지만 기기 메모리 한도(약 \($1))를 초과합니다." },
        translationModelFailed: "번역 모델을 불러올 수 없습니다",
        rescan: "다시 스캔",
        importModel: "가져오기",
        retry: "재시도",
        dismiss: "닫기",
        openSettings: "설정 열기",
        micDenied: { "마이크가 꺼져 있습니다. 설정 › \($0)에서 허용하세요." },
        micNeeded: { "실시간 자막을 위해 마이크 권한이 필요합니다. 설정 › \($0)에서 허용하세요." },
        speechNotReady: "음성 인식이 아직 준비되지 않았습니다.",
        recordOnlyNeedsTarget: "양방향 통역을 켜려면 먼저 번역 대상 언어를 선택하세요.",
        noLlmForRetry: "먼저 로컬 .gguf 번역 모델을 불러오세요.",
        cannotStartListening: { "듣기를 시작할 수 없습니다: \($0)" },
        cannotResumeListening: { "중단 후 재개할 수 없습니다: \($0). 마이크를 다시 누르세요." },
        notEnoughMemory: { "메모리 부족: \($0) 모델은 약 \($1)가 필요하지만 기기 한도는 약 \($2)입니다." },
        importFailed: { "모델을 가져올 수 없습니다: \($0)" },
        importedAndLoaded: { "\($0) 모델을 불러왔습니다" },
        errInvalidModelPath: "모델 경로가 올바르지 않습니다",
        errGgufLoad: "GGUF 모델을 불러올 수 없습니다 (파일 손상 또는 메모리 부족)",
        errLlamaContext: "번역 컨텍스트 초기화 실패",
        errVadInit: "음성 감지 모델 초기화 실패",
        errMoonshineInit: "Moonshine 모델 초기화 실패",
        errSenseVoiceInit: "SenseVoice 모델 초기화 실패",
        errMissingVad: "silero_vad.onnx 파일이 없습니다",
        errMissingMoonshine: "Moonshine 모델 파일이 부족합니다",
        errMissingSenseVoice: "SenseVoice의 model.int8.onnx 및 tokens.txt가 없습니다",
        errMicFormat: "마이크 입력을 읽을 수 없습니다. 다른 앱에서 사용 중인지 확인하세요.",
        errAudioConverter: "16 kHz 오디오 변환기 초기화 실패",
        errTranslatorNotLoaded: "번역 모델이 로드되지 않았습니다",
        errInference: { "번역 실패 (코드 \($0))" },
        settingsTitle: "설정",
        done: "완료",
        sectionLanguage: "언어",
        appLanguage: "앱 언어",
        followSystem: "시스템 설정",
        phoneIsSetTo: { "기기 언어: \($0)" },
        appLanguageFooter: "앱 화면 언어만 변경하며 음성 인식 및 번역 언어에는 영향을 주지 않습니다.",
        chineseScript: "중국어 표기",
        scriptAuto: "자동",
        scriptHans: "간체",
        scriptHant: "번체",
        scriptNow: { "현재: \($0)" },
        scriptAutoHint: "자동은 앱 언어 또는 기기의 중국어 설정을 따릅니다.",
        scriptManualHint: "자막의 중국어 간체/번체 표기만 변경합니다.",
        preview: "미리보기: ",
        sectionPreferences: "환경설정",
        englishRecognition: "영어 인식 엔진",
        accuracyFirst: "정확도 우선",
        speedFirst: "속도 우선",
        accuracyHint: "고정밀 영어 인식 (Moonshine) 사용",
        accuracyHintMissing: "Moonshine이 없어 현재 SenseVoice로 영어를 인식합니다.",
        speedHint: "SenseVoice 사용: 가장 빠른 응답과 낮은 배터리 소모",
        micSensitivityTitle: "마이크 감도",
        sensitivityNormal: "표준",
        sensitivityHigh: "높음",
        sensitivityUltra: "최대",
        sensitivityHint: "작은 목소리나 먼 거리는 높음/최대를 권장합니다.",
        sectionModels: "오프라인 모델",
        memoryInfo: { "이 기기에서 앱에 허용된 메모리는 약 \($0)입니다. 한도를 넘는 모델은 자동 비활성화됩니다." },
        deviceFullMode: { "Metal GPU · 풀 모드 (\($0)GB RAM)" },
        deviceCompactMode: { "Metal GPU · 절약 모드 (\($0)GB RAM)" },
        modelVad: "음성 감지 · Silero VAD",
        modelVadSub: "필수",
        modelSenseVoice: "다국어 인식 · SenseVoice",
        modelSenseVoiceSub: "한·영·일·중·광둥어 지원",
        modelMoonshine: "고정밀 영어 · Moonshine",
        modelMoonshineSub: "선택 · 영어 정확도 우선 모드",
        translationModels: "설치된 번역 모델",
        noTranslationModelFile: "설치된 .gguf 번역 모델이 없습니다.",
        statusReadyBadge: "준비됨",
        statusInUse: "사용 중",
        statusMissing: "미설치",
        statusTooLarge: "용량 초과",
        importGguf: "파일에서 .gguf 가져오기",
        rescanModels: "모델 다시 스캔",
        howToAddModels: "수동으로 모델 추가하기",
        howToAddModelsBody: { "'파일' 앱에서 '\($0)' 폴더를 열고 음성 모델은 asr, 번역 모델은 llm 폴더에 넣은 뒤 '모델 다시 스캔'을 누르세요." },
        versionFooter: { "버전 \($0) · 완전 오프라인 · 데이터 수집 없음" },
        notTranslatedYet: "(미번역)",
        filesPath: { app, folder in "나의 iPhone › \(app)" + (folder.isEmpty ? "" : " › \(folder)") },
        readmeFileName: "모델 설치 안내.txt",
        readmeBody: """
        오프라인 모델 폴더 안내:
        1. asr/silero_vad.onnx
        2. asr/sensevoice/ (model.int8.onnx, tokens.txt)
        3. asr/moonshine/ (preprocess.onnx, encode.int8.onnx, uncached_decode.int8.onnx, cached_decode.int8.onnx, tokens.txt)
        4. llm/ (Qwen3-0.6B-Q4_K_M.gguf / Qwen3-1.7B-Q4_K_M.gguf)
        """,
        audioModeMic: "외부 마이크",
        audioModeInternal: "기기 소리 (PiP)",
        pipHint: "'화면 브로드캐스트 시작'으로 YouTube/동영상 소리를 캡처하고 다른 앱으로 전환하면 화면 속 화면(PiP) 자막이 뜹니다 (DRM 보호 앱은 무음)",
        pipStartBroadcast: "1. 브로드캐스트 시작",
        pipBroadcastConnected: "기기 소리 연결됨 (탭하여 중지)",
        pipOpenWindow: "2. PiP 자막 열기",
        pipCloseWindow: "PiP 자막 닫기",
        pipBilingualBadge: "이중",
        pipTransOnlyBadge: "번역만",
        pipWaitingBroadcast: "앱에서 '브로드캐스트 시작'을 누르고 본 앱을 선택하세요",
        pipWaitingAudio: "연결됨 — 동영상 소리 대기 중…",
        pipListeningLive: "음성 인식 중…",
        pipStatusWaiting: "브로드캐스트 연결 대기 중…",
        pipStatusConnected: "기기 소리 연결됨 (PiP 준비됨)",
        pipFreeLimitBanner: "오늘의 무료 10분을 모두 사용했습니다. Pro 업그레이드로 무제한 사용"
    )
}

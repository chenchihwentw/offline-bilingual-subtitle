package com.bilingual.subtitle.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.bilingual.subtitle.audio.AudioMeterState
import com.bilingual.subtitle.model.MicSensitivity
import com.bilingual.subtitle.model.SourceLanguageOption
import com.bilingual.subtitle.model.SubtitleEntry
import com.bilingual.subtitle.model.SubtitleFontSize
import com.bilingual.subtitle.model.TargetLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val DraftSourceColor = Color(0xFF9AA4B2)
private val FinalSourceColor = Color(0xFFFFFFFF)
private val TranslationZhColor = Color(0xFF7DD3FC)
private val TranslationEnColor = Color(0xFF86EFAC)
private val TranslationJaColor = Color(0xFFF9A8D4)
private val TranslationKoColor = Color(0xFFFCD34D)
private val RecordOnlyBadgeColor = Color(0xFFA7F3D0)
private val CardSurfaceColor = Color(0xFF151A24)
private val CardSelectedSurfaceColor = Color(0xFF1C283B)
private val SubtleDividerColor = Color(0xFF232A38)

private fun targetAccentColor(target: TargetLanguage): Color = when (target) {
    TargetLanguage.ZH_TW, TargetLanguage.ZH_CN -> TranslationZhColor
    TargetLanguage.EN -> TranslationEnColor
    TargetLanguage.JA -> TranslationJaColor
    TargetLanguage.KO -> TranslationKoColor
    TargetLanguage.NONE -> RecordOnlyBadgeColor
}

@Composable
fun BilingualSubtitleScreen(
    viewModel: SubtitleViewModel
) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()

    var showModelDialog by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }
    var autoScrollEnabled by remember { mutableStateOf(true) }

    // 多選模式（供選擇性複製與選擇性匯出）
    var isSelectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }

    // 匯出設定暫存（供系統檔案選擇器回調使用）
    var pendingExportText by remember { mutableStateOf("") }

    // 若清單被清空，自動退出多選模式
    LaunchedEffect(uiState.entries.size) {
        if (uiState.entries.isEmpty()) {
            isSelectionMode = false
            selectedIds = emptySet()
        } else if (selectedIds.isNotEmpty()) {
            val validIds = uiState.entries.map { it.id }.toSet()
            selectedIds = selectedIds.intersect(validIds)
        }
    }

    fun copyToClipboard(text: String, toastMessage: String) {
        if (text.isBlank()) {
            scope.launch { snackbarHostState.showSnackbar("沒有可複製的內容") }
            return
        }
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Bilingual Transcript", text))
        scope.launch { snackbarHostState.showSnackbar(toastMessage) }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.startListening()
        } else {
            scope.launch {
                snackbarHostState.showSnackbar("需要麥克風權限才能進行離線即時字幕辨識")
            }
        }
    }

    val importModelLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importLlmModelFromUri(uri)
        }
    }

    val exportTranscriptLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) {
            val content = pendingExportText
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(content.toByteArray(Charsets.UTF_8))
                            out.flush()
                        } ?: error("無法開啟輸出檔案")
                    }.isSuccess
                }
                snackbarHostState.showSnackbar(
                    if (ok) "已匯出逐字稿 (.txt)" else "匯出逐字稿失敗"
                )
            }
        }
    }

    val totalListItems = uiState.entries.size + if (uiState.currentDraftText.isNotBlank()) 1 else 0
    val bottomAnchorIndex = totalListItems

    val isAtBottom by remember {
        derivedStateOf {
            val layoutInfo = listState.layoutInfo
            val totalCount = layoutInfo.totalItemsCount
            if (totalCount <= 1) {
                true
            } else {
                val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()
                lastVisible != null && lastVisible.index >= totalCount - 2
            }
        }
    }

    LaunchedEffect(listState.isScrollInProgress, isAtBottom) {
        if (listState.isScrollInProgress) {
            autoScrollEnabled = isAtBottom
        } else if (isAtBottom) {
            autoScrollEnabled = true
        }
    }

    val lastEntryTranslatedLen = uiState.entries.lastOrNull()?.translatedText?.length ?: 0
    LaunchedEffect(totalListItems, lastEntryTranslatedLen, uiState.currentDraftText) {
        if (autoScrollEnabled && !isSelectionMode && totalListItems > 0) {
            listState.scrollToItem(index = bottomAnchorIndex, scrollOffset = 0)
        }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            Column {
                if (isSelectionMode) {
                    SelectionActionTopBar(
                        selectedCount = selectedIds.size,
                        totalCount = uiState.entries.size,
                        onClose = {
                            isSelectionMode = false
                            selectedIds = emptySet()
                        },
                        onToggleSelectAll = {
                            selectedIds = if (selectedIds.size == uiState.entries.size) {
                                emptySet()
                            } else {
                                uiState.entries.map { it.id }.toSet()
                            }
                        },
                        onCopySelected = {
                            val ids = selectedIds
                            val text = viewModel.buildFormattedTranscript(
                                selectedIds = ids,
                                contentOption = if (uiState.isRecordOnly) ExportContentOption.SOURCE_ONLY else ExportContentOption.BILINGUAL,
                                includeTimestamps = true
                            )
                            copyToClipboard(text, "已複製已選取的 ${ids.size} 句內容")
                        },
                        onOpenExportSelected = {
                            showExportDialog = true
                        }
                    )
                } else {
                    SubtitleTopBar(
                        uiState = uiState,
                        onCycleFontSize = { viewModel.cycleFontSize() },
                        onOpenModelManager = { showModelDialog = true },
                        onEnterSelectionMode = {
                            isSelectionMode = true
                            selectedIds = uiState.entries.map { it.id }.toSet()
                        },
                        onCopyTranscript = {
                            val text = viewModel.buildFormattedTranscript(
                                selectedIds = null,
                                contentOption = if (uiState.isRecordOnly) ExportContentOption.SOURCE_ONLY else ExportContentOption.BILINGUAL,
                                includeTimestamps = true
                            )
                            copyToClipboard(text, "已複製全部逐字稿（共 ${uiState.entries.size} 句）")
                        },
                        onExportTranscript = {
                            showExportDialog = true
                        },
                        onClearSubtitles = {
                            viewModel.clearSubtitles()
                            autoScrollEnabled = true
                        }
                    )
                }
                LanguageSelectorBar(
                    uiState = uiState,
                    onSelectSource = { viewModel.selectSourceLanguage(it) },
                    onSelectTarget = { viewModel.selectTargetLanguage(it) },
                    onToggleBidirectional = { viewModel.toggleBidirectional() },
                    onToggleRecordOnly = { viewModel.toggleRecordOnly() }
                )
            }
        },
        bottomBar = {
            BottomControlBar(
                uiState = uiState,
                audioMeterFlow = viewModel.audioMeter,
                onCycleSensitivity = { viewModel.cycleMicSensitivity() },
                onToggleListening = {
                    if (uiState.isListening) {
                        viewModel.stopListening()
                    } else {
                        val granted = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                        if (granted) {
                            viewModel.startListening()
                        } else {
                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                EngineStatusBanner(
                    uiState = uiState,
                    onImportModelClick = { importModelLauncher.launch(arrayOf("*/*")) },
                    onRetryInit = { viewModel.initializeEngines() },
                    onDismissError = { viewModel.dismissErrorBanner() }
                )

                if (totalListItems == 0) {
                    EmptySubtitlePlaceholder(
                        uiState = uiState
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentPadding = PaddingValues(
                            start = 12.dp,
                            end = 12.dp,
                            top = 10.dp,
                            bottom = 72.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(
                            items = uiState.entries,
                            key = { it.id }
                        ) { entry ->
                            val isSelected = entry.id in selectedIds
                            FinalizedSubtitleItem(
                                entry = entry,
                                fontSize = uiState.fontSize,
                                llmReady = uiState.llmState is EngineLoadState.Ready,
                                llmLoading = uiState.llmState is EngineLoadState.Loading,
                                showLanguageBadge = uiState.effectiveBidirectional ||
                                    uiState.sourceLanguage == SourceLanguageOption.AUTO ||
                                    entry.isRecordOnly,
                                isSelectionMode = isSelectionMode,
                                isSelected = isSelected,
                                onToggleSelect = {
                                    selectedIds = if (isSelected) {
                                        selectedIds - entry.id
                                    } else {
                                        selectedIds + entry.id
                                    }
                                },
                                onCopyEntry = {
                                    copyToClipboard(viewModel.formatSingleEntry(entry), "已複製該句內容")
                                },
                                onRetryTranslation = { viewModel.retryTranslation(entry.id) }
                            )
                        }

                        if (uiState.currentDraftText.isNotBlank()) {
                            item(key = "live_draft_source") {
                                LiveDraftSubtitleItem(
                                    draftText = uiState.currentDraftText,
                                    fontSize = uiState.fontSize
                                )
                            }
                        }

                        item(key = "bottom_anchor") {
                            Spacer(modifier = Modifier.height(1.dp))
                        }
                    }
                }
            }

            // 手動向上滑動查看歷史記錄時顯示「回到底部」按鈕
            AnimatedVisibility(
                visible = !autoScrollEnabled && totalListItems > 0,
                enter = fadeIn() + slideInVertically { it / 2 },
                exit = fadeOut() + slideOutVertically { it / 2 },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 16.dp)
            ) {
                Surface(
                    onClick = {
                        autoScrollEnabled = true
                        scope.launch {
                            if (totalListItems > 0) {
                                listState.animateScrollToItem(bottomAnchorIndex)
                            }
                        }
                    },
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.primary,
                    tonalElevation = 6.dp,
                    shadowElevation = 6.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.ArrowDownward,
                            contentDescription = "回到底部",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "回到底部",
                            color = MaterialTheme.colorScheme.onPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }

    if (showModelDialog) {
        ModelManagerDialog(
            uiState = uiState,
            onDismiss = { showModelDialog = false },
            onSelectSensitivity = { viewModel.setMicSensitivity(it) },
            onSelectFontSize = { viewModel.setFontSize(it) },
            onSelectLlmModel = { file ->
                showModelDialog = false
                viewModel.loadLlmModel(file)
            },
            onImportNewModel = {
                showModelDialog = false
                importModelLauncher.launch(arrayOf("*/*"))
            }
        )
    }

    if (showExportDialog) {
        ExportOptionsDialog(
            totalCount = uiState.entries.size,
            selectedCount = if (isSelectionMode) selectedIds.size else 0,
            isSelectionMode = isSelectionMode,
            defaultContentOption = if (uiState.isRecordOnly) {
                ExportContentOption.SOURCE_ONLY
            } else {
                ExportContentOption.BILINGUAL
            },
            onDismiss = { showExportDialog = false },
            onEnterSelectionMode = {
                showExportDialog = false
                isSelectionMode = true
                if (selectedIds.isEmpty()) {
                    selectedIds = uiState.entries.map { it.id }.toSet()
                }
            },
            onCopy = { useSelectedOnly, contentOption, includeTimestamps ->
                showExportDialog = false
                val ids = if (useSelectedOnly) selectedIds else null
                val text = viewModel.buildFormattedTranscript(
                    selectedIds = ids,
                    contentOption = contentOption,
                    includeTimestamps = includeTimestamps
                )
                val countLabel = if (useSelectedOnly) "已選 ${selectedIds.size} 句" else "全部 ${uiState.entries.size} 句"
                copyToClipboard(text, "已複製（$countLabel · ${contentOption.label}）")
            },
            onExportFile = { useSelectedOnly, contentOption, includeTimestamps ->
                showExportDialog = false
                val ids = if (useSelectedOnly) selectedIds else null
                val text = viewModel.buildFormattedTranscript(
                    selectedIds = ids,
                    contentOption = contentOption,
                    includeTimestamps = includeTimestamps
                )
                if (text.isBlank()) {
                    scope.launch { snackbarHostState.showSnackbar("沒有可匯出的內容") }
                } else {
                    pendingExportText = text
                    val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                    val prefix = if (contentOption == ExportContentOption.SOURCE_ONLY) "transcript" else "bilingual_subtitle"
                    exportTranscriptLauncher.launch("${prefix}_$timestamp.txt")
                }
            }
        )
    }
}

/**
 * 頂部彈性多語雙選列：
 * [聽：來源語言 ▾]  [→ / ↔ 雙向開關]  [譯：目標語言 ▾]   [純記錄快捷鍵]
 */
@Composable
private fun LanguageSelectorBar(
    uiState: SubtitleUiState,
    onSelectSource: (SourceLanguageOption) -> Unit,
    onSelectTarget: (TargetLanguage) -> Unit,
    onToggleBidirectional: () -> Unit,
    onToggleRecordOnly: () -> Unit
) {
    var sourceMenuExpanded by remember { mutableStateOf(false) }
    var targetMenuExpanded by remember { mutableStateOf(false) }

    Surface(color = Color(0xFF0F131C)) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // 1. 來源語言下拉選擇
                Box(modifier = Modifier.weight(1f)) {
                    Surface(
                        onClick = { sourceMenuExpanded = true },
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFF171E2C),
                        border = BorderStroke(1.dp, Color(0xFF263248)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = uiState.sourceLanguage.shortLabel,
                                color = Color(0xFFE2E8F0),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = Icons.Default.ArrowDropDown,
                                contentDescription = "選擇來源語言",
                                tint = Color(0xFF94A3B8),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    DropdownMenu(
                        expanded = sourceMenuExpanded,
                        onDismissRequest = { sourceMenuExpanded = false },
                        modifier = Modifier.background(Color(0xFF171E2C))
                    ) {
                        SourceLanguageOption.entries.forEach { option ->
                            val available = uiState.isSourceAvailable(option)
                            val selected = uiState.sourceLanguage == option
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(
                                            text = if (available) option.shortLabel else "${option.shortLabel}（缺模型）",
                                            color = when {
                                                selected -> Color(0xFF7DD3FC)
                                                available -> Color.White
                                                else -> Color(0xFF64748B)
                                            },
                                            fontSize = 13.sp,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                        )
                                        Text(
                                            text = option.description,
                                            color = Color(0xFF8C97A8),
                                            fontSize = 10.sp
                                        )
                                    }
                                },
                                onClick = {
                                    sourceMenuExpanded = false
                                    onSelectSource(option)
                                }
                            )
                        }
                    }
                }

                // 2. 單向（→） / 雙向面對面互譯（↔）開關
                val bidiActive = uiState.effectiveBidirectional
                Surface(
                    onClick = onToggleBidirectional,
                    shape = RoundedCornerShape(10.dp),
                    color = when {
                        uiState.isRecordOnly -> Color(0xFF141923)
                        bidiActive -> Color(0xFF0EA5E9).copy(alpha = 0.24f)
                        else -> Color(0xFF171E2C)
                    },
                    border = BorderStroke(
                        1.dp,
                        if (bidiActive) Color(0xFF38BDF8) else Color(0xFF263248)
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (bidiActive) Icons.Default.SwapHoriz else Icons.Default.ArrowForward,
                            contentDescription = if (bidiActive) "雙向互譯開啟" else "單向翻譯",
                            tint = when {
                                uiState.isRecordOnly -> Color(0xFF475569)
                                bidiActive -> Color(0xFF7DD3FC)
                                else -> Color(0xFF94A3B8)
                            },
                            modifier = Modifier.size(16.dp)
                        )
                        if (bidiActive) {
                            Spacer(modifier = Modifier.width(3.dp))
                            Text(
                                text = "雙向",
                                color = Color(0xFF7DD3FC),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                // 3. 目標譯文下拉選擇（含「不翻譯純記錄」）
                Box(modifier = Modifier.weight(1f)) {
                    val accent = targetAccentColor(uiState.targetLanguage)
                    Surface(
                        onClick = { targetMenuExpanded = true },
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFF171E2C),
                        border = BorderStroke(
                            1.dp,
                            if (uiState.isRecordOnly) Color(0xFF34D399).copy(alpha = 0.55f) else Color(0xFF263248)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = uiState.targetLanguage.shortCode,
                                color = accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = Icons.Default.ArrowDropDown,
                                contentDescription = "選擇目標譯文",
                                tint = Color(0xFF94A3B8),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    DropdownMenu(
                        expanded = targetMenuExpanded,
                        onDismissRequest = { targetMenuExpanded = false },
                        modifier = Modifier.background(Color(0xFF171E2C))
                    ) {
                        TargetLanguage.entries.forEach { target ->
                            val selected = uiState.targetLanguage == target
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = target.shortLabel,
                                        color = if (selected) targetAccentColor(target) else Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                    )
                                },
                                onClick = {
                                    targetMenuExpanded = false
                                    onSelectTarget(target)
                                }
                            )
                        }
                    }
                }

                // 4. 一鍵「純記錄（不翻譯）」快捷開關
                Surface(
                    onClick = onToggleRecordOnly,
                    shape = RoundedCornerShape(10.dp),
                    color = if (uiState.isRecordOnly) Color(0xFF059669).copy(alpha = 0.25f) else Color(0xFF171E2C),
                    border = BorderStroke(
                        1.dp,
                        if (uiState.isRecordOnly) Color(0xFF34D399) else Color(0xFF263248)
                    )
                ) {
                    Text(
                        text = if (uiState.isRecordOnly) "純記錄 ✓" else "純記錄",
                        color = if (uiState.isRecordOnly) Color(0xFFA7F3D0) else Color(0xFF94A3B8),
                        fontSize = 11.sp,
                        fontWeight = if (uiState.isRecordOnly) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp)
                    )
                }
            }
            HorizontalDivider(color = SubtleDividerColor)
        }
    }
}

@Composable
private fun SelectionActionTopBar(
    selectedCount: Int,
    totalCount: Int,
    onClose: () -> Unit,
    onToggleSelectAll: () -> Unit,
    onCopySelected: () -> Unit,
    onOpenExportSelected: () -> Unit
) {
    Surface(
        color = Color(0xFF172236),
        tonalElevation = 4.dp
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onClose, modifier = Modifier.size(38.dp)) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "結束選取",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Text(
                    text = "已選 $selectedCount / $totalCount 句",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onToggleSelectAll, modifier = Modifier.size(38.dp)) {
                    Icon(
                        imageVector = Icons.Default.SelectAll,
                        contentDescription = "全選或取消全選",
                        tint = Color(0xFF7DD3FC),
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(
                    onClick = onCopySelected,
                    enabled = selectedCount > 0,
                    modifier = Modifier.size(38.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = "複製已選內容",
                        tint = if (selectedCount > 0) Color.White else Color(0xFF475569),
                        modifier = Modifier.size(19.dp)
                    )
                }
                IconButton(
                    onClick = onOpenExportSelected,
                    enabled = selectedCount > 0,
                    modifier = Modifier.size(38.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.FileDownload,
                        contentDescription = "匯出已選內容",
                        tint = if (selectedCount > 0) Color(0xFF7DD3FC) else Color(0xFF475569),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            HorizontalDivider(color = SubtleDividerColor)
        }
    }
}

@Composable
private fun SubtitleTopBar(
    uiState: SubtitleUiState,
    onCycleFontSize: () -> Unit,
    onOpenModelManager: () -> Unit,
    onEnterSelectionMode: () -> Unit,
    onCopyTranscript: () -> Unit,
    onExportTranscript: () -> Unit,
    onClearSubtitles: () -> Unit
) {
    Surface(
        color = Color(0xFF11151E),
        tonalElevation = 2.dp
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "離線即時雙語字幕",
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                    val subtitleInfo = buildString {
                        if (uiState.isRecordOnly) {
                            append("純記錄模式（不耗翻譯算力）")
                        } else {
                            append(
                                when (val llm = uiState.llmState) {
                                    is EngineLoadState.Ready -> llm.detail
                                    is EngineLoadState.Loading -> "LLM 載入中"
                                    is EngineLoadState.MissingModel -> "尚未匯入 LLM 模型"
                                    is EngineLoadState.Error -> "LLM 錯誤"
                                    EngineLoadState.Idle -> "準備中"
                                }
                            )
                        }
                        if (!uiState.isRecordOnly && uiState.pendingTranslationCount > 1) {
                            append(" · 待譯 ")
                            append(uiState.pendingTranslationCount)
                            append(" 句")
                        }
                        uiState.activeAudioSource?.let { src ->
                            append(" · ")
                            append(src.name)
                        }
                    }
                    Text(
                        text = subtitleInfo,
                        color = Color(0xFF8C97A8),
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // 一鍵切換字幕字號（小 / 中 / 大）
                Surface(
                    onClick = onCycleFontSize,
                    shape = RoundedCornerShape(8.dp),
                    color = Color(0xFF1B2333)
                ) {
                    Text(
                        text = "字${uiState.fontSize.shortLabel}",
                        color = Color(0xFFCBD5E1),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp)
                    )
                }

                IconButton(onClick = onOpenModelManager, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Default.Memory,
                        contentDescription = "模型與收音設定",
                        tint = Color(0xFFCBD5E1),
                        modifier = Modifier.size(19.dp)
                    )
                }
                IconButton(
                    onClick = onEnterSelectionMode,
                    enabled = uiState.hasTranscript,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Checklist,
                        contentDescription = "勾選多句複製／匯出",
                        tint = if (uiState.hasTranscript) Color(0xFFCBD5E1) else Color(0xFF475569),
                        modifier = Modifier.size(19.dp)
                    )
                }
                IconButton(
                    onClick = onCopyTranscript,
                    enabled = uiState.hasTranscript,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = "一鍵複製逐字稿",
                        tint = if (uiState.hasTranscript) Color(0xFFCBD5E1) else Color(0xFF475569),
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = onExportTranscript,
                    enabled = uiState.hasTranscript,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.FileDownload,
                        contentDescription = "選擇匯出逐字稿",
                        tint = if (uiState.hasTranscript) Color(0xFFCBD5E1) else Color(0xFF475569),
                        modifier = Modifier.size(19.dp)
                    )
                }
                IconButton(
                    onClick = onClearSubtitles,
                    enabled = uiState.hasTranscript || uiState.currentDraftText.isNotBlank(),
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "清空字幕",
                        tint = if (uiState.hasTranscript) Color(0xFFCBD5E1) else Color(0xFF475569),
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
            HorizontalDivider(color = SubtleDividerColor)
        }
    }
}

@Composable
private fun EngineStatusBanner(
    uiState: SubtitleUiState,
    onImportModelClick: () -> Unit,
    onRetryInit: () -> Unit,
    onDismissError: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (uiState.asrState is EngineLoadState.Loading) {
            StatusProgressCard(
                title = "第一階段 ASR 準備中",
                message = uiState.asrState.message,
                progress = uiState.asrState.progress
            )
        } else if (uiState.asrState is EngineLoadState.Error) {
            ErrorActionCard(
                message = uiState.asrState.message,
                actionLabel = "重試",
                onAction = onRetryInit
            )
        }

        // 純記錄模式不強制提示缺少 LLM 模型
        if (!uiState.isRecordOnly) {
            when (val llm = uiState.llmState) {
                is EngineLoadState.Loading -> {
                    StatusProgressCard(
                        title = "第二階段 LLM 翻譯引擎準備中",
                        message = llm.message,
                        progress = llm.progress
                    )
                }
                is EngineLoadState.MissingModel -> {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E2433)),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "尚未載入本地翻譯模型 (.gguf)",
                                    color = Color(0xFFFBBF24),
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp
                                )
                                Text(
                                    text = "可點擊匯入模型啟用翻譯，或切至「純記錄」模式直接語音轉文字",
                                    color = Color(0xFFB6C2D2),
                                    fontSize = 11.sp
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(
                                onClick = onImportModelClick,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.FolderOpen,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("匯入", fontSize = 12.sp)
                            }
                        }
                    }
                }
                is EngineLoadState.Error -> {
                    ErrorActionCard(
                        message = llm.message,
                        actionLabel = "匯入模型",
                        onAction = onImportModelClick
                    )
                }
                else -> Unit
            }
        }

        uiState.errorBanner?.let { banner ->
            ErrorActionCard(
                message = banner,
                actionLabel = "關閉",
                onAction = onDismissError
            )
        }
    }
}

@Composable
private fun StatusProgressCard(
    title: String,
    message: String,
    progress: Float?
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        colors = CardDefaults.cardColors(containerColor = CardSurfaceColor),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = title,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = message,
                color = Color(0xFF9AA4B2),
                fontSize = 12.sp
            )
            Spacer(modifier = Modifier.height(8.dp))
            if (progress != null) {
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun ErrorActionCard(
    message: String,
    actionLabel: String,
    onAction: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF2B161B)),
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = message,
                color = Color(0xFFFCA5A5),
                fontSize = 12.sp,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onAction) {
                Text(actionLabel, color = Color(0xFFFECACA))
            }
        }
    }
}

/**
 * 已定稿字幕／純記錄卡片：
 * - 文字區支援 SelectionContainer 長按自由選取複製
 * - 內建單句一鍵複製按鈕與「重新翻譯／補翻」小按鈕
 * - 純記錄模式隱藏譯文區，版面更精簡緊湊
 * - 多選模式下可勾選指定句子做選擇性複製與匯出
 */
@Composable
private fun FinalizedSubtitleItem(
    entry: SubtitleEntry,
    fontSize: SubtitleFontSize,
    llmReady: Boolean,
    llmLoading: Boolean,
    showLanguageBadge: Boolean,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    onToggleSelect: () -> Unit,
    onCopyEntry: () -> Unit,
    onRetryTranslation: () -> Unit
) {
    val translationColor = targetAccentColor(entry.targetLanguage)
    val timeText = remember(entry.timestampMs) {
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(entry.timestampMs))
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (isSelectionMode) {
                    Modifier.clickable { onToggleSelect() }
                } else {
                    Modifier
                }
            ),
        colors = CardDefaults.cardColors(
            containerColor = if (isSelectionMode && isSelected) CardSelectedSurfaceColor else CardSurfaceColor
        ),
        border = if (isSelectionMode && isSelected) {
            BorderStroke(1.dp, Color(0xFF38BDF8))
        } else {
            null
        },
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 11.dp, vertical = 9.dp),
            verticalAlignment = Alignment.Top
        ) {
            if (isSelectionMode) {
                Checkbox(
                    checked = isSelected,
                    onCheckedChange = { onToggleSelect() },
                    colors = CheckboxDefaults.colors(
                        checkedColor = Color(0xFF38BDF8),
                        uncheckedColor = Color(0xFF64748B)
                    ),
                    modifier = Modifier
                        .size(28.dp)
                        .padding(end = 6.dp)
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                // 頂部小標列：語種標籤＋時間戳＋單句快捷操作（複製／純記錄補翻）
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (showLanguageBadge) {
                        Surface(
                            shape = RoundedCornerShape(5.dp),
                            color = translationColor.copy(alpha = 0.14f)
                        ) {
                            Text(
                                text = entry.directionBadge,
                                color = translationColor,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    Text(
                        text = timeText,
                        color = Color(0xFF5B677B),
                        fontSize = 10.sp,
                        modifier = Modifier.weight(1f)
                    )

                    if (!isSelectionMode) {
                        // 純記錄卡片若已載入 LLM，可隨時按一下補翻單句
                        if (entry.isRecordOnly && llmReady && !entry.isTranslating) {
                            IconButton(
                                onClick = onRetryTranslation,
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Translate,
                                    contentDescription = "翻譯此句",
                                    tint = Color(0xFF64748B),
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                        IconButton(
                            onClick = onCopyEntry,
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = "複製此句",
                                tint = Color(0xFF64748B),
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(3.dp))

                // 上排：原文定稿（支援長按選取自由複製）
                val sourceBlock: @Composable () -> Unit = {
                    Text(
                        text = entry.sourceText,
                        color = FinalSourceColor,
                        fontSize = fontSize.sourceSp.sp,
                        lineHeight = fontSize.sourceLineHeightSp.sp,
                        fontStyle = FontStyle.Normal,
                        fontWeight = FontWeight.Normal
                    )
                }

                if (isSelectionMode) {
                    sourceBlock()
                } else {
                    SelectionContainer {
                        sourceBlock()
                    }
                }

                // 純記錄且無翻譯時，不顯示下排譯文區塊，版面保持乾淨精簡
                if (!entry.isRecordOnly || entry.translatedText.isNotEmpty() || entry.isTranslating) {
                    Spacer(modifier = Modifier.height(6.dp))
                    HorizontalDivider(color = SubtleDividerColor)
                    Spacer(modifier = Modifier.height(6.dp))

                    when {
                        entry.translatedText.isNotEmpty() -> {
                            val displayText = if (entry.isTranslating) {
                                "${entry.translatedText} ▍"
                            } else {
                                entry.translatedText
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Bottom
                            ) {
                                val transBlock: @Composable () -> Unit = {
                                    Text(
                                        text = displayText,
                                        color = translationColor,
                                        fontSize = fontSize.translationSp.sp,
                                        lineHeight = fontSize.translationLineHeightSp.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                                Box(modifier = Modifier.weight(1f)) {
                                    if (isSelectionMode) {
                                        transBlock()
                                    } else {
                                        SelectionContainer {
                                            transBlock()
                                        }
                                    }
                                }
                                if (!isSelectionMode && !entry.isTranslating && llmReady) {
                                    IconButton(
                                        onClick = onRetryTranslation,
                                        modifier = Modifier.size(26.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Refresh,
                                            contentDescription = "重新翻譯",
                                            tint = Color(0xFF64748B),
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }
                            }
                        }
                        entry.isTranslating -> {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(13.dp),
                                    strokeWidth = 2.dp,
                                    color = translationColor
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = if (llmLoading && !llmReady) "等待翻譯模型載入…" else "口譯翻譯中…",
                                    color = Color(0xFF7D93AC),
                                    fontSize = (fontSize.sourceSp - 1f).coerceAtLeast(12f).sp,
                                    fontStyle = FontStyle.Italic
                                )
                            }
                        }
                        llmReady -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = if (entry.translationFailed) "未能取得翻譯" else "尚未翻譯",
                                    color = Color(0xFF94A3B8),
                                    fontSize = 12.sp,
                                    fontStyle = FontStyle.Italic
                                )
                                if (!isSelectionMode) {
                                    Surface(
                                        onClick = onRetryTranslation,
                                        shape = RoundedCornerShape(14.dp),
                                        color = translationColor.copy(alpha = 0.16f)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Refresh,
                                                contentDescription = "重新翻譯",
                                                tint = translationColor,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                text = "重新翻譯",
                                                color = translationColor,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        else -> {
                            Text(
                                text = if (llmLoading) "翻譯模型載入中，完成後將自動翻譯…" else "（請匯入本地 GGUF 模型以啟用翻譯）",
                                color = Color(0xFF64748B),
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 講話中的即時原文草稿（淺灰色斜體，每 0.2 秒刷新，未定稿前不觸發翻譯）
 */
@Composable
private fun LiveDraftSubtitleItem(
    draftText: String,
    fontSize: SubtitleFontSize
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF121620)),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF38BDF8))
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "即時語音草稿",
                    color = Color(0xFF7B8798),
                    fontSize = 11.sp
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = draftText,
                color = DraftSourceColor,
                fontSize = fontSize.sourceSp.sp,
                lineHeight = fontSize.sourceLineHeightSp.sp,
                fontStyle = FontStyle.Italic
            )
        }
    }
}

@Composable
private fun EmptySubtitlePlaceholder(
    uiState: SubtitleUiState
) {
    val asrReady = uiState.asrState is EngineLoadState.Ready
    val llmReady = uiState.llmState is EngineLoadState.Ready
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(28.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = when {
                    uiState.isListening -> "正在聆聽（${uiState.modeSummary}）…"
                    asrReady && uiState.isRecordOnly -> "純記錄模式已就緒"
                    asrReady && llmReady -> "離線多語引擎已就緒"
                    asrReady -> "ASR 已就緒（可先用純記錄或載入翻譯模型）"
                    else -> "正在初始化本地模型…"
                },
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = uiState.modeSummary,
                color = targetAccentColor(uiState.targetLanguage),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = if (uiState.isRecordOnly) {
                    "支援中／英／日／韓／粵離線語音轉文字，長按文字可自由選取複製，也可勾選指定句子匯出。"
                } else {
                    "支援中／英／日／韓／粵自由搭配與面對面雙向互譯；所有字幕皆可長按複製或勾選導出。"
                },
                color = Color(0xFF8C97A8),
                fontSize = 13.sp,
                lineHeight = 20.sp
            )
        }
    }
}

@Composable
private fun BottomControlBar(
    uiState: SubtitleUiState,
    audioMeterFlow: StateFlow<AudioMeterState>,
    onCycleSensitivity: () -> Unit,
    onToggleListening: () -> Unit
) {
    Surface(
        color = Color(0xFF11151E),
        tonalElevation = 4.dp
    ) {
        Column {
            HorizontalDivider(color = SubtleDividerColor)

            if (uiState.isListening) {
                val audioMeter by audioMeterFlow.collectAsState()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 18.dp, end = 18.dp, top = 10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val dotColor = when {
                                audioMeter.isDeadSilent -> Color(0xFFF59E0B)
                                uiState.isSpeechDetected -> Color(0xFF4ADE80)
                                else -> Color(0xFF38BDF8)
                            }
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(dotColor)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = when {
                                    audioMeter.isDeadSilent -> "麥克風無輸入訊號（全靜音）"
                                    uiState.isSpeechDetected -> "偵測到人聲，辨識中…"
                                    else -> "收音中（等待說話）"
                                },
                                color = when {
                                    audioMeter.isDeadSilent -> Color(0xFFFBBF24)
                                    uiState.isSpeechDetected -> Color(0xFF86EFAC)
                                    else -> Color(0xFF9AA4B2)
                                },
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                onClick = onCycleSensitivity,
                                shape = RoundedCornerShape(6.dp),
                                color = Color(0xFF1B2333)
                            ) {
                                Text(
                                    text = "靈敏：${uiState.micSensitivity.shortLabel}",
                                    color = Color(0xFF7DD3FC),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                            Text(
                                text = "${uiState.activeAudioSource?.label ?: ""} ${audioMeter.db.toInt()} dB",
                                color = Color(0xFF7B8798),
                                fontSize = 11.sp
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { audioMeter.level.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = if (uiState.isSpeechDetected) Color(0xFF4ADE80) else Color(0xFF38BDF8),
                        trackColor = Color(0xFF1F2736)
                    )

                    if (audioMeter.isDeadSilent) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "提示：若在 Android 模擬器測試，請點擊右側「...」→ Microphone → 開啟「Virtual microphone uses host audio input」。",
                            color = Color(0xFFFCD34D),
                            fontSize = 11.sp,
                            lineHeight = 16.sp
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Button(
                    onClick = onToggleListening,
                    enabled = uiState.canStartListening || uiState.isListening,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    shape = RoundedCornerShape(26.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = when {
                            uiState.isListening -> Color(0xFFDC2626)
                            uiState.isRecordOnly -> Color(0xFF059669)
                            else -> MaterialTheme.colorScheme.primary
                        },
                        contentColor = Color.White
                    )
                ) {
                    Icon(
                        imageVector = if (uiState.isListening) Icons.Default.Stop else Icons.Default.Mic,
                        contentDescription = null,
                        modifier = Modifier.size(21.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = when {
                            uiState.isListening -> "停止收音"
                            uiState.isRecordOnly -> "開始語音純記錄"
                            else -> "開始即時字幕"
                        },
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

/**
 * 選擇匯出／複製設定對話框（支援全部或已選、雙語／僅原文／僅譯文、是否含時間戳）
 */
@Composable
private fun ExportOptionsDialog(
    totalCount: Int,
    selectedCount: Int,
    isSelectionMode: Boolean,
    defaultContentOption: ExportContentOption,
    onDismiss: () -> Unit,
    onEnterSelectionMode: () -> Unit,
    onCopy: (useSelectedOnly: Boolean, contentOption: ExportContentOption, includeTimestamps: Boolean) -> Unit,
    onExportFile: (useSelectedOnly: Boolean, contentOption: ExportContentOption, includeTimestamps: Boolean) -> Unit
) {
    var useSelectedOnly by remember { mutableStateOf(isSelectionMode && selectedCount > 0) }
    var contentOption by remember { mutableStateOf(defaultContentOption) }
    var includeTimestamps by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF171C26),
        titleContentColor = Color.White,
        textContentColor = Color(0xFFD0D7E2),
        title = { Text("選擇複製與匯出") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "匯出範圍：",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = !useSelectedOnly,
                        onClick = { useSelectedOnly = false },
                        label = { Text("全部 ($totalCount 句)", fontSize = 12.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                            selectedLabelColor = Color(0xFF7DD3FC),
                            containerColor = Color(0xFF1F2736),
                            labelColor = Color(0xFFB6C2D2)
                        )
                    )
                    if (isSelectionMode && selectedCount > 0) {
                        FilterChip(
                            selected = useSelectedOnly,
                            onClick = { useSelectedOnly = true },
                            label = { Text("僅已勾選 ($selectedCount 句)", fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                                selectedLabelColor = Color(0xFF7DD3FC),
                                containerColor = Color(0xFF1F2736),
                                labelColor = Color(0xFFB6C2D2)
                            )
                        )
                    } else {
                        OutlinedButton(
                            onClick = onEnterSelectionMode,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Text("手動勾選句子…", fontSize = 11.sp)
                        }
                    }
                }

                HorizontalDivider(color = SubtleDividerColor)

                Text(
                    text = "匯出內容：",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    ExportContentOption.entries.forEach { opt ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { contentOption = opt }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = contentOption == opt,
                                onClick = { contentOption = opt }
                            )
                            Text(
                                text = opt.label,
                                color = Color.White,
                                fontSize = 13.sp
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { includeTimestamps = !includeTimestamps },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = includeTimestamps,
                        onCheckedChange = { includeTimestamps = it }
                    )
                    Text(
                        text = "包含時間戳記（[HH:mm:ss]）",
                        color = Color(0xFFCBD5E1),
                        fontSize = 12.sp
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    onClick = { onCopy(useSelectedOnly, contentOption, includeTimestamps) },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("複製", fontSize = 13.sp)
                }
                Button(
                    onClick = { onExportFile(useSelectedOnly, contentOption, includeTimestamps) },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.FileDownload,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("匯出 .txt", fontSize = 13.sp)
                }
            }
        }
    )
}

@Composable
private fun ModelManagerDialog(
    uiState: SubtitleUiState,
    onDismiss: () -> Unit,
    onSelectSensitivity: (MicSensitivity) -> Unit,
    onSelectFontSize: (SubtitleFontSize) -> Unit,
    onSelectLlmModel: (File) -> Unit,
    onImportNewModel: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF171C26),
        titleContentColor = Color.White,
        textContentColor = Color(0xFFD0D7E2),
        title = { Text("模型與收音設定 (100% 離線)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "收音靈敏度（聲音小時請選高／超高靈敏）：",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    MicSensitivity.entries.forEach { level ->
                        val selected = uiState.micSensitivity == level
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectSensitivity(level) },
                            label = { Text(level.shortLabel, fontSize = 11.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                                selectedLabelColor = Color(0xFF7DD3FC),
                                containerColor = Color(0xFF1F2736),
                                labelColor = Color(0xFFB6C2D2)
                            )
                        )
                    }
                }

                Text(
                    text = "字幕字號：",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SubtitleFontSize.entries.forEach { size ->
                        val selected = uiState.fontSize == size
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectFontSize(size) },
                            label = { Text(size.shortLabel, fontSize = 11.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                                selectedLabelColor = Color(0xFF7DD3FC),
                                containerColor = Color(0xFF1F2736),
                                labelColor = Color(0xFFB6C2D2)
                            )
                        )
                    }
                }

                HorizontalDivider(color = SubtleDividerColor)
                Text(
                    text = "目前組合：${uiState.modeSummary}",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF7DD3FC)
                )
                Text(
                    text = "• Moonshine-Medium-EN（英文專業）：${if (uiState.hasMoonshineModel) "已就緒" else "未放置"}",
                    fontSize = 12.sp
                )
                Text(
                    text = "• SenseVoice-Small（中／英／日／韓／粵）：${if (uiState.hasSenseVoiceModel) "已就緒" else "未放置"}",
                    fontSize = 12.sp
                )
                HorizontalDivider(color = SubtleDividerColor)
                Text(
                    text = "第二階段 LLM (files/llm/*.gguf)：",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )

                if (uiState.availableLlmModels.isEmpty()) {
                    Text(
                        text = "目前尚無本地 .gguf 檔案。點擊下方按鈕從手機檔案匯入 Qwen3-1.7B-Instruct-Q4_K_M.gguf 或 Qwen2.5-3B-Q4_K_M.gguf。",
                        fontSize = 12.sp,
                        color = Color(0xFF9AA4B2)
                    )
                } else {
                    uiState.availableLlmModels.forEach { file ->
                        val selected = file.name == uiState.activeLlmModelName
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onSelectLlmModel(file) }
                                .padding(vertical = 6.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = { onSelectLlmModel(file) }
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = file.name,
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val sizeMb = file.length() / (1024 * 1024)
                                Text(
                                    text = "${sizeMb} MB",
                                    color = Color(0xFF8C97A8),
                                    fontSize = 11.sp
                                )
                            }
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = "已載入",
                                    tint = Color(0xFF4ADE80),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))
                OutlinedButton(
                    onClick = onImportNewModel,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Default.FolderOpen,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("從手機匯入 .gguf 模型")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("關閉")
            }
        }
    )
}

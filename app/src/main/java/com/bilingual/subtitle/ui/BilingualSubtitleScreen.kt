package com.bilingual.subtitle.ui

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Subtitles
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.bilingual.subtitle.R
import com.bilingual.subtitle.audio.AudioInputMode
import com.bilingual.subtitle.audio.AudioMeterState
import com.bilingual.subtitle.billing.ProGate
import com.bilingual.subtitle.model.MicSensitivity
import com.bilingual.subtitle.model.SourceLanguageOption
import com.bilingual.subtitle.model.SubtitleEntry
import com.bilingual.subtitle.model.SubtitleFontSize
import com.bilingual.subtitle.model.TargetLanguage
import com.bilingual.subtitle.overlay.MediaProjectionOverlayService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
    val billingState by viewModel.billingState.collectAsState()
    val modelManagerState by viewModel.modelManagerState.collectAsState()
    val isSpeaking by viewModel.isSpeaking.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()

    var showModelDialog by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }
    var showPaywallDialog by remember { mutableStateOf(false) }
    var paywallTriggerHint by remember { mutableStateOf<String?>(null) }
    var showLicensesDialog by remember { mutableStateOf(false) }
    var fullScreenEntryId by remember { mutableStateOf<Long?>(null) }
    var editingEntryId by remember { mutableStateOf<Long?>(null) }
    var autoScrollEnabled by remember { mutableStateOf(true) }

    // 多選模式（供選擇性複製與選擇性匯出）
    var isSelectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }

    // 匯出設定暫存（供系統檔案選擇器回調使用）
    var pendingExportText by remember { mutableStateOf("") }
    var pendingExportFormat by remember { mutableStateOf(ExportFileFormat.TXT) }

    LaunchedEffect(showModelDialog) {
        if (showModelDialog) {
            viewModel.refreshRemoteModelCatalog()
        }
    }

    fun openPaywall(hint: String? = null) {
        viewModel.clearBillingStatusMessage()
        paywallTriggerHint = hint
        showPaywallDialog = true
    }

    // 若清單被清空，自動退出多選模式；開始收音時關閉編輯視窗
    LaunchedEffect(uiState.isListening) {
        if (uiState.isListening) {
            editingEntryId = null
        }
    }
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
            scope.launch { snackbarHostState.showSnackbar(context.getString(R.string.main_snack_no_copy)) }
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
                snackbarHostState.showSnackbar(context.getString(R.string.main_snack_mic_permission))
            }
        }
    }

    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            MediaProjectionOverlayService.start(context, result.resultCode, data)
            // 啟動懸浮字幕後自動退回背景，讓畫面上僅保留浮動雙語字幕條
            (context as? Activity)?.moveTaskToBack(true)
        } else {
            scope.launch {
                snackbarHostState.showSnackbar(context.getString(R.string.overlay_snack_capture_canceled))
            }
        }
    }

    fun launchMediaProjectionPrompt() {
        val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (mgr == null) {
            scope.launch {
                snackbarHostState.showSnackbar(context.getString(R.string.overlay_error_start_failed))
            }
            return
        }
        mediaProjectionLauncher.launch(mgr.createScreenCaptureIntent())
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        // 不論是否允許通知，仍繼續啟動內錄懸浮字幕
        launchMediaProjectionPrompt()
    }

    val overlayPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { _ ->
        if (Settings.canDrawOverlays(context)) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                launchMediaProjectionPrompt()
            }
        } else {
            scope.launch {
                snackbarHostState.showSnackbar(context.getString(R.string.overlay_snack_need_permission))
            }
        }
    }

    fun startCurrentAudioMode() {
        if (!viewModel.hasDailyFreeQuotaRemaining()) {
            openPaywall(context.getString(R.string.paywall_trigger_limit))
            return
        }
        if (uiState.audioInputMode == AudioInputMode.INTERNAL_AUDIO) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                scope.launch {
                    snackbarHostState.showSnackbar(context.getString(R.string.overlay_snack_need_android10))
                }
                return
            }
            if (!Settings.canDrawOverlays(context)) {
                scope.launch {
                    snackbarHostState.showSnackbar(context.getString(R.string.overlay_snack_grant_overlay))
                }
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:${context.packageName}")
                )
                overlayPermissionLauncher.launch(intent)
                return
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
            launchMediaProjectionPrompt()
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

    val importModelLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importLlmModelFromUri(uri)
        }
    }

    fun writePendingExportToUri(uri: android.net.Uri?, format: ExportFileFormat) {
        if (uri == null) return
        val content = pendingExportText
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(content.toByteArray(Charsets.UTF_8))
                        out.flush()
                    } ?: error("Cannot open output stream")
                }.isSuccess
            }
            snackbarHostState.showSnackbar(
                if (ok) context.getString(R.string.main_snack_exported, format.extension)
                else context.getString(R.string.main_snack_export_failed)
            )
        }
    }

    val exportTxtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri -> writePendingExportToUri(uri, ExportFileFormat.TXT) }

    val exportSrtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/x-subrip")
    ) { uri -> writePendingExportToUri(uri, ExportFileFormat.SRT) }

    val showLiveDraftCard = uiState.currentDraftText.isNotBlank() ||
        (uiState.isListening && uiState.isSpeechDetected)
    val totalListItems = uiState.entries.size + if (showLiveDraftCard) 1 else 0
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
                            copyToClipboard(text, context.getString(R.string.main_snack_copied_selected, ids.size))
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
                            copyToClipboard(text, context.getString(R.string.main_snack_copied_all, uiState.entries.size))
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
                onSelectAudioInputMode = { viewModel.setAudioInputMode(it) },
                onCycleSensitivity = { viewModel.cycleMicSensitivity() },
                onToggleListening = {
                    if (uiState.isListening) {
                        viewModel.stopListening()
                    } else {
                        startCurrentAudioMode()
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
                    onOpenModelManager = { showModelDialog = true },
                    onRestartListening = { startCurrentAudioMode() },
                    onOpenPaywall = { hint -> openPaywall(hint) },
                    onDismissFreeLimit = { viewModel.dismissFreeLimitNotice() },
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
                                canEditSource = !uiState.isListening && !isSelectionMode,
                                isSelectionMode = isSelectionMode,
                                isSelected = isSelected,
                                onToggleSelect = {
                                    selectedIds = if (isSelected) {
                                        selectedIds - entry.id
                                    } else {
                                        selectedIds + entry.id
                                    }
                                },
                                onEditSource = {
                                    editingEntryId = entry.id
                                },
                                onOpenFullScreen = {
                                    fullScreenEntryId = entry.id
                                },
                                onCopyEntry = {
                                    copyToClipboard(
                                        viewModel.formatSingleEntry(entry),
                                        context.getString(R.string.main_snack_copied_single)
                                    )
                                },
                                onRetryTranslation = { viewModel.retryTranslation(entry.id) }
                            )
                        }

                        if (showLiveDraftCard) {
                            item(key = "live_draft_source") {
                                LiveDraftSubtitleItem(
                                    draftText = uiState.currentDraftText.ifBlank {
                                        stringResource(R.string.main_draft_recognizing)
                                    },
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
                            contentDescription = stringResource(R.string.main_jump_to_latest),
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.main_jump_to_latest),
                            color = MaterialTheme.colorScheme.onPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }

    if (showModelDialog) {
        SettingsAndModelManagerDialog(
            uiState = uiState,
            isPro = billingState.isPro,
            displayPrice = billingState.displayPrice,
            modelManagerState = modelManagerState,
            onDismiss = { showModelDialog = false },
            onOpenPaywall = { hint -> openPaywall(hint) },
            onOpenLicenses = { showLicensesDialog = true },
            onSelectSensitivity = { viewModel.setMicSensitivity(it) },
            onSelectFontSize = { viewModel.setFontSize(it) },
            onRefreshCatalog = { viewModel.refreshRemoteModelCatalog() },
            onStartOrResumeDownload = { desc -> viewModel.startOrResumeModelDownload(desc) },
            onPauseDownload = { id -> viewModel.pauseModelDownload(id) },
            onDeleteDownloadedModel = { desc -> viewModel.deleteDownloadedModel(desc) },
            onSelectLlmModel = { file ->
                showModelDialog = false
                viewModel.loadLlmModel(file)
            },
            onImportNewModel = {
                showModelDialog = false
                importModelLauncher.launch(arrayOf("*/*"))
            },
            onRescanLocalModels = {
                viewModel.rescanAllModels()
                scope.launch { snackbarHostState.showSnackbar(context.getString(R.string.main_snack_rescanned)) }
            }
        )
    }

    if (showPaywallDialog) {
        PaywallDialog(
            billingState = billingState,
            triggerHint = paywallTriggerHint,
            onPurchaseClick = {
                val activity = context as? Activity
                if (activity != null) {
                    viewModel.launchProPurchase(activity)
                }
            },
            onRestoreClick = { viewModel.restoreProPurchases() },
            onDebugTogglePro = { enabled -> viewModel.setDebugProOverride(enabled) },
            onDebugResetDailyQuota = { viewModel.resetDebugDailyQuota() },
            onDismiss = { showPaywallDialog = false }
        )
    }

    if (showLicensesDialog) {
        LicensesDialog(
            onDismiss = { showLicensesDialog = false }
        )
    }

    fullScreenEntryId?.let { targetId ->
        val activeEntry = uiState.entries.firstOrNull { it.id == targetId }
        if (activeEntry != null) {
            FullScreenTranslationDialog(
                entry = activeEntry,
                isSpeaking = isSpeaking,
                onSpeak = { viewModel.speakEntry(activeEntry) },
                onStopSpeaking = { viewModel.stopSpeaking() },
                onOpenModelManager = {
                    fullScreenEntryId = null
                    showModelDialog = true
                },
                onDismiss = { fullScreenEntryId = null }
            )
        } else {
            fullScreenEntryId = null
        }
    }

    editingEntryId?.let { targetId ->
        val editEntry = uiState.entries.firstOrNull { it.id == targetId }
        if (editEntry != null && !uiState.isListening) {
            val llmReady = uiState.llmState is EngineLoadState.Ready
            EditSubtitleSourceDialog(
                entry = editEntry,
                canRetranslate = llmReady && !editEntry.isRecordOnly,
                onDismiss = { editingEntryId = null },
                onSave = { newText, retranslate ->
                    editingEntryId = null
                    val updated = viewModel.updateEntrySourceText(
                        entryId = editEntry.id,
                        newSourceText = newText,
                        retranslate = retranslate
                    )
                    if (updated) {
                        scope.launch {
                            snackbarHostState.showSnackbar(
                                context.getString(
                                    if (retranslate && llmReady && !editEntry.isRecordOnly) {
                                        R.string.main_snack_edited_retranslating
                                    } else {
                                        R.string.main_snack_edited_saved
                                    }
                                )
                            )
                        }
                    }
                }
            )
        } else {
            editingEntryId = null
        }
    }

    if (showExportDialog) {
        ExportOptionsDialog(
            totalCount = uiState.entries.size,
            selectedCount = if (isSelectionMode) selectedIds.size else 0,
            isSelectionMode = isSelectionMode,
            isPro = ProGate.canExportSubtitleFile(billingState.isPro),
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
                val toastMsg = if (useSelectedOnly) {
                    context.getString(R.string.main_snack_copied_selected, selectedIds.size)
                } else {
                    context.getString(R.string.main_snack_copied_all, uiState.entries.size)
                }
                copyToClipboard(text, toastMsg)
            },
            onExportFile = { useSelectedOnly, contentOption, includeTimestamps, format ->
                if (!ProGate.canExportSubtitleFile(billingState.isPro)) {
                    showExportDialog = false
                    openPaywall(context.getString(R.string.paywall_trigger_export))
                } else {
                    showExportDialog = false
                    val ids = if (useSelectedOnly) selectedIds else null
                    val text = when (format) {
                        ExportFileFormat.TXT -> viewModel.buildFormattedTranscript(
                            selectedIds = ids,
                            contentOption = contentOption,
                            includeTimestamps = includeTimestamps
                        )
                        ExportFileFormat.SRT -> viewModel.buildSrtTranscript(
                            selectedIds = ids,
                            contentOption = contentOption
                        )
                    }
                    if (text.isBlank()) {
                        scope.launch { snackbarHostState.showSnackbar(context.getString(R.string.main_snack_no_export)) }
                    } else {
                        pendingExportText = text
                        pendingExportFormat = format
                        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                        val prefix = if (contentOption == ExportContentOption.SOURCE_ONLY) "transcript" else "bilingual_subtitle"
                        val fileName = "${prefix}_$timestamp.${format.extension}"
                        when (format) {
                            ExportFileFormat.TXT -> exportTxtLauncher.launch(fileName)
                            ExportFileFormat.SRT -> exportSrtLauncher.launch(fileName)
                        }
                    }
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
                                text = uiState.sourceLanguage.localizedShortLabel(),
                                color = Color(0xFFE2E8F0),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = Icons.Default.ArrowDropDown,
                                contentDescription = stringResource(R.string.lang_picker_source_cd),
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
                            val optionLabel = option.localizedShortLabel()
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(
                                            text = if (available) optionLabel
                                            else stringResource(R.string.main_missing_model_suffix, optionLabel),
                                            color = when {
                                                selected -> Color(0xFF7DD3FC)
                                                available -> Color.White
                                                else -> Color(0xFF64748B)
                                            },
                                            fontSize = 13.sp,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                        )
                                        Text(
                                            text = option.localizedDescription(),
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
                            imageVector = if (bidiActive) Icons.Default.SwapHoriz else Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = stringResource(R.string.main_bidirectional_badge),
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
                                text = stringResource(R.string.main_bidirectional_badge),
                                color = Color(0xFF7DD3FC),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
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
                                text = uiState.targetLanguage.localizedShortCode(),
                                color = accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = Icons.Default.ArrowDropDown,
                                contentDescription = stringResource(R.string.lang_picker_target_cd),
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
                                        text = target.localizedShortLabel(),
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
                        text = stringResource(
                            if (uiState.isRecordOnly) R.string.main_record_only_active else R.string.main_record_only
                        ),
                        color = if (uiState.isRecordOnly) Color(0xFFA7F3D0) else Color(0xFF94A3B8),
                        fontSize = 11.sp,
                        fontWeight = if (uiState.isRecordOnly) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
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
                    text = stringResource(R.string.main_selected_count, selectedCount, totalCount),
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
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
                        text = stringResource(R.string.main_title),
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val recordOnlyStatus = stringResource(R.string.main_record_only_status)
                    val llmLoadingStatus = stringResource(R.string.main_llm_loading)
                    val llmMissingStatus = stringResource(R.string.main_llm_missing)
                    val llmErrorStatus = stringResource(R.string.main_llm_error)
                    val preparingStatus = stringResource(R.string.main_preparing)
                    val pendingStatus = if (!uiState.isRecordOnly && uiState.pendingTranslationCount > 1) {
                        stringResource(R.string.main_pending_translations, uiState.pendingTranslationCount)
                    } else null
                    val subtitleInfo = buildString {
                        if (uiState.isRecordOnly) {
                            append(recordOnlyStatus)
                        } else {
                            append(
                                when (val llm = uiState.llmState) {
                                    is EngineLoadState.Ready -> llm.detail
                                    is EngineLoadState.Loading -> llmLoadingStatus
                                    is EngineLoadState.MissingModel -> llmMissingStatus
                                    is EngineLoadState.Error -> llmErrorStatus
                                    EngineLoadState.Idle -> preparingStatus
                                }
                            )
                        }
                        if (pendingStatus != null) {
                            append(" · ")
                            append(pendingStatus)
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
                val fontShortLabel = stringResource(
                    when (uiState.fontSize) {
                        SubtitleFontSize.COMPACT -> R.string.font_compact
                        SubtitleFontSize.MEDIUM -> R.string.font_standard
                        SubtitleFontSize.LARGE -> R.string.font_large
                    }
                )
                Surface(
                    onClick = onCycleFontSize,
                    shape = RoundedCornerShape(8.dp),
                    color = Color(0xFF1B2333)
                ) {
                    Text(
                        text = stringResource(R.string.main_font_size_btn, fontShortLabel),
                        color = Color(0xFFCBD5E1),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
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
    onOpenModelManager: () -> Unit,
    onRestartListening: () -> Unit,
    onOpenPaywall: (String?) -> Unit,
    onDismissFreeLimit: () -> Unit,
    onRetryInit: () -> Unit,
    onDismissError: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (uiState.freeLimitReached) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF282012)),
                border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.55f)),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Star,
                            contentDescription = null,
                            tint = Color(0xFFFBBF24),
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.paywall_free_limit_banner),
                            color = Color(0xFFFDE68A),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 18.sp,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = onDismissFreeLimit, modifier = Modifier.size(24.dp)) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource(R.string.common_close),
                                tint = Color(0xFFD6B97A),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val triggerLimitMsg = stringResource(R.string.paywall_trigger_limit)
                        Button(
                            onClick = { onOpenPaywall(triggerLimitMsg) },
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF38BDF8),
                                contentColor = Color(0xFF0B0F17)
                            )
                        ) {
                            Text(
                                text = stringResource(R.string.paywall_upgrade_btn),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        if (uiState.asrState is EngineLoadState.Loading) {
            StatusProgressCard(
                title = stringResource(R.string.main_banner_asr_loading),
                message = uiState.asrState.message,
                progress = uiState.asrState.progress
            )
        } else if (uiState.asrState is EngineLoadState.Error) {
            ErrorActionCard(
                message = uiState.asrState.message,
                actionLabel = stringResource(R.string.common_retry),
                onAction = onRetryInit
            )
        }

        // 純記錄模式不強制提示缺少 LLM 模型
        if (!uiState.isRecordOnly) {
            when (val llm = uiState.llmState) {
                is EngineLoadState.Loading -> {
                    StatusProgressCard(
                        title = stringResource(R.string.main_banner_llm_loading),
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
                                    text = stringResource(R.string.main_banner_llm_missing_title),
                                    color = Color(0xFFFBBF24),
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp
                                )
                                Text(
                                    text = stringResource(R.string.main_banner_llm_missing_desc),
                                    color = Color(0xFFB6C2D2),
                                    fontSize = 11.sp
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(
                                onClick = onOpenModelManager,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.FolderOpen,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.main_banner_model_manager),
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
                is EngineLoadState.Error -> {
                    ErrorActionCard(
                        message = llm.message,
                        actionLabel = stringResource(R.string.main_banner_model_manager),
                        onAction = onOpenModelManager
                    )
                }
                else -> Unit
            }
        }

        uiState.errorBanner?.let { banner ->
            ErrorActionCard(
                message = banner,
                actionLabel = stringResource(R.string.common_close),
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
    canEditSource: Boolean,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    onToggleSelect: () -> Unit,
    onEditSource: () -> Unit,
    onOpenFullScreen: () -> Unit,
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
            .clickable {
                if (isSelectionMode) {
                    onToggleSelect()
                } else {
                    onOpenFullScreen()
                }
            },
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
                // 頂部小標列：語種標籤＋時間戳＋單句快捷操作（全屏放大／複製／純記錄補翻）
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
                                text = entry.localizedDirectionBadge(),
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
                        // 停止收音後可編輯 ASR 辨識出的原文並重新翻譯
                        if (canEditSource) {
                            IconButton(
                                onClick = onEditSource,
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Edit,
                                    contentDescription = stringResource(R.string.edit_source_title),
                                    tint = Color(0xFF7DD3FC),
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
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
                            onClick = onOpenFullScreen,
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.OpenInFull,
                                contentDescription = "全屏放大給對方看",
                                tint = Color(0xFF64748B),
                                modifier = Modifier.size(14.dp)
                            )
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

                // 上排：原文定稿（點擊卡片任一處可全屏放大與朗讀）
                Text(
                    text = entry.sourceText,
                    color = FinalSourceColor,
                    fontSize = fontSize.sourceSp.sp,
                    lineHeight = fontSize.sourceLineHeightSp.sp,
                    fontStyle = FontStyle.Normal,
                    fontWeight = FontWeight.Normal
                )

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
                                Text(
                                    text = displayText,
                                    color = translationColor,
                                    fontSize = fontSize.translationSp.sp,
                                    lineHeight = fontSize.translationLineHeightSp.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f)
                                )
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
                                    text = stringResource(
                                        if (llmLoading && !llmReady) R.string.main_waiting_llm else R.string.main_translating
                                    ),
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
                                    text = stringResource(
                                        if (entry.translationFailed) R.string.main_translation_failed else R.string.main_not_translated
                                    ),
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
                                                contentDescription = stringResource(R.string.main_retranslate),
                                                tint = translationColor,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                text = stringResource(R.string.main_retranslate),
                                                color = translationColor,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        else -> {
                            Text(
                                text = stringResource(
                                    if (llmLoading) R.string.main_waiting_llm else R.string.main_import_llm_hint
                                ),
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
 * 停止收音後的原文編輯對話框：修正 ASR 誤聽字詞並選擇是否立即重新翻譯
 */
@Composable
private fun EditSubtitleSourceDialog(
    entry: SubtitleEntry,
    canRetranslate: Boolean,
    onDismiss: () -> Unit,
    onSave: (newText: String, retranslate: Boolean) -> Unit
) {
    var draftText by remember(entry.id, entry.sourceText) { mutableStateOf(entry.sourceText) }
    val isValid = draftText.isNotBlank()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF151B26),
        titleContentColor = Color.White,
        textContentColor = Color(0xFFD0D7E2),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.edit_source_title),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = targetAccentColor(entry.targetLanguage).copy(alpha = 0.16f)
                ) {
                    Text(
                        text = entry.localizedDirectionBadge(),
                        color = targetAccentColor(entry.targetLanguage),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.edit_source_hint),
                    color = Color(0xFF94A3B8),
                    fontSize = 12.sp
                )
                OutlinedTextField(
                    value = draftText,
                    onValueChange = { draftText = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                    maxLines = 6,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = Color(0xFF38BDF8),
                        unfocusedBorderColor = Color(0xFF334155),
                        cursorColor = Color(0xFF38BDF8),
                        focusedContainerColor = Color(0xFF0F141E),
                        unfocusedContainerColor = Color(0xFF0F141E)
                    )
                )
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (canRetranslate) {
                    TextButton(
                        onClick = { onSave(draftText, false) },
                        enabled = isValid
                    ) {
                        Text(
                            text = stringResource(R.string.edit_source_save_only),
                            color = Color(0xFF94A3B8),
                            fontSize = 12.sp
                        )
                    }
                    Button(
                        onClick = { onSave(draftText, true) },
                        enabled = isValid,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF38BDF8),
                            contentColor = Color(0xFF0B0F17)
                        )
                    ) {
                        Text(
                            text = stringResource(R.string.edit_source_save_retranslate),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                } else {
                    Button(
                        onClick = { onSave(draftText, false) },
                        enabled = isValid
                    ) {
                        Text(
                            text = stringResource(R.string.edit_source_save_only),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        }
    )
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
                    text = stringResource(R.string.main_draft_label),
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
    val localizedSummary = uiState.localizedModeSummary()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(28.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = when {
                    uiState.isListening -> stringResource(R.string.main_empty_listening, localizedSummary)
                    asrReady && uiState.isRecordOnly -> stringResource(R.string.main_empty_record_ready)
                    asrReady && llmReady -> stringResource(R.string.main_empty_ready)
                    asrReady -> stringResource(R.string.main_empty_asr_only)
                    else -> stringResource(R.string.main_empty_initializing)
                },
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = localizedSummary,
                color = targetAccentColor(uiState.targetLanguage),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(
                    if (uiState.isRecordOnly) R.string.main_empty_desc_record else R.string.main_empty_desc_translate
                ),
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
    onSelectAudioInputMode: (AudioInputMode) -> Unit,
    onCycleSensitivity: () -> Unit,
    onToggleListening: () -> Unit
) {
    val isInternalMode = uiState.audioInputMode == AudioInputMode.INTERNAL_AUDIO
    val supportsInternalAudio = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    Surface(
        color = Color(0xFF11151E),
        tonalElevation = 4.dp
    ) {
        Column {
            HorizontalDivider(color = SubtleDividerColor)

            // 音源切換列：外部麥克風（現場對話） vs 手機內部聲音（背景懸浮字幕）
            if (!uiState.isListening) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 18.dp, end = 18.dp, top = 8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            onClick = { onSelectAudioInputMode(AudioInputMode.MICROPHONE) },
                            shape = RoundedCornerShape(10.dp),
                            color = if (!isInternalMode) Color(0xFF1A2842) else Color(0xFF161C29),
                            border = BorderStroke(
                                1.dp,
                                if (!isInternalMode) Color(0xFF38BDF8) else Color(0xFF232C3F)
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Mic,
                                    contentDescription = null,
                                    tint = if (!isInternalMode) Color(0xFF7DD3FC) else Color(0xFF8C97A8),
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = stringResource(R.string.audio_mode_mic),
                                    color = if (!isInternalMode) Color.White else Color(0xFF94A3B8),
                                    fontSize = 12.sp,
                                    fontWeight = if (!isInternalMode) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Surface(
                            onClick = { onSelectAudioInputMode(AudioInputMode.INTERNAL_AUDIO) },
                            enabled = supportsInternalAudio,
                            shape = RoundedCornerShape(10.dp),
                            color = if (isInternalMode) Color(0xFF1A2842) else Color(0xFF161C29),
                            border = BorderStroke(
                                1.dp,
                                if (isInternalMode) Color(0xFF38BDF8) else Color(0xFF232C3F)
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PhoneAndroid,
                                    contentDescription = null,
                                    tint = if (isInternalMode) Color(0xFF7DD3FC) else Color(0xFF8C97A8),
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = stringResource(R.string.audio_mode_internal),
                                    color = if (isInternalMode) Color.White else Color(0xFF94A3B8),
                                    fontSize = 12.sp,
                                    fontWeight = if (isInternalMode) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    if (isInternalMode) {
                        Spacer(modifier = Modifier.height(5.dp))
                        Text(
                            text = stringResource(R.string.audio_mode_internal_hint),
                            color = Color(0xFF8C97A8),
                            fontSize = 11.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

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
                                text = stringResource(
                                    when {
                                        audioMeter.isDeadSilent -> R.string.main_mic_silent
                                        uiState.isSpeechDetected -> R.string.main_mic_speech_detected
                                        else -> R.string.main_mic_waiting
                                    }
                                ),
                                color = when {
                                    audioMeter.isDeadSilent -> Color(0xFFFBBF24)
                                    uiState.isSpeechDetected -> Color(0xFF86EFAC)
                                    else -> Color(0xFF9AA4B2)
                                },
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            uiState.freeSessionRemainingSeconds?.let { rem ->
                                val mins = rem / 60
                                val secs = rem % 60
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = if (rem <= 30) Color(0xFF451A1A) else Color(0xFF282012)
                                ) {
                                    Text(
                                        text = stringResource(R.string.main_free_countdown, mins, secs),
                                        color = if (rem <= 30) Color(0xFFFCA5A5) else Color(0xFFFBBF24),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            val sensLabel = stringResource(
                                when (uiState.micSensitivity) {
                                    MicSensitivity.NORMAL -> R.string.sensitivity_normal
                                    MicSensitivity.HIGH -> R.string.sensitivity_high
                                    MicSensitivity.ULTRA -> R.string.sensitivity_ultra
                                }
                            )
                            if (!uiState.isInternalAudioOverlayActive) {
                                Surface(
                                    onClick = onCycleSensitivity,
                                    shape = RoundedCornerShape(6.dp),
                                    color = Color(0xFF1B2333)
                                ) {
                                    Text(
                                        text = stringResource(R.string.main_mic_sensitivity_prefix, sensLabel),
                                        color = Color(0xFF7DD3FC),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            } else {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = Color(0xFF16324A)
                                ) {
                                    Text(
                                        text = stringResource(R.string.overlay_active_badge),
                                        color = Color(0xFF7DD3FC),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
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
                            text = stringResource(R.string.main_mic_emulator_hint),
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
                        imageVector = when {
                            uiState.isListening -> Icons.Default.Stop
                            isInternalMode -> Icons.Default.Subtitles
                            else -> Icons.Default.Mic
                        },
                        contentDescription = null,
                        modifier = Modifier.size(21.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(
                            when {
                                uiState.isListening && uiState.isInternalAudioOverlayActive -> R.string.overlay_stop_btn
                                uiState.isListening -> R.string.main_mic_stop
                                isInternalMode -> R.string.overlay_start_btn
                                uiState.isRecordOnly -> R.string.main_mic_start_record
                                else -> R.string.main_mic_start
                            }
                        ),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * 選擇匯出／複製設定對話框（支援全部或已選、雙語／僅原文／僅譯文、TXT／SRT 格式與 Pro 權限鎖定）
 */
@Composable
private fun ExportOptionsDialog(
    totalCount: Int,
    selectedCount: Int,
    isSelectionMode: Boolean,
    isPro: Boolean,
    defaultContentOption: ExportContentOption,
    onDismiss: () -> Unit,
    onEnterSelectionMode: () -> Unit,
    onCopy: (useSelectedOnly: Boolean, contentOption: ExportContentOption, includeTimestamps: Boolean) -> Unit,
    onExportFile: (
        useSelectedOnly: Boolean,
        contentOption: ExportContentOption,
        includeTimestamps: Boolean,
        format: ExportFileFormat
    ) -> Unit
) {
    var useSelectedOnly by remember { mutableStateOf(isSelectionMode && selectedCount > 0) }
    var contentOption by remember { mutableStateOf(defaultContentOption) }
    var includeTimestamps by remember { mutableStateOf(true) }
    var fileFormat by remember { mutableStateOf(ExportFileFormat.SRT) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF171C26),
        titleContentColor = Color.White,
        textContentColor = Color(0xFFD0D7E2),
        title = {
            Text(
                text = stringResource(R.string.export_title),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.export_scope),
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
                        label = {
                            Text(
                                text = stringResource(R.string.export_all_count, totalCount),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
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
                            label = {
                                Text(
                                    text = stringResource(R.string.export_selected_count, selectedCount),
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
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
                            Text(
                                text = stringResource(R.string.export_pick_sentences),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                HorizontalDivider(color = SubtleDividerColor)

                Text(
                    text = stringResource(R.string.export_content),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    ExportContentOption.entries.forEach { opt ->
                        val optLabelRes = when (opt) {
                            ExportContentOption.BILINGUAL -> R.string.export_bilingual
                            ExportContentOption.SOURCE_ONLY -> R.string.export_source_only
                            ExportContentOption.TRANSLATION_ONLY -> R.string.export_translation_only
                        }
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
                                text = stringResource(optLabelRes),
                                color = Color.White,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                HorizontalDivider(color = SubtleDividerColor)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.export_format),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                    ExportFileFormat.entries.forEach { fmt ->
                        FilterChip(
                            selected = fileFormat == fmt,
                            onClick = { fileFormat = fmt },
                            label = { Text(".${fmt.extension.uppercase(Locale.US)}", fontSize = 11.sp, maxLines = 1) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                                selectedLabelColor = Color(0xFF7DD3FC),
                                containerColor = Color(0xFF1F2736),
                                labelColor = Color(0xFFB6C2D2)
                            )
                        )
                    }
                }

                if (fileFormat == ExportFileFormat.TXT) {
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
                            text = stringResource(R.string.export_include_timestamps),
                            color = Color(0xFFCBD5E1),
                            fontSize = 12.sp
                        )
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel), maxLines = 1)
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
                    Text(stringResource(R.string.common_copy), fontSize = 13.sp, maxLines = 1)
                }
                Button(
                    onClick = { onExportFile(useSelectedOnly, contentOption, includeTimestamps, fileFormat) },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    colors = if (!isPro) {
                        ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF2B2413),
                            contentColor = Color(0xFFFBBF24)
                        )
                    } else {
                        ButtonDefaults.buttonColors()
                    }
                ) {
                    Icon(
                        imageVector = if (isPro) Icons.Default.FileDownload else Icons.Default.Lock,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = if (isPro) {
                            stringResource(R.string.export_file_btn, fileFormat.extension)
                        } else {
                            stringResource(R.string.export_file_pro_btn)
                        },
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    )
}

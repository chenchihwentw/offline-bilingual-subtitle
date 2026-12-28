package com.bilingual.subtitle.ui

import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.os.LocaleListCompat
import com.bilingual.subtitle.R
import com.bilingual.subtitle.billing.ProGate
import com.bilingual.subtitle.download.ModelDownloadStatus
import com.bilingual.subtitle.download.ModelManagerState
import com.bilingual.subtitle.model.MicSensitivity
import com.bilingual.subtitle.model.RemoteModelDescriptor
import com.bilingual.subtitle.model.SubtitleFontSize
import com.bilingual.subtitle.overlay.FloatingSubtitleBridge
import java.io.File

private data class AppLanguageOption(
    val tag: String,
    val nativeLabel: String? // null 表示「跟隨系統」（取用 stringResource）
)

private val APP_LANGUAGE_OPTIONS = listOf(
    AppLanguageOption("", null),
    AppLanguageOption("zh-TW", "繁體中文"),
    AppLanguageOption("zh-CN", "简体中文"),
    AppLanguageOption("en", "English"),
    AppLanguageOption("ja", "日本語"),
    AppLanguageOption("ko", "한국어")
)

/**
 * 設定與離線模型管理頁（含介面語言即時切換、Pro 卡片、雲端 models.json 下載與進階手動管理）
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsAndModelManagerDialog(
    uiState: SubtitleUiState,
    isPro: Boolean,
    displayPrice: String?,
    modelManagerState: ModelManagerState,
    onDismiss: () -> Unit,
    onOpenPaywall: (String?) -> Unit,
    onOpenLicenses: () -> Unit,
    onSelectSensitivity: (MicSensitivity) -> Unit,
    onSelectFontSize: (SubtitleFontSize) -> Unit,
    onRefreshCatalog: () -> Unit,
    onStartOrResumeDownload: (RemoteModelDescriptor) -> Unit,
    onPauseDownload: (String) -> Unit,
    onDeleteDownloadedModel: (RemoteModelDescriptor) -> Unit,
    onSelectLlmModel: (File) -> Unit,
    onImportNewModel: () -> Unit,
    onRescanLocalModels: () -> Unit
) {
    val context = LocalContext.current
    var showAdvancedManual by remember { mutableStateOf(false) }

    val currentLocaleTag = remember {
        val locales = AppCompatDelegate.getApplicationLocales()
        if (locales.isEmpty) "" else locales.toLanguageTags()
    }
    var selectedLanguageTag by remember { mutableStateOf(currentLocaleTag) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 20.dp),
            shape = RoundedCornerShape(20.dp),
            color = Color(0xFF151B26),
            border = BorderStroke(1.dp, Color(0xFF263147))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.settings_title),
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.common_close),
                            tint = Color(0xFF94A3B8)
                        )
                    }
                }

                // Pro 狀態／升級卡片
                Surface(
                    onClick = { onOpenPaywall(null) },
                    shape = RoundedCornerShape(14.dp),
                    color = if (isPro) Color(0xFF12261F) else Color(0xFF1B2740),
                    border = BorderStroke(1.dp, if (isPro) Color(0xFF2B6046) else Color(0xFF38BDF8).copy(alpha = 0.55f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (isPro) Icons.Default.CheckCircle else Icons.Default.Star,
                            contentDescription = null,
                            tint = if (isPro) Color(0xFF4ADE80) else Color(0xFFFBBF24),
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(
                                    if (isPro) R.string.settings_pro_active_title else R.string.paywall_title_upgrade
                                ),
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = when {
                                    isPro -> stringResource(R.string.settings_pro_active_desc)
                                    displayPrice != null -> stringResource(R.string.settings_pro_upgrade_desc_price, displayPrice)
                                    else -> stringResource(R.string.settings_pro_upgrade_desc)
                                },
                                color = Color(0xFFB6C2D2),
                                fontSize = 11.sp
                            )
                        }
                    }
                }

                // 介面語言（App Language）即時切換
                Text(
                    text = stringResource(R.string.settings_app_language),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    APP_LANGUAGE_OPTIONS.forEach { option ->
                        val isSelected = if (option.tag.isEmpty()) {
                            selectedLanguageTag.isEmpty()
                        } else {
                            selectedLanguageTag.equals(option.tag, ignoreCase = true) ||
                                selectedLanguageTag.startsWith(option.tag, ignoreCase = true)
                        }
                        FilterChip(
                            selected = isSelected,
                            onClick = {
                                selectedLanguageTag = option.tag
                                saveAppLocaleTag(context, option.tag)
                                val localeList = if (option.tag.isEmpty()) {
                                    LocaleListCompat.getEmptyLocaleList()
                                } else {
                                    LocaleListCompat.forLanguageTags(option.tag)
                                }
                                AppCompatDelegate.setApplicationLocales(localeList)
                                FloatingSubtitleBridge.notifyLocaleChanged()
                            },
                            label = {
                                Text(
                                    text = option.nativeLabel ?: stringResource(R.string.settings_follow_system),
                                    fontSize = 11.sp,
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
                    }
                }

                // 收音靈敏度與字號
                Text(
                    text = stringResource(R.string.settings_mic_sensitivity),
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
                        val labelRes = when (level) {
                            MicSensitivity.NORMAL -> R.string.sensitivity_normal
                            MicSensitivity.HIGH -> R.string.sensitivity_high
                            MicSensitivity.ULTRA -> R.string.sensitivity_ultra
                        }
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectSensitivity(level) },
                            label = {
                                Text(
                                    text = stringResource(labelRes),
                                    fontSize = 11.sp,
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
                    }
                }

                Text(
                    text = stringResource(R.string.settings_font_size),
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
                        val labelRes = when (size) {
                            SubtitleFontSize.COMPACT -> R.string.font_compact
                            SubtitleFontSize.MEDIUM -> R.string.font_standard
                            SubtitleFontSize.LARGE -> R.string.font_large
                        }
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectFontSize(size) },
                            label = {
                                Text(
                                    text = stringResource(labelRes),
                                    fontSize = 11.sp,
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
                    }
                }

                Text(
                    text = stringResource(R.string.settings_tts_guide),
                    color = Color(0xFF8C97A8),
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                )

                HorizontalDivider(color = Color(0xFF232A38))

                // 遠端模型一鍵下載區（models.json 驅動）
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.settings_remote_models),
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onRefreshCatalog, modifier = Modifier.size(30.dp)) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = stringResource(R.string.settings_rescan_models),
                            tint = Color(0xFF7DD3FC),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                modelManagerState.catalogNotice?.let { notice ->
                    Text(text = notice, color = Color(0xFF94A3B8), fontSize = 11.sp)
                }

                modelManagerState.catalog.forEach { item ->
                    val status = modelManagerState.statuses[item.id] ?: ModelDownloadStatus.Idle
                    val lockedByPro = item.requiresPro && !isPro
                    RemoteModelCard(
                        descriptor = item,
                        status = status,
                        lockedByPro = lockedByPro,
                        onDownloadOrResume = {
                            if (lockedByPro) {
                                onOpenPaywall(context.getString(R.string.paywall_trigger_pro_model, item.name))
                            } else {
                                onStartOrResumeDownload(item)
                            }
                        },
                        onPause = { onPauseDownload(item.id) },
                        onDelete = { onDeleteDownloadedModel(item) }
                    )
                }

                HorizontalDivider(color = Color(0xFF232A38))

                Text(
                    text = stringResource(R.string.settings_local_models),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )

                if (uiState.availableLlmModels.isEmpty()) {
                    Text(
                        text = stringResource(R.string.settings_no_local_models),
                        fontSize = 12.sp,
                        color = Color(0xFF9AA4B2)
                    )
                } else {
                    uiState.availableLlmModels.forEach { file ->
                        val selected = file.name == uiState.activeLlmModelName
                        val isLocked = !ProGate.canUseLlmModel(file, isPro)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    if (isLocked) {
                                        onOpenPaywall(context.getString(R.string.paywall_trigger_pro_local_model, file.name))
                                    } else {
                                        onSelectLlmModel(file)
                                    }
                                }
                                .padding(vertical = 6.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = {
                                    if (isLocked) {
                                        onOpenPaywall(context.getString(R.string.paywall_trigger_pro_local_model, file.name))
                                    } else {
                                        onSelectLlmModel(file)
                                    }
                                }
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = file.name,
                                    color = if (isLocked) Color(0xFF94A3B8) else Color.White,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val sizeMb = file.length() / (1024 * 1024)
                                Text(
                                    text = if (isLocked) {
                                        stringResource(R.string.settings_pro_only_size, sizeMb)
                                    } else {
                                        "$sizeMb MB"
                                    },
                                    color = if (isLocked) Color(0xFFFBBF24) else Color(0xFF8C97A8),
                                    fontSize = 11.sp
                                )
                            }
                            if (isLocked) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = stringResource(R.string.common_pro_badge),
                                    tint = Color(0xFFFBBF24),
                                    modifier = Modifier.size(16.dp)
                                )
                            } else if (selected) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = stringResource(R.string.settings_ready),
                                    tint = Color(0xFF4ADE80),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }

                // 進階設定：保留原本手動匯入與重新掃描入口
                Surface(
                    onClick = { showAdvancedManual = !showAdvancedManual },
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFF101520)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = stringResource(
                                if (showAdvancedManual) R.string.settings_advanced_open else R.string.settings_advanced_closed
                            ),
                            color = Color(0xFF94A3B8),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (showAdvancedManual) {
                            val readyText = stringResource(R.string.settings_ready)
                            val notInstalledText = stringResource(R.string.settings_not_installed)
                            Text(
                                text = "• Moonshine EN: ${if (uiState.hasMoonshineModel) readyText else notInstalledText}\n" +
                                    "• SenseVoice 5-Lang: ${if (uiState.hasSenseVoiceModel) readyText else notInstalledText}",
                                color = Color(0xFF94A3B8),
                                fontSize = 11.sp,
                                lineHeight = 16.sp
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = onImportNewModel,
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.FolderOpen,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = stringResource(R.string.settings_manual_import),
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                OutlinedButton(
                                    onClick = onRescanLocalModels,
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = stringResource(R.string.settings_rescan_models),
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                OutlinedButton(
                    onClick = onOpenLicenses,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Gavel,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.settings_open_licenses),
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.common_close), maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun RemoteModelCard(
    descriptor: RemoteModelDescriptor,
    status: ModelDownloadStatus,
    lockedByPro: Boolean,
    onDownloadOrResume: () -> Unit,
    onPause: () -> Unit,
    onDelete: () -> Unit
) {
    val sizeMb = descriptor.sizeBytes / (1024 * 1024)
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFF101520),
        border = BorderStroke(1.dp, Color(0xFF222C40))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(11.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = descriptor.name,
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (descriptor.requiresPro) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Surface(
                                shape = RoundedCornerShape(5.dp),
                                color = Color(0xFFFBBF24).copy(alpha = 0.18f)
                            ) {
                                Text(
                                    text = stringResource(R.string.common_pro_badge),
                                    color = Color(0xFFFBBF24),
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = stringResource(R.string.model_size_approx, descriptor.localizedSummary(), sizeMb),
                        color = Color(0xFF8C97A8),
                        fontSize = 11.sp
                    )
                }

                when (status) {
                    ModelDownloadStatus.Installed -> {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = stringResource(R.string.settings_ready),
                            tint = Color(0xFF4ADE80),
                            modifier = Modifier.size(18.dp)
                        )
                        IconButton(onClick = onDelete, modifier = Modifier.size(30.dp)) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = null,
                                tint = Color(0xFF94A3B8),
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                    is ModelDownloadStatus.Downloading -> {
                        IconButton(onClick = onPause, modifier = Modifier.size(32.dp)) {
                            Icon(
                                imageVector = Icons.Default.Pause,
                                contentDescription = null,
                                tint = Color(0xFF7DD3FC),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    is ModelDownloadStatus.Verifying -> {
                        Text(
                            text = stringResource(R.string.model_verifying),
                            color = Color(0xFF7DD3FC),
                            fontSize = 11.sp,
                            maxLines = 1
                        )
                    }
                    else -> {
                        Button(
                            onClick = onDownloadOrResume,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(30.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (lockedByPro) Color(0xFF2B2413) else Color(0xFF1D4ED8),
                                contentColor = if (lockedByPro) Color(0xFFFBBF24) else Color.White
                            )
                        ) {
                            Icon(
                                imageVector = when {
                                    lockedByPro -> Icons.Default.Lock
                                    status is ModelDownloadStatus.Paused -> Icons.Default.PlayArrow
                                    else -> Icons.Default.CloudDownload
                                },
                                contentDescription = null,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(
                                    when {
                                        lockedByPro -> R.string.model_unlock
                                        status is ModelDownloadStatus.Paused -> R.string.model_resume
                                        else -> R.string.model_download
                                    }
                                ),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            when (status) {
                is ModelDownloadStatus.Downloading -> {
                    val doneMb = status.downloadedBytes / (1024 * 1024)
                    val totMb = (status.totalBytes.takeIf { it > 0 } ?: descriptor.sizeBytes) / (1024 * 1024)
                    val pct = (status.progress * 100).toInt()
                    LinearProgressIndicator(
                        progress = { status.progress },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = "$pct% ($doneMb MB / $totMb MB)",
                        color = Color(0xFF7DD3FC),
                        fontSize = 10.sp
                    )
                }
                is ModelDownloadStatus.Paused -> {
                    val doneMb = status.downloadedBytes / (1024 * 1024)
                    val totMb = (status.totalBytes.takeIf { it > 0 } ?: descriptor.sizeBytes) / (1024 * 1024)
                    Text(
                        text = stringResource(R.string.model_paused_progress, doneMb, totMb),
                        color = Color(0xFFFBBF24),
                        fontSize = 10.sp
                    )
                }
                is ModelDownloadStatus.Verifying -> {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(text = status.message, color = Color(0xFF7DD3FC), fontSize = 10.sp)
                }
                is ModelDownloadStatus.Failed -> {
                    Text(text = status.message, color = Color(0xFFFCA5A5), fontSize = 11.sp)
                }
                else -> Unit
            }
        }
    }
}

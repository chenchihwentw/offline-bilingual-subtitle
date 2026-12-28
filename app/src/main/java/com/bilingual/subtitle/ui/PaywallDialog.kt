package com.bilingual.subtitle.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.bilingual.subtitle.BuildConfig
import com.bilingual.subtitle.R
import com.bilingual.subtitle.billing.BillingUiState
import com.bilingual.subtitle.config.AppConfig

/**
 * 合規 Pro 一次買斷購買頁（Paywall）：
 * - 動態顯示商店回傳的 displayPrice（絕不寫死價格）
 * - 免費 vs Pro 功能對照表、恢復購買按鈕、隱私權政策與使用條款連結皆隨 App 介面語言切換
 */
@Composable
fun PaywallDialog(
    billingState: BillingUiState,
    triggerHint: String? = null,
    onPurchaseClick: () -> Unit,
    onRestoreClick: () -> Unit,
    onDebugTogglePro: (Boolean) -> Unit,
    onDebugResetDailyQuota: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val context = LocalContext.current

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp),
            shape = RoundedCornerShape(20.dp),
            color = Color(0xFF131926),
            border = BorderStroke(1.dp, Color(0xFF28344D))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Star,
                        contentDescription = null,
                        tint = Color(0xFFFBBF24),
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(
                            if (billingState.isPro) R.string.paywall_title_active else R.string.paywall_title_upgrade
                        ),
                        color = Color.White,
                        fontSize = 18.sp,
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

                if (!triggerHint.isNullOrBlank() && !billingState.isPro) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFF2A2110),
                        border = BorderStroke(1.dp, Color(0xFF5B4515))
                    ) {
                        Text(
                            text = triggerHint,
                            color = Color(0xFFFCD34D),
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                Text(
                    text = stringResource(R.string.paywall_subtitle),
                    color = Color(0xFFA9B6C8),
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xFF0E131D),
                    border = BorderStroke(1.dp, Color(0xFF222C40))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = stringResource(R.string.paywall_col_feature),
                                color = Color(0xFF8C97A8),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1.4f)
                            )
                            Text(
                                text = stringResource(R.string.paywall_col_free),
                                color = Color(0xFF8C97A8),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(0.8f)
                            )
                            Text(
                                text = stringResource(R.string.paywall_col_pro),
                                color = Color(0xFF7DD3FC),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                modifier = Modifier.weight(0.8f)
                            )
                        }
                        HorizontalDivider(color = Color(0xFF232A38))
                        ComparisonRow(
                            feature = stringResource(R.string.paywall_feat_duration),
                            freeText = stringResource(R.string.paywall_val_5min),
                            proText = stringResource(R.string.paywall_val_unlimited),
                            showLockIcon = false,
                            highlightPro = true
                        )
                        ComparisonRow(
                            feature = stringResource(R.string.paywall_feat_basic_asr),
                            freeText = stringResource(R.string.common_included),
                            proText = stringResource(R.string.common_included),
                            showLockIcon = false,
                            highlightPro = false
                        )
                        ComparisonRow(
                            feature = stringResource(R.string.paywall_feat_large_models),
                            freeText = stringResource(R.string.common_included),
                            proText = stringResource(R.string.common_included),
                            showLockIcon = false,
                            highlightPro = false
                        )
                        ComparisonRow(
                            feature = stringResource(R.string.paywall_feat_export),
                            freeText = stringResource(R.string.common_included),
                            proText = stringResource(R.string.common_included),
                            showLockIcon = false,
                            highlightPro = false
                        )
                        ComparisonRow(
                            feature = stringResource(R.string.paywall_feat_fullscreen_tts),
                            freeText = stringResource(R.string.common_included),
                            proText = stringResource(R.string.common_included),
                            showLockIcon = false,
                            highlightPro = false
                        )
                    }
                }

                billingState.statusMessage?.let { msg ->
                    Text(
                        text = msg,
                        color = Color(0xFF7DD3FC),
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                }

                if (!billingState.isPro) {
                    val priceLabel = billingState.displayPrice?.let {
                        stringResource(R.string.paywall_buy_with_price, it)
                    } ?: stringResource(R.string.paywall_buy)

                    Button(
                        onClick = onPurchaseClick,
                        enabled = !billingState.isBusy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF38BDF8),
                            contentColor = Color(0xFF0B0F17)
                        )
                    ) {
                        if (billingState.isBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = Color(0xFF0B0F17)
                            )
                        } else {
                            Text(
                                text = priceLabel,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFF12261F),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = Color(0xFF4ADE80),
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.paywall_active_badge),
                                color = Color(0xFF86EFAC),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                OutlinedButton(
                    onClick = onRestoreClick,
                    enabled = !billingState.isBusy,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(vertical = 10.dp)
                ) {
                    Text(
                        text = stringResource(R.string.paywall_restore),
                        color = Color(0xFFCBD5E1),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AppConfig.PRIVACY_POLICY_URL)))
                        }
                    }) {
                        Text(
                            text = stringResource(R.string.paywall_privacy),
                            color = Color(0xFF7DD3FC),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text("·", color = Color(0xFF475569), fontSize = 12.sp)
                    TextButton(onClick = {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AppConfig.TERMS_OF_USE_URL)))
                        }
                    }) {
                        Text(
                            text = stringResource(R.string.paywall_terms),
                            color = Color(0xFF7DD3FC),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (BuildConfig.DEBUG) {
                    HorizontalDivider(color = Color(0xFF232A38))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF1A2233), RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.paywall_debug_toggle),
                            color = Color(0xFFFBBF24),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = billingState.debugOverrideEnabled,
                            onCheckedChange = onDebugTogglePro
                        )
                    }
                    OutlinedButton(
                        onClick = onDebugResetDailyQuota,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Debug: Reset Daily 10-Min Quota", color = Color(0xFFFBBF24), fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun ComparisonRow(
    feature: String,
    freeText: String,
    proText: String,
    showLockIcon: Boolean,
    highlightPro: Boolean
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = feature,
            color = Color(0xFFE2E8F0),
            fontSize = 12.sp,
            modifier = Modifier.weight(1.4f)
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(0.8f)
        ) {
            if (showLockIcon) {
                Icon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = null,
                    tint = Color(0xFF64748B),
                    modifier = Modifier.size(12.dp)
                )
                Spacer(modifier = Modifier.width(3.dp))
            }
            Text(
                text = freeText,
                color = Color(0xFF94A3B8),
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = proText,
            color = if (highlightPro) Color(0xFF7DD3FC) else Color(0xFF86EFAC),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(0.8f)
        )
    }
}

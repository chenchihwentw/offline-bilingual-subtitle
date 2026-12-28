package com.bilingual.subtitle.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bilingual.subtitle.BuildConfig
import com.bilingual.subtitle.R

private data class OpenSourceCredit(
    val name: String,
    val license: String,
    val role: String
)

private val OPEN_SOURCE_CREDITS = listOf(
    OpenSourceCredit("llama.cpp", "MIT License", "On-device GGUF LLM inference engine"),
    OpenSourceCredit("sherpa-onnx", "Apache License 2.0", "On-device speech recognition & Silero VAD runtime"),
    OpenSourceCredit("ONNX Runtime", "MIT License", "Cross-platform ONNX model inference backend"),
    OpenSourceCredit("OpenCC", "Apache License 2.0", "Chinese Traditional / Simplified lexical conversion"),
    OpenSourceCredit("Hy-MT2 (Tencent Hunyuan)", "Apache License 2.0", "Specialized multilingual on-device translation model"),
    OpenSourceCredit("Qwen3.5 / Qwen3", "Apache License 2.0", "Lightweight multilingual translation language models"),
    OpenSourceCredit("SenseVoice", "MIT License", "Multilingual ASR model (ZH / EN / JA / KO / YUE)"),
    OpenSourceCredit("Moonshine", "MIT License", "High-accuracy on-device English ASR model")
)

@Composable
fun LicensesDialog(
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF151B26),
        titleContentColor = Color.White,
        textContentColor = Color(0xFFD0D7E2),
        title = {
            Text(
                text = stringResource(R.string.licenses_title),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(R.string.licenses_summary, BuildConfig.VERSION_NAME),
                    color = Color(0xFF94A3B8),
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )
                HorizontalDivider(color = Color(0xFF232A38))
                OPEN_SOURCE_CREDITS.forEach { credit ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "${credit.name}  (${credit.license})",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = credit.role,
                            color = Color(0xFF8C97A8),
                            fontSize = 11.sp
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_close), maxLines = 1)
            }
        }
    )
}

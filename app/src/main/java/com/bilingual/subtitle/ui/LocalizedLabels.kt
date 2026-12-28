package com.bilingual.subtitle.ui

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.bilingual.subtitle.R
import com.bilingual.subtitle.model.RemoteModelDescriptor
import com.bilingual.subtitle.model.SourceLanguageOption
import com.bilingual.subtitle.model.SpokenLanguage
import com.bilingual.subtitle.model.SubtitleEntry
import com.bilingual.subtitle.model.TargetLanguage
import java.util.Locale

private const val PREFS_APP_LOCALE = "app_locale_prefs"
private const val KEY_APP_LOCALE_TAG = "app_locale_tag"

fun saveAppLocaleTag(context: Context, tag: String) {
    context.getSharedPreferences(PREFS_APP_LOCALE, Context.MODE_PRIVATE)
        .edit()
        .putString(KEY_APP_LOCALE_TAG, tag.trim())
        .apply()
}

fun loadSavedAppLocaleTag(context: Context): String {
    return context.getSharedPreferences(PREFS_APP_LOCALE, Context.MODE_PRIVATE)
        .getString(KEY_APP_LOCALE_TAG, "")
        ?.trim()
        .orEmpty()
}

/**
 * 讓非 Activity 的 Context（如 Application 與懸浮字幕 Service）在 Android 12 以下與華為／各廠牌 ROM 上
 * 也能精準套用使用者在「設定 → 介面語言」選擇的語系。
 */
fun Context.withAppLocale(): Context {
    val appLocales = AppCompatDelegate.getApplicationLocales()
    val targetLocale: Locale? = if (!appLocales.isEmpty) {
        appLocales[0]
    } else {
        val savedTag = loadSavedAppLocaleTag(this)
        if (savedTag.isNotEmpty()) Locale.forLanguageTag(savedTag) else null
    }
    if (targetLocale == null) return this
    val config = Configuration(resources.configuration)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        config.setLocales(LocaleList(targetLocale))
    } else {
        @Suppress("DEPRECATION")
        config.setLocale(targetLocale)
    }
    return createConfigurationContext(config)
}

fun SpokenLanguage.shortCodeRes(): Int = when (this) {
    SpokenLanguage.EN -> R.string.lang_code_en
    SpokenLanguage.ZH -> R.string.lang_code_zh
    SpokenLanguage.JA -> R.string.lang_code_ja
    SpokenLanguage.KO -> R.string.lang_code_ko
    SpokenLanguage.YUE -> R.string.lang_code_yue
}

fun SourceLanguageOption.labelRes(): Int = when (this) {
    SourceLanguageOption.AUTO -> R.string.src_lang_auto
    SourceLanguageOption.EN_PRO -> R.string.src_lang_en_pro
    SourceLanguageOption.EN_FAST -> R.string.src_lang_en_fast
    SourceLanguageOption.ZH -> R.string.src_lang_zh
    SourceLanguageOption.JA -> R.string.src_lang_ja
    SourceLanguageOption.KO -> R.string.src_lang_ko
    SourceLanguageOption.YUE -> R.string.src_lang_yue
}

fun SourceLanguageOption.descRes(): Int = when (this) {
    SourceLanguageOption.AUTO -> R.string.src_desc_auto
    SourceLanguageOption.EN_PRO -> R.string.src_desc_en_pro
    SourceLanguageOption.EN_FAST -> R.string.src_desc_en_fast
    SourceLanguageOption.ZH -> R.string.src_desc_zh
    SourceLanguageOption.JA -> R.string.src_desc_ja
    SourceLanguageOption.KO -> R.string.src_desc_ko
    SourceLanguageOption.YUE -> R.string.src_desc_yue
}

fun TargetLanguage.labelRes(): Int = when (this) {
    TargetLanguage.NONE -> R.string.tgt_lang_none
    TargetLanguage.ZH_TW -> R.string.tgt_lang_zh_tw
    TargetLanguage.ZH_CN -> R.string.tgt_lang_zh_cn
    TargetLanguage.EN -> R.string.tgt_lang_en
    TargetLanguage.JA -> R.string.tgt_lang_ja
    TargetLanguage.KO -> R.string.tgt_lang_ko
}

fun TargetLanguage.shortCodeRes(): Int = when (this) {
    TargetLanguage.NONE -> R.string.tgt_code_none
    TargetLanguage.ZH_TW -> R.string.tgt_code_zh_tw
    TargetLanguage.ZH_CN -> R.string.tgt_code_zh_cn
    TargetLanguage.EN -> R.string.tgt_code_en
    TargetLanguage.JA -> R.string.tgt_code_ja
    TargetLanguage.KO -> R.string.tgt_code_ko
}

@Composable
fun SourceLanguageOption.localizedShortLabel(): String = stringResource(labelRes())

@Composable
fun SourceLanguageOption.localizedDescription(): String = stringResource(descRes())

@Composable
fun TargetLanguage.localizedShortLabel(): String = stringResource(labelRes())

@Composable
fun TargetLanguage.localizedShortCode(): String = stringResource(shortCodeRes())

@Composable
fun SubtitleEntry.localizedDirectionBadge(): String {
    val src = stringResource(sourceLanguage.shortCodeRes())
    return if (isRecordOnly) {
        src
    } else {
        val tgt = stringResource(targetLanguage.shortCodeRes())
        "$src → $tgt"
    }
}

@Composable
fun SubtitleUiState.localizedModeSummary(): String {
    val src = sourceLanguage.localizedShortLabel()
    return when {
        isRecordOnly -> stringResource(R.string.mode_summary_record_only, src)
        effectiveBidirectional -> stringResource(
            R.string.mode_summary_bidirectional,
            src,
            targetLanguage.localizedShortCode()
        )
        else -> "$src → ${targetLanguage.localizedShortCode()}"
    }
}

@Composable
fun RemoteModelDescriptor.localizedSummary(): String {
    val resId = when (id) {
        "sensevoice-small-int8" -> R.string.catalog_summary_sensevoice
        "qwen3-0.6b-q4km" -> R.string.catalog_summary_qwen3_06b
        "qwen35-0.8b-q4km" -> R.string.catalog_summary_qwen35_08b
        "hymt2-1.8b-q3km" -> R.string.catalog_summary_hymt2_q3km
        "tts-supertonic3-multilang" -> R.string.catalog_summary_tts_supertonic3
        "tts-zh-aishell3" -> R.string.catalog_summary_tts_zh
        "tts-ko-mimic3" -> R.string.catalog_summary_tts_ko
        else -> null
    }
    return if (resId != null) stringResource(resId) else summary
}

fun SubtitleUiState.localizedModeSummary(context: Context): String {
    val locCtx = context.withAppLocale()
    val src = locCtx.getString(sourceLanguage.labelRes())
    return when {
        isRecordOnly -> locCtx.getString(R.string.mode_summary_record_only, src)
        effectiveBidirectional -> locCtx.getString(
            R.string.mode_summary_bidirectional,
            src,
            locCtx.getString(targetLanguage.shortCodeRes())
        )
        else -> "$src → ${locCtx.getString(targetLanguage.shortCodeRes())}"
    }
}

fun TargetLanguage.localizedShortLabel(context: Context): String = context.withAppLocale().getString(labelRes())

fun SpokenLanguage.localizedShortCode(context: Context): String = context.withAppLocale().getString(shortCodeRes())

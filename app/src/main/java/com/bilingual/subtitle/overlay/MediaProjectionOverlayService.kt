package com.bilingual.subtitle.overlay

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.bilingual.subtitle.BuildConfig
import com.bilingual.subtitle.MainActivity
import com.bilingual.subtitle.R
import com.bilingual.subtitle.ui.withAppLocale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

/**
 * 手機內部音訊擷取（MediaProjection 前台服務）＋ 系統級懸浮雙語字幕視窗：
 * - 嚴格遵守 Android 14 (API 34) 規範：先呼叫 `startForeground(..., FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)`
 *   再呼叫 `MediaProjectionManager.getMediaProjection(...)`
 * - 使用輕量原生 Android View 建構懸浮字幕條（低記憶體開銷、不搶焦點、拖曳流暢）
 * - 支援：拖曳位置、切換「雙語 / 僅譯文」、切換字號、切換透明度、收合工具列（純字幕）、鎖定防誤觸（點穿透）
 */
class MediaProjectionOverlayService : Service() {

    companion object {
        private const val TAG = "MediaProjectionOverlay"
        private const val CHANNEL_ID = "offline_internal_audio_caption"
        private const val NOTIFICATION_ID = 4102

        const val ACTION_START = "${BuildConfig.APPLICATION_ID}.overlay.ACTION_START"
        const val ACTION_STOP = "${BuildConfig.APPLICATION_ID}.overlay.ACTION_STOP"

        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        private const val PREFS_OVERLAY = "floating_overlay_prefs"
        private const val KEY_POS_Y = "pos_y"
        private const val KEY_CONTENT_HEIGHT_PX = "content_height_px"
        private const val KEY_FONT_LEVEL = "font_level"
        private const val KEY_OPACITY_LEVEL = "opacity_level"
        private const val KEY_TRANSLATION_ONLY = "translation_only"

        fun start(context: Context, resultCode: Int, resultData: Intent) {
            val intent = Intent(context, MediaProjectionOverlayService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, resultData)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, MediaProjectionOverlayService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var snapshotCollectJob: Job? = null
    private var localeCollectJob: Job? = null

    private fun localizedString(resId: Int): String = withAppLocale().getString(resId)

    private var mediaProjection: MediaProjection? = null
    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.i(TAG, "MediaProjection stopped by system")
            FloatingSubtitleBridge.emitEvent(OverlayServiceEvent.StopRequested)
            teardownAndStopSelf()
        }
    }

    private var windowManager: WindowManager? = null
    private var overlayRoot: LinearLayout? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private var toolbarLayout: LinearLayout? = null
    private var modeBadgeView: TextView? = null
    private var bilingualToggleBtn: TextView? = null
    private var subtitleScrollView: ScrollView? = null
    private var subtitleFeedView: TextView? = null
    private var resizeHandleContainer: FrameLayout? = null
    private var rootBgDrawable: GradientDrawable? = null

    private var fontLevel = 1 // 0=小, 1=中, 2=大
    private var opacityLevel = 0 // 0=半透明(82%), 1=深黑(95%), 2=極簡透明(45%)
    private var translationOnlyMode = false
    private var toolbarVisible = true
    private var isUserScrollingSubtitle = false
    private var autoScrollToBottom = true
    private var lastRenderedContentKey = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        loadOverlayPrefs()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                FloatingSubtitleBridge.emitEvent(OverlayServiceEvent.StopRequested)
                teardownAndStopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val resultData = IntentCompat.getParcelableExtra(intent, EXTRA_RESULT_DATA, Intent::class.java)
                if (resultCode != Activity.RESULT_OK || resultData == null) {
                    FloatingSubtitleBridge.emitEvent(
                        OverlayServiceEvent.ProjectionFailed(localizedString(R.string.overlay_error_permission_denied))
                    )
                    teardownAndStopSelf()
                    return START_NOT_STICKY
                }
                startProjectionSession(resultCode, resultData)
            }
        }
        return START_NOT_STICKY
    }

    private fun startProjectionSession(resultCode: Int, resultData: Intent) {
        try {
            val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            } else {
                0
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), serviceType)
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to start foreground mediaProjection service", e)
            FloatingSubtitleBridge.emitEvent(
                OverlayServiceEvent.ProjectionFailed(e.message ?: localizedString(R.string.overlay_error_start_failed))
            )
            teardownAndStopSelf()
            return
        }

        // 釋放舊的 projection（若有）
        releaseProjectionOnly()

        try {
            val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = mgr.getMediaProjection(resultCode, resultData)
            if (projection == null) {
                FloatingSubtitleBridge.emitEvent(
                    OverlayServiceEvent.ProjectionFailed(localizedString(R.string.overlay_error_start_failed))
                )
                teardownAndStopSelf()
                return
            }
            projection.registerCallback(projectionCallback, Handler(Looper.getMainLooper()))
            mediaProjection = projection
            FloatingSubtitleBridge.setServiceRunning(true)

            if (Settings.canDrawOverlays(this)) {
                showOrUpdateOverlayWindow()
            }

            startObservingSubtitles()
            FloatingSubtitleBridge.emitEvent(OverlayServiceEvent.MediaProjectionReady(projection))
        } catch (e: Throwable) {
            Log.e(TAG, "getMediaProjection failed", e)
            FloatingSubtitleBridge.emitEvent(
                OverlayServiceEvent.ProjectionFailed(e.message ?: localizedString(R.string.overlay_error_start_failed))
            )
            teardownAndStopSelf()
        }
    }

    private fun startObservingSubtitles() {
        snapshotCollectJob?.cancel()
        snapshotCollectJob = serviceScope.launch {
            FloatingSubtitleBridge.snapshot.collect { snap ->
                renderSnapshot(snap)
            }
        }
        localeCollectJob?.cancel()
        localeCollectJob = serviceScope.launch {
            FloatingSubtitleBridge.localeVersion.collect {
                refreshOverlayLanguage()
            }
        }
    }

    private fun refreshOverlayLanguage() {
        bilingualToggleBtn?.text = localizedString(
            if (translationOnlyMode) R.string.overlay_btn_trans_only else R.string.overlay_btn_bilingual
        )
        lastRenderedContentKey = ""
        renderSnapshot(FloatingSubtitleBridge.snapshot.value)
        runCatching {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            mgr.notify(NOTIFICATION_ID, buildNotification())
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showOrUpdateOverlayWindow() {
        if (overlayRoot != null) return
        val wm = windowManager ?: return

        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val bg = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setStroke(dp(1), Color.argb(120, 56, 189, 248))
        }
        rootBgDrawable = bg

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = bg
            setPadding(dp(12), dp(8), dp(12), dp(4))
        }

        // 頂部極簡控制列（可一鍵隱藏變成純字幕條）
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(4)
            }
        }
        toolbarLayout = topBar

        val badge = TextView(this).apply {
            text = localizedString(R.string.overlay_badge_default)
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        modeBadgeView = badge
        topBar.addView(badge)

        fun makeActionChip(label: String, colorHex: String = "#CBD5E1", onClick: () -> Unit): TextView {
            return TextView(this).apply {
                text = label
                setTextColor(Color.parseColor(colorHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(7), dp(3), dp(7), dp(3))
                background = GradientDrawable().apply {
                    setColor(Color.argb(90, 30, 41, 59))
                    cornerRadius = dp(8).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginStart = dp(4)
                }
                setOnClickListener { onClick() }
            }
        }

        // 切換「雙語 / 僅譯文」
        val toggleBilingual = makeActionChip(
            label = localizedString(if (translationOnlyMode) R.string.overlay_btn_trans_only else R.string.overlay_btn_bilingual),
            colorHex = "#7DD3FC"
        ) {
            translationOnlyMode = !translationOnlyMode
            saveOverlayPrefs()
            bilingualToggleBtn?.text = localizedString(
                if (translationOnlyMode) R.string.overlay_btn_trans_only else R.string.overlay_btn_bilingual
            )
            renderSnapshot(FloatingSubtitleBridge.snapshot.value)
        }
        bilingualToggleBtn = toggleBilingual
        topBar.addView(toggleBilingual)

        // 切換字號
        topBar.addView(makeActionChip("Aa") {
            fontLevel = (fontLevel + 1) % 3
            saveOverlayPrefs()
            applyTypographyAndOpacity()
        })

        // 切換透明度
        topBar.addView(makeActionChip("◐") {
            opacityLevel = (opacityLevel + 1) % 3
            saveOverlayPrefs()
            applyTypographyAndOpacity()
        })

        // 回到主程式
        topBar.addView(makeActionChip("↗") {
            openMainActivity()
        })

        // 停止並關閉懸浮字幕
        topBar.addView(makeActionChip("✕", "#FCA5A5") {
            FloatingSubtitleBridge.emitEvent(OverlayServiceEvent.StopRequested)
            teardownAndStopSelf()
        })

        container.addView(topBar)

        // 中間可捲動多句字幕區（保留近期 15 句歷史＋底部即時草稿，開始講新一句時舊譯文不會消失）
        val minContentHeightPx = dp(72)
        val maxContentHeightPx = (resources.displayMetrics.heightPixels * 0.70f).toInt().coerceAtLeast(dp(260))
        val savedContentHeightPx = loadSavedContentHeightPx(defaultHeight = dp(156))
            .coerceIn(minContentHeightPx, maxContentHeightPx)

        val feedView = TextView(this).apply {
            setTextColor(Color.parseColor("#E2E8F0"))
            setLineSpacing(dp(2).toFloat(), 1.12f)
            setShadowLayer(3.5f, 0f, 1.5f, Color.BLACK)
            setPadding(0, dp(2), 0, dp(6))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        }
        subtitleFeedView = feedView

        val scrollView = ScrollView(this).apply {
            isVerticalScrollBarEnabled = true
            isScrollbarFadingEnabled = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                savedContentHeightPx
            )
            addView(feedView)
        }
        subtitleScrollView = scrollView
        container.addView(scrollView)

        // 底部微調高度把手（上下拖曳無段調整展示框高度並自動記憶）
        val handlePill = View(this).apply {
            background = GradientDrawable().apply {
                setColor(Color.argb(150, 125, 211, 252))
                cornerRadius = dp(2).toFloat()
            }
            layoutParams = FrameLayout.LayoutParams(dp(44), dp(4), Gravity.CENTER)
        }
        val resizeHandle = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(22)
            )
            addView(handlePill)
        }
        resizeHandleContainer = resizeHandle
        container.addView(resizeHandle)

        // 1. 頂部工具列按住拖曳 → 移動整個懸浮視窗位置
        var dragDownRawX = 0f
        var dragDownRawY = 0f
        var dragStartX = 0
        var dragStartY = 0
        var dragMoved = false

        val moveWindowListener = View.OnTouchListener { _, event ->
            val params = overlayParams ?: return@OnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragDownRawX = event.rawX
                    dragDownRawY = event.rawY
                    dragStartX = params.x
                    dragStartY = params.y
                    dragMoved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - dragDownRawX).toInt()
                    val dy = (event.rawY - dragDownRawY).toInt()
                    if (abs(dx) > dp(4) || abs(dy) > dp(4)) {
                        dragMoved = true
                        params.x = dragStartX + dx
                        params.y = dragStartY + dy
                        runCatching { wm.updateViewLayout(container, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (dragMoved) {
                        savePositionY(params.y)
                    }
                    true
                }
                else -> false
            }
        }
        topBar.setOnTouchListener(moveWindowListener)
        badge.setOnTouchListener(moveWindowListener)

        // 2. 中間字幕區保留原生 ScrollView 上下捲動；輕點（非滑動）切換隱藏/顯示工具列與高度把手
        var tapDownX = 0f
        var tapDownY = 0f
        scrollView.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    tapDownX = event.rawX
                    tapDownY = event.rawY
                    isUserScrollingSubtitle = true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isUserScrollingSubtitle = false
                    val dx = abs(event.rawX - tapDownX)
                    val dy = abs(event.rawY - tapDownY)
                    if (event.actionMasked == MotionEvent.ACTION_UP && dx < dp(6) && dy < dp(6)) {
                        toolbarVisible = !toolbarVisible
                        setChromeVisible(toolbarVisible)
                    } else {
                        val contentChild = (v as? ScrollView)?.getChildAt(0)
                        if (contentChild != null) {
                            autoScrollToBottom = (v.scrollY + v.height) >= (contentChild.height - dp(24))
                        }
                    }
                }
            }
            // 回傳 false 保留 ScrollView 原生捲動與慣性滑動
            false
        }

        // 3. 底部把手上下拖曳 → 無段微調字幕框高度並保存偏好
        var resizeDownRawY = 0f
        var resizeStartHeight = savedContentHeightPx
        resizeHandle.setOnTouchListener { _, event ->
            val sv = subtitleScrollView ?: return@setOnTouchListener false
            val svLp = sv.layoutParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    resizeDownRawY = event.rawY
                    resizeStartHeight = svLp.height.takeIf { it > 0 } ?: sv.height
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = (event.rawY - resizeDownRawY).toInt()
                    val nextHeight = (resizeStartHeight + dy).coerceIn(minContentHeightPx, maxContentHeightPx)
                    if (nextHeight != svLp.height) {
                        svLp.height = nextHeight
                        sv.layoutParams = svLp
                        overlayParams?.let { p -> runCatching { wm.updateViewLayout(container, p) } }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    saveContentHeightPx(svLp.height.coerceIn(minContentHeightPx, maxContentHeightPx))
                    true
                }
                else -> false
            }
        }

        val screenWidth = resources.displayMetrics.widthPixels
        val overlayWidth = (screenWidth * 0.94f).toInt().coerceAtMost(dp(560))
        val defaultY = loadSavedPositionY(defaultY = (resources.displayMetrics.heightPixels * 0.62f).toInt())

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            overlayWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = 0
            y = defaultY
        }

        overlayRoot = container
        overlayParams = params
        autoScrollToBottom = true
        lastRenderedContentKey = ""
        applyTypographyAndOpacity()
        renderSnapshot(FloatingSubtitleBridge.snapshot.value)

        runCatching {
            wm.addView(container, params)
        }.onFailure { err ->
            Log.e(TAG, "Failed to add floating overlay window", err)
            overlayRoot = null
            overlayParams = null
        }
    }

    private fun applyTypographyAndOpacity() {
        val baseSp = when (fontLevel) {
            0 -> 14.5f
            2 -> 20.5f
            else -> 17.0f
        }
        subtitleFeedView?.setTextSize(TypedValue.COMPLEX_UNIT_SP, baseSp)

        val (bgAlpha, strokeAlpha) = when (opacityLevel) {
            1 -> 242 to 150 // 深黑高對比
            2 -> 115 to 45  // 極簡透明（看片不遮擋）
            else -> 210 to 110 // 標準半透明
        }
        rootBgDrawable?.setColor(Color.argb(bgAlpha, 11, 15, 23))
        rootBgDrawable?.setStroke(
            (1 * resources.displayMetrics.density).toInt().coerceAtLeast(1),
            Color.argb(strokeAlpha, 56, 189, 248)
        )
    }

    private fun setChromeVisible(visible: Boolean) {
        val vis = if (visible) View.VISIBLE else View.GONE
        toolbarLayout?.visibility = vis
        resizeHandleContainer?.visibility = vis
    }

    private fun renderSnapshot(snap: FloatingSubtitleSnapshot) {
        val badgeView = modeBadgeView ?: return
        val feedView = subtitleFeedView ?: return

        val badgeText = buildString {
            append(snap.modeLabel.ifBlank { localizedString(R.string.overlay_badge_default) })
            snap.freeRemainingSeconds?.let { rem ->
                append(" · ")
                append(String.format(Locale.US, "%02d:%02d", rem / 60, rem % 60))
            }
        }
        badgeView.text = badgeText

        val builder = SpannableStringBuilder()

        fun appendStyled(
            text: String,
            color: Int,
            bold: Boolean = false,
            italic: Boolean = false,
            relativeSize: Float = 1.0f
        ) {
            if (text.isEmpty()) return
            val start = builder.length
            builder.append(text)
            val end = builder.length
            builder.setSpan(ForegroundColorSpan(color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (bold && italic) {
                builder.setSpan(StyleSpan(Typeface.BOLD_ITALIC), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            } else if (bold) {
                builder.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            } else if (italic) {
                builder.setSpan(StyleSpan(Typeface.ITALIC), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (relativeSize != 1.0f) {
                builder.setSpan(RelativeSizeSpan(relativeSize), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }

        val items = snap.items
        val draft = snap.currentDraftText.trim()

        if (items.isEmpty() && draft.isEmpty() && !snap.freeLimitReached) {
            appendStyled(
                text = localizedString(R.string.overlay_waiting_audio),
                color = Color.parseColor("#94A3B8"),
                relativeSize = 0.85f
            )
        } else {
            val lastIdx = items.lastIndex
            var blockCount = 0
            var hasPendingTranslationInTransOnly = false

            items.forEachIndexed { idx, item ->
                val isNewest = idx == lastIdx
                val srcColor = if (isNewest) Color.parseColor("#F1F5F9") else Color.parseColor("#94A3B8")
                val transColor = if (isNewest) Color.parseColor("#7DD3FC") else Color.parseColor("#5BB5E5")

                if (snap.isRecordOnly || item.isRecordOnly) {
                    if (item.sourceText.isNotBlank()) {
                        if (blockCount > 0) builder.append("\n\n")
                        appendStyled(item.sourceText, color = srcColor, bold = isNewest)
                        blockCount++
                    }
                } else if (translationOnlyMode) {
                    // 僅譯文模式：只堆疊純譯文，隱藏原文（翻譯完成／串流中皆只顯示譯文，絕不夾雜外語原文）
                    val hasTrans = item.translatedText.isNotBlank()
                    if (hasTrans) {
                        if (blockCount > 0) builder.append("\n\n")
                        val line = if (item.isTranslating) "${item.translatedText} ▍" else item.translatedText
                        appendStyled(line, color = transColor, bold = true)
                        blockCount++
                    } else if (item.isTranslating) {
                        hasPendingTranslationInTransOnly = true
                    }
                } else {
                    // 雙語模式：每一句原文＋譯文依序保留，捲動可完整回看多句
                    if (blockCount > 0) builder.append("\n\n")
                    if (item.sourceText.isNotBlank()) {
                        appendStyled(item.sourceText, color = srcColor, relativeSize = 0.84f)
                    }
                    if (item.translatedText.isNotBlank()) {
                        builder.append("\n")
                        val line = if (item.isTranslating) "${item.translatedText} ▍" else item.translatedText
                        appendStyled(line, color = transColor, bold = true)
                    } else if (item.isTranslating) {
                        builder.append("\n")
                        appendStyled(
                            text = localizedString(R.string.main_translating),
                            color = Color.parseColor("#7D93AC"),
                            italic = true,
                            relativeSize = 0.84f
                        )
                    }
                    blockCount++
                }
            }

            // 僅譯文模式下：有新句等待翻譯或正在說話時，只顯示簡短狀態提示（不出現原文），翻譯出字後自動消失
            if (translationOnlyMode && !snap.isRecordOnly) {
                if (hasPendingTranslationInTransOnly) {
                    if (blockCount > 0) builder.append("\n\n")
                    appendStyled(
                        text = "… ${localizedString(R.string.main_translating)}",
                        color = Color.parseColor("#94A3B8"),
                        italic = true,
                        relativeSize = 0.84f
                    )
                    blockCount++
                } else if (draft.isNotEmpty()) {
                    if (blockCount > 0) builder.append("\n\n")
                    appendStyled(
                        text = "● ${localizedString(R.string.overlay_listening_live)}",
                        color = Color.parseColor("#94A3B8"),
                        italic = true,
                        relativeSize = 0.84f
                    )
                    blockCount++
                }
            } else if (draft.isNotEmpty()) {
                // 雙語／純記錄模式：正在說話中的即時草稿附加在最下方，不會抹除上方已翻好的譯文
                if (blockCount > 0) builder.append("\n\n")
                appendStyled(
                    text = "● $draft",
                    color = Color.parseColor("#9AA4B2"),
                    italic = true,
                    relativeSize = 0.84f
                )
                blockCount++
            }

            if (snap.freeLimitReached) {
                if (blockCount > 0) builder.append("\n\n")
                appendStyled(
                    text = localizedString(R.string.paywall_free_limit_banner),
                    color = Color.parseColor("#FDE68A"),
                    bold = true,
                    relativeSize = 0.86f
                )
                toolbarVisible = true
                setChromeVisible(true)
            }
        }

        val totalTransLen = items.sumOf { it.translatedText.length }
        val translatingCount = items.count { it.isTranslating }
        val draftKey = if (translationOnlyMode && !snap.isRecordOnly) {
            if (draft.isNotEmpty()) "1" else "0"
        } else {
            draft
        }
        val renderedKey = "${items.size}|${items.lastOrNull()?.id}|$totalTransLen|$translatingCount|$draftKey|${snap.freeLimitReached}|$translationOnlyMode"
        feedView.text = builder

        if (renderedKey != lastRenderedContentKey) {
            lastRenderedContentKey = renderedKey
            if (autoScrollToBottom && !isUserScrollingSubtitle) {
                subtitleScrollView?.post {
                    val sv = subtitleScrollView ?: return@post
                    val child = sv.getChildAt(0) ?: return@post
                    val maxScrollY = (child.height - sv.height).coerceAtLeast(0)
                    sv.scrollTo(0, maxScrollY)
                }
            }
        }
    }

    private fun openMainActivity() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        }
        startActivity(intent)
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                localizedString(R.string.overlay_notif_channel),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                setShowBadge(false)
            }
            mgr.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openPending = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopPending = PendingIntent.getService(
            this,
            2,
            Intent(this, MediaProjectionOverlayService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(localizedString(R.string.overlay_notif_title))
            .setContentText(localizedString(R.string.overlay_notif_text))
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openPending)
            .addAction(0, localizedString(R.string.overlay_notif_stop), stopPending)
            .build()
    }

    private fun removeOverlayWindow() {
        val root = overlayRoot ?: return
        runCatching { windowManager?.removeView(root) }
        overlayRoot = null
        overlayParams = null
        toolbarLayout = null
        modeBadgeView = null
        bilingualToggleBtn = null
        subtitleScrollView = null
        subtitleFeedView = null
        resizeHandleContainer = null
        rootBgDrawable = null
    }

    private fun releaseProjectionOnly() {
        val proj = mediaProjection ?: return
        mediaProjection = null
        runCatching { proj.unregisterCallback(projectionCallback) }
        runCatching { proj.stop() }
    }

    private fun teardownAndStopSelf() {
        snapshotCollectJob?.cancel()
        snapshotCollectJob = null
        localeCollectJob?.cancel()
        localeCollectJob = null
        removeOverlayWindow()
        releaseProjectionOnly()
        FloatingSubtitleBridge.setServiceRunning(false)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun loadOverlayPrefs() {
        val p = getSharedPreferences(PREFS_OVERLAY, Context.MODE_PRIVATE)
        fontLevel = p.getInt(KEY_FONT_LEVEL, 1).coerceIn(0, 2)
        opacityLevel = p.getInt(KEY_OPACITY_LEVEL, 0).coerceIn(0, 2)
        translationOnlyMode = p.getBoolean(KEY_TRANSLATION_ONLY, false)
    }

    private fun saveOverlayPrefs() {
        getSharedPreferences(PREFS_OVERLAY, Context.MODE_PRIVATE).edit()
            .putInt(KEY_FONT_LEVEL, fontLevel)
            .putInt(KEY_OPACITY_LEVEL, opacityLevel)
            .putBoolean(KEY_TRANSLATION_ONLY, translationOnlyMode)
            .apply()
    }

    private fun loadSavedPositionY(defaultY: Int): Int {
        return getSharedPreferences(PREFS_OVERLAY, Context.MODE_PRIVATE)
            .getInt(KEY_POS_Y, defaultY)
    }

    private fun savePositionY(y: Int) {
        getSharedPreferences(PREFS_OVERLAY, Context.MODE_PRIVATE).edit()
            .putInt(KEY_POS_Y, y)
            .apply()
    }

    private fun loadSavedContentHeightPx(defaultHeight: Int): Int {
        return getSharedPreferences(PREFS_OVERLAY, Context.MODE_PRIVATE)
            .getInt(KEY_CONTENT_HEIGHT_PX, defaultHeight)
    }

    private fun saveContentHeightPx(heightPx: Int) {
        getSharedPreferences(PREFS_OVERLAY, Context.MODE_PRIVATE).edit()
            .putInt(KEY_CONTENT_HEIGHT_PX, heightPx)
            .apply()
    }

    override fun onDestroy() {
        super.onDestroy()
        snapshotCollectJob?.cancel()
        localeCollectJob?.cancel()
        removeOverlayWindow()
        releaseProjectionOnly()
        FloatingSubtitleBridge.setServiceRunning(false)
        serviceScope.cancel()
    }
}

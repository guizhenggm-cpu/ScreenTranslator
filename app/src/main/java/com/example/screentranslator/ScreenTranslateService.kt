package com.example.screentranslator

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.RequiresApi
import androidx.core.widget.TextViewCompat
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.abs

class ScreenTranslateService : AccessibilityService() {

    private lateinit var windowManager: WindowManager
    private lateinit var prefs: SharedPreferences
    private lateinit var rootFloatingView: FrameLayout
    private lateinit var expandedBar: LinearLayout
    private lateinit var collapsedBubble: TextView
    private lateinit var barParams: WindowManager.LayoutParams

    private var overlayResultLayout: FrameLayout? = null

    private var isAutoMode = false
    private var isJapaneseMode = false
    private var isZhModelReady = false
    private var isJpModelReady = false
    private var isCapturing = false
    private var lastTextSignature = ""
    private var lastCaptureTimeMs = 0L

    private val handler = Handler(Looper.getMainLooper())
    private val networkExecutor = Executors.newCachedThreadPool()
    private val translationCache = ConcurrentHashMap<String, String>()

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { sp, key ->
        if (key == "source_lang") {
            isJapaneseMode = sp.getString("source_lang", "zh") == "ja"
            handler.post {
                if (::collapsedBubble.isInitialized) {
                    collapsedBubble.text = if (isJapaneseMode) "日" else "中"
                }
                lastTextSignature = ""
                removeOverlayResult()
                ensureOfflineModelReady(isJapaneseMode)
            }
        }
    }

    private val autoScanRunnable = Runnable {
        if (isAutoMode && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            captureAndTranslate(isAutoTrigger = true)
        }
    }

    private val followUpScanRunnable = Runnable {
        if (isAutoMode && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            captureAndTranslate(isAutoTrigger = true)
        }
    }

    private val zhRecognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }
    private val jpRecognizer by lazy {
        TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
    }

    private val zhOfflineTranslator by lazy {
        Translation.getClient(
            TranslatorOptions.Builder()
                .setSourceLanguage(TranslateLanguage.CHINESE)
                .setTargetLanguage(TranslateLanguage.VIETNAMESE)
                .build()
        )
    }
    private val jpOfflineTranslator by lazy {
        Translation.getClient(
            TranslatorOptions.Builder()
                .setSourceLanguage(TranslateLanguage.JAPANESE)
                .setTargetLanguage(TranslateLanguage.VIETNAMESE)
                .build()
        )
    }

    private val ignoredSingleChars = setOf("一", "二", "三", "丨", "十", "口", "人", "八", "厂", "卜", "乂")

    private val cnGameGlossary = mapOf(
        "阳间斗技" to "Dương Gian Đấu Kỹ",
        "式神" to "Thức Thần",
        "阵容" to "Đội hình",
        "阵容排行" to "Xếp hạng đội hình",
        "完整阵容" to "Đội hình đầy đủ",
        "阵容推荐" to "Gợi ý đội hình",
        "对局查询" to "Tra cứu đối đầu",
        "主播攻略" to "Streamer & Hướng dẫn",
        "模拟对战" to "Đấu mô phỏng",
        "模拟" to "Mô phỏng",
        "推荐" to "Gợi ý",
        "助手" to "Trợ lý",
        "战报" to "Chiến báo",
        "我的" to "Của tôi",
        "名仕以上" to "Danh Sĩ trở lên",
        "名仕" to "Danh Sĩ",
        "大名仕" to "Đại Danh Sĩ",
        "强度" to "Sức mạnh",
        "胜率" to "Tỷ lệ thắng",
        "选用" to "Tỷ lệ chọn",
        "选用率" to "Tỷ lệ chọn",
        "受制于" to "Bị khắc chế bởi",
        "御魂" to "Ngự Hồn",
        "斗技" to "Đấu Kỹ",
        "先手" to "Tiên thủ",
        "后手" to "Hậu thủ",
        "场次" to "Số trận"
    )

    @SuppressLint("ClickableViewAccessibility")
    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        prefs = getSharedPreferences("ScreenTranslatorPrefs", MODE_PRIVATE)
        isJapaneseMode = prefs.getString("source_lang", "zh") == "ja"
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        ensureOfflineModelReady(isJapaneseMode)

        rootFloatingView = object : FrameLayout(this) {
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                if (ev.action == MotionEvent.ACTION_OUTSIDE && isAutoMode) {
                    scheduleAutoRescan(primaryDelayMs = 1100L, withFollowUp = true)
                }
                return super.dispatchTouchEvent(ev)
            }
        }

        expandedBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(12, 8, 12, 8)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E6222222"))
                cornerRadius = 50f
            }
        }

        val btnAuto = createCircleButton("AUTO", "#555555")
        val btnScan = createCircleButton("Dịch", "#1E88E5")
        val btnClear = createCircleButton("Xóa", "#555555")
        val btnHide = createCircleButton("Ẩn", "#555555")
        val btnClose = createCircleButton("✕", "#D32F2F")

        collapsedBubble = TextView(this).apply {
            text = if (isJapaneseMode) "日" else "中"
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
            visibility = View.GONE
            alpha = 0.72f
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#CC1E1E1E"))
                setStroke(3, Color.parseColor("#88FFFFFF"))
                cornerRadii = floatArrayOf(54f, 54f, 0f, 0f, 0f, 0f, 54f, 54f)
            }
            layoutParams = FrameLayout.LayoutParams(92, 108)
        }

        btnAuto.setOnClickListener {
            isAutoMode = !isAutoMode
            val bg = btnAuto.background as GradientDrawable
            cancelAutoTimers()

            if (isAutoMode) {
                bg.setColor(Color.parseColor("#2E7D32"))
                updateCollapsedIndicator(true)
                lastTextSignature = ""
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    captureAndTranslate(isAutoTrigger = false)
                }
            } else {
                bg.setColor(Color.parseColor("#555555"))
                updateCollapsedIndicator(false)
            }
        }

        btnScan.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                lastTextSignature = ""
                captureAndTranslate(isAutoTrigger = false)
            } else {
                Toast.makeText(this, "Cần Android 11 trở lên", Toast.LENGTH_SHORT).show()
            }
        }

        btnClear.setOnClickListener {
            isAutoMode = false
            (btnAuto.background as GradientDrawable).setColor(Color.parseColor("#555555"))
            updateCollapsedIndicator(false)
            cancelAutoTimers()
            lastTextSignature = ""
            removeOverlayResult()
        }

        btnHide.setOnClickListener {
            expandedBar.visibility = View.GONE
            collapsedBubble.visibility = View.VISIBLE
            updateCollapsedIndicator(isAutoMode)
            barParams.gravity = Gravity.TOP or Gravity.END
            barParams.x = 0
            windowManager.updateViewLayout(rootFloatingView, barParams)
        }

        btnClose.setOnClickListener {
            isAutoMode = false
            cancelAutoTimers()
            removeOverlayResult()
            disableSelf()
        }

        expandedBar.addView(btnAuto)
        expandedBar.addView(btnScan)
        expandedBar.addView(btnClear)
        expandedBar.addView(btnHide)
        expandedBar.addView(btnClose)

        rootFloatingView.addView(expandedBar)
        rootFloatingView.addView(collapsedBubble)

        barParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 20
            y = 140
        }

        attachDragListener(expandedBar, isCollapsedButton = false)
        attachDragListener(collapsedBubble, isCollapsedButton = true)

        windowManager.addView(rootFloatingView, barParams)
    }

    private fun ensureOfflineModelReady(useJp: Boolean) {
        if (useJp && !isJpModelReady) {
            jpOfflineTranslator.downloadModelIfNeeded(DownloadConditions.Builder().build())
                .addOnSuccessListener { isJpModelReady = true }
        } else if (!useJp && !isZhModelReady) {
            zhOfflineTranslator.downloadModelIfNeeded(DownloadConditions.Builder().build())
                .addOnSuccessListener { isZhModelReady = true }
        }
    }

    private fun scheduleAutoRescan(primaryDelayMs: Long, withFollowUp: Boolean) {
        handler.removeCallbacks(autoScanRunnable)
        handler.removeCallbacks(followUpScanRunnable)
        handler.postDelayed(autoScanRunnable, primaryDelayMs)
        if (withFollowUp) {
            handler.postDelayed(followUpScanRunnable, primaryDelayMs + 1300L)
        }
    }

    private fun cancelAutoTimers() {
        handler.removeCallbacks(autoScanRunnable)
        handler.removeCallbacks(followUpScanRunnable)
    }

    private fun updateCollapsedIndicator(activeAuto: Boolean) {
        val bg = collapsedBubble.background as? GradientDrawable ?: return
        if (activeAuto) {
            bg.setStroke(4, Color.parseColor("#4CAF50"))
            collapsedBubble.alpha = 0.88f
        } else {
            bg.setStroke(3, Color.parseColor("#88FFFFFF"))
            collapsedBubble.alpha = 0.72f
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragListener(targetView: View, isCollapsedButton: Boolean) {
        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        var isDragging = false

        targetView.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = barParams.x
                    initY = barParams.y
                    touchX = event.rawX
                    touchY = event.rawY
                    isDragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - touchX
                    val dy = event.rawY - touchY
                    if (abs(dx) > 12 || abs(dy) > 12) {
                        isDragging = true
                    }
                    if (isDragging) {
                        barParams.x = if (isCollapsedButton) 0 else (initX - dx.toInt()).coerceAtLeast(0)
                        barParams.y = (initY + dy.toInt()).coerceAtLeast(0)
                        windowManager.updateViewLayout(rootFloatingView, barParams)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!isDragging && isCollapsedButton) {
                        collapsedBubble.visibility = View.GONE
                        expandedBar.visibility = View.VISIBLE
                        barParams.x = 20
                        windowManager.updateViewLayout(rootFloatingView, barParams)
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun createCircleButton(label: String, hexColor: String): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding(18, 12, 18, 12)
            background = GradientDrawable().apply {
                setColor(Color.parseColor(hexColor))
                cornerRadius = 40f
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(6, 0, 6, 0)
            }
        }
    }

    private fun getStatusBarHeight(): Int {
        val resId = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (resId > 0) resources.getDimensionPixelSize(resId) else 90
    }
    private fun hasTargetScript(text: String, useJp: Boolean): Boolean {
        return if (useJp) {
            text.any {
                val script = Character.UnicodeScript.of(it.code)
                script == Character.UnicodeScript.HIRAGANA ||
                    script == Character.UnicodeScript.KATAKANA ||
                    script == Character.UnicodeScript.HAN
            }
        } else {
            text.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN }
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun captureAndTranslate(isAutoTrigger: Boolean) {
        if (isCapturing) return

        val now = System.currentTimeMillis()
        val elapsed = now - lastCaptureTimeMs
        if (isAutoTrigger && elapsed < 1150L) {
            handler.removeCallbacks(autoScanRunnable)
            handler.postDelayed(autoScanRunnable, 1150L - elapsed)
            return
        }

        isCapturing = true
        lastCaptureTimeMs = now
        val useJpSnapshot = prefs.getString("source_lang", "zh") == "ja"
        isJapaneseMode = useJpSnapshot

        val existingOverlay = overlayResultLayout
        if (!isAutoTrigger) {
            removeOverlayResult()
        } else {
            existingOverlay?.visibility = View.INVISIBLE
        }
        rootFloatingView.visibility = View.INVISIBLE

        rootFloatingView.postDelayed({
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                Executors.newSingleThreadExecutor(),
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val hwBuffer = screenshot.hardwareBuffer
                        val bitmap = Bitmap.wrapHardwareBuffer(hwBuffer, screenshot.colorSpace)
                            ?.copy(Bitmap.Config.ARGB_8888, false)
                        hwBuffer.close()

                        rootFloatingView.post { rootFloatingView.visibility = View.VISIBLE }
                        if (bitmap != null) {
                            processImage(bitmap, isAutoTrigger, useJpSnapshot)
                        } else {
                            rootFloatingView.post {
                                if (overlayResultLayout === existingOverlay) {
                                    existingOverlay?.visibility = View.VISIBLE
                                }
                            }
                            isCapturing = false
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        rootFloatingView.post {
                            rootFloatingView.visibility = View.VISIBLE
                            if (overlayResultLayout === existingOverlay) {
                                existingOverlay?.visibility = View.VISIBLE
                            }
                        }
                        isCapturing = false
                    }
                }
            )
        }, 70)
    }

    private fun processImage(bitmap: Bitmap, isAutoTrigger: Boolean, useJp: Boolean) {
        val statusBarH = getStatusBarHeight()
        val image = InputImage.fromBitmap(bitmap, 0)
        val recognizer = if (useJp) jpRecognizer else zhRecognizer
        val langTag = if (useJp) "ja" else "zh"

        recognizer.process(image)
            .addOnSuccessListener { visionText ->
                isCapturing = false

                val currentSignature = langTag + ":" + visionText.textBlocks.flatMap { it.lines }
                    .filter { line ->
                        val box = line.boundingBox
                        box != null && box.bottom > statusBarH + 16 && hasTargetScript(line.text, useJp)
                    }
                    .joinToString("|") { line ->
                        "${line.text.trim()}@${(line.boundingBox?.top ?: 0) / 12}"
                    }

                rootFloatingView.post {
                    if (isAutoTrigger && currentSignature == lastTextSignature && overlayResultLayout != null) {
                        overlayResultLayout?.visibility = View.VISIBLE
                        return@post
                    }
                    lastTextSignature = currentSignature
                    removeOverlayResult()
                    renderInPlaceOverlay(visionText.textBlocks, bitmap, statusBarH, useJp)
                }
            }
            .addOnFailureListener {
                rootFloatingView.post {
                    overlayResultLayout?.visibility = View.VISIBLE
                }
                isCapturing = false
            }
    }

    private fun renderInPlaceOverlay(
        blocks: List<Text.TextBlock>,
        screenBitmap: Bitmap,
        statusBarH: Int,
        useJp: Boolean
    ) {
        if (blocks.isEmpty()) return

        val container = FrameLayout(this)

        val overlayParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                fitInsetsTypes = 0
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        overlayResultLayout = container
        windowManager.addView(container, overlayParams)

        container.post {
            if (overlayResultLayout !== container) return@post
            val loc = IntArray(2)
            container.getLocationOnScreen(loc)
            val offsetX = loc[0]
            val offsetY = loc[1]

            populateOverlayBoxes(container, blocks, screenBitmap, offsetX, offsetY, statusBarH, useJp)
        }
    }

    private fun isLightBackground(bitmap: Bitmap, box: Rect): Boolean {
        val points = listOf(
            Pair(box.centerX(), box.top - 2),
            Pair(box.centerX(), box.bottom + 2),
            Pair(box.right + 2, box.centerY())
        )
        var total = 0.0
        for ((px, py) in points) {
            val x = px.coerceIn(0, bitmap.width - 1)
            val y = py.coerceIn(0, bitmap.height - 1)
            val pixel = bitmap.getPixel(x, y)
            total += Color.red(pixel) * 0.299 + Color.green(pixel) * 0.587 + Color.blue(pixel) * 0.114
        }
        return (total / points.size) > 140.0
    }

    private fun populateOverlayBoxes(
        container: FrameLayout,
        blocks: List<Text.TextBlock>,
        screenBitmap: Bitmap,
        offsetX: Int,
        offsetY: Int,
        statusBarH: Int,
        useJp: Boolean
    ) {
        val screenW = screenBitmap.width
        val langPrefix = if (useJp) "ja:" else "zh:"

        for (block in blocks) {
            for (line in block.lines) {
                val box = line.boundingBox ?: continue
                val rawText = line.text.trim()

                if (box.bottom <= statusBarH + 16) continue
                if (!hasTargetScript(rawText, useJp)) continue
                if (rawText.length == 1 && rawText in ignoredSingleChars) continue

                val isLightBg = isLightBackground(screenBitmap, box)

                if (!useJp) {
                    val cleanKey = rawText.replace(Regex("[↓↑↕<>\\s]"), "")
                    val exactMatch = cnGameGlossary[rawText] ?: cnGameGlossary[cleanKey]
                    if (exactMatch != null) {
                        addTranslatedBox(container, exactMatch, box, isLightBg, offsetX, offsetY, screenW)
                        continue
                    }
                }

                val cacheKey = langPrefix + rawText
                val cached = translationCache[cacheKey]
                if (cached != null) {
                    addTranslatedBox(container, cached, box, isLightBg, offsetX, offsetY, screenW)
                    continue
                }

                translateOnline(
                    text = rawText,
                    useJp = useJp,
                    onSuccess = { onlineText ->
                        if (overlayResultLayout !== container) return@translateOnline
                        translationCache[cacheKey] = onlineText
                        addTranslatedBox(container, onlineText, box, isLightBg, offsetX, offsetY, screenW)
                    },
                    onFailure = {
                        val isReady = if (useJp) isJpModelReady else isZhModelReady
                        if (isReady) {
                            val offlineClient = if (useJp) jpOfflineTranslator else zhOfflineTranslator
                            offlineClient.translate(rawText)
                                .addOnSuccessListener { offlineText ->
                                    if (overlayResultLayout !== container) return@addOnSuccessListener
                                    translationCache[cacheKey] = offlineText
                                    addTranslatedBox(container, offlineText, box, isLightBg, offsetX, offsetY, screenW)
                                }
                        }
                    }
                )
            }
        }
    }

    private fun translateOnline(
        text: String,
        useJp: Boolean,
        onSuccess: (String) -> Unit,
        onFailure: () -> Unit
    ) {
        networkExecutor.execute {
            var conn: HttpURLConnection? = null
            try {
                val sl = if (useJp) "ja" else "zh-CN"
                val encoded = URLEncoder.encode(text, "UTF-8")
                val urlStr = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=$sl&tl=vi&dt=t&q=$encoded"
                conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    setRequestProperty("User-Agent", "Mozilla/5.0")
                    connectTimeout = 4000
                    readTimeout = 4000
                }

                if (conn.responseCode == 200) {
                    val response = conn.inputStream.bufferedReader().use { it.readText() }
                    val jsonArray = JSONArray(response).getJSONArray(0)
                    val sb = StringBuilder()
                    for (i in 0 until jsonArray.length()) {
                        sb.append(jsonArray.getJSONArray(i).getString(0))
                    }
                    val translated = sb.toString().trim()
                    if (translated.isNotBlank()) {
                        handler.post { onSuccess(translated) }
                        return@execute
                    }
                }
                handler.post { onFailure() }
            } catch (_: Exception) {
                handler.post { onFailure() }
            } finally {
                conn?.disconnect()
            }
        }
    }

    private fun addTranslatedBox(
        container: FrameLayout,
        textStr: String,
        box: Rect,
        isLightBg: Boolean,
        offsetX: Int,
        offsetY: Int,
        screenW: Int
    ) {
        val leftPos = (box.left - offsetX - 4).coerceAtLeast(0)
        val topPos = (box.top - offsetY - 2).coerceAtLeast(0)
        val maxAvailW = (screenW - leftPos - 6).coerceAtLeast(60)
        val boxW = (box.width() + 26).coerceIn(64, maxAvailW)
        val boxH = (box.height() + 8).coerceAtLeast(30)

        val label = TextView(this).apply {
            text = textStr
            gravity = Gravity.CENTER_VERTICAL
            maxLines = if (boxH > 64) 2 else 1
            setPadding(8, 1, 8, 1)
            setTextColor(if (isLightBg) Color.parseColor("#111111") else Color.WHITE)
            background = GradientDrawable().apply {
                setColor(if (isLightBg) Color.parseColor("#F5FFFFFF") else Color.parseColor("#F0141414"))
                setStroke(1, if (isLightBg) Color.parseColor("#999999") else Color.parseColor("#444444"))
                cornerRadius = 6f
            }
            TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                this, 6, 13, 1, TypedValue.COMPLEX_UNIT_SP
            )
        }

        val lp = FrameLayout.LayoutParams(boxW, boxH).apply {
            leftMargin = leftPos
            topMargin = topPos
        }
        container.addView(label, lp)
    }

    private fun removeOverlayResult() {
        overlayResultLayout?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {}
            overlayResultLayout = null
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!isAutoMode || event == null) return
        if (event.packageName?.toString() == packageName) return

        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                removeOverlayResult()
                lastTextSignature = ""
                scheduleAutoRescan(primaryDelayMs = 750L, withFollowUp = false)
            }
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                removeOverlayResult()
                lastTextSignature = ""
                scheduleAutoRescan(primaryDelayMs = 800L, withFollowUp = true)
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                scheduleAutoRescan(primaryDelayMs = 950L, withFollowUp = false)
            }
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        if (::prefs.isInitialized) {
            prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        }
        cancelAutoTimers()
        removeOverlayResult()
        if (::rootFloatingView.isInitialized) {
            try {
                windowManager.removeView(rootFloatingView)
            } catch (_: Exception) {}
        }
    }
}

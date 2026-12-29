package com.example.screentranslator

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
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
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import java.util.concurrent.Executors

class ScreenTranslateService : AccessibilityService() {

    private lateinit var windowManager: WindowManager
    private lateinit var controlBar: LinearLayout
    private var overlayResultLayout: FrameLayout? = null

    private var isAutoMode = false
    private val handler = Handler(Looper.getMainLooper())
    private val autoTranslateRunnable = Runnable {
        if (isAutoMode && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            captureAndTranslate()
        }
    }

    private val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    private val translator = Translation.getClient(
        TranslatorOptions.Builder()
            .setSourceLanguage(TranslateLanguage.CHINESE)
            .setTargetLanguage(TranslateLanguage.VIETNAMESE)
            .build()
    )

    private val gameGlossary = mapOf(
        "式神" to "Shikigami",
        "阵容" to "Đội hình",
        "助手" to "Trợ lý",
        "战报" to "Báo cáo trận đấu",
        "我的" to "Của tôi",
        "名仕以上" to "Danh Sĩ trở lên",
        "名仕" to "Danh Sĩ",
        "大名仕" to "Đại Danh Sĩ",
        "胜率" to "Tỷ lệ thắng",
        "选用" to "Tỷ lệ chọn",
        "受制于" to "Bị khắc chế bởi",
        "御魂" to "Ngự Hồn",
        "斗技" to "Đấu Kỹ",
        "先手" to "Tiên thủ",
        "后手" to "Hậu thủ"
    )

    @SuppressLint("ClickableViewAccessibility")
    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        controlBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(16, 10, 16, 10)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E6222222"))
                cornerRadius = 50f
            }
        }

        val btnAuto = createCircleButton("AUTO", "#555555")
        val btnScan = createCircleButton("Dịch", "#1E88E5")
        val btnClear = createCircleButton("Ẩn", "#555555")
        val btnClose = createCircleButton("✕", "#D32F2F")

        btnAuto.setOnClickListener {
            isAutoMode = !isAutoMode
            val bg = btnAuto.background as GradientDrawable
            if (isAutoMode) {
                bg.setColor(Color.parseColor("#2E7D32"))
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) captureAndTranslate()
            } else {
                bg.setColor(Color.parseColor("#555555"))
                handler.removeCallbacks(autoTranslateRunnable)
            }
        }

        btnScan.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                captureAndTranslate()
            } else {
                Toast.makeText(this, "Cần Android 11 trở lên", Toast.LENGTH_SHORT).show()
            }
        }

        btnClear.setOnClickListener {
            isAutoMode = false
            (btnAuto.background as GradientDrawable).setColor(Color.parseColor("#555555"))
            removeOverlayResult()
        }

        btnClose.setOnClickListener {
            isAutoMode = false
            removeOverlayResult()
            disableSelf()
        }

        controlBar.addView(btnAuto)
        controlBar.addView(btnScan)
        controlBar.addView(btnClear)
        controlBar.addView(btnClose)

        val barParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 90
        }

        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        controlBar.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = barParams.x
                    initY = barParams.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    barParams.x = initX + (event.rawX - touchX).toInt()
                    barParams.y = initY + (event.rawY - touchY).toInt()
                    windowManager.updateViewLayout(controlBar, barParams)
                    true
                }
                else -> false
            }
        }

        windowManager.addView(controlBar, barParams)
    }

    private fun createCircleButton(label: String, hexColor: String): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding(22, 14, 22, 14)
            background = GradientDrawable().apply {
                setColor(Color.parseColor(hexColor))
                cornerRadius = 40f
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(8, 0, 8, 0)
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun captureAndTranslate() {
        removeOverlayResult()
        controlBar.visibility = View.INVISIBLE

        controlBar.postDelayed({
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                Executors.newSingleThreadExecutor(),
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val hwBuffer = screenshot.hardwareBuffer
                        val bitmap = Bitmap.wrapHardwareBuffer(hwBuffer, screenshot.colorSpace)
                            ?.copy(Bitmap.Config.ARGB_8888, false)
                        hwBuffer.close()

                        controlBar.post { controlBar.visibility = View.VISIBLE }
                        if (bitmap != null) {
                            processImage(bitmap)
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        controlBar.post { controlBar.visibility = View.VISIBLE }
                    }
                }
            )
        }, 100)
    }

    private fun processImage(bitmap: Bitmap) {
        val image = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(image)
            .addOnSuccessListener { visionText ->
                controlBar.post {
                    renderInPlaceOverlay(visionText.textBlocks, bitmap)
                }
            }
    }

    private fun renderInPlaceOverlay(blocks: List<Text.TextBlock>, screenBitmap: Bitmap) {
        if (blocks.isEmpty()) return

        val container = FrameLayout(this)

        for (block in blocks) {
            for (line in block.lines) {
                val box = line.boundingBox ?: continue
                val rawText = line.text.trim()

                if (!rawText.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN }) {
                    continue
                }

                val sampleX = (box.left - 4).coerceIn(0, screenBitmap.width - 1)
                val sampleY = box.centerY().coerceIn(0, screenBitmap.height - 1)
                val pixel = screenBitmap.getPixel(sampleX, sampleY)
                val brightness = (Color.red(pixel) * 0.299 + Color.green(pixel) * 0.587 + Color.blue(pixel) * 0.114)
                val isLightBg = brightness > 140

                val exactMatch = gameGlossary[rawText]
                if (exactMatch != null) {
                    addTranslatedBox(container, exactMatch, box, isLightBg)
                } else {
                    var preReplaced = rawText
                    gameGlossary.forEach { (cn, vi) ->
                        if (preReplaced.contains(cn)) preReplaced = preReplaced.replace(cn, vi)
                    }
                    translator.translate(preReplaced)
                        .addOnSuccessListener { translated ->
                            addTranslatedBox(container, translated, box, isLightBg)
                        }
                }
            }
        }

        val overlayParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        )

        overlayResultLayout = container
        windowManager.addView(container, overlayParams)
    }

    private fun addTranslatedBox(
        container: FrameLayout,
        textStr: String,
        box: android.graphics.Rect,
        isLightBg: Boolean
    ) {
        val label = TextView(this).apply {
            text = textStr
            gravity = Gravity.CENTER_VERTICAL
            setPadding(8, 2, 8, 2)
            setTextColor(if (isLightBg) Color.parseColor("#111111") else Color.WHITE)
            background = GradientDrawable().apply {
                setColor(if (isLightBg) Color.parseColor("#F5FFFFFF") else Color.parseColor("#EB181818"))
                setStroke(1, if (isLightBg) Color.parseColor("#888888") else Color.parseColor("#444444"))
                cornerRadius = 6f
            }
            TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                this, 7, 13, 1, TypedValue.COMPLEX_UNIT_SP
            )
        }

        val lp = FrameLayout.LayoutParams(
            (box.width() + 16).coerceAtLeast(60),
            (box.height() + 8).coerceAtLeast(32)
        ).apply {
            leftMargin = (box.left - 4).coerceAtLeast(0)
            topMargin = (box.top - 4).coerceAtLeast(0)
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
        if (!isAutoMode) return
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
            event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        ) {
            handler.removeCallbacks(autoTranslateRunnable)
            handler.postDelayed(autoTranslateRunnable, 650)
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        removeOverlayResult()
        if (::controlBar.isInitialized) {
            try {
                windowManager.removeView(controlBar)
            } catch (_: Exception) {}
        }
    }
}

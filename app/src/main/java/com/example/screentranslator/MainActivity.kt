package com.example.screentranslator

import android.app.AlertDialog
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: SharedPreferences
    private var selectedLang = "zh"

    private val modelManager = RemoteModelManager.getInstance()
    private val zhModel = TranslateRemoteModel.Builder(TranslateLanguage.CHINESE).build()
    private val jaModel = TranslateRemoteModel.Builder(TranslateLanguage.JAPANESE).build()
    private val viModel = TranslateRemoteModel.Builder(TranslateLanguage.VIETNAMESE).build()

    private lateinit var btnLangCn: Button
    private lateinit var btnLangJp: Button
    private lateinit var tvStatus: TextView
    private lateinit var tvPercent: TextView
    private lateinit var tvDetail: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var spinner: ProgressBar
    private lateinit var btnDownload: Button
    private lateinit var btnOverlayPerm: Button

    private val handler = Handler(Looper.getMainLooper())
    private var isDownloading = false
    private var elapsedSeconds = 0
    private var currentStepLabel = ""

    private val timerRunnable = object : Runnable {
        override fun run() {
            if (isDownloading) {
                elapsedSeconds++
                tvStatus.text = "$currentStepLabel (${elapsedSeconds}s)"
                handler.postDelayed(this, 1000)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        prefs = getSharedPreferences("ScreenTranslatorPrefs", MODE_PRIVATE)
        selectedLang = prefs.getString("source_lang", "zh") ?: "zh"

        val scrollView = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#121212"))
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(44, 52, 44, 52)
        }

        // Nút thông tin trên cùng: PM free Khỏ V1.0
        val btnBrand = Button(this).apply {
            text = "PM free Khỏ V1.0"
            setTextColor(Color.WHITE)
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            isAllCaps = false
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1B2838"))
                setStroke(3, Color.parseColor("#4FC3F7"))
                cornerRadius = 28f
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(0, 0, 0, 24)
            }
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("PM free Khỏ V1.0")
                    .setMessage(
                        "Công cụ dịch màn hình miễn phí (Trung / Nhật → Việt).\n\n" +
                            "• Chọn ngôn ngữ CN hoặc JP ngay trong app.\n" +
                            "• Bật quyền hiển thị và Trợ năng để hiện thanh dịch nổi."
                    )
                    .setPositiveButton("Đóng", null)
                    .show()
            }
        }

        // Khung chuyển ngôn ngữ CN / JP
        val langCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 24, 28, 24)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1E1E1E"))
                setStroke(2, Color.parseColor("#333333"))
                cornerRadius = 24f
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(0, 0, 0, 22)
            }
        }

        val tvLangLabel = TextView(this).apply {
            text = "Chọn ngôn ngữ dịch sang Tiếng Việt:"
            setTextColor(Color.parseColor("#CCCCCC"))
            textSize = 14f
            setPadding(0, 0, 0, 16)
        }

        val langRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        btnLangCn = Button(this).apply {
            setTextColor(Color.WHITE)
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(0, 0, 10, 0)
            }
            setOnClickListener { selectLanguage("zh") }
        }

        btnLangJp = Button(this).apply {
            setTextColor(Color.WHITE)
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(10, 0, 0, 0)
            }
            setOnClickListener { selectLanguage("ja") }
        }

        langRow.addView(btnLangCn)
        langRow.addView(btnLangJp)
        langCard.addView(tvLangLabel)
        langCard.addView(langRow)

        // Khung trạng thái gói Offline
        val progressCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 28, 28, 28)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1E1E1E"))
                setStroke(2, Color.parseColor("#333333"))
                cornerRadius = 24f
            }
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        tvStatus = TextView(this).apply {
            text = "Đang kiểm tra gói ngôn ngữ..."
            setTextColor(Color.WHITE)
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        tvPercent = TextView(this).apply {
            text = "0%"
            setTextColor(Color.parseColor("#4CAF50"))
            textSize = 16f
        }

        spinner = ProgressBar(this).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(44, 44).apply {
                setMargins(14, 0, 0, 0)
            }
        }

        headerRow.addView(tvStatus)
        headerRow.addView(tvPercent)
        headerRow.addView(spinner)

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(0, 18, 0, 16)
            }
        }

        tvDetail = TextView(this).apply {
            text = "Đang kiểm tra..."
            setTextColor(Color.parseColor("#BBBBBB"))
            textSize = 13f
            setLineSpacing(8f, 1f)
        }

        btnDownload = createStyledButton("Tải / Kiểm tra gói Offline", "#1E88E5").apply {
            setOnClickListener { startDownloadModels() }
        }

        val btnReset = createStyledButton("Xóa gói lỗi để tải lại", "#424242").apply {
            setOnClickListener { resetModels() }
        }

        progressCard.addView(headerRow)
        progressCard.addView(progressBar)
        progressCard.addView(tvDetail)
        progressCard.addView(btnDownload)
        progressCard.addView(btnReset)

        btnOverlayPerm = createStyledButton("1. Cấp quyền hiển thị trên ứng dụng khác", "#2E7D32").apply {
            setOnClickListener {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                    startActivity(intent)
                }
            }
        }

        val btnAccessibilityPerm = createStyledButton("2. Bật Trợ năng (Hiện thanh dịch nổi)", "#2E7D32").apply {
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }

        root.addView(btnBrand)
        root.addView(langCard)
        root.addView(progressCard)
        root.addView(btnOverlayPerm)
        root.addView(btnAccessibilityPerm)
        scrollView.addView(root)
        setContentView(scrollView)

        updateLanguageButtons()
        checkModelStatus()
    }

    override fun onResume() {
        super.onResume()
        val hasOverlay = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)
        btnOverlayPerm.text = if (hasOverlay) {
            "1. Quyền hiển thị trên ứng dụng khác (Đã cấp ✓)"
        } else {
            "1. Cấp quyền hiển thị trên ứng dụng khác"
        }
        if (!isDownloading) {
            checkModelStatus()
        }
    }

    private fun selectLanguage(langCode: String) {
        if (isDownloading) return
        selectedLang = langCode
        prefs.edit().putString("source_lang", langCode).apply()
        updateLanguageButtons()
        checkModelStatus()
    }

    private fun updateLanguageButtons() {
        val isJp = selectedLang == "ja"
        btnLangCn.background = GradientDrawable().apply {
            setColor(Color.parseColor(if (!isJp) "#EF6C00" else "#333333"))
            cornerRadius = 18f
        }
        btnLangJp.background = GradientDrawable().apply {
            setColor(Color.parseColor(if (isJp) "#8E24AA" else "#333333"))
            cornerRadius = 18f
        }
        btnLangCn.text = if (!isJp) "Tiếng Trung (CN) ✓" else "Tiếng Trung (CN)"
        btnLangJp.text = if (isJp) "Tiếng Nhật (JP) ✓" else "Tiếng Nhật (JP)"
    }

    private fun currentSourceModel(): TranslateRemoteModel =
        if (selectedLang == "ja") jaModel else zhModel

    private fun currentSourceLabel(): String =
        if (selectedLang == "ja") "Tiếng Nhật (JP)" else "Tiếng Trung (CN)"

    private fun createStyledButton(label: String, hexColor: String): Button {
        return Button(this).apply {
            text = label
            setTextColor(Color.WHITE)
            isAllCaps = false
            background = GradientDrawable().apply {
                setColor(Color.parseColor(hexColor))
                cornerRadius = 18f
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(0, 18, 0, 0)
            }
        }
    }

    private fun checkModelStatus() {
        val srcModel = currentSourceModel()
        modelManager.isModelDownloaded(srcModel).addOnSuccessListener { hasSrc ->
            modelManager.isModelDownloaded(viModel).addOnSuccessListener { hasVi ->
                updateUiState(hasSrc, hasVi)
            }
        }
    }

    private fun updateUiState(hasSrc: Boolean, hasVi: Boolean) {
        val percent = (if (hasSrc) 50 else 0) + (if (hasVi) 50 else 0)
        progressBar.isIndeterminate = false
        progressBar.progress = percent
        tvPercent.text = "$percent%"

        val srcName = currentSourceLabel()
        val srcText = if (hasSrc) "Đã tải xong ✓" else "Chưa tải"
        val viText = if (hasVi) "Đã tải xong ✓" else "Chưa tải"
        tvDetail.text = "• Gói $srcName: $srcText\n• Gói Tiếng Việt (VI): $viText"

        if (percent == 100) {
            tvStatus.text = "Gói Offline $srcName đã sẵn sàng!"
            tvStatus.setTextColor(Color.parseColor("#4CAF50"))
            btnDownload.text = "Kiểm tra lại (Đã đủ 2/2 gói)"
        } else {
            tvStatus.text = "Chưa tải đủ gói Offline ($percent%)"
            tvStatus.setTextColor(Color.parseColor("#FFB74D"))
            btnDownload.text = "Tải gói Offline $srcName"
        }
    }

    private fun startDownloadModels() {
        if (isDownloading) return
        isDownloading = true
        elapsedSeconds = 0
        spinner.visibility = View.VISIBLE
        btnDownload.isEnabled = false
        tvStatus.setTextColor(Color.WHITE)

        val srcModel = currentSourceModel()
        val srcName = currentSourceLabel()
        val conditions = DownloadConditions.Builder().build()

        currentStepLabel = "Đang tải $srcName (1/2)..."
        tvStatus.text = "$currentStepLabel (0s)"
        progressBar.isIndeterminate = true
        handler.removeCallbacks(timerRunnable)
        handler.postDelayed(timerRunnable, 1000)

        modelManager.download(srcModel, conditions)
            .addOnSuccessListener {
                progressBar.isIndeterminate = false
                progressBar.progress = 50
                tvPercent.text = "50%"
                tvDetail.text = "• Gói $srcName: Đã tải xong ✓\n• Gói Tiếng Việt (VI): Đang tải..."

                currentStepLabel = "Đang tải Tiếng Việt (2/2)..."
                modelManager.download(viModel, conditions)
                    .addOnSuccessListener {
                        stopDownloadIndicator()
                        updateUiState(hasSrc = true, hasVi = true)
                    }
                    .addOnFailureListener { e ->
                        stopDownloadIndicator()
                        tvStatus.text = "Lỗi tải gói Tiếng Việt"
                        tvStatus.setTextColor(Color.parseColor("#EF5350"))
                        tvDetail.text = "Chi tiết: ${e.localizedMessage ?: "Không rõ lỗi"}"
                    }
            }
            .addOnFailureListener { e ->
                stopDownloadIndicator()
                tvStatus.text = "Lỗi tải gói $srcName"
                tvStatus.setTextColor(Color.parseColor("#EF5350"))
                tvDetail.text = "Chi tiết: ${e.localizedMessage ?: "Không rõ lỗi"}"
            }
    }

    private fun resetModels() {
        if (isDownloading) return
        tvStatus.text = "Đang xóa gói cũ..."
        modelManager.deleteDownloadedModel(currentSourceModel()).addOnCompleteListener {
            modelManager.deleteDownloadedModel(viModel).addOnCompleteListener {
                updateUiState(hasSrc = false, hasVi = false)
            }
        }
    }

    private fun stopDownloadIndicator() {
        isDownloading = false
        handler.removeCallbacks(timerRunnable)
        spinner.visibility = View.GONE
        progressBar.isIndeterminate = false
        btnDownload.isEnabled = true
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(timerRunnable)
    }
}

package com.example.screentranslator

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions

class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 64, 48, 48)
        }

        val statusText = TextView(this).apply {
            text = "Trạng thái: Đang tải gói ngôn ngữ Trung - Việt (khoảng 30MB)..."
            textSize = 16f
        }

        val btnOverlay = Button(this).apply {
            text = "1. Cấp quyền hiển thị trên ứng dụng khác"
            setOnClickListener {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            }
        }

        val btnAccessibility = Button(this).apply {
            text = "2. Bật Trợ năng (Hiện thanh dịch nổi)"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }

        layout.addView(statusText)
        layout.addView(btnOverlay)
        layout.addView(btnAccessibility)
        setContentView(layout)

        val options = TranslatorOptions.Builder()
            .setSourceLanguage(TranslateLanguage.CHINESE)
            .setTargetLanguage(TranslateLanguage.VIETNAMESE)
            .build()
        val translator = Translation.getClient(options)

        translator.downloadModelIfNeeded(DownloadConditions.Builder().build())
            .addOnSuccessListener {
                statusText.text = "Trạng thái: Đã sẵn sàng dịch Offline!"
                Toast.makeText(this, "Tải gói ngôn ngữ thành công", Toast.LENGTH_SHORT).show()
            }
            .addOnFailureListener { e ->
                statusText.text = "Lỗi tải model: ${e.message}"
            }
    }
}

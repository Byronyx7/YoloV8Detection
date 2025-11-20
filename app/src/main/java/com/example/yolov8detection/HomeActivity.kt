package com.example.yolov8detection

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class HomeActivity : AppCompatActivity() {

    private lateinit var exportButton: Button
    private lateinit var detectionButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_home)

        exportButton = findViewById(R.id.exportButton)
        detectionButton = findViewById(R.id.detectionButton)

        exportButton.setOnClickListener {
            startActivity(Intent(this, ExportActivity::class.java))
        }

        detectionButton.setOnClickListener {
            startActivity(Intent(this, MainActivity::class.java))
        }

        updateSdCardStatus()
    }

    private fun updateSdCardStatus() {
        if (StorageManager.isSdCardAvailable(this)) {
            exportButton.isEnabled = true
            exportButton.alpha = 1f
            detectionButton.isEnabled = true
            detectionButton.alpha = 1f
            Toast.makeText(this, "SD card found. Features enabled.", Toast.LENGTH_SHORT).show()
        } else {
            exportButton.isEnabled = false
            exportButton.alpha = 0.4f
            detectionButton.isEnabled = false
            detectionButton.alpha = 0.4f
            Toast.makeText(this, "No SD card found. Features disabled.", Toast.LENGTH_LONG).show()
        }
    }
}

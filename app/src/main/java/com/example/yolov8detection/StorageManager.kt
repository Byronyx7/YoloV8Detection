package com.example.yolov8detection

import android.content.Context
import android.os.Environment
import androidx.core.content.ContextCompat
import java.io.File

object StorageManager {

    fun isSdCardAvailable(context: Context): Boolean {
        // ContextCompat.getExternalFilesDirs works on all API levels we support (24+)
        val externalDirs = ContextCompat.getExternalFilesDirs(context, null)
        
        for (file in externalDirs) {
            // Check if the storage is removable (like an SD card) and mounted
            if (file != null && Environment.isExternalStorageRemovable(file)) {
                val state = Environment.getExternalStorageState(file)
                if (state == Environment.MEDIA_MOUNTED) {
                    return true
                }
            }
        }
        return false
    }

    fun getStorageDirectory(context: Context): File {
        val externalDirs = ContextCompat.getExternalFilesDirs(context, null)

        // 1. Try to find a mounted, removable SD card first
        val sdCardDir = externalDirs.find { file ->
            file != null &&
            Environment.isExternalStorageRemovable(file) &&
            Environment.getExternalStorageState(file) == Environment.MEDIA_MOUNTED
        }

        val targetRoot = sdCardDir ?: context.getExternalFilesDir(null) ?: context.filesDir

        // Changed directory name to ".yolov8"
        val appDir = File(targetRoot, ".yolov8")
        if (!appDir.exists()) {
            appDir.mkdirs()
        }
        return appDir
    }
}

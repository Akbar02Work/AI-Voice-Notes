package com.example.voicenotes.util

import android.util.Log
import java.io.File

object AudioCacheManager {
    fun deleteAudioFile(path: String) {
        runCatching {
            val file = File(path)
            if (file.exists() && !file.delete()) Log.w("AudioCacheManager", "Failed to delete audio file: $path")
        }.onFailure { runCatching { Log.e("AudioCacheManager", "Error removing file: $path", it) } }
    }
}

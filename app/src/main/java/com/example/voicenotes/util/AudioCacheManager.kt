package com.example.voicenotes.util

import java.io.File
import java.io.IOException

object AudioCacheManager {
    fun deleteAudioFile(path: String) {
        val file = File(path)
        if (file.exists() && (!file.isFile || !file.delete())) {
            throw IOException("Could not remove the recording")
        }
    }
}

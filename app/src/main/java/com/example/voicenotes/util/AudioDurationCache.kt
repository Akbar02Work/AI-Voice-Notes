package com.example.voicenotes.util

import android.media.MediaMetadataRetriever
import java.io.File
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object AudioDurationCache {
    const val SHORT_DURATION_THRESHOLD_MS = 1_000L

    private data class Key(val path: String, val length: Long, val lastModified: Long)

    // Bound the cache even when a phone has a very large library.
    private val cache = LruCache<Key, Long>(256)
    private val metadataDispatcher = Dispatchers.IO.limitedParallelism(2)
    internal data class AudioInfo(val durationMs: Long?)

    fun isUnderShortDurationThreshold(durationMs: Long): Boolean =
        durationMs in 1L until SHORT_DURATION_THRESHOLD_MS

    suspend fun resolveDurationMs(audioPath: String): Long? = inspect(audioPath)?.durationMs

    internal suspend fun inspect(audioPath: String): AudioInfo? = withContext(metadataDispatcher) {
        val key = buildFileKey(audioPath) ?: return@withContext null
        val duration = cache.get(key) ?: readDurationMs(audioPath).also { cache.put(key, it) }
        AudioInfo(duration.takeIf { it > 0L })
    }

    private fun buildFileKey(audioPath: String): Key? {
        if (audioPath.isBlank()) return null
        val file = File(audioPath)
        val length = runCatching { if (file.isFile) file.length() else 0L }.getOrDefault(0L)
        if (length <= 0L) return null
        val lastModified = runCatching { file.lastModified() }.getOrDefault(0L)
        return Key(audioPath, length, lastModified)
    }

    private fun readDurationMs(path: String): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(path)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.takeIf { it > 0L }
                ?: 0L
        } catch (_: Throwable) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }
}

internal fun formatAudioDuration(durationMs: Long): String {
    if (durationMs <= 0L) return "0:00"
    val totalSeconds = ((durationMs + 500L) / 1_000L).coerceAtLeast(1L)
    val hours = totalSeconds / 3_600L
    val minutes = (totalSeconds % 3_600L) / 60L
    val seconds = totalSeconds % 60L
    val secTwo = String(charArrayOf(('0'.code + (seconds / 10).toInt()).toChar(), ('0'.code + (seconds % 10).toInt()).toChar()))
    return if (hours > 0L) {
        val minTwo = String(charArrayOf(('0'.code + (minutes / 10).toInt()).toChar(), ('0'.code + (minutes % 10).toInt()).toChar()))
        "$hours:$minTwo:$secTwo"
    } else {
        "$minutes:$secTwo"
    }
}

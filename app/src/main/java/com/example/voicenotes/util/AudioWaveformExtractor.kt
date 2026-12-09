package com.example.voicenotes.util

import com.example.voicenotes.ai.AndroidAudioDecoder
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

@Singleton
class AudioWaveformExtractor @Inject constructor(
    private val decoder: AndroidAudioDecoder
) {
    private data class Key(val path: String, val length: Long, val barCount: Int)

    private val cache = ConcurrentHashMap<Key, FloatArray>()

    suspend fun extract(audioPath: String, barCount: Int = DEFAULT_BAR_COUNT): FloatArray {
        val safeBarCount = barCount.coerceAtLeast(8)
        if (audioPath.isBlank()) return fallbackWaveform(safeBarCount)
        return withContext(Dispatchers.IO) {
            val file = File(audioPath)
            val length = runCatching { if (file.exists()) file.length() else 0L }.getOrDefault(0L)
            if (length <= 0L) return@withContext fallbackWaveform(safeBarCount)

            val key = Key(audioPath, length, safeBarCount)
            cache[key]?.let { return@withContext it }

            val job = coroutineContext
            val extracted = try {
                val windowPeaks = FloatList()
                var accSq = 0.0
                var accCount = 0
                decoder.decode(file) { samples, _ ->
                    job.ensureActive()
                    for (s in samples) {
                        accSq += (s * s).toDouble()
                        accCount++
                        if (accCount >= MICRO_WINDOW_SAMPLES) {
                            windowPeaks.add(sqrt(accSq / accCount).toFloat())
                            accSq = 0.0
                            accCount = 0
                        }
                    }
                }
                if (accCount > 0) {
                    windowPeaks.add(sqrt(accSq / accCount).toFloat())
                }
                computeWaveformBars(windowPeaks.toFloatArray(), safeBarCount)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                fallbackWaveform(safeBarCount)
            }

            cache[key] = extracted
            extracted
        }
    }

    companion object {
        const val DEFAULT_BAR_COUNT = 52
        private const val MICRO_WINDOW_SAMPLES = 512

        internal fun fallbackWaveform(barCount: Int = DEFAULT_BAR_COUNT): FloatArray =
            FloatArray(barCount) { idx ->
                val t = idx.toFloat() / barCount.coerceAtLeast(1)
                (0.22f + 0.16f * abs(sin(t * 9.5f))).coerceIn(0.14f, 0.45f)
            }
    }
}

internal fun computeWaveformBars(windowRms: FloatArray, barCount: Int): FloatArray {
    if (windowRms.isEmpty() || barCount <= 0) return AudioWaveformExtractor.fallbackWaveform(barCount.coerceAtLeast(1))
    val rawBars = FloatArray(barCount)
    val n = windowRms.size
    for (bar in 0 until barCount) {
        val start = (bar * n) / barCount
        val end = (((bar + 1) * n) / barCount).coerceAtLeast(start + 1).coerceAtMost(n)
        var peak = 0f
        var sum = 0f
        for (i in start until end) {
            val v = windowRms[i].coerceAtLeast(0f)
            if (v > peak) peak = v
            sum += v
        }
        val avg = sum / (end - start).coerceAtLeast(1)
        rawBars[bar] = peak * 0.65f + avg * 0.35f
    }

    val sorted = rawBars.copyOf().apply { sort() }
    val p95Index = ((barCount - 1) * 0.95f).toInt().coerceIn(0, barCount - 1)
    val referencePeak = sorted[p95Index].coerceAtLeast(0.025f)

    return FloatArray(barCount) { i ->
        val normalized = (rawBars[i] / referencePeak).coerceIn(0f, 1f)
        val shaped = normalized.toDouble().pow(0.65).toFloat()
        (0.12f + shaped * 0.88f).coerceIn(0.12f, 1f)
    }
}

private class FloatList(initialCapacity: Int = 256) {
    private var data = FloatArray(initialCapacity)
    private var size = 0

    fun add(value: Float) {
        if (size == data.size) {
            data = data.copyOf(data.size * 2)
        }
        data[size++] = value
    }

    fun toFloatArray(): FloatArray = data.copyOf(size)
}

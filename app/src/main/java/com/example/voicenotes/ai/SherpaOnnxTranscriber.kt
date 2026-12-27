package com.example.voicenotes.ai

import com.k2fsa.sherpa.onnx.*
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.min

@Singleton
class SherpaOnnxTranscriber @Inject constructor(private val audioDecoder: AndroidAudioDecoder) {
    private val mutex = Mutex()
    private var cachedKey: Pair<String, String>? = null
    private var cachedRecognizer: OfflineRecognizer? = null

    suspend fun transcribe(audioFile: File, installedModel: InstalledLocalModel): String = mutex.withLock {
        withContext(Dispatchers.Default) {
            try {
                val context = coroutineContext
                // Offline transducers encode the whole stream at once, so cost and memory grow
                // super-linearly with length. Decode in short segments cut at pauses instead.
                val parts = mutableListOf<String>()
                val segmenter = PcmSegmenter { pcm, sr ->
                    context.ensureActive()
                    if (isNearSilence(pcm, sr)) return@PcmSegmenter
                    recognize(getOrLoadRecognizerLocked(installedModel)) { stream -> stream.acceptWaveform(pcm, sr) }
                        .takeIf { it.isNotEmpty() }
                        ?.let(parts::add)
                }
                audioDecoder.decode(audioFile) { samples, sampleRate ->
                    context.ensureActive()
                    segmenter.append(samples, sampleRate)
                }
                segmenter.flush()
                val text = parts.joinToString(" ")
                if (text.isBlank()) throw NoSpeechException()
                text
            } catch (error: CancellationException) {
                throw error
            } catch (error: LocalInferenceException) {
                throw error
            } catch (error: Exception) {
                throw LocalInferenceException("Offline transcription failed", error)
            }
        }
    }

    private inline fun recognize(recognizer: OfflineRecognizer, feed: (OfflineStream) -> Unit): String {
        val stream = recognizer.createStream()
        try {
            feed(stream)
            recognizer.decode(stream)
            return recognizer.getResult(stream).text.trim()
        } finally {
            stream.release()
        }
    }

    suspend fun evict(artifactId: String? = null) = mutex.withLock {
        evictLocked(artifactId)
    }

    private fun evictLocked(artifactId: String? = null) {
        if (artifactId == null || cachedKey?.first == artifactId) {
            runCatching { cachedRecognizer?.release() }
            cachedRecognizer = null
            cachedKey = null
        }
    }

    private fun getOrLoadRecognizerLocked(installedModel: InstalledLocalModel): OfflineRecognizer {
        val asr = installedModel.asrArtifact
        val key = asr.id to asr.revision
        cachedRecognizer?.takeIf { cachedKey == key }?.let { return it }
        evictLocked()
        val numThreads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
        val config = buildOfflineRecognizerConfig(asr, installedModel.asrDirectory, numThreads)
        return OfflineRecognizer(assetManager = null, config = config).also {
            cachedKey = key
            cachedRecognizer = it
        }
    }
}

internal fun buildOfflineRecognizerConfig(
    asrArtifact: LocalModelArtifact,
    asrDirectory: File,
    numThreads: Int
): OfflineRecognizerConfig {
    val cfg = asrArtifact.asrConfig
        ?: throw LocalInferenceException("Missing ASR runtime config for ${asrArtifact.id}")
    val tokensPath = File(asrDirectory, cfg.tokensFile).absolutePath

    val modelConfig = when (cfg.architecture) {
        AsrArchitecture.ZIPFORMER_TRANSDUCER -> OfflineModelConfig(
            transducer = OfflineTransducerModelConfig(
                encoder = File(asrDirectory, requireNotNull(cfg.encoderFile)).absolutePath,
                decoder = File(asrDirectory, requireNotNull(cfg.decoderFile)).absolutePath,
                joiner = File(asrDirectory, requireNotNull(cfg.joinerFile)).absolutePath
            ),
            tokens = tokensPath,
            numThreads = numThreads,
            provider = "cpu"
        )
        AsrArchitecture.NEMO_TRANSDUCER -> OfflineModelConfig(
            transducer = OfflineTransducerModelConfig(
                encoder = File(asrDirectory, requireNotNull(cfg.encoderFile)).absolutePath,
                decoder = File(asrDirectory, requireNotNull(cfg.decoderFile)).absolutePath,
                joiner = File(asrDirectory, requireNotNull(cfg.joinerFile)).absolutePath
            ),
            tokens = tokensPath,
            modelType = cfg.modelType.ifBlank { "nemo_transducer" },
            numThreads = numThreads,
            provider = "cpu"
        )
    }

    return OfflineRecognizerConfig(
        featConfig = FeatureConfig(
            sampleRate = cfg.sampleRate,
            featureDim = cfg.featureDim,
            dither = 0f
        ),
        modelConfig = modelConfig,
        decodingMethod = "greedy_search"
    )
}

// A decoder may emit words on digital silence. Ignore only segments with no 20 ms
// window above -70 dBFS RMS, keeping quiet speech even after long pauses.
internal fun isNearSilence(pcm: FloatArray, sampleRate: Int): Boolean {
    val window = (sampleRate / 50).coerceAtLeast(1)
    for (start in pcm.indices step window) {
        val end = min(start + window, pcm.size)
        var energy = 0.0
        for (i in start until end) energy += pcm[i] * pcm[i]
        if (energy > (end - start) * 1e-7) return false
    }
    return true
}

/**
 * Splits a decoded PCM stream into segments of at most [maxSeconds], cutting at the quietest
 * [WINDOW_MS] window between [minSeconds] and [maxSeconds] (usually a pause between words).
 * A change of sample rate always ends the current segment. Memory stays bounded by one segment.
 */
internal class PcmSegmenter(
    private val minSeconds: Int = 15,
    private val maxSeconds: Int = 30,
    private val onSegment: (FloatArray, Int) -> Unit
) {
    private var sampleRate = 0
    private var buffer = FloatArray(0)
    private var size = 0

    fun append(samples: FloatArray, rate: Int) {
        if (samples.isEmpty() || rate <= 0) return
        if (sampleRate != 0 && sampleRate != rate) flush()
        sampleRate = rate
        val maxSamples = rate * maxSeconds
        var offset = 0
        while (offset < samples.size) {
            val take = min(samples.size - offset, maxSamples - size)
            ensureCapacity(size + take)
            samples.copyInto(buffer, destinationOffset = size, startIndex = offset, endIndex = offset + take)
            size += take
            offset += take
            if (size >= maxSamples) emitUpTo(quietestCut(rate))
        }
    }

    fun flush() {
        if (size > 0 && sampleRate > 0) emitUpTo(size)
    }

    private fun emitUpTo(cut: Int) {
        onSegment(buffer.copyOf(cut), sampleRate)
        buffer.copyInto(buffer, destinationOffset = 0, startIndex = cut, endIndex = size)
        size -= cut
    }

    private fun quietestCut(rate: Int): Int {
        val window = (rate * WINDOW_MS / 1000).coerceAtLeast(1)
        var best = size
        var bestEnergy = Double.MAX_VALUE
        var start = rate * minSeconds
        while (start + window <= size) {
            var energy = 0.0
            for (i in start until start + window) energy += buffer[i] * buffer[i]
            if (energy < bestEnergy) {
                bestEnergy = energy
                best = start + window / 2
            }
            start += window
        }
        return best
    }

    private fun ensureCapacity(required: Int) {
        if (buffer.size >= required) return
        buffer = buffer.copyOf(maxOf(required, buffer.size * 2, 16_384).coerceAtMost(sampleRate * maxSeconds))
    }

    private companion object {
        const val WINDOW_MS = 100
    }
}

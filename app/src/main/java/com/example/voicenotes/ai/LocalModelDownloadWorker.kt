package com.example.voicenotes.ai

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.StatFs
import androidx.core.app.NotificationCompat
import androidx.work.*
import com.example.voicenotes.BuildConfig
import com.example.voicenotes.R
import com.example.voicenotes.network.NetworkModule
import java.io.*
import java.security.MessageDigest
import kotlin.math.max
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.Request

class LocalModelDownloadWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    private val archiveExtractor = LocalModelArchiveExtractor()

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val artifactId = inputData.getString(KEY_ARTIFACT_ID)
            ?: inputData.getString(KEY_MODEL_ID)
            ?: return@withContext failure("Missing artifact id")
        val artifact = LocalModelCatalog.findArtifact(artifactId)
            ?: return@withContext failure("Unknown artifact: $artifactId")
        try {
            trySetForeground(foregroundInfo(artifact, 0))
            val staging = LocalModelManager.stagingDirectory(applicationContext, artifact).apply { mkdirs() }
            checkFreeSpace(artifact, staging)
            when (val source = artifact.source) {
                is ArtifactDownloadSource.TarBz2Archive -> {
                    downloadSingleFile(
                        artifact = artifact,
                        staging = staging,
                        fileName = source.archive.name,
                        url = source.archive.url,
                        expectedSize = source.archive.sizeBytes,
                        expectedSha256 = source.archive.sha256,
                        bytesCompletedBefore = 0L
                    )
                    updateProgress(artifact, artifact.downloadSizeBytes, STAGE_VERIFYING)
                    trySetForeground(foregroundInfo(artifact, 100, verifying = true))
                    archiveExtractor.extract(
                        File(staging, source.archive.name),
                        staging,
                        source.archive.rootDirectory,
                        artifact.files
                    )
                    File(staging, source.archive.name).delete()
                }
                is ArtifactDownloadSource.DirectFiles -> {
                    if (artifact.legacyRevisions.isNotEmpty()) {
                        // This model used to ship as an archive with identical installed weights.
                        staging.listFiles()?.filter {
                            it.name.endsWith(".tar.bz2") || it.name.endsWith(".tar.bz2.part")
                        }?.forEach { it.delete() }
                    }
                    var completedBytes = 0L
                    for (file in source.files) {
                        val url = file.downloadUrl
                            ?: throw IOException("Missing download URL for ${file.name}")
                        downloadSingleFile(
                            artifact = artifact,
                            staging = staging,
                            fileName = file.name,
                            url = url,
                            expectedSize = file.sizeBytes,
                            expectedSha256 = file.sha256,
                            bytesCompletedBefore = completedBytes
                        )
                        completedBytes += file.sizeBytes
                    }
                    updateProgress(artifact, artifact.downloadSizeBytes, STAGE_VERIFYING)
                    trySetForeground(foregroundInfo(artifact, 100, verifying = true))
                }
            }
            currentCoroutineContext().ensureActive()
            writeMetadata(artifact, staging)
            currentCoroutineContext().ensureActive()
            installAtomically(artifact, staging)
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            failure(error.message ?: "Model download failed")
        }
    }

    private suspend fun downloadSingleFile(
        artifact: LocalModelArtifact,
        staging: File,
        fileName: String,
        url: String,
        expectedSize: Long,
        expectedSha256: String,
        bytesCompletedBefore: Long
    ) {
        val complete = File(staging, fileName)
        if (complete.isFile && complete.length() == expectedSize && fileSha256(complete) == expectedSha256) {
            updateProgress(artifact, bytesCompletedBefore + expectedSize, STAGE_DOWNLOADING)
            return
        }
        complete.delete()
        val partial = File(staging, "$fileName.part")
        if (partial.length() > expectedSize) partial.delete()
        if (partial.isFile && partial.length() == expectedSize) {
            if (fileSha256(partial) == expectedSha256) {
                moveFile(partial, complete)
                updateProgress(artifact, bytesCompletedBefore + expectedSize, STAGE_DOWNLOADING)
                return
            }
            partial.delete()
        }

        var offset = partial.length()
        val request = Request.Builder().url(url)
            .header("User-Agent", "AIVoiceNotes/${BuildConfig.VERSION_NAME}")
            .apply { if (offset > 0) header("Range", "bytes=$offset-") }
            .build()
        val call = NetworkModule.okHttpClient.newCall(request)
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion {
            if (it is CancellationException) call.cancel()
        }
        var streamDigest: MessageDigest? = null
        try {
            call.execute().use { response ->
                if (response.code == 416) {
                    partial.delete()
                    throw IOException("HTTP 416 while downloading $fileName; reset partial file")
                }
                if (!response.isSuccessful) {
                    throw IOException("HTTP ${response.code} while downloading $fileName")
                }
                val contentRange = response.header("Content-Range")
                if (response.code == 206 && contentRange != null && !contentRange.startsWith("bytes $offset-")) {
                    partial.delete()
                    throw IOException("Unexpected Content-Range '$contentRange' for offset $offset")
                }
                val validResume = offset > 0 && response.code == 206
                if (offset > 0 && !validResume) {
                    partial.delete()
                    offset = 0
                }
                if (offset == 0L) streamDigest = MessageDigest.getInstance("SHA-256")
                val body = response.body ?: throw IOException("Empty response for $fileName")
                FileOutputStream(partial, validResume).use { output ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(IO_BUFFER_SIZE)
                        var lastPct = -1
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            streamDigest?.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                            offset += count
                            if (offset > expectedSize) {
                                throw IOException("$fileName is larger than its manifest size")
                            }
                            val totalDownloaded = bytesCompletedBefore + offset
                            val pct = LocalModelManager.progressPercent(totalDownloaded, artifact.downloadSizeBytes, 100)
                            if (pct != lastPct) {
                                lastPct = pct
                                updateProgress(artifact, totalDownloaded, STAGE_DOWNLOADING)
                                trySetForeground(foregroundInfo(artifact, pct))
                            }
                        }
                        output.fd.sync()
                    }
                }
            }
        } finally {
            cancelHandle.dispose()
        }

        if (partial.length() != expectedSize) {
            throw IOException("Incomplete $fileName: ${partial.length()} of $expectedSize bytes")
        }
        val actualSha = streamDigest?.let { bytesToHex(it.digest()) } ?: fileSha256(partial)
        if (actualSha != expectedSha256) {
            partial.delete()
            throw IOException("Checksum verification failed for $fileName")
        }
        moveFile(partial, complete)
    }

    private fun checkFreeSpace(artifact: LocalModelArtifact, staging: File) {
        val alreadyStaged = LocalModelManager.stagingBytes(artifact, staging)
        val remaining = (artifact.downloadSizeBytes - alreadyStaged).coerceAtLeast(0L)
        val extraInstallOverhead = when (artifact.source) {
            is ArtifactDownloadSource.TarBz2Archive -> artifact.installedSizeBytes
            is ArtifactDownloadSource.DirectFiles -> 0L
        }
        val safetyBuffer = max(150L * 1024 * 1024, artifact.downloadSizeBytes * 10 / 100)
        val required = remaining + extraInstallOverhead + safetyBuffer
        val available = StatFs(applicationContext.filesDir.absolutePath).availableBytes
        if (available < required) {
            throw IOException("Not enough storage. Free at least ${(required - available + 1_048_575) / 1_048_576} MB more.")
        }
    }

    private suspend fun updateProgress(artifact: LocalModelArtifact, bytes: Long, stage: String) = setProgress(
        workDataOf(
            KEY_ARTIFACT_ID to artifact.id,
            KEY_MODEL_ID to artifact.id,
            KEY_PROGRESS to LocalModelManager.progressPercent(bytes, artifact.downloadSizeBytes, 100),
            KEY_DOWNLOADED_BYTES to bytes,
            KEY_STAGE to stage
        )
    )

    private fun writeMetadata(artifact: LocalModelArtifact, staging: File) {
        File(staging, "LICENSE.txt").writeText(
            "Model license: ${artifact.license}\nSource page: ${artifact.sourcePageUrl}\nRevision: ${artifact.revision}\n"
        )
        val manifest = buildJsonObject {
            put("id", artifact.id)
            put("kind", artifact.kind.name)
            put("version", artifact.version)
            put("revision", artifact.revision)
            put("downloadSizeBytes", artifact.downloadSizeBytes)
            put("installedSizeBytes", artifact.installedSizeBytes)
            put("license", artifact.license)
            put("files", JsonArray(artifact.files.map { f ->
                JsonObject(
                    mapOf(
                        "name" to JsonPrimitive(f.name),
                        "sizeBytes" to JsonPrimitive(f.sizeBytes),
                        "sha256" to JsonPrimitive(f.sha256)
                    )
                )
            }))
        }
        File(staging, "manifest.json").writeText(manifest.toString())
        File(staging, "installed.marker").writeText(artifact.revision)
    }

    private fun installAtomically(artifact: LocalModelArtifact, staging: File) {
        val dest = LocalModelManager.installedDirectory(applicationContext, artifact)
        if (LocalModelManager.isArtifactInstalled(artifact, dest)) {
            staging.deleteRecursively()
            return
        }
        val backup = File(dest.parentFile, "${dest.name}.previous").apply { deleteRecursively() }
        if (dest.exists() && !dest.renameTo(backup)) {
            throw IOException("Unable to replace the previous model installation")
        }
        if (!staging.renameTo(dest)) {
            backup.renameTo(dest)
            throw IOException("Unable to install the verified model")
        }
        backup.deleteRecursively()
        File(dest.parentFile, ".paused").delete()
    }

    private fun moveFile(source: File, destination: File) {
        destination.delete()
        if (!source.renameTo(destination)) throw IOException("Unable to install ${destination.name}")
    }

    private fun foregroundInfo(artifact: LocalModelArtifact, progress: Int, verifying: Boolean = false): ForegroundInfo {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            (applicationContext.getSystemService(Service.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    applicationContext.getString(R.string.local_download_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
        val clamped = progress.coerceIn(0, 100)
        val content = if (verifying) {
            applicationContext.getString(R.string.local_download_verifying)
        } else {
            applicationContext.getString(
                R.string.local_download_notification_progress,
                applicationContext.getString(artifact.nameRes),
                clamped
            )
        }
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(applicationContext.getString(R.string.local_download_notification_title))
            .setContentText(content)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(100, clamped, verifying)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                applicationContext.getString(R.string.local_model_cancel),
                WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)
            )
            .build()
        val nid = NOTIFICATION_ID_BASE + (artifact.id.hashCode() and 0x7FFF)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(nid, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(nid, notification)
        }
    }

    private suspend fun trySetForeground(info: ForegroundInfo) {
        try {
            setForeground(info)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    private fun failure(message: String) = Result.failure(workDataOf(KEY_ERROR to message.take(500)))

    companion object {
        const val KEY_ARTIFACT_ID = "artifact_id"
        const val KEY_MODEL_ID = "model_id"
        const val KEY_PROGRESS = "progress"
        const val KEY_DOWNLOADED_BYTES = "downloaded_bytes"
        const val KEY_STAGE = "stage"
        const val KEY_ERROR = "error"
        const val STAGE_DOWNLOADING = "downloading"
        const val STAGE_VERIFYING = "verifying"
        private const val CHANNEL_ID = "offline_model_downloads"
        private const val NOTIFICATION_ID_BASE = 4307
    }
}

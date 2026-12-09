package com.example.voicenotes.ai

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.compose.runtime.Immutable
import androidx.work.*
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*

enum class LocalModelInstallStatus { NOT_INSTALLED, QUEUED, DOWNLOADING, VERIFYING, PAUSED, INSTALLED, FAILED }

@Immutable
internal data class ArtifactRuntimeState(
    val artifact: LocalModelArtifact,
    val status: LocalModelInstallStatus,
    val downloadedBytes: Long = 0L,
    val error: String? = null
) {
    val isInstalled: Boolean get() = status == LocalModelInstallStatus.INSTALLED
}

@Immutable
data class LocalModelState(
    val profile: OfflineProfile,
    val status: LocalModelInstallStatus,
    val progressPercent: Int = 0,
    val downloadedBytes: Long = 0L,
    val remainingDownloadBytes: Long = profile.totalDownloadSizeBytes,
    val isSharedLlmAlreadyInstalled: Boolean = false,
    val error: String? = null,
    val isCompatible: Boolean = true
) {
    val id: String get() = profile.id
    val isInstalled: Boolean get() = status == LocalModelInstallStatus.INSTALLED
}

internal interface LocalModelGateway {
    val modelStates: Flow<List<LocalModelState>>
    fun download(profileId: String)
    fun pause(profileId: String)
    fun cancel(profileId: String)
    suspend fun delete(profileId: String)
    fun installedModel(profileId: String?): InstalledLocalModel
}

@Singleton
class LocalModelManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val transcriber: SherpaOnnxTranscriber
) : LocalModelGateway {
    private val workManager = WorkManager.getInstance(context)
    private val refresh = MutableStateFlow(0)
    private val deviceRamMb: Int by lazy {
        val info = ActivityManager.MemoryInfo().also {
            (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it)
        }
        (((info.totalMem / (1024 * 1024)).toInt() + 512) / 1024) * 1024
    }

    private val artifactStatesFlow: Flow<Map<String, ArtifactRuntimeState>> = combine(
        LocalModelCatalog.artifacts.map { artifact ->
            combine(
                workManager.getWorkInfosForUniqueWorkFlow(uniqueWorkName(artifact)),
                refresh
            ) { infos, _ ->
                artifact.id to artifactStateFor(artifact, infos.lastOrNull())
            }
        }
    ) { entries -> entries.toMap() }

    override val modelStates: Flow<List<LocalModelState>> = artifactStatesFlow
        .map { statesByArtifact ->
            LocalModelCatalog.profiles.map { profile ->
                aggregateProfileState(
                    profile = profile,
                    asrState = statesByArtifact.getValue(profile.asrArtifactId),
                    llmState = statesByArtifact.getValue(profile.llmArtifactId),
                    isCompatible = isCompatible(profile)
                )
            }
        }
        .flowOn(Dispatchers.IO)

    override fun download(profileId: String) {
        val profile = requireProfile(profileId)
        require(isCompatible(profile)) {
            "This profile requires a 64-bit ARM device and at least ${profile.minRamMb / 1024} GB RAM"
        }
        val installedArtifactIds = currentInstalledArtifactIds()
        val toDownload = artifactsToDownloadForProfile(profile, installedArtifactIds)
        for (artifact in toDownload) {
            enqueueArtifactDownload(artifact)
        }
        refresh.update { it + 1 }
    }

    override fun pause(profileId: String) {
        val profile = requireProfile(profileId)
        val asr = profile.asrArtifact
        val llm = profile.llmArtifact
        if (!isArtifactInstalled(asr, installedDirectory(context, asr))) {
            pauseArtifact(asr)
        }
        if (!isArtifactInstalled(llm, installedDirectory(context, llm))) {
            val otherProfileDownloadingSameLlm = LocalModelCatalog.profiles.any { other ->
                other.id != profile.id &&
                    other.llmArtifactId == llm.id &&
                    isArtifactActivelyInProgress(other.asrArtifact)
            }
            if (!otherProfileDownloadingSameLlm) {
                pauseArtifact(llm)
            }
        }
        refresh.update { it + 1 }
    }

    override fun cancel(profileId: String) {
        val profile = requireProfile(profileId)
        val asr = profile.asrArtifact
        val llm = profile.llmArtifact
        if (!isArtifactInstalled(asr, installedDirectory(context, asr))) {
            cancelArtifact(asr)
        }
        if (!isArtifactInstalled(llm, installedDirectory(context, llm))) {
            val otherProfileNeedsLlm = LocalModelCatalog.profiles.any { other ->
                other.id != profile.id &&
                    other.llmArtifactId == llm.id &&
                    (isArtifactInstalled(other.asrArtifact, installedDirectory(context, other.asrArtifact)) ||
                        isArtifactActivelyInProgress(other.asrArtifact) ||
                        pausedMarker(other.asrArtifact).exists())
            }
            if (!otherProfileNeedsLlm) {
                cancelArtifact(llm)
            }
        }
        refresh.update { it + 1 }
    }

    override suspend fun delete(profileId: String) {
        val profile = requireProfile(profileId)
        val installedArtifactIds = currentInstalledArtifactIds()
        val toDelete = artifactsToDeleteForProfile(profile, installedArtifactIds, LocalModelCatalog.profiles)
        for (artifact in toDelete) {
            if (artifact.kind == LocalArtifactKind.ASR) transcriber.evict(artifact.id)
            cancelArtifact(artifact)
            installedDirectory(context, artifact).deleteRecursively()
        }
        refresh.update { it + 1 }
    }

    /**
     * Verifies that the selected profile is completely installed (both ASR and LLM artifacts).
     * Used when activating a profile or completing onboarding.
     */
    override fun installedModel(profileId: String?): InstalledLocalModel {
        val profile = LocalModelCatalog.findProfile(profileId)
            ?: throw LocalModelUnavailableException("Choose an offline model in Settings")
        val asr = profile.asrArtifact
        val llm = profile.llmArtifact
        val asrDir = installedDirectory(context, asr)
        val llmDir = installedDirectory(context, llm)
        if (!isArtifactInstalled(asr, asrDir) || !isArtifactInstalled(llm, llmDir)) {
            throw LocalModelUnavailableException("Download ${context.getString(profile.nameRes)} before using offline mode")
        }
        val llmFile = llm.files.firstOrNull()?.let { File(llmDir, it.name) }
        return InstalledLocalModel(profile, asr, asrDir, llm, llmFile)
    }

    /**
     * Resolves an installed profile for actual audio processing.
     * Supports graceful migration for legacy installations that already have ASR weights
     * (e.g. zipformer-ru-lite-int8) without LLM weights yet: ASR runs normally and LLM falls back safely.
     */
    fun resolveInstalledForProcessing(profileId: String?): InstalledLocalModel {
        val profile = LocalModelCatalog.findProfile(profileId)
            ?: throw LocalModelUnavailableException("Choose an offline model in Settings")
        val asr = profile.asrArtifact
        val asrDir = installedDirectory(context, asr)
        if (!isArtifactInstalled(asr, asrDir)) {
            throw LocalModelUnavailableException("Download ${context.getString(profile.nameRes)} before using offline mode")
        }
        val llm = profile.llmArtifact
        val llmDir = installedDirectory(context, llm)
        val llmFile = if (isArtifactInstalled(llm, llmDir)) {
            llm.files.firstOrNull()?.let { File(llmDir, it.name) }
        } else {
            null
        }
        return InstalledLocalModel(profile, asr, asrDir, llm, llmFile)
    }

    private fun enqueueArtifactDownload(artifact: LocalModelArtifact) {
        val wasPaused = pausedMarker(artifact).exists()
        pausedMarker(artifact).delete()
        val policy = if (wasPaused || !isArtifactActivelyInProgress(artifact)) {
            ExistingWorkPolicy.REPLACE
        } else {
            ExistingWorkPolicy.KEEP
        }
        val request = OneTimeWorkRequestBuilder<LocalModelDownloadWorker>()
            .setInputData(
                workDataOf(
                    LocalModelDownloadWorker.KEY_ARTIFACT_ID to artifact.id,
                    LocalModelDownloadWorker.KEY_MODEL_ID to artifact.id
                )
            )
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .addTag(artifact.id)
            .build()
        workManager.enqueueUniqueWork(uniqueWorkName(artifact), policy, request)
    }

    private fun pauseArtifact(artifact: LocalModelArtifact) {
        pausedMarker(artifact).apply { parentFile?.mkdirs(); writeText("paused") }
        workManager.cancelUniqueWork(uniqueWorkName(artifact))
    }

    private fun cancelArtifact(artifact: LocalModelArtifact) {
        workManager.cancelUniqueWork(uniqueWorkName(artifact))
        pausedMarker(artifact).delete()
        stagingDirectory(context, artifact).deleteRecursively()
    }

    private fun isArtifactActivelyInProgress(artifact: LocalModelArtifact): Boolean {
        val state = runCatching {
            workManager.getWorkInfosForUniqueWork(uniqueWorkName(artifact)).get().lastOrNull()?.state
        }.getOrNull()
        return state == WorkInfo.State.ENQUEUED || state == WorkInfo.State.RUNNING || state == WorkInfo.State.BLOCKED
    }

    private fun currentInstalledArtifactIds(): Set<String> =
        LocalModelCatalog.artifacts
            .filter { artifact -> isArtifactInstalled(artifact, installedDirectory(context, artifact)) }
            .mapTo(HashSet()) { it.id }

    private fun artifactStateFor(artifact: LocalModelArtifact, workInfo: WorkInfo?): ArtifactRuntimeState {
        if (isArtifactInstalled(artifact, installedDirectory(context, artifact))) {
            return ArtifactRuntimeState(
                artifact = artifact,
                status = LocalModelInstallStatus.INSTALLED,
                downloadedBytes = artifact.downloadSizeBytes
            )
        }
        val partial = stagingBytes(artifact, stagingDirectory(context, artifact))
        if (pausedMarker(artifact).exists()) {
            return ArtifactRuntimeState(
                artifact = artifact,
                status = LocalModelInstallStatus.PAUSED,
                downloadedBytes = partial
            )
        }
        val workBytes = workInfo?.progress?.getLong(LocalModelDownloadWorker.KEY_DOWNLOADED_BYTES, -1L) ?: -1L
        val status = when (workInfo?.state) {
            WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> LocalModelInstallStatus.QUEUED
            WorkInfo.State.RUNNING -> {
                if (workInfo.progress.getString(LocalModelDownloadWorker.KEY_STAGE) == LocalModelDownloadWorker.STAGE_VERIFYING) {
                    LocalModelInstallStatus.VERIFYING
                } else {
                    LocalModelInstallStatus.DOWNLOADING
                }
            }
            WorkInfo.State.FAILED -> LocalModelInstallStatus.FAILED
            else -> LocalModelInstallStatus.NOT_INSTALLED
        }
        return ArtifactRuntimeState(
            artifact = artifact,
            status = status,
            downloadedBytes = if (workBytes >= 0L) workBytes.coerceAtMost(artifact.downloadSizeBytes) else partial,
            error = workInfo?.outputData?.getString(LocalModelDownloadWorker.KEY_ERROR)
        )
    }

    private fun isCompatible(profile: OfflineProfile): Boolean =
        Build.VERSION.SDK_INT >= profile.minAndroidApi && deviceRamMb >= profile.minRamMb

    private fun pausedMarker(artifact: LocalModelArtifact) = File(artifactRoot(context, artifact), ".paused")

    private fun requireProfile(profileId: String): OfflineProfile =
        LocalModelCatalog.findProfile(profileId) ?: throw IllegalArgumentException("Unknown offline profile: $profileId")

    companion object {
        fun uniqueWorkName(artifact: LocalModelArtifact) = "local-artifact-${artifact.id}"

        fun artifactRoot(context: Context, artifact: LocalModelArtifact) =
            File(context.filesDir, "models/${artifact.storageSubdir}/${artifact.id}")

        fun installedDirectory(context: Context, artifact: LocalModelArtifact) =
            File(artifactRoot(context, artifact), artifact.version)

        fun stagingDirectory(context: Context, artifact: LocalModelArtifact) =
            File(artifactRoot(context, artifact), "${artifact.version}.staging")

        internal fun stagingBytes(artifact: LocalModelArtifact, staging: File): Long = when (val source = artifact.source) {
            is ArtifactDownloadSource.TarBz2Archive -> {
                val complete = File(staging, source.archive.name)
                val partial = File(staging, "${source.archive.name}.part")
                when {
                    complete.isFile && complete.length() == source.archive.sizeBytes -> source.archive.sizeBytes
                    partial.isFile -> partial.length().coerceAtMost(source.archive.sizeBytes)
                    else -> 0L
                }
            }
            is ArtifactDownloadSource.DirectFiles -> {
                source.files.sumOf { file ->
                    val complete = File(staging, file.name)
                    val partial = File(staging, "${file.name}.part")
                    when {
                        complete.isFile && complete.length() == file.sizeBytes -> file.sizeBytes
                        partial.isFile -> partial.length().coerceAtMost(file.sizeBytes)
                        else -> 0L
                    }
                }
            }
        }

        internal fun progressPercent(bytes: Long, total: Long, maxPct: Int): Int =
            if (total <= 0L) 0 else ((bytes * 100L) / total).toInt().coerceIn(0, maxPct)

        fun isInstalled(artifact: LocalModelArtifact, directory: File): Boolean =
            isArtifactInstalled(artifact, directory)

        fun isArtifactInstalled(artifact: LocalModelArtifact, directory: File): Boolean {
            val marker = File(directory, "installed.marker")
            if (!marker.isFile) return false
            val revision = runCatching { marker.readText().trim() }.getOrNull() ?: return false
            if (revision != artifact.revision && revision !in artifact.legacyRevisions) return false
            return artifact.files.all { f -> File(directory, f.name).let { it.isFile && it.length() == f.sizeBytes } }
        }

        internal fun artifactsToDownloadForProfile(
            profile: OfflineProfile,
            installedArtifactIds: Set<String>
        ): List<LocalModelArtifact> = buildList {
            if (profile.asrArtifactId !in installedArtifactIds) add(profile.asrArtifact)
            if (profile.llmArtifactId !in installedArtifactIds) add(profile.llmArtifact)
        }

        internal fun artifactsToDeleteForProfile(
            profile: OfflineProfile,
            installedArtifactIds: Set<String>,
            allProfiles: List<OfflineProfile> = LocalModelCatalog.profiles
        ): List<LocalModelArtifact> = buildList {
            add(profile.asrArtifact)
            val sharedLlmUsedByAnotherInstalledProfile = allProfiles.any { other ->
                other.id != profile.id &&
                    other.llmArtifactId == profile.llmArtifactId &&
                    other.asrArtifactId in installedArtifactIds
            }
            if (!sharedLlmUsedByAnotherInstalledProfile) {
                add(profile.llmArtifact)
            }
        }

        internal fun aggregateProfileState(
            profile: OfflineProfile,
            asrState: ArtifactRuntimeState,
            llmState: ArtifactRuntimeState,
            isCompatible: Boolean
        ): LocalModelState {
            val asrDone = asrState.isInstalled
            val llmDone = llmState.isInstalled
            val totalBytes = profile.totalDownloadSizeBytes
            val downloadedBytes = (asrState.downloadedBytes + llmState.downloadedBytes).coerceAtMost(totalBytes)
            val remainingBytes = (if (asrDone) 0L else profile.asrArtifact.downloadSizeBytes) +
                (if (llmDone) 0L else profile.llmArtifact.downloadSizeBytes)

            if (asrDone && llmDone) {
                return LocalModelState(
                    profile = profile,
                    status = LocalModelInstallStatus.INSTALLED,
                    progressPercent = 100,
                    downloadedBytes = totalBytes,
                    remainingDownloadBytes = 0L,
                    isSharedLlmAlreadyInstalled = false,
                    error = null,
                    isCompatible = isCompatible
                )
            }

            // A shared summary download must not expose Pause/Cancel on untouched profiles.
            val usesLlmDownload = asrState.status != LocalModelInstallStatus.NOT_INSTALLED
            val statuses = if (usesLlmDownload) listOf(asrState.status, llmState.status) else listOf(asrState.status)
            val combinedStatus = when {
                LocalModelInstallStatus.DOWNLOADING in statuses -> LocalModelInstallStatus.DOWNLOADING
                LocalModelInstallStatus.VERIFYING in statuses -> LocalModelInstallStatus.VERIFYING
                LocalModelInstallStatus.QUEUED in statuses -> LocalModelInstallStatus.QUEUED
                LocalModelInstallStatus.PAUSED in statuses -> LocalModelInstallStatus.PAUSED
                LocalModelInstallStatus.FAILED in statuses -> LocalModelInstallStatus.FAILED
                else -> LocalModelInstallStatus.NOT_INSTALLED
            }
            val pct = when (combinedStatus) {
                LocalModelInstallStatus.NOT_INSTALLED -> 0
                else -> progressPercent(downloadedBytes, totalBytes, 99)
            }
            val error = asrState.error ?: llmState.error.takeIf { usesLlmDownload }
            return LocalModelState(
                profile = profile,
                status = combinedStatus,
                progressPercent = pct,
                downloadedBytes = downloadedBytes,
                remainingDownloadBytes = remainingBytes,
                isSharedLlmAlreadyInstalled = llmDone && !asrDone,
                error = error,
                isCompatible = isCompatible
            )
        }
    }
}

data class InstalledLocalModel(
    val profile: OfflineProfile,
    val asrArtifact: LocalModelArtifact,
    val asrDirectory: File,
    val llmArtifact: LocalModelArtifact,
    val llmModelFile: File?
)

class LocalModelUnavailableException(message: String) : Exception(message)

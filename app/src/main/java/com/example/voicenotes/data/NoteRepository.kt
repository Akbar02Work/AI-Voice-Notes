package com.example.voicenotes.data

import com.example.voicenotes.ai.*
import com.example.voicenotes.network.*
import com.example.voicenotes.util.AudioCacheManager
import java.io.File
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Singleton
open class NoteRepository {
    private val noteDao: NoteDao
    private val localAiService: LocalAiGateway
    private val cloudAiService: CloudAiGateway?
    private val userPreferences: UserPreferencesRepository

    @Inject
    constructor(
        noteDao: NoteDao,
        localAiService: LocalAiService,
        cloudAiService: CloudAiService,
        userPreferences: UserPreferencesRepository
    ) : this(noteDao, localAiService as LocalAiGateway, cloudAiService as CloudAiGateway, userPreferences)

    internal constructor(
        noteDao: NoteDao,
        localAiService: LocalAiGateway,
        cloudAiService: CloudAiGateway? = null,
        userPreferences: UserPreferencesRepository
    ) {
        this.noteDao = noteDao
        this.localAiService = localAiService
        this.cloudAiService = cloudAiService
        this.userPreferences = userPreferences
    }

    private val localInferenceMutex = Mutex()
    // Serialize short read-modify-write sections, never inference or network calls.
    private val mutations = Mutex()
    private val active = mutableMapOf<Long, Job>()

    open fun getAllNotes(): Flow<List<NoteEntity>> = noteDao.getAllNotes()
    open fun getTrashedNotes(): Flow<List<NoteEntity>> = noteDao.getTrashedNotes()
    open fun getTrashedCount(): Flow<Int> = noteDao.countTrashedNotes()
    open fun observeNoteById(noteId: Long): Flow<NoteEntity?> = noteDao.observeNoteById(noteId)
    open suspend fun getNoteById(noteId: Long) = noteDao.getNoteById(noteId)
    open suspend fun updateNoteTitle(noteId: Long, newTitle: String) =
        mutations.withLock { noteDao.updateNoteTitle(noteId, newTitle) }
    open suspend fun setNotePinned(noteId: Long, isPinned: Boolean) =
        mutations.withLock { noteDao.updatePinned(noteId, isPinned) }
    open suspend fun setNotesPinned(ids: List<Long>, isPinned: Boolean) =
        mutations.withLock { noteDao.setPinned(ids, isPinned) }
    open suspend fun moveToTrash(noteId: Long) = moveNotesToTrash(listOf(noteId))
    open suspend fun moveNotesToTrash(ids: List<Long>) = mutations.withLock {
        noteDao.trash(ids, System.currentTimeMillis())
        ids.forEach { id ->
            active.remove(id)?.cancel()
            NoteProcessingProgress.clear(id)
        }
    }

    open suspend fun restoreFromTrash(noteId: Long) = restoreNotesFromTrash(listOf(noteId))
    open suspend fun restoreNotesFromTrash(ids: List<Long>) = mutations.withLock { noteDao.restore(ids) }

    suspend fun deleteNotePermanently(noteId: Long) = withContext(Dispatchers.IO) {
        mutations.withLock {
            val note = noteDao.getNoteById(noteId) ?: return@withLock
            if (note.deletedAt == null) return@withLock
            // Leave the row in Trash for retry if the recording could not be removed.
            AudioCacheManager.deleteAudioFile(note.audioPath)
            noteDao.deleteNote(noteId)
        }
    }

    suspend fun emptyTrash() {
        val notes = noteDao.getTrashedNotesSnapshot()
        var failure: IOException? = null
        for (note in notes) {
            try {
                deleteNotePermanently(note.id)
            } catch (e: IOException) {
                failure = e
            }
        }
        failure?.let { throw it }
    }

    private fun draft(file: File) = NoteEntity(
        title = DRAFT_TITLE, rawText = "", summary = "", status = NoteStatus.DRAFT,
        audioPath = file.absolutePath, processingError = "", processingErrorCode = "AUDIO_ONLY"
    )

    open suspend fun saveAudioOnly(file: File): Long = mutations.withLock { noteDao.insertNote(draft(file)) }

    /** Legacy jobs have no captured authorization. Recover their audio, never infer a destination. */
    suspend fun recoverRecordings(directory: File, startupTime: Long): List<NoteEntity> = mutations.withLock {
        noteDao.recoverInterruptedProcessingNotes()
        val known = noteDao.knownAudioPaths().toHashSet()
        directory.listFiles()?.forEach { file ->
            if (file.name.startsWith("audio_") && file.extension == "m4a" && file.isFile &&
                file.absolutePath !in known && file.length() > 0 && file.lastModified() in 1L until startupTime
            ) {
                noteDao.insertNote(draft(file).copy(timestamp = file.lastModified()))
            }
        }
        noteDao.pendingRequests()
    }

    /** Never upgrade a recording to cloud processing after the microphone was started. */
    open suspend fun createPendingNote(audioFile: File, durationMs: Long, consentAtStart: String?): Long =
        mutations.withLock {
            val prefs = try {
                userPreferences.getPreferences()
            } catch (_: IOException) {
                // A broken preferences file must not orphan a valid recording.
                return@withLock noteDao.insertNote(draft(audioFile))
            }
            val cloud = prefs.effectiveInferenceMode == InferenceMode.CLOUD
            val note = draft(audioFile)
            val request = when {
                cloud && prefs.cloudConsentId != consentAtStart -> note
                cloud && durationMs > 30 * 60_000L ->
                    note.copy(status = NoteStatus.FAILED, processingErrorCode = "CLOUD_LIMIT")
                !cloud && prefs.selectedLocalModelId.isNullOrBlank() -> note
                else -> note.pending(prefs, forceLocal = false)
            }
            noteDao.insertNote(request)
        }

    /** WorkManager may reject an enqueue after Room committed the pending state. */
    internal suspend fun schedulingFailed(note: NoteEntity) {
        if (note.requestId == null) return
        mutations.withLock {
            if (note.id in active) return
            val latest = current(note.id, note.requestId) ?: return
            noteDao.updateNote(latest.finished(NoteStatus.DRAFT, DRAFT_TITLE).copy(
                processingError = "", processingErrorCode = "INTERRUPTED"
            ))
        }
    }

    suspend fun prepareRetry(id: Long, forceLocal: Boolean): NoteEntity? = mutations.withLock {
        val current = noteDao.getNoteById(id) ?: return null
        if (current.deletedAt != null || current.status == NoteStatus.PROCESSING) return null
        val prefs = userPreferences.getPreferences()
        if (!forceLocal && prefs.effectiveInferenceMode == InferenceMode.CLOUD &&
            current.processingErrorCode == "CLOUD_LIMIT") return null
        current.pending(prefs, forceLocal).also { noteDao.updateNote(it) }
    }

    private fun NoteEntity.pending(prefs: UserPreferences, forceLocal: Boolean): NoteEntity {
        val mode = if (forceLocal) InferenceMode.LOCAL else prefs.effectiveInferenceMode
        val cloud = mode == InferenceMode.CLOUD
        val operation = UUID.randomUUID().toString()
        return copy(
            title = if (isPlaceholderTitle(title)) PROCESSING_TITLE else title,
            status = NoteStatus.PROCESSING, processingError = null, processingErrorCode = null,
            // Older versions used the summary column to hold failures.
            summary = if (processingError == null && status in listOf(NoteStatus.DRAFT, NoteStatus.FAILED)) "" else summary,
            requestId = operation, requestedMode = mode.name,
            requestedModelId = prefs.selectedLocalModelId.takeUnless { cloud },
            cloudConsentId = prefs.cloudConsentId.takeIf { cloud },
            // An unsuccessful local fallback must not lose a timed-out cloud operation.
            cloudOperationKey = cloudOperationKey ?: if (cloud) "note-$operation" else null
        )
    }

    private suspend fun current(id: Long, request: String): NoteEntity? =
        noteDao.getNoteById(id)?.takeIf {
            it.status == NoteStatus.PROCESSING && it.deletedAt == null && it.requestId == request
        }

    private suspend fun updatePending(note: NoteEntity, transform: (NoteEntity) -> NoteEntity) {
        mutations.withLock {
            val latest = current(note.id, checkNotNull(note.requestId)) ?: return
            noteDao.updateNote(transform(latest))
        }
    }

    suspend fun runPending(noteId: Long, requestId: String) = coroutineScope {
        val job = currentCoroutineContext().job
        val note = mutations.withLock {
            val pending = current(noteId, requestId) ?: return@coroutineScope
            if (noteId in active) return@coroutineScope
            active[noteId] = job
            pending
        }
        try {
            val file = File(note.audioPath)
            if (!file.isFile || file.length() == 0L) {
                fail(note, "MISSING_AUDIO")
                return@coroutineScope
            }
            val (text, result) = when (note.requestedMode) {
                InferenceMode.CLOUD.name -> processWithCloud(note, file)
                InferenceMode.LOCAL.name -> processWithLocal(note, file)
                else -> throw IllegalStateException("Missing processing mode")
            }
            // Never mix an old summary with a different transcript from a partial response.
            if (result.summary.isBlank() && note.summary.isNotBlank()) throw CloudProcessingException()
            updatePending(note) { latest ->
                latest.finished(NoteStatus.SYNCED, result.title).copy(
                    rawText = text, summary = result.summary,
                    processingMode = note.requestedMode, cloudOperationKey = null
                )
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable) { fail(note, "INTERRUPTED") }
            throw e
        } catch (e: Exception) {
            fail(note, note.failureCode(e))
            throw e
        } finally {
            withContext(NonCancellable) {
                mutations.withLock {
                    if (active[noteId] === job) {
                        active.remove(noteId)
                        NoteProcessingProgress.clear(noteId)
                    }
                }
            }
        }
    }

    private class ConsentChanged : Exception()

    private suspend fun processWithCloud(note: NoteEntity, file: File): Pair<String, AiSummary> {
        val service = cloudAiService?.takeIf { it.isConfigured } ?: throw CloudNotConfiguredException()
        suspend fun checkConsent() {
            val prefs = userPreferences.getPreferences()
            if (prefs.effectiveInferenceMode != InferenceMode.CLOUD || prefs.cloudConsentId != note.cloudConsentId ||
                current(note.id, checkNotNull(note.requestId)) == null
            ) throw ConsentChanged()
        }
        checkConsent()
        NoteProcessingProgress.set(note.id, ProcessingStage.TRANSCRIBING)
        val result = service.processNote(file, checkNotNull(note.cloudOperationKey), beforeUpload = { checkConsent() })
        return result.rawText to AiSummary(title = result.title, summary = result.summary)
    }

    private suspend fun processWithLocal(note: NoteEntity, file: File): Pair<String, AiSummary> =
        localInferenceMutex.withLock {
            val model = note.requestedModelId ?: throw LocalModelUnavailableException("No model selected")
            NoteProcessingProgress.set(note.id, ProcessingStage.TRANSCRIBING)
            val text = try {
                localAiService.transcribe(AudioInput(file), model).also { text ->
                    if (text.isBlank()) throw NoSpeechException()
                    if (note.rawText.isBlank()) updatePending(note) { it.copy(rawText = text) }
                }
            } finally {
                withContext(NonCancellable) { localAiService.releaseTranscriber() }
            }
            currentCoroutineContext().ensureActive()
            NoteProcessingProgress.set(note.id, ProcessingStage.SUMMARIZING)
            val llm = try {
                localAiService.summarizeWithLlm(text, model)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            text to (llm ?: localAiService.summarize(text))
        }

    private fun NoteEntity.finished(state: NoteStatus, fallbackTitle: String) = copy(
        title = if (isPlaceholderTitle(title)) fallbackTitle else title,
        status = state, requestId = null, requestedMode = null, requestedModelId = null, cloudConsentId = null
    )

    private suspend fun fail(note: NoteEntity, code: String) = updatePending(note) { latest ->
        val draft = code in setOf("INTERRUPTED", "AUDIO_ONLY", "OFFLINE", "CLOUD_PENDING")
        latest.finished(if (draft) NoteStatus.DRAFT else NoteStatus.FAILED, if (draft) DRAFT_TITLE else FAILED_TITLE)
            .copy(processingError = "", processingErrorCode = code,
                cloudOperationKey = latest.cloudOperationKey.takeUnless { code == "CLOUD_REFUNDED" || code == "CLOUD_EXPIRED" })
    }

    private fun NoteEntity.failureCode(error: Exception): String = when (error) {
        is ConsentChanged -> "INTERRUPTED"
        is LocalModelUnavailableException -> if (requestedModelId == null) "AUDIO_ONLY" else "LOCAL_MODEL"
        is NoSpeechException -> "NO_SPEECH"
        is CloudSubscriptionInactiveException, is CloudAuthExpiredException, is CloudNotConfiguredException -> "CLOUD_INACTIVE"
        is CloudQuotaExceededException -> "CLOUD_QUOTA"
        is CloudAudioTooLongException -> "CLOUD_LIMIT"
        is CloudProcessingException -> when {
            error.refunded -> "CLOUD_REFUNDED"
            error.code in listOf("REQUEST_RESULT_EXPIRED", "IDEMPOTENCY_KEY_CONFLICT") -> "CLOUD_EXPIRED"
            error.code == "REQUEST_IN_PROGRESS" -> "CLOUD_PENDING"
            else -> "CLOUD_FAILED"
        }
        is IOException -> if (requestedMode == InferenceMode.CLOUD.name) "OFFLINE" else "LOCAL_FAILED"
        else -> if (requestedMode == InferenceMode.CLOUD.name) "CLOUD_FAILED" else "LOCAL_FAILED"
    }

    internal companion object {
        const val PROCESSING_TITLE = "Processing..."
        const val DRAFT_TITLE = "Draft note"
        const val FAILED_TITLE = "Failed note"
        val PLACEHOLDER_TITLES = setOf(PROCESSING_TITLE, DRAFT_TITLE, FAILED_TITLE)

        fun isPlaceholderTitle(title: String): Boolean = title.isBlank() || title.trim() in PLACEHOLDER_TITLES
    }
}

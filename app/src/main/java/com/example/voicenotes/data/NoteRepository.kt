package com.example.voicenotes.data

import com.example.voicenotes.ai.*
import com.example.voicenotes.network.CloudNotConfiguredException
import com.example.voicenotes.network.CloudProcessingException
import com.example.voicenotes.util.AudioCacheManager
import java.io.File
import java.io.IOException
import java.util.Collections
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
    private val inFlightNotes = Collections.synchronizedSet(mutableSetOf<Long>())
    private val recoveryMutex = Mutex()
    private var recoveredInterruptedNotes = false

    open fun getAllNotes(): Flow<List<NoteEntity>> = noteDao.getAllNotes()
    open fun getTrashedNotes(): Flow<List<NoteEntity>> = noteDao.getTrashedNotes()
    open fun getTrashedCount(): Flow<Int> = noteDao.countTrashedNotes()
    open fun observeNoteById(noteId: Long): Flow<NoteEntity?> = noteDao.observeNoteById(noteId)
    open suspend fun getNoteById(noteId: Long): NoteEntity? = noteDao.getNoteById(noteId)
    open suspend fun deleteNote(noteId: Long) = noteDao.deleteNote(noteId)
    open suspend fun updateNoteTitle(noteId: Long, newTitle: String) = noteDao.updateNoteTitle(noteId, newTitle)
    open suspend fun setNotePinned(noteId: Long, isPinned: Boolean) = noteDao.updatePinned(noteId, isPinned)
    open suspend fun moveToTrash(noteId: Long, deletedAt: Long = System.currentTimeMillis()) = noteDao.moveToTrash(noteId, deletedAt)
    open suspend fun restoreFromTrash(noteId: Long) = noteDao.restoreFromTrash(noteId)

    suspend fun deleteNotePermanently(noteId: Long) {
        noteDao.getNoteById(noteId)?.let { AudioCacheManager.deleteAudioFile(it.audioPath) }
        noteDao.deleteNote(noteId)
    }

    suspend fun emptyTrash() {
        noteDao.getTrashedNotesSnapshot().forEach { AudioCacheManager.deleteAudioFile(it.audioPath) }
        noteDao.deleteAllTrashedNotes()
    }

    suspend fun recoverInterruptedProcessingNotes() = recoveryMutex.withLock {
        if (recoveredInterruptedNotes) return@withLock
        val activeIds = synchronized(inFlightNotes) { inFlightNotes.toList() }
        noteDao.recoverInterruptedProcessingNotes(
            activeIds, NoteStatus.PROCESSING, NoteStatus.DRAFT, PROCESSING_TITLE, DRAFT_TITLE
        )
        recoveredInterruptedNotes = true
    }

    /** Stores a just-recorded file as a PROCESSING note; processing itself is queued separately. */
    open suspend fun createPendingNote(audioFile: File): Long {
        recoverInterruptedProcessingNotes()
        return noteDao.insertNote(NoteEntity(title = PROCESSING_TITLE, rawText = "", summary = "", audioPath = audioFile.absolutePath, status = NoteStatus.PROCESSING))
    }

    open suspend fun processVoiceNote(audioFile: File) {
        val noteId = createPendingNote(audioFile)
        processNoteById(noteId, audioFile, preservedTitle = null)
    }

    open suspend fun retryNote(noteId: Long) = retryNoteInternal(noteId, forceLocal = false)

    open suspend fun retryNoteLocally(noteId: Long) = retryNoteInternal(noteId, forceLocal = true)

    private suspend fun retryNoteInternal(noteId: Long, forceLocal: Boolean) {
        recoverInterruptedProcessingNotes()
        if (!inFlightNotes.add(noteId)) return
        try {
            val note = noteDao.getNoteById(noteId) ?: return
            val audioFile = File(note.audioPath)
            val customTitle = note.title.takeUnless(::isPlaceholderTitle)
            if (!audioFile.exists() || audioFile.length() == 0L) {
                val missing = !audioFile.exists()
                val detail = if (missing) "Audio file missing" else "Audio file is empty"
                val errMsg = if (missing) "Audio file not found: ${note.audioPath}" else "Audio file is empty: ${note.audioPath}"
                markUnprocessed(note, detail, NoteStatus.FAILED, FAILED_TITLE, customTitle)
                throw IOException(errMsg)
            }
            if (note.status == NoteStatus.SYNCED && note.cloudOperationKey != null) {
                noteDao.updateCloudOperationKey(noteId, null)
            }
            val processing = note.copy(
                title = customTitle ?: PROCESSING_TITLE,
                status = NoteStatus.PROCESSING,
                summary = note.previousSummary(),
                processingError = null
            )
            noteDao.updateProcessingFields(
                NoteProcessingFields(noteId, processing.title, processing.rawText, processing.summary, NoteStatus.PROCESSING)
            )
            processNoteById(
                noteId = noteId,
                audioFile = audioFile,
                preservedTitle = customTitle,
                alreadyTracked = true,
                fallbackNote = processing,
                forceLocal = forceLocal
            )
        } finally {
            inFlightNotes.remove(noteId)
        }
    }

    private suspend fun processNoteById(
        noteId: Long,
        audioFile: File,
        preservedTitle: String?,
        alreadyTracked: Boolean = false,
        fallbackNote: NoteEntity? = null,
        forceLocal: Boolean = false
    ) {
        if (!alreadyTracked && !inFlightNotes.add(noteId)) return
        var currentNote = fallbackNote
        try {
            val note = noteDao.getNoteById(noteId) ?: return
            currentNote = note
            val prefs = userPreferences.getPreferences()
            if (!audioFile.exists() || audioFile.length() == 0L) throw IOException("Audio file is missing or empty")
            val (transcription, summary) = if (!forceLocal && prefs.inferenceMode == InferenceMode.CLOUD) {
                processWithCloud(note, audioFile)
            } else {
                processWithLocal(note, audioFile, prefs)
            }
            val finalTitle = preservedTitle ?: summary.title
            noteDao.updateProcessingFields(
                NoteProcessingFields(noteId, finalTitle, transcription, summary.summary, NoteStatus.SYNCED)
            )
        } catch (e: CancellationException) {
            currentNote?.let { note ->
                withContext(NonCancellable) { markUnprocessed(noteDao.getNoteById(noteId) ?: note, "Processing cancelled", NoteStatus.DRAFT, DRAFT_TITLE, preservedTitle) }
            }
            throw e
        } catch (e: IOException) {
            currentNote?.let { note -> markUnprocessed(noteDao.getNoteById(noteId) ?: note, e.message, NoteStatus.DRAFT, DRAFT_TITLE, preservedTitle) }
            throw e
        } catch (e: Exception) {
            currentNote?.let { note -> markUnprocessed(noteDao.getNoteById(noteId) ?: note, e.message, NoteStatus.FAILED, FAILED_TITLE, preservedTitle) }
            throw e
        } finally {
            NoteProcessingProgress.clear(noteId)
            if (!alreadyTracked) inFlightNotes.remove(noteId)
        }
    }

    private suspend fun processWithCloud(
        note: NoteEntity,
        audioFile: File
    ): Pair<String, AiSummary> {
        NoteProcessingProgress.set(note.id, ProcessingStage.TRANSCRIBING)
        val cloud = cloudAiService ?: throw CloudNotConfiguredException()
        if (!cloud.isConfigured) throw CloudNotConfiguredException()
        val idempotencyKey = note.cloudOperationKey ?: "note-${note.id}-${UUID.randomUUID()}".also {
            noteDao.updateCloudOperationKey(note.id, it)
        }
        val result = try {
            cloud.processNote(audioFile = audioFile, idempotencyKey = idempotencyKey)
        } catch (error: CloudProcessingException) {
            if (error.refunded) noteDao.updateCloudOperationKey(note.id, null)
            throw error
        }
        return result.rawText to AiSummary(title = result.title, summary = result.summary)
    }

    private suspend fun processWithLocal(
        note: NoteEntity,
        audioFile: File,
        prefs: UserPreferences
    ): Pair<String, AiSummary> = localInferenceMutex.withLock {
        // Stage 1: Transcribe audio and immediately persist rawText while still PROCESSING
        NoteProcessingProgress.set(note.id, ProcessingStage.TRANSCRIBING)
        val transcription = localAiService.transcribe(AudioInput(audioFile), prefs.selectedLocalModelId)
        if (note.rawText.isBlank()) {
            noteDao.updateProcessingFields(
                NoteProcessingFields(note.id, note.title, transcription, note.summary, NoteStatus.PROCESSING)
            )
        }

        // Stage 2: Evict ASR recognizer to reclaim RAM before on-device LLM summarization
        localAiService.releaseTranscriber()

        // Stage 3: Summarize with on-device LLM, falling back safely to extractive LocalTextProcessor
        NoteProcessingProgress.set(note.id, ProcessingStage.SUMMARIZING)
        val llmSummary = try {
            localAiService.summarizeWithLlm(transcription, prefs.selectedLocalModelId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
        val summary = llmSummary ?: localAiService.summarize(transcription)
        transcription to summary
    }

    private suspend fun markUnprocessed(note: NoteEntity, detail: String?, status: NoteStatus, placeholderTitle: String, preservedTitle: String? = null) {
        val resolvedTitle = when {
            note.title != PROCESSING_TITLE && note.title.isNotBlank() -> note.title
            !preservedTitle.isNullOrBlank() && preservedTitle !in PLACEHOLDER_TITLES -> preservedTitle
            else -> placeholderTitle
        }
        noteDao.updateProcessingFields(
            NoteProcessingFields(
                note.id, resolvedTitle, note.rawText, note.previousSummary(), status, detail?.take(180).orEmpty()
            )
        )
    }

    private fun NoteEntity.previousSummary(): String =
        if (processingError == null && (status == NoteStatus.DRAFT || status == NoteStatus.FAILED)) "" else summary

    internal companion object {
        const val PROCESSING_TITLE = "Processing..."
        const val DRAFT_TITLE = "Draft note"
        const val FAILED_TITLE = "Failed note"
        val PLACEHOLDER_TITLES = setOf(PROCESSING_TITLE, DRAFT_TITLE, FAILED_TITLE)

        fun isPlaceholderTitle(title: String): Boolean = title.isBlank() || title.trim() in PLACEHOLDER_TITLES
    }
}

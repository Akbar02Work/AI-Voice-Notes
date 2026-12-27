package com.example.voicenotes

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.voicenotes.ai.InferenceMode
import com.example.voicenotes.data.*
import com.example.voicenotes.util.*
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import javax.inject.Inject
import kotlin.math.pow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Immutable
data class NoteUi(
    val id: Long, val title: String, val rawText: String, val summary: String,
    val formattedDate: String, val previewText: String, val status: NoteStatus, val isPinned: Boolean = false,
    val formattedDeletedDate: String? = null,
    val formattedTime: String = "",
    val dayHeader: String = "",
    val dayEpoch: Long = 0L,
    val audioPath: String = "",
    val processingError: String? = null,
    val processingMode: String? = null,
    val processingErrorCode: String? = null
) {
    val processingErrorDetail: String get() = processingError ?: summary
    val hasSummary: Boolean get() = summary.isNotBlank() && (status == NoteStatus.SYNCED || processingError != null)
    val hasExportableText: Boolean get() = rawText.isNotBlank() || hasSummary
}

@Immutable
data class NoteDayGroup(
    val dayEpoch: Long,
    val header: String,
    val notes: List<NoteUi>
)

@Immutable
data class NotesUiState(
    val isRecording: Boolean = false,
    val isRecordingBusy: Boolean = false,
    val error: AppError? = null,
    val recordingTooShortNotice: Boolean = false
)

@HiltViewModel
class NotesViewModel private constructor(
    private val repository: NoteRepository,
    private val dateFormatter: DateFormatter,
    private val processingScheduler: NoteProcessingScheduler,
    userPreferencesFlow: Flow<UserPreferences>?,
    dayChanges: Flow<Unit>,
    private val computationDispatcher: CoroutineDispatcher
) : ViewModel() {

    @Inject
    constructor(
        repository: NoteRepository,
        dateFormatter: DateFormatter,
        processingScheduler: NoteProcessingScheduler,
        userPreferencesRepository: UserPreferencesRepository,
        dayChanges: DayChanges
    ) : this(repository, dateFormatter, processingScheduler, userPreferencesRepository.userPreferences, dayChanges.ticks, Dispatchers.Default)

    internal constructor(
        repository: NoteRepository,
        dateFormatter: DateFormatter,
        processingScheduler: NoteProcessingScheduler,
        dayChanges: Flow<Unit> = emptyFlow(),
        computationDispatcher: CoroutineDispatcher = Dispatchers.Default
    ) : this(repository, dateFormatter, processingScheduler, null, dayChanges, computationDispatcher)

    internal var recorderFactory: (Context) -> VoiceRecorder = { AudioRecorder(it.applicationContext) }
    internal var recordingDispatcher: CoroutineDispatcher = Dispatchers.IO
    private val recordingScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var recordingGeneration = 0L
    private var recordingConsent: String? = null
    private var stopAfterStart = false
    private var interruptedAfterStart = false
    internal var monotonicTimeMs: () -> Long = { System.nanoTime() / 1_000_000L }

    private var audioRecorder: VoiceRecorder? = null
    private var currentRecordingFile: File? = null
    private var recordingStartedAtMs: Long = 0L
    private var recordingTelemetryJob: Job? = null

    private val _uiState = MutableStateFlow(NotesUiState())
    val uiState: StateFlow<NotesUiState> = _uiState.asStateFlow()

    private val _recordingDurationMs = MutableStateFlow(0L)
    val recordingDurationMs: StateFlow<Long> = _recordingDurationMs.asStateFlow()

    private val _recordingAmplitude = MutableStateFlow(0f)
    val recordingAmplitude: StateFlow<Float> = _recordingAmplitude.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _isSearchActive = MutableStateFlow(false)
    val isSearchActive: StateFlow<Boolean> = _isSearchActive.asStateFlow()

    private val _isSelectionMode = MutableStateFlow(false)
    val isSelectionMode: StateFlow<Boolean> = _isSelectionMode.asStateFlow()

    private val _selectedNoteIds = MutableStateFlow<Set<Long>>(emptySet())
    val selectedNoteIds: StateFlow<Set<Long>> = _selectedNoteIds.asStateFlow()

    val recordingPreferences: StateFlow<UserPreferences?> = (userPreferencesFlow ?: flowOf(UserPreferences()))
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val noteCardDensity: StateFlow<NoteCardDensity> = (userPreferencesFlow ?: flowOf(UserPreferences()))
        .map { it.noteCardDensity }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NoteCardDensity.COMPACT)

    // Null means the first query has not finished. Publish the library and search results together.
    internal val library: StateFlow<NotesLibrary?> =
        combine(repository.getAllNotes(), dayChanges.onStart { emit(Unit) }) { entities, _ ->
            pruneSelection(entities)
            entities.map { it.toNoteUi(dateFormatter) }
        }.combine(_searchQuery) { notes, query ->
            NotesLibrary(notes, filterNotesByQuery(notes, query))
        }.flowOn(computationDispatcher)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // The list screen only shows a badge, so count in SQL instead of mapping every trashed note.
    val trashedCount: StateFlow<Int> = runCatching { repository.getTrashedCount() }
        .getOrElse { flowOf(0) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    fun openSearch() {
        _isSearchActive.value = true
    }

    fun closeSearch() {
        _isSearchActive.value = false
        _searchQuery.value = ""
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun clearSearch() {
        _searchQuery.value = ""
    }

    fun enterSelectionMode(initialNoteId: Long? = null) {
        _isSelectionMode.value = true
        if (initialNoteId != null) {
            _selectedNoteIds.update { it + initialNoteId }
        }
    }

    fun toggleNoteSelection(noteId: Long) {
        if (!_isSelectionMode.value) {
            _isSelectionMode.value = true
            _selectedNoteIds.value = setOf(noteId)
            return
        }
        _selectedNoteIds.update { current ->
            if (noteId in current) current - noteId else current + noteId
        }
    }

    fun selectAllVisible(ids: Collection<Long>) {
        if (ids.isEmpty()) return
        val visibleSet = ids.toSet()
        _isSelectionMode.value = true
        _selectedNoteIds.update { current ->
            if (visibleSet.all { it in current }) current - visibleSet else current + visibleSet
        }
    }

    fun clearSelection() {
        _isSelectionMode.value = false
        _selectedNoteIds.value = emptySet()
    }

    fun pinSelected() {
        val selectedIds = _selectedNoteIds.value
        if (selectedIds.isEmpty()) return
        val notesById = library.value?.all?.associateBy(NoteUi::id) ?: return
        val selectedNotes = selectedIds.mapNotNull(notesById::get)
        val targetPinned = if (selectedNotes.isEmpty()) true else !selectedNotes.all { it.isPinned }
        val idsToUpdate = selectedIds.toList()
        launchGuarded("toggle pin for ${idsToUpdate.size} selected notes", AppError::UpdateFailed) {
            repository.setNotesPinned(idsToUpdate, targetPinned)
            clearSelection()
        }
    }

    fun moveSelectedToTrash(onSuccess: (List<Long>) -> Unit = {}): List<Long> {
        val idsToTrash = _selectedNoteIds.value.toList()
        if (idsToTrash.isEmpty()) return emptyList()
        launchGuarded("move ${idsToTrash.size} selected notes to trash", AppError::DeleteFailed) {
            repository.moveNotesToTrash(idsToTrash)
            clearSelection()
            onSuccess(idsToTrash)
        }
        return idsToTrash
    }

    fun restoreNotesFromTrash(ids: Collection<Long>) {
        val idsToRestore = ids.toList()
        if (idsToRestore.isEmpty()) return
        launchGuarded("restore ${idsToRestore.size} notes from trash", AppError::UpdateFailed) {
            repository.restoreNotesFromTrash(idsToRestore)
        }
    }

    private fun pruneSelection(entities: List<NoteEntity>) {
        if (!_isSelectionMode.value && _selectedNoteIds.value.isEmpty()) return
        val activeIds = entities.asSequence().map(NoteEntity::id).toHashSet()
        _selectedNoteIds.update { current -> current.filterTo(LinkedHashSet()) { it in activeIds } }
        if (activeIds.isEmpty()) {
            _isSelectionMode.value = false
        }
    }

    fun moveToTrash(noteId: Long, onSuccess: () -> Unit = {}) =
        launchGuarded("move note $noteId to trash", AppError::DeleteFailed) {
            repository.moveToTrash(noteId)
            onSuccess()
        }

    fun renameNote(noteId: Long, newTitle: String) {
        val trimmed = newTitle.trim()
        if (trimmed.isEmpty()) return
        launchGuarded("rename note $noteId", AppError::UpdateFailed) {
            repository.updateNoteTitle(noteId, trimmed)
        }
    }

    fun togglePin(noteId: Long, currentlyPinned: Boolean) = launchGuarded("toggle pin for note $noteId", AppError::UpdateFailed) {
        repository.setNotePinned(noteId, !currentlyPinned)
    }

    fun startRecording(context: Context, recordingsDir: File) {
        if (_uiState.value.isRecording || _uiState.value.isRecordingBusy) return
        val generation = ++recordingGeneration
        recordingConsent = recordingPreferences.value
            ?.takeIf { it.effectiveInferenceMode == InferenceMode.CLOUD }?.cloudConsentId
        stopAfterStart = false
        interruptedAfterStart = false
        _uiState.update { it.copy(isRecordingBusy = true, error = null, recordingTooShortNotice = false) }
        val appContext = context.applicationContext ?: context
        recordingScope.launch {
            try {
                val (recorder, outputFile) = withContext(recordingDispatcher) {
                    check(recordingsDir.exists() || recordingsDir.mkdirs()) { "Unable to create recordings directory" }
                    val file = File.createTempFile("audio_", ".m4a", recordingsDir)
                    val instance = recorderFactory(appContext)
                    instance.setOnError {
                        recordingScope.launch {
                            if (generation == recordingGeneration) stopRecording(interrupted = true)
                        }
                    }
                    try { instance.start(file) } catch (e: Exception) { file.delete(); throw e }
                    instance to file
                }
                audioRecorder = recorder
                currentRecordingFile = outputFile
                recordingStartedAtMs = monotonicTimeMs()
                _recordingDurationMs.value = 0L
                _recordingAmplitude.value = 0f
                _uiState.update { it.copy(isRecording = true, isRecordingBusy = false) }
                startRecordingTelemetry(recorder)
                if (stopAfterStart) stopRecording(interruptedAfterStart)
            } catch (e: Exception) {
                runCatching { Log.e(TAG, "Failed to start recording") }
                _uiState.update { it.copy(isRecording = false, isRecordingBusy = false, error = AppError.RecordingStart) }
            }
        }
    }

    fun stopRecording(interrupted: Boolean = false) {
        if (_uiState.value.isRecordingBusy) {
            stopAfterStart = true
            interruptedAfterStart = interruptedAfterStart || interrupted
            return
        }
        val file = currentRecordingFile ?: return
        val recorder = audioRecorder ?: return
        recordingGeneration++
        val consent = recordingConsent
        recordingConsent = null
        currentRecordingFile = null
        audioRecorder = null
        val elapsedMs = (monotonicTimeMs() - recordingStartedAtMs).coerceAtLeast(0L)
        stopRecordingTelemetry()
        _uiState.update { it.copy(isRecording = false, isRecordingBusy = true) }
        recordingScope.launch {
            try {
                withContext(recordingDispatcher) {
                    try {
                        recorder.stop()
                    } catch (e: Exception) {
                        // The encoder can report an error after it wrote usable audio.
                        if (file.isFile && file.length() > 0L) repository.saveAudioOnly(file)
                        throw e
                    }
                    if (!file.isFile || file.length() == 0L) {
                        file.delete()
                        _uiState.update { it.copy(error = AppError.RecordingStop) }
                    } else if (elapsedMs < MIN_RECORDING_DURATION_MS) {
                        repository.saveAudioOnly(file)
                        if (!interrupted) _uiState.update { it.copy(recordingTooShortNotice = true) }
                    } else {
                        val noteId = repository.createPendingNote(file, elapsedMs, consent)
                        processingScheduler.enqueueRecording(noteId)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                runCatching { Log.e(TAG, "Failed to save recording") }
                _uiState.update { it.copy(error = AppError.RecordingStop) }
            } finally {
                _uiState.update { it.copy(isRecordingBusy = false) }
            }
        }
    }

    fun cancelRecording() {
        if (_uiState.value.isRecordingBusy) return
        val file = currentRecordingFile ?: return
        val recorder = audioRecorder
        recordingGeneration++
        recordingConsent = null
        currentRecordingFile = null
        audioRecorder = null
        stopRecordingTelemetry()
        _uiState.update { it.copy(isRecording = false, isRecordingBusy = true, error = null, recordingTooShortNotice = false) }
        recordingScope.launch {
            try {
                withContext(recordingDispatcher) {
                    try {
                        recorder?.cancel()
                    } finally {
                        AudioCacheManager.deleteAudioFile(file.absolutePath)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update { it.copy(error = AppError.DeleteFailed(null)) }
            } finally {
                _uiState.update { it.copy(isRecordingBusy = false) }
            }
        }
    }

    fun retryNote(note: NoteUi, forceLocal: Boolean = false) = processingScheduler.enqueue(note.id, forceLocal)
    fun clearError() = _uiState.update { it.copy(error = null) }
    fun clearRecordingTooShortNotice() = _uiState.update { it.copy(recordingTooShortNotice = false) }

    private fun startRecordingTelemetry(recorder: VoiceRecorder) {
        recordingTelemetryJob?.cancel()
        recordingTelemetryJob = viewModelScope.launch {
            var smoothed = 0f
            while (isActive) {
                _recordingDurationMs.value = (monotonicTimeMs() - recordingStartedAtMs).coerceAtLeast(0L)
                val target = normalizeAmplitude(withContext(recordingDispatcher) { recorder.maxAmplitude() })
                val factor = if (target > smoothed) AMPLITUDE_ATTACK else AMPLITUDE_DECAY
                smoothed += (target - smoothed) * factor
                if (smoothed < 0.005f) smoothed = 0f
                _recordingAmplitude.value = smoothed
                delay(AMPLITUDE_POLL_INTERVAL_MS)
            }
        }
    }

    private fun stopRecordingTelemetry() {
        recordingTelemetryJob?.cancel()
        recordingTelemetryJob = null
        _recordingDurationMs.value = 0L
        _recordingAmplitude.value = 0f
    }

    private fun launchGuarded(action: String, onErr: (String?) -> AppError, block: suspend () -> Unit) {
        viewModelScope.launch {
            try { block() } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                runCatching { Log.e(TAG, "Failed to $action", e) }
                _uiState.update { it.copy(error = onErr(e.message)) }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        stopRecordingTelemetry()
        // A cleared screen must not leave the microphone running or discard its recording.
        stopRecording(interrupted = true)
    }

    private companion object {
        const val TAG = "NotesViewModel"
        const val AMPLITUDE_POLL_INTERVAL_MS = 55L
        const val AMPLITUDE_ATTACK = 0.68f
        const val AMPLITUDE_DECAY = 0.30f
    }
}

internal const val MIN_RECORDING_DURATION_MS = 3_000L

internal data class NotesLibrary(val all: List<NoteUi>, val filtered: List<NoteUi>)

internal fun filterNotesByQuery(notes: List<NoteUi>, query: String): List<NoteUi> {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return notes
    return notes.filter { note ->
        note.title.contains(trimmed, ignoreCase = true) ||
            note.summary.contains(trimmed, ignoreCase = true) ||
            note.rawText.contains(trimmed, ignoreCase = true)
    }
}

internal fun normalizeAmplitude(rawAmplitude: Int): Float {
    val clamped = rawAmplitude.coerceIn(0, MAX_NORMALIZED_AMPLITUDE)
    if (clamped <= AMPLITUDE_NOISE_FLOOR) return 0f
    val linear = (clamped - AMPLITUDE_NOISE_FLOOR).toDouble() / (MAX_NORMALIZED_AMPLITUDE - AMPLITUDE_NOISE_FLOOR).toDouble()
    return linear.pow(0.55).toFloat().coerceIn(0f, 1f)
}

internal fun formatRecordingDuration(durationMs: Long): String {
    val totalSeconds = (durationMs / 1_000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3_600L
    val minutes = (totalSeconds % 3_600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "$hours:${twoDigits(minutes)}:${twoDigits(seconds)}"
    } else {
        "${twoDigits(minutes)}:${twoDigits(seconds)}"
    }
}

private fun twoDigits(value: Long): String {
    val safe = value.coerceIn(0L, 99L).toInt()
    return String(charArrayOf(('0'.code + safe / 10).toChar(), ('0'.code + safe % 10).toChar()))
}

private const val AMPLITUDE_NOISE_FLOOR = 160
private const val MAX_NORMALIZED_AMPLITUDE = 10_500

internal fun groupNotesByDay(notes: List<NoteUi>): List<NoteDayGroup> {
    if (notes.isEmpty()) return emptyList()
    val grouped = LinkedHashMap<Long, MutableList<NoteUi>>()
    val headers = HashMap<Long, String>()
    for (note in notes) {
        grouped.getOrPut(note.dayEpoch) { mutableListOf() }.add(note)
        if (note.dayEpoch !in headers) {
            headers[note.dayEpoch] = note.dayHeader
        }
    }
    return grouped.entries.map { (epoch, items) ->
        NoteDayGroup(
            dayEpoch = epoch,
            header = headers[epoch].orEmpty(),
            notes = items
        )
    }
}

internal fun NoteEntity.toNoteUi(dateFormatter: DateFormatter): NoteUi {
    return NoteUi(
        id = id, title = title, rawText = rawText, summary = summary,
        formattedDate = dateFormatter.formatTimestamp(timestamp),
        previewText = buildPreview(rawText), status = status, isPinned = isPinned,
        formattedDeletedDate = deletedAt?.let(dateFormatter::formatTimestamp),
        formattedTime = runCatching { dateFormatter.formatTime(timestamp) }.getOrDefault(""),
        dayHeader = runCatching { dateFormatter.formatDayHeader(timestamp) }.getOrDefault(""),
        dayEpoch = runCatching { dateFormatter.dayEpoch(timestamp) }.getOrDefault(0L),
        audioPath = audioPath,
        processingError = processingError,
        processingMode = processingMode,
        processingErrorCode = processingErrorCode
    )
}

private fun buildPreview(rawText: String): String {
    val limit = rawText.length.coerceAtMost(100)
    val sb = StringBuilder(if (rawText.length > 100) 103 else limit)
    for (i in 0 until limit) sb.append(if (rawText[i] == '\n') ' ' else rawText[i])
    if (rawText.length > 100) sb.append("...")
    return sb.toString()
}

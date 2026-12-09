package com.example.voicenotes

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.voicenotes.data.*
import com.example.voicenotes.util.*
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import javax.inject.Inject
import kotlin.math.pow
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
    val formattedDuration: String? = null,
    val durationMs: Long? = null,
    val processingError: String? = null
) {
    val processingErrorDetail: String get() = processingError ?: summary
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
    val error: AppError? = null,
    val recordingTooShortNotice: Boolean = false
)

@HiltViewModel
class NotesViewModel private constructor(
    private val repository: NoteRepository,
    private val dateFormatter: DateFormatter,
    private val processingScheduler: NoteProcessingScheduler,
    userPreferencesFlow: Flow<UserPreferences>?,
    dayChanges: Flow<Unit>
) : ViewModel() {

    @Inject
    constructor(
        repository: NoteRepository,
        dateFormatter: DateFormatter,
        processingScheduler: NoteProcessingScheduler,
        userPreferencesRepository: UserPreferencesRepository,
        dayChanges: DayChanges
    ) : this(repository, dateFormatter, processingScheduler, userPreferencesRepository.userPreferences, dayChanges.ticks)

    internal constructor(
        repository: NoteRepository,
        dateFormatter: DateFormatter,
        processingScheduler: NoteProcessingScheduler,
        dayChanges: Flow<Unit> = emptyFlow()
    ) : this(repository, dateFormatter, processingScheduler, null, dayChanges)

    internal var recorderFactory: (Context) -> VoiceRecorder = { AudioRecorder(it.applicationContext) }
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

    private val _audioDurations = MutableStateFlow<Map<String, Long>>(emptyMap())

    private val _isSelectionMode = MutableStateFlow(false)
    val isSelectionMode: StateFlow<Boolean> = _isSelectionMode.asStateFlow()

    private val _selectedNoteIds = MutableStateFlow<Set<Long>>(emptySet())
    val selectedNoteIds: StateFlow<Set<Long>> = _selectedNoteIds.asStateFlow()

    val noteCardDensity: StateFlow<NoteCardDensity> = (userPreferencesFlow ?: flowOf(UserPreferences()))
        .map { it.noteCardDensity }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NoteCardDensity.COMPACT)

    private val _hasLoadedNotes = MutableStateFlow(false)
    val hasLoadedNotes: StateFlow<Boolean> = _hasLoadedNotes.asStateFlow()

    // Re-map on day change too: "Today"/"Yesterday" labels are computed here, not in the UI.
    val notes: StateFlow<List<NoteUi>> = combine(repository.getAllNotes(), dayChanges.onStart { emit(Unit) }) { entities, _ -> entities }
        .onEach { entities ->
            _hasLoadedNotes.value = true
            pruneSelection(entities)
            preloadAudioDurations(entities)
        }
        .map { entities -> entities.map { it.toNoteUi(dateFormatter) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val filteredNotes: StateFlow<List<NoteUi>> = combine(notes, _searchQuery, _audioDurations) { list, query, durations ->
        filterNotesByQuery(list, query).map { note ->
            val resolvedMs = note.durationMs ?: durations[note.audioPath]
            if (resolvedMs != note.durationMs) {
                note.copy(
                    durationMs = resolvedMs,
                    formattedDuration = resolvedMs?.let(::formatAudioDuration)
                )
            } else {
                note
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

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
        val notesById = notes.value.associateBy(NoteUi::id)
        val selectedNotes = selectedIds.mapNotNull(notesById::get)
        val targetPinned = if (selectedNotes.isEmpty()) true else !selectedNotes.all { it.isPinned }
        val idsToUpdate = selectedIds.toList()
        clearSelection()
        launchGuarded("toggle pin for ${idsToUpdate.size} selected notes", AppError::UpdateFailed) {
            for (id in idsToUpdate) {
                repository.setNotePinned(id, targetPinned)
            }
        }
    }

    fun moveSelectedToTrash(): List<Long> {
        val idsToTrash = _selectedNoteIds.value.toList()
        if (idsToTrash.isEmpty()) return emptyList()
        clearSelection()
        launchGuarded("move ${idsToTrash.size} selected notes to trash", AppError::DeleteFailed) {
            for (id in idsToTrash) {
                repository.moveToTrash(id)
            }
        }
        return idsToTrash
    }

    fun restoreNotesFromTrash(ids: Collection<Long>) {
        val idsToRestore = ids.toList()
        if (idsToRestore.isEmpty()) return
        launchGuarded("restore ${idsToRestore.size} notes from trash", AppError::UpdateFailed) {
            for (id in idsToRestore) {
                repository.restoreFromTrash(id)
            }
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

    private fun preloadAudioDurations(entities: List<NoteEntity>) {
        val known = _audioDurations.value
        val missingPaths = entities
            .asSequence()
            .map { it.audioPath }
            .filter { path ->
                path.isNotBlank() && (path !in known || AudioDurationCache.getCachedDurationMs(path) == null)
            }
            .distinct()
            .toList()
        if (missingPaths.isEmpty()) return
        viewModelScope.launch {
            val resolved = HashMap<String, Long>(missingPaths.size)
            for (path in missingPaths) {
                AudioDurationCache.resolveDurationMs(path)?.let { resolved[path] = it }
            }
            if (resolved.isNotEmpty()) {
                _audioDurations.update { current -> current + resolved }
            }
        }
    }

    fun deleteNote(noteId: Long) = launchGuarded("delete note $noteId", AppError::DeleteFailed) {
        repository.getNoteById(noteId)?.let { AudioCacheManager.deleteAudioFile(it.audioPath) }
        repository.deleteNote(noteId)
    }

    fun moveToTrash(noteId: Long) = launchGuarded("move note $noteId to trash", AppError::DeleteFailed) {
        repository.moveToTrash(noteId)
    }

    fun restoreFromTrash(noteId: Long) = launchGuarded("restore note $noteId from trash", AppError::UpdateFailed) {
        repository.restoreFromTrash(noteId)
    }

    fun deleteNotePermanently(noteId: Long) = launchGuarded("permanently delete note $noteId", AppError::DeleteFailed) {
        repository.deleteNotePermanently(noteId)
    }

    fun emptyTrash() = launchGuarded("empty trash", AppError::DeleteFailed) {
        repository.emptyTrash()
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
        if (_uiState.value.isRecording) return
        try {
            check(recordingsDir.exists() || recordingsDir.mkdirs()) { "Unable to create recordings directory" }
            val outputFile = File(recordingsDir, "audio_${System.currentTimeMillis()}.m4a")
            val recorder = audioRecorder ?: recorderFactory(context).also { audioRecorder = it }
            recorder.start(outputFile)
            currentRecordingFile = outputFile
            recordingStartedAtMs = monotonicTimeMs()
            _recordingDurationMs.value = 0L
            _recordingAmplitude.value = 0f
            _uiState.update { it.copy(isRecording = true, error = null, recordingTooShortNotice = false) }
            startRecordingTelemetry(recorder)
        } catch (e: Exception) {
            stopRecordingTelemetry()
            runCatching { Log.e(TAG, "Failed to start recording", e) }
            _uiState.update { it.copy(isRecording = false, error = AppError.RecordingStart) }
        }
    }

    fun stopRecording() {
        val file = currentRecordingFile
        if (!_uiState.value.isRecording && file == null) return
        val elapsedMs = (monotonicTimeMs() - recordingStartedAtMs).coerceAtLeast(0L)
        currentRecordingFile = null
        stopRecordingTelemetry()
        try {
            audioRecorder?.stop()
            _uiState.update { it.copy(isRecording = false) }
            if (elapsedMs < MIN_RECORDING_DURATION_MS) {
                file?.let { runCatching { it.delete() } }
                _uiState.update { it.copy(recordingTooShortNotice = true, error = null) }
                return
            }
            if (file == null || !file.exists() || file.length() == 0L) {
                file?.let { runCatching { it.delete() } }
                _uiState.update { it.copy(error = AppError.RecordingStop) }
                return
            }
            // Only the insert happens here; transcription runs in WorkManager so it survives
            // the app being backgrounded or this ViewModel being cleared.
            viewModelScope.launch {
                try {
                    processingScheduler.enqueue(repository.createPendingNote(file))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _uiState.update { it.copy(error = ErrorHandler.fromException(e)) }
                }
            }
        } catch (e: Exception) {
            file?.let { runCatching { it.delete() } }
            runCatching { Log.e(TAG, "Failed to stop recording", e) }
            if (elapsedMs < MIN_RECORDING_DURATION_MS) {
                _uiState.update { it.copy(isRecording = false, recordingTooShortNotice = true, error = null) }
            } else {
                _uiState.update { it.copy(isRecording = false, error = AppError.RecordingStop) }
            }
        }
    }

    fun cancelRecording() {
        val file = currentRecordingFile
        currentRecordingFile = null
        stopRecordingTelemetry()
        runCatching { audioRecorder?.cancel() }
        file?.let { runCatching { it.delete() } }
        _uiState.update { it.copy(isRecording = false, error = null, recordingTooShortNotice = false) }
    }

    fun retryNote(note: NoteUi) = processingScheduler.enqueue(note.id)
    fun clearError() = _uiState.update { it.copy(error = null) }
    fun clearRecordingTooShortNotice() = _uiState.update { it.copy(recordingTooShortNotice = false) }

    private fun startRecordingTelemetry(recorder: VoiceRecorder) {
        recordingTelemetryJob?.cancel()
        recordingTelemetryJob = viewModelScope.launch {
            var smoothed = 0f
            while (isActive) {
                _recordingDurationMs.value = (monotonicTimeMs() - recordingStartedAtMs).coerceAtLeast(0L)
                val target = normalizeAmplitude(recorder.maxAmplitude())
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
        val file = currentRecordingFile
        currentRecordingFile = null
        if (_uiState.value.isRecording || file != null) {
            runCatching { audioRecorder?.cancel() }
            file?.let { runCatching { it.delete() } }
        }
    }

    private companion object {
        const val TAG = "NotesViewModel"
        const val AMPLITUDE_POLL_INTERVAL_MS = 55L
        const val MIN_RECORDING_DURATION_MS = 3_000L
        const val AMPLITUDE_ATTACK = 0.68f
        const val AMPLITUDE_DECAY = 0.30f
    }
}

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
    val cachedDurationMs = AudioDurationCache.getCachedDurationMs(audioPath)
    return NoteUi(
        id = id, title = title, rawText = rawText, summary = summary,
        formattedDate = dateFormatter.formatTimestamp(timestamp),
        previewText = buildPreview(rawText), status = status, isPinned = isPinned,
        formattedDeletedDate = deletedAt?.let(dateFormatter::formatTimestamp),
        formattedTime = runCatching { dateFormatter.formatTime(timestamp) }.getOrDefault(""),
        dayHeader = runCatching { dateFormatter.formatDayHeader(timestamp) }.getOrDefault(""),
        dayEpoch = runCatching { dateFormatter.dayEpoch(timestamp) }.getOrDefault(0L),
        audioPath = audioPath,
        formattedDuration = cachedDurationMs?.let(::formatAudioDuration),
        durationMs = cachedDurationMs,
        processingError = processingError
    )
}

private fun buildPreview(rawText: String): String {
    val limit = rawText.length.coerceAtMost(100)
    val sb = StringBuilder(if (rawText.length > 100) 103 else limit)
    for (i in 0 until limit) sb.append(if (rawText[i] == '\n') ' ' else rawText[i])
    if (rawText.length > 100) sb.append("...")
    return sb.toString()
}

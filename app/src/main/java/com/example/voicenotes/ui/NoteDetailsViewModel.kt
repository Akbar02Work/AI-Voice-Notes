package com.example.voicenotes.ui

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.voicenotes.NoteUi
import com.example.voicenotes.ai.InferenceMode
import com.example.voicenotes.ai.LocalModelManager
import com.example.voicenotes.ai.LocalModelState
import com.example.voicenotes.data.NoteProcessingScheduler
import com.example.voicenotes.data.NoteRepository
import com.example.voicenotes.data.UserPreferences
import com.example.voicenotes.data.UserPreferencesRepository
import com.example.voicenotes.toNoteUi
import com.example.voicenotes.util.*
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job

@Immutable
data class NoteDetailsUiState(
    val note: NoteUi? = null,
    val isLoading: Boolean = true,
    val error: AppError? = null,
    val isDeleted: Boolean = false,
    val waveform: List<Float> = emptyList(),
    val inferenceMode: InferenceMode = InferenceMode.LOCAL,
    val hasLocalModelSelected: Boolean = false
)

@HiltViewModel
class NoteDetailsViewModel private constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: NoteRepository,
    val audioPlayer: AudioPlayer,
    private val dateFormatter: DateFormatter,
    private val userPreferencesFlow: Flow<UserPreferences>?,
    private val waveformExtractor: AudioWaveformExtractor?,
    private val processingScheduler: NoteProcessingScheduler,
    private val modelsFlow: Flow<List<LocalModelState>>
) : ViewModel() {

    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        repository: NoteRepository,
        audioPlayer: AudioPlayer,
        dateFormatter: DateFormatter,
        userPreferencesRepository: UserPreferencesRepository,
        waveformExtractor: AudioWaveformExtractor,
        processingScheduler: NoteProcessingScheduler,
        localModelManager: LocalModelManager
    ) : this(
        savedStateHandle = savedStateHandle,
        repository = repository,
        audioPlayer = audioPlayer,
        dateFormatter = dateFormatter,
        userPreferencesFlow = userPreferencesRepository.userPreferences,
        waveformExtractor = waveformExtractor,
        processingScheduler = processingScheduler,
        modelsFlow = localModelManager.modelStates
    )

    internal constructor(
        savedStateHandle: SavedStateHandle,
        repository: NoteRepository,
        audioPlayer: AudioPlayer,
        dateFormatter: DateFormatter,
        processingScheduler: NoteProcessingScheduler
    ) : this(
        savedStateHandle = savedStateHandle,
        repository = repository,
        audioPlayer = audioPlayer,
        dateFormatter = dateFormatter,
        userPreferencesFlow = null,
        waveformExtractor = null,
        processingScheduler = processingScheduler,
        modelsFlow = flowOf(emptyList())
    )

    private val noteId: Long = checkNotNull(savedStateHandle["noteId"])
    private val autoPlayRequested: Boolean = savedStateHandle["autoPlay"] ?: false
    private var autoPlayConsumed: Boolean = false
    private val _error = MutableStateFlow<AppError?>(null)
    private val _isDeleted = MutableStateFlow(false)
    private val _waveform = MutableStateFlow<List<Float>>(emptyList())
    private var preparedAudioPath: String? = null
    private var waveformAudioPath: String? = null
    private var waveformJob: Job? = null

    private val noteFlow = repository.observeNoteById(noteId).distinctUntilChanged().onEach { entity ->
        val path = entity?.audioPath ?: return@onEach
        if (path != preparedAudioPath) {
            preparedAudioPath = path
            if (autoPlayRequested && !autoPlayConsumed) {
                autoPlayConsumed = true
                audioPlayer.playFile(File(path))
            } else {
                audioPlayer.prepareFile(File(path))
            }
        }
        if (path != waveformAudioPath && waveformExtractor != null) {
            waveformAudioPath = path
            waveformJob?.cancel()
            _waveform.value = emptyList()
            waveformJob = viewModelScope.launch {
                val bars = waveformExtractor.extract(path)
                if (waveformAudioPath == path) _waveform.value = bars.toList()
            }
        }
    }

    private val prefsFlow: Flow<UserPreferences?> = userPreferencesFlow ?: flowOf(null)
    private val preferenceAndModels = combine(prefsFlow, modelsFlow) { prefs, models -> prefs to models }

    val uiState: StateFlow<NoteDetailsUiState> = combine(
        noteFlow,
        _error,
        _isDeleted,
        _waveform,
        preferenceAndModels
    ) { entity, error, isDeleted, waveform, (prefs, models) ->
        NoteDetailsUiState(
            note = entity?.toNoteUi(dateFormatter),
            isLoading = false,
            error = error,
            isDeleted = isDeleted,
            waveform = waveform,
            inferenceMode = prefs?.effectiveInferenceMode ?: InferenceMode.LOCAL,
            hasLocalModelSelected = models.any { it.isInstalled && it.id == prefs?.selectedLocalModelId }
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NoteDetailsUiState())

    fun moveToTrash() = runGuarded({ AppError.DeleteFailed(it.message) }) {
        audioPlayer.stop()
        repository.moveToTrash(noteId)
        _isDeleted.value = true
    }

    fun togglePin() {
        val current = uiState.value.note ?: return
        runGuarded({ AppError.UpdateFailed(it.message) }) {
            repository.setNotePinned(noteId, !current.isPinned)
        }
    }

    fun updateTitle(newTitle: String) {
        val trimmed = newTitle.trim()
        if (trimmed.isEmpty()) return
        runGuarded({ AppError.UpdateFailed(it.message) }) { repository.updateNoteTitle(noteId, trimmed) }
    }

    fun retryNote() = processingScheduler.enqueue(noteId)
    fun retryNoteLocally() = processingScheduler.enqueue(noteId, forceLocal = true)
    fun playAudio() { preparedAudioPath?.let { audioPlayer.playFile(File(it)) } }
    fun clearError() { _error.value = null }
    override fun onCleared() { super.onCleared(); audioPlayer.releaseIfOwnedBy(preparedAudioPath) }

    private fun runGuarded(onErr: (Throwable) -> AppError, block: suspend () -> Unit) {
        viewModelScope.launch {
            try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { _error.value = onErr(e) }
        }
    }
}

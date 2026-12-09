package com.example.voicenotes.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class ProcessingStage { TRANSCRIBING, SUMMARIZING }

/**
 * In-process stage of notes that are being processed right now. The processing worker runs in
 * the app process, so the UI can show which step a PROCESSING note is in without a DB column.
 * A note without an entry is waiting for its turn (or the process restarted): the UI then shows
 * the generic first stage.
 */
object NoteProcessingProgress {
    private val _stages = MutableStateFlow<Map<Long, ProcessingStage>>(emptyMap())
    val stages: StateFlow<Map<Long, ProcessingStage>> = _stages.asStateFlow()

    internal fun set(noteId: Long, stage: ProcessingStage) = _stages.update { it + (noteId to stage) }

    internal fun clear(noteId: Long) = _stages.update { it - noteId }
}

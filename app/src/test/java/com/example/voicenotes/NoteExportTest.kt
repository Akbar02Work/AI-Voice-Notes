package com.example.voicenotes

import com.example.voicenotes.data.NoteStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class NoteExportTest {
    @Test
    fun shortExtractiveSummaryIsOnlyExportedOnceAndAudioOnlyHasNoTextActions() {
        val note = NoteUi(1L, "Title", "Speech", "Speech", "", "", NoteStatus.SYNCED)
        assertEquals("Title\n\nSpeech", buildNoteExportText("Title", note))
        assertEquals(false, note.copy(rawText = "", summary = "", status = NoteStatus.DRAFT).hasExportableText)
    }

    @Test
    fun failedRetryExportsPreviouslySavedSummary() {
        val note = NoteUi(
            id = 1, title = "Title", rawText = "Transcript", summary = "Summary",
            formattedDate = "", previewText = "", status = NoteStatus.FAILED,
            processingError = "Processing failed"
        )
        assertEquals("Title\n\nSummary\n\nTranscript", buildNoteExportText("Title", note))
    }

    @Test
    fun legacyFailureMessageIsNotExportedAsSummary() {
        val note = NoteUi(
            id = 1, title = "Title", rawText = "Transcript", summary = "Legacy error",
            formattedDate = "", previewText = "", status = NoteStatus.FAILED
        )
        assertEquals("Title\n\nTranscript", buildNoteExportText("Title", note))
    }
}

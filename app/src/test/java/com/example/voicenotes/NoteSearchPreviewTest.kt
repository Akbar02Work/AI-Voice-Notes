package com.example.voicenotes

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import com.example.voicenotes.data.NoteStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class NoteSearchPreviewTest {
    private val note = NoteUi(
        id = 1, title = "Bread and dentist", rawText = "Buy bread tomorrow morning, then call the dentist on Friday at three",
        summary = "Groceries and a call", formattedDate = "", previewText = "", status = NoteStatus.SYNCED
    )

    @Test
    fun `preview keeps the summary unless only the transcript explains the hit`() {
        assertEquals("Groceries and a call", searchPreview(note, ""))
        assertEquals("Groceries and a call", searchPreview(note, "call"))
        assertEquals("…then call the dentist on Friday at three", searchPreview(note, "friday"))
        assertEquals(note.rawText, searchPreview(note, "buy"))
        assertEquals("Groceries and a call", searchPreview(note, "absent"))
        val longSummary = note.copy(summary = "The dentist will be at the dentist on Friday at three in the afternoon")
        assertEquals("…will be at the dentist on Friday at three in the afternoon", searchPreview(longSummary, "friday"))
    }

    @Test
    fun `every case-insensitive match is highlighted`() {
        val style = SpanStyle(background = Color.Yellow)
        val ranges = highlightMatches("Call, then CALL again", "call", style).spanStyles.map { it.start to it.end }
        assertEquals(listOf(0 to 4, 11 to 15), ranges)
        assertEquals(0, highlightMatches("Call", "  ", style).spanStyles.size)
    }
}

package com.example.voicenotes

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import com.example.voicenotes.data.NoteStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
    fun `a hit after line breaks stays on the first preview line`() {
        val multiline = note.copy(summary = "План\r\n\nПозвонить врачу в пятницу")
        val preview = searchPreview(multiline, "  врачу ")
        assertTrue(preview.lineSequence().first().contains("врачу"))
    }

    @Test
    fun `a long link and transcript do not push the hit outside the preview`() {
        val link = "https://example.org/workspaces/marketing/campaigns/autumn/meeting-agenda"
        val longNote = note.copy(rawText = "$link " + "Discuss the launch with the team. ".repeat(100))
        val preview = searchPreview(longNote, "AGENDA")
        assertTrue(preview.indexOf("agenda") in 0..33)
        assertTrue(preview.length < 150)
        assertTrue(preview.startsWith("…") && preview.endsWith("…"))
    }

    @Test
    fun `every case-insensitive match is highlighted`() {
        val style = SpanStyle(background = Color.Yellow)
        val ranges = highlightMatches("Call, then CALL again", "call", style).spanStyles.map { it.start to it.end }
        assertEquals(listOf(0 to 4, 11 to 15), ranges)
        assertEquals(0, highlightMatches("Call", "  ", style).spanStyles.size)
    }
}

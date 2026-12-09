package com.example.voicenotes.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class TranscriptCaseTest {
    @Test
    fun `all-caps transcript becomes sentence case with pronoun I`() {
        assertEquals(
            "Call the dentist on Friday. I'll buy bread and I think milk",
            TranscriptCase.normalize("CALL THE DENTIST ON FRIDAY. I'LL BUY BREAD AND I THINK MILK")
        )
        assertEquals("Купить хлеб завтра утром", TranscriptCase.normalize("КУПИТЬ ХЛЕБ ЗАВТРА УТРОМ"))
        assertEquals(
            AiSummary("Bread tomorrow", "Buy bread. Then call"),
            TranscriptCase.normalize(AiSummary("BREAD TOMORROW", "BUY BREAD. THEN CALL"))
        )
    }

    @Test
    fun `mixed-case and short text are left untouched`() {
        val mixed = "Meeting with NASA at 3 PM"
        assertSame(mixed, TranscriptCase.normalize(mixed))
        assertEquals("OK", TranscriptCase.normalize("OK"))
        assertEquals("", TranscriptCase.normalize(""))
    }
}

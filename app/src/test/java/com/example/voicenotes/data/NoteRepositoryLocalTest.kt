package com.example.voicenotes.data

import com.example.voicenotes.ai.AiSummary
import com.example.voicenotes.ai.CloudAiService
import com.example.voicenotes.ai.InferenceMode
import com.example.voicenotes.ai.LocalAiService
import com.example.voicenotes.ai.LocalInferenceException
import com.example.voicenotes.network.CloudProcessResult
import com.example.voicenotes.network.CloudProcessingException
import com.example.voicenotes.network.CloudQuotaSnapshot
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class NoteRepositoryLocalTest {
    @get:Rule val recordings = TemporaryFolder()

    @Test
    fun `two-stage local processing persists rawText before releasing ASR and falls back safely if LLM fails`() = runTest {
        val dao = mockNoteDaoWithRecovery()
        val localService = mockk<LocalAiService>()
        val preferences = mockk<UserPreferencesRepository>()
        val inserted = slot<NoteEntity>()
        val updates = mutableListOf<NoteProcessingFields>()
        val audio = recordings.newFile("twostage.m4a").apply { writeBytes(byteArrayOf(4, 5, 6)) }

        val seenStages = mutableListOf<ProcessingStage?>()
        coEvery { dao.insertNote(capture(inserted)) } returns 77L
        coEvery { dao.getNoteById(77L) } answers { inserted.captured.copy(id = 77L) }
        coEvery { dao.updateProcessingFields(capture(updates)) } returns Unit
        coEvery { preferences.getPreferences() } returns UserPreferences(
            inferenceMode = InferenceMode.LOCAL,
            selectedLocalModelId = "ru_fast"
        )
        coEvery { localService.transcribe(any(), "ru_fast") } answers {
            seenStages += NoteProcessingProgress.stages.value[77L]
            "Сохранить транскрипт до саммари"
        }
        coEvery { localService.releaseTranscriber() } returns Unit
        coEvery { localService.summarizeWithLlm("Сохранить транскрипт до саммари", "ru_fast") } answers {
            seenStages += NoteProcessingProgress.stages.value[77L]
            throw RuntimeException("LLM OOM")
        }
        every { localService.summarize("Сохранить транскрипт до саммари") } returns AiSummary(
            title = "Транскрипт сохранён",
            summary = "Сохранить транскрипт до саммари"
        )

        val repository = NoteRepository(dao, localService, userPreferences = preferences)
        repository.processVoiceNote(audio)

        coVerifyOrder {
            localService.transcribe(any(), "ru_fast")
            dao.updateProcessingFields(match { it.status == NoteStatus.PROCESSING && it.rawText == "Сохранить транскрипт до саммари" })
            localService.releaseTranscriber()
            localService.summarizeWithLlm("Сохранить транскрипт до саммари", "ru_fast")
            localService.summarize("Сохранить транскрипт до саммари")
            dao.updateProcessingFields(match { it.status == NoteStatus.SYNCED && it.title == "Транскрипт сохранён" })
        }
        assertEquals(2, updates.size)
        assertEquals(listOf(ProcessingStage.TRANSCRIBING, ProcessingStage.SUMMARIZING), seenStages)
        assertFalse(77L in NoteProcessingProgress.stages.value)
    }

    @Test
    fun `cloud mode routes processVoiceNote to CloudAiService with idempotency key and stores synced note`() = runTest {
        val dao = mockNoteDaoWithRecovery()
        val localService = mockk<LocalAiService>()
        val cloudService = mockk<CloudAiService>()
        val preferences = mockk<UserPreferencesRepository>()
        val inserted = slot<NoteEntity>()
        val updated = slot<NoteProcessingFields>()
        val idemKeySlot = slot<String>()
        val audio = recordings.newFile("cloud.m4a").apply { writeBytes(byteArrayOf(7, 8, 9)) }
        val quota = CloudQuotaSnapshot(
            entitlementId = "ent-1",
            paymentProvider = "google_play",
            tier = "standard",
            billingPeriod = "monthly",
            status = "active",
            isTrial = false,
            periodEndIso = "2026-07-01T00:00:00Z",
            monthlyLimitSec = 24_000,
            monthlyUsedSec = 100,
            monthlyRemainingSec = 23_900,
            extraBalanceSec = 0,
            totalRemainingSec = 23_900
        )

        coEvery { dao.insertNote(capture(inserted)) } returns 91L
        coEvery { dao.getNoteById(91L) } answers { inserted.captured.copy(id = 91L) }
        coEvery { dao.updateCloudOperationKey(91L, any()) } returns Unit
        coEvery { dao.updateProcessingFields(capture(updated)) } returns Unit
        coEvery { preferences.getPreferences() } returns UserPreferences(
            inferenceMode = InferenceMode.CLOUD,
            cloudQuota = quota
        )
        every { cloudService.isConfigured } returns true
        coEvery { cloudService.processNote(audio, capture(idemKeySlot), any()) } returns CloudProcessResult(
            rawText = "Cloud transcript",
            title = "Cloud Title",
            summary = "Cloud summary text",
            durationSec = 15,
            quota = quota
        )

        val repository = NoteRepository(dao, localService, cloudService, preferences)
        repository.processVoiceNote(audio)

        assertTrue("Idempotency key must be populated", idemKeySlot.captured.startsWith("note-91-"))
        coVerify(exactly = 1) { cloudService.processNote(audio, any(), any()) }
        coVerify(exactly = 0) { localService.transcribe(any(), any()) }
        assertEquals(NoteStatus.SYNCED, updated.captured.status)
        assertEquals("Cloud Title", updated.captured.title)
        assertEquals("Cloud transcript", updated.captured.rawText)
        assertEquals("Cloud summary text", updated.captured.summary)
    }

    @Test
    fun `retryNoteLocally processes note on device even when global mode is CLOUD without changing global mode`() = runTest {
        val dao = mockNoteDaoWithRecovery()
        val localService = mockk<LocalAiService>()
        val cloudService = mockk<CloudAiService>()
        val preferences = mockk<UserPreferencesRepository>(relaxed = true)
        val updates = mutableListOf<NoteProcessingFields>()
        val audio = recordings.newFile("fallback.m4a").apply { writeBytes(byteArrayOf(3, 2, 1)) }
        val existing = NoteEntity(
            id = 55L,
            title = "Failed note",
            rawText = "",
            summary = "Cloud quota exceeded",
            audioPath = audio.absolutePath,
            status = NoteStatus.FAILED
        )

        coEvery { dao.getNoteById(55L) } returns existing
        coEvery { dao.updateProcessingFields(capture(updates)) } returns Unit
        coEvery { preferences.getPreferences() } returns UserPreferences(
            inferenceMode = InferenceMode.CLOUD,
            selectedLocalModelId = "ru_fast"
        )
        coEvery { localService.transcribe(any(), "ru_fast") } returns "Локальный текст"
        coEvery { localService.releaseTranscriber() } returns Unit
        coEvery { localService.summarizeWithLlm("Локальный текст", "ru_fast") } returns AiSummary(
            title = "Локальный заголовок",
            summary = "Локальное саммари"
        )

        val repository = NoteRepository(dao, localService, cloudService, preferences)
        repository.retryNoteLocally(55L)

        coVerify(exactly = 1) { localService.transcribe(any(), "ru_fast") }
        coVerify(exactly = 0) { cloudService.processNote(any(), any(), any()) }
        coVerify(exactly = 0) { preferences.setInferenceMode(any()) }
        assertEquals(NoteStatus.SYNCED, updates.last().status)
        assertEquals("Локальный заголовок", updates.last().title)
    }

    @Test
    fun `retry keeps manual title and keeps previous content until success`() = runTest {
        val audio = recordings.newFile().apply { writeText("audio") }
        val dao = mockNoteDaoWithRecovery()
        val local = mockk<LocalAiService>()
        val preferences = mockk<UserPreferencesRepository>()
        val repository = NoteRepository(dao, local, userPreferences = preferences)
        var stored = NoteEntity(
            id = 1, title = "My title", rawText = "Previous text", summary = "Previous summary",
            audioPath = audio.absolutePath
        )
        coEvery { dao.getNoteById(1) } answers { stored }
        coEvery { dao.updateProcessingFields(any()) } answers { stored = firstArg<NoteProcessingFields>().applyTo(stored) }
        coEvery { preferences.getPreferences() } returns UserPreferences()
        coEvery { local.transcribe(any(), null) } throws SocketTimeoutException("timed out")

        assertTrue(runCatching { repository.retryNote(1) }.exceptionOrNull() is SocketTimeoutException)
        assertEquals(NoteStatus.DRAFT, stored.status)
        assertEquals("My title", stored.title)
        assertEquals("Previous text", stored.rawText)
        assertEquals("Previous summary", stored.summary)

        coEvery { local.transcribe(any(), null) } returns "New transcript"
        coEvery { local.releaseTranscriber() } returns Unit
        coEvery { local.summarizeWithLlm("New transcript", null) } returns AiSummary("Generated title", "New summary")
        repository.retryNote(1)

        assertEquals(NoteStatus.SYNCED, stored.status)
        assertEquals("My title", stored.title)
        assertEquals("New summary", stored.summary)
    }

    @Test
    fun `cloud timeout reuses persisted operation key and resync or refund starts a new one`() = runTest {
        val audio = recordings.newFile().apply { writeText("audio") }
        val dao = mockNoteDaoWithRecovery()
        val cloud = mockk<CloudAiService>()
        val preferences = mockk<UserPreferencesRepository>()
        val keys = mutableListOf<String>()
        var stored = NoteEntity(1, "My title", "", "", audio.absolutePath, NoteStatus.DRAFT)
        coEvery { dao.getNoteById(1) } answers { stored }
        coEvery { dao.updateProcessingFields(any()) } answers { stored = firstArg<NoteProcessingFields>().applyTo(stored) }
        coEvery { dao.updateCloudOperationKey(1, any()) } answers { stored = stored.copy(cloudOperationKey = secondArg()) }
        coEvery { preferences.getPreferences() } returns UserPreferences(inferenceMode = InferenceMode.CLOUD)
        every { cloud.isConfigured } returns true
        coEvery { cloud.processNote(audio, capture(keys), any()) } coAnswers {
            when (keys.size) {
                1 -> throw SocketTimeoutException("timed out")
                3 -> throw CloudProcessingException(refunded = true)
                else -> CloudProcessResult("Transcript", "Title", "Summary", 1, mockk())
            }
        }

        val firstRepository = NoteRepository(dao, mockk(), cloud, preferences)
        assertTrue(runCatching { firstRepository.retryNote(1) }.exceptionOrNull() is SocketTimeoutException)
        val retriedRepository = NoteRepository(dao, mockk(), cloud, preferences)
        retriedRepository.retryNote(1)
        assertEquals(keys[0], keys[1])

        assertTrue(runCatching { retriedRepository.retryNote(1) }.exceptionOrNull() is CloudProcessingException)
        assertNotEquals(keys[1], keys[2])
        retriedRepository.retryNote(1)
        assertNotEquals(keys[2], keys[3])
        assertEquals(NoteStatus.SYNCED, stored.status)
    }

    @Test
    fun `cancellation exits processing state and concurrent retries deduplicate`() = runTest {
        val audio = recordings.newFile("concurrent.m4a").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val dao = mockNoteDaoWithRecovery()
        val localService = mockk<LocalAiService>()
        val prefs = mockk<UserPreferencesRepository>()
        val store = ConcurrentHashMap<Long, NoteEntity>()

        coEvery { dao.insertNote(any()) } answers { firstArg<NoteEntity>().copy(id = 1L).also { store[1L] = it }; 1L }
        coEvery { dao.getNoteById(any()) } answers { store[firstArg()] }
        coEvery { dao.updateProcessingFields(any()) } answers {
            val fields = firstArg<NoteProcessingFields>()
            store[fields.id] = fields.applyTo(store.getValue(fields.id))
        }
        coEvery { prefs.getPreferences() } returns UserPreferences(inferenceMode = InferenceMode.LOCAL, selectedLocalModelId = "ru_fast")
        coEvery { localService.releaseTranscriber() } returns Unit

        val repo = NoteRepository(dao, localService, userPreferences = prefs)

        // 1. Cancellation during processing transitions note out of PROCESSING via NonCancellable
        val neverCompletes = CompletableDeferred<String>()
        coEvery { localService.transcribe(any(), any()) } coAnswers { neverCompletes.await() }
        val cancelJob = launch { repo.processVoiceNote(audio) }
        runCurrent()
        assertEquals(NoteStatus.PROCESSING, store[1L]!!.status)
        cancelJob.cancelAndJoin()
        assertEquals(NoteStatus.DRAFT, store[1L]!!.status)

        // 2. Concurrent retryNote(id) deduplicates via single-flight inFlightNotes
        val gate = CompletableDeferred<Unit>()
        val calls = AtomicInteger(0)
        store[4L] = NoteEntity(id = 4L, title = "Draft note", rawText = "", summary = "", audioPath = audio.absolutePath, status = NoteStatus.DRAFT)
        coEvery { localService.transcribe(any(), any()) } coAnswers { calls.incrementAndGet(); gate.await(); "transcribed" }
        coEvery { localService.summarizeWithLlm(any(), any()) } returns AiSummary("Done", "Summary")

        val j1 = launch { repo.retryNote(4L) }
        val j2 = launch { repo.retryNote(4L) }
        advanceUntilIdle()
        gate.complete(Unit)
        joinAll(j1, j2)
        assertEquals("Concurrent retryNote for same ID must execute transcribe once", 1, calls.get())
        assertEquals(NoteStatus.SYNCED, store[4L]!!.status)
    }

    @Test
    fun `missing or empty audio and error transitions update placeholder titles and truncate error detail`() = runTest {
        val audio = recordings.newFile("valid.m4a").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val emptyFile = recordings.newFile("empty.m4a")
        val missingFile = recordings.newFile("missing.m4a").also { check(it.delete()) }
        val dao = mockNoteDaoWithRecovery()
        val localService = mockk<LocalAiService>()
        val prefs = mockk<UserPreferencesRepository>()
        val store = ConcurrentHashMap<Long, NoteEntity>()

        coEvery { dao.getNoteById(any()) } answers { store[firstArg()] }
        coEvery { dao.updateProcessingFields(any()) } answers {
            val fields = firstArg<NoteProcessingFields>()
            store[fields.id] = fields.applyTo(store.getValue(fields.id))
        }
        coEvery { prefs.getPreferences() } returns UserPreferences(inferenceMode = InferenceMode.LOCAL, selectedLocalModelId = "ru_fast")
        coEvery { localService.releaseTranscriber() } returns Unit

        val repo = NoteRepository(dao, localService, userPreferences = prefs)

        // Placeholder titles flip between Draft note and Failed note; long error detail truncates to 180 chars
        val longError = "Inference failed: " + "x".repeat(300)
        store[1L] = NoteEntity(id = 1L, title = "Draft note", rawText = "", summary = "stale", audioPath = audio.absolutePath, status = NoteStatus.DRAFT)
        coEvery { localService.transcribe(any(), any()) } throws LocalInferenceException(longError)
        runCatching { repo.retryNote(1L) }
        assertEquals(NoteStatus.FAILED, store[1L]!!.status)
        assertEquals("Failed note", store[1L]!!.title)
        assertEquals("", store[1L]!!.summary)
        assertEquals(180, store[1L]!!.processingError?.length)

        coEvery { localService.transcribe(any(), any()) } throws IOException("Transient IO")
        runCatching { repo.retryNote(1L) }
        assertEquals(NoteStatus.DRAFT, store[1L]!!.status)
        assertEquals("Draft note", store[1L]!!.title)

        // 0-byte audio on retry marks FAILED without calling transcribe
        store[2L] = NoteEntity(id = 2L, title = "Keep Me", rawText = "", summary = "", audioPath = emptyFile.absolutePath, status = NoteStatus.DRAFT)
        val emptyErr = runCatching { repo.retryNote(2L) }.exceptionOrNull()
        assertTrue(emptyErr is IOException)
        assertEquals(NoteStatus.FAILED, store[2L]!!.status)
        assertEquals("Keep Me", store[2L]!!.title)
        assertEquals("Audio file is empty", store[2L]!!.processingError)

        // Missing audio on retry marks FAILED and reports missing path
        store[3L] = NoteEntity(id = 3L, title = "Processing...", rawText = "saved", summary = "old", audioPath = missingFile.absolutePath, status = NoteStatus.DRAFT)
        val missingErr = runCatching { repo.retryNote(3L) }.exceptionOrNull()
        assertTrue(missingErr is IOException)
        assertEquals(NoteStatus.FAILED, store[3L]!!.status)
        assertEquals("Failed note", store[3L]!!.title)
        assertEquals("Audio file missing", store[3L]!!.processingError)
    }

    @Test
    fun `moveToTrash preserves audio file while permanent delete and emptyTrash remove files from disk`() = runTest {
        val file1 = recordings.newFile("trash_1.m4a").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val file2 = recordings.newFile("trash_2.m4a").apply { writeBytes(byteArrayOf(4, 5, 6)) }
        val entity1 = NoteEntity(id = 1L, title = "One", rawText = "", summary = "", audioPath = file1.absolutePath, isPinned = true)
        val entity2 = NoteEntity(id = 2L, title = "Two", rawText = "", summary = "", audioPath = file2.absolutePath, deletedAt = 123L)
        val dao = mockk<NoteDao>(relaxed = true)
        coEvery { dao.getNoteById(1L) } returns entity1
        coEvery { dao.getTrashedNotesSnapshot() } returns listOf(entity2)
        val repo = NoteRepository(dao, mockk<LocalAiService>(relaxed = true), userPreferences = mockk(relaxed = true))

        repo.moveToTrash(1L, 500L)
        assertTrue("moveToTrash must not delete audio file", file1.exists())
        coVerify(exactly = 1) { dao.moveToTrash(1L, 500L) }

        repo.deleteNotePermanently(1L)
        assertFalse("deleteNotePermanently must delete audio file", file1.exists())
        coVerify(exactly = 1) { dao.deleteNote(1L) }

        repo.emptyTrash()
        assertFalse("emptyTrash must delete trashed audio files", file2.exists())
        coVerify(exactly = 1) { dao.deleteAllTrashedNotes() }
    }
}

internal fun NoteProcessingFields.applyTo(note: NoteEntity): NoteEntity = note.copy(
    title = title,
    rawText = rawText,
    summary = summary,
    status = status,
    processingError = processingError
)

internal fun mockNoteDaoWithRecovery(): NoteDao = mockk<NoteDao>().also { dao ->
    coEvery { dao.recoverInterruptedProcessingNotes(any(), any(), any(), any(), any()) } returns Unit
}

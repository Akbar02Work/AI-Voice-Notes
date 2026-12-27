package com.example.voicenotes.data

import com.example.voicenotes.BuildConfig
import com.example.voicenotes.ai.AiSummary
import com.example.voicenotes.ai.CloudAiGateway
import com.example.voicenotes.ai.InferenceMode
import com.example.voicenotes.ai.LocalAiGateway
import com.example.voicenotes.network.CloudProcessResult
import com.example.voicenotes.network.CloudQuotaSnapshot
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class NoteRepositoryLocalTest {
    @get:Rule val recordings = TemporaryFolder()

    private class Fixture {
        val notes = linkedMapOf<Long, NoteEntity>()
        val dao = mockk<NoteDao>(relaxed = true)
        val local = mockk<LocalAiGateway>(relaxed = true)
        val cloud = mockk<CloudAiGateway>(relaxed = true)
        val preferences = mockk<UserPreferencesRepository>()
        var prefs = UserPreferences(selectedLocalModelId = "ru_fast")
        private var nextId = 1L
        val repo = NoteRepository(dao, local, cloud, preferences)

        init {
            coEvery { preferences.getPreferences() } answers { prefs }
            coEvery { dao.insertNote(any()) } answers {
                val id = nextId++
                notes[id] = firstArg<NoteEntity>().copy(id = id)
                id
            }
            coEvery { dao.getNoteById(any()) } answers { notes[firstArg()] }
            coEvery { dao.updateNote(any()) } answers {
                val note = firstArg<NoteEntity>()
                notes[note.id] = note
            }
            coEvery { dao.updateNoteTitle(any(), any()) } answers {
                val id = firstArg<Long>()
                notes[id] = notes.getValue(id).copy(title = secondArg())
            }
            coEvery { dao.trash(any(), any()) } answers {
                val time = secondArg<Long>()
                firstArg<List<Long>>().forEach { id ->
                    val note = notes.getValue(id)
                    notes[id] = note.copy(deletedAt = time, requestId = null, requestedMode = null,
                        requestedModelId = null, cloudConsentId = null,
                        status = if (note.status == NoteStatus.PROCESSING) NoteStatus.DRAFT else note.status)
                }
            }
            coEvery { dao.knownAudioPaths() } answers { notes.values.map { it.audioPath } }
            coEvery { dao.pendingRequests() } answers {
                notes.values.filter { it.deletedAt == null && it.status == NoteStatus.PROCESSING && it.requestId != null }
            }
            coEvery { dao.getTrashedNotesSnapshot() } answers { notes.values.filter { it.deletedAt != null } }
            coEvery { dao.deleteNote(any()) } answers { notes.remove(firstArg()); Unit }
            coEvery { local.transcribe(any(), any()) } returns "Source transcript"
            coEvery { local.summarizeWithLlm(any(), any()) } returns AiSummary("Generated title", "Summary")
            every { local.summarize(any()) } returns AiSummary("Extractive title", "Extractive summary")
            every { cloud.isConfigured } returns true
        }

        suspend fun pending(file: File): NoteEntity {
            val id = repo.createPendingNote(file, 4_000L, prefs.cloudConsentId)
            return notes.getValue(id)
        }
        suspend fun run(note: NoteEntity) = repo.runPending(note.id, checkNotNull(note.requestId))
    }

    private fun audio(name: String = "audio_test.m4a") = recordings.newFile(name).apply { writeText("audio") }

    @Test
    fun cloudEnabledAfterRecordingStartedDoesNotUploadExistingAudio() = runTest {
        assumeTrue(BuildConfig.CLOUD_API_BASE_URL.isNotBlank())
        val f = Fixture()
        f.prefs = cloudPrefs()
        for ((index, oldConsent) in listOf(null, "old-consent").withIndex()) {
            val id = f.repo.createPendingNote(audio("audio_$index.m4a"), 4_000, oldConsent)
            val saved = f.notes.getValue(id)
            assertEquals(NoteStatus.DRAFT, saved.status)
            assertNull(saved.requestId)
            assertNull(saved.cloudConsentId)
        }
    }

    @Test
    fun unreadableSettingsStillSaveAnAudioOnlyDraft() = runTest {
        val f = Fixture()
        coEvery { f.preferences.getPreferences() } throws java.io.IOException()
        val saved = f.pending(audio())
        assertEquals(NoteStatus.DRAFT, saved.status)
        assertNull(saved.requestId)
        assertTrue(File(saved.audioPath).isFile)
    }

    @Test
    fun rejectedEnqueueBecomesRetryableWithoutOverwritingLaterWork() = runTest {
        val f = Fixture()
        val note = f.pending(audio())
        f.repo.schedulingFailed(note)
        assertEquals(NoteStatus.DRAFT, f.notes.getValue(note.id).status)
        val next = checkNotNull(f.repo.prepareRetry(note.id, true))
        f.repo.schedulingFailed(note)
        assertEquals(next.requestId, f.notes.getValue(note.id).requestId)
        f.run(next)
        f.repo.schedulingFailed(next)
        assertEquals(NoteStatus.SYNCED, f.notes.getValue(note.id).status)
    }

    @Test
    fun unsuccessfulLocalFallbackPreservesOriginalCloudOperation() = runTest {
        assumeTrue(BuildConfig.CLOUD_API_BASE_URL.isNotBlank())
        val f = Fixture()
        f.prefs = cloudPrefs()
        coEvery { f.cloud.processNote(any(), any(), any(), any()) } throws SocketTimeoutException()
        val first = f.pending(audio())
        runCatching { f.run(first) }
        val fallback = checkNotNull(f.repo.prepareRetry(first.id, true))
        coEvery { f.local.transcribe(any(), any()) } throws IllegalStateException()
        runCatching { f.run(fallback) }
        val retry = checkNotNull(f.repo.prepareRetry(first.id, false))
        assertNotNull(first.cloudOperationKey)
        assertEquals(first.cloudOperationKey, retry.cloudOperationKey)
    }

    @Test
    fun noModelCreatesAnAudioOnlyDraftWithoutQueuingWork() = runTest {
        val f = Fixture()
        f.prefs = UserPreferences()
        val note = f.pending(audio())
        assertEquals(NoteStatus.DRAFT, note.status)
        assertEquals("AUDIO_ONLY", note.processingErrorCode)
        assertTrue(note.requestId == null)
    }

    @Test
    fun overLimitRecordingIsKeptWithoutUploadAndCanBeRetriedLocally() = runTest {
        assumeTrue(BuildConfig.CLOUD_API_BASE_URL.isNotBlank())
        val f = Fixture()
        f.prefs = cloudPrefs().copy(selectedLocalModelId = "ru_fast")
        val id = f.repo.createPendingNote(audio(), durationMs = 1_800_001L, consentAtStart = f.prefs.cloudConsentId)
        assertEquals("CLOUD_LIMIT", f.notes.getValue(id).processingErrorCode)
        assertTrue(f.repo.prepareRetry(id, false) == null)
        f.run(checkNotNull(f.repo.prepareRetry(id, true)))
        assertEquals("LOCAL", f.notes.getValue(id).processingMode)
        coVerify(exactly = 0) { f.cloud.processNote(any(), any(), any(), any()) }
    }

    @Test
    fun missingCloudSummaryDoesNotAttachOldSummaryToNewTranscript() = runTest {
        assumeTrue(BuildConfig.CLOUD_API_BASE_URL.isNotBlank())
        val f = Fixture()
        val note = f.pending(audio())
        f.run(note)
        f.prefs = cloudPrefs()
        coEvery { f.cloud.processNote(any(), any(), any(), any()) } returns
            CloudProcessResult("Different transcript", "Cloud title", "", 15, quota())
        val retry = checkNotNull(f.repo.prepareRetry(note.id, false))
        assertTrue(runCatching { f.run(retry) }.isFailure)
        val saved = f.notes.getValue(note.id)
        assertEquals("Source transcript", saved.rawText)
        assertEquals("Summary", saved.summary)
        assertEquals("LOCAL", saved.processingMode)
    }

    @Test
    fun `local processing saves transcript before releasing ASR and falls back when LLM fails`() = runTest {
        val f = Fixture()
        val note = f.pending(audio())
        coEvery { f.local.releaseTranscriber() } coAnswers {
            assertEquals("Source transcript", f.notes.getValue(note.id).rawText)
        }
        coEvery { f.local.summarizeWithLlm(any(), any()) } throws IllegalStateException("model failed")
        f.run(note)
        val result = f.notes.getValue(note.id)
        assertEquals(NoteStatus.SYNCED, result.status)
        assertEquals("LOCAL", result.processingMode)
        assertEquals("Extractive summary", result.summary)
        coVerify(exactly = 1) { f.local.transcribe(any(), "ru_fast") }
        coVerify(exactly = 1) { f.local.releaseTranscriber() }
    }

    @Test
    fun `captured local mode and model remain fixed when preferences change before work`() = runTest {
        val f = Fixture()
        val note = f.pending(audio())
        f.prefs = cloudPrefs().copy(selectedLocalModelId = "another_model")
        f.run(note)
        coVerify(exactly = 1) { f.local.transcribe(any(), "ru_fast") }
        coVerify(exactly = 0) { f.cloud.processNote(any(), any(), any(), any()) }
        assertEquals("LOCAL", f.notes.getValue(note.id).processingMode)
    }

    @Test
    fun `trashed note cancels active inference and stale completion cannot replace preserved text`() = runTest {
        val f = Fixture()
        val gate = CompletableDeferred<String>()
        val note = f.pending(audio())
        f.notes[note.id] = note.copy(title = "My title", rawText = "Saved text", summary = "Saved summary")
        coEvery { f.local.transcribe(any(), any()) } coAnswers { gate.await() }
        val job = launch { f.run(note) }
        runCurrent()
        f.repo.moveToTrash(note.id)
        job.join()
        val result = f.notes.getValue(note.id)
        assertNotNull(result.deletedAt)
        assertEquals("My title", result.title)
        assertEquals("Saved text", result.rawText)
        assertEquals("Saved summary", result.summary)
        assertTrue(job.isCancelled)
    }

    @Test
    fun `stale worker exits and concurrent worker for same request is deduplicated`() = runTest {
        val f = Fixture()
        val note = f.pending(audio())
        f.repo.runPending(note.id, "stale-request")
        coVerify(exactly = 0) { f.local.transcribe(any(), any()) }
        val gate = CompletableDeferred<String>()
        coEvery { f.local.transcribe(any(), any()) } coAnswers { gate.await() }
        val first = launch { f.run(note) }
        runCurrent()
        val second = launch { f.run(note) }
        runCurrent()
        gate.complete("Source transcript")
        first.join(); second.join()
        coVerify(exactly = 1) { f.local.transcribe(any(), any()) }
        assertEquals(NoteStatus.SYNCED, f.notes.getValue(note.id).status)
    }

    @Test
    fun `manual title edit during inference survives and cancellation keeps prior text`() = runTest {
        val f = Fixture()
        val gate = CompletableDeferred<String>()
        val note = f.pending(audio())
        coEvery { f.local.transcribe(any(), any()) } coAnswers { gate.await() }
        val job = launch { f.run(note) }
        runCurrent()
        f.repo.updateNoteTitle(note.id, "Edited by me")
        gate.complete("New transcript")
        job.join()
        assertEquals("Edited by me", f.notes.getValue(note.id).title)

        val retry = checkNotNull(f.repo.prepareRetry(note.id, forceLocal = true))
        val secondGate = CompletableDeferred<String>()
        coEvery { f.local.transcribe(any(), any()) } coAnswers { secondGate.await() }
        val cancelled = launch { f.run(retry) }
        runCurrent()
        cancelled.cancelAndJoin()
        assertEquals(NoteStatus.DRAFT, f.notes.getValue(note.id).status)
        assertEquals("New transcript", f.notes.getValue(note.id).rawText)
        assertEquals("Edited by me", f.notes.getValue(note.id).title)
    }

    @Test
    fun `missing audio is recorded as failure without starting inference`() = runTest {
        val f = Fixture()
        val file = audio().also { it.delete() }
        val note = f.pending(file)
        f.run(note)
        assertEquals(NoteStatus.FAILED, f.notes.getValue(note.id).status)
        assertEquals("MISSING_AUDIO", f.notes.getValue(note.id).processingErrorCode)
        coVerify(exactly = 0) { f.local.transcribe(any(), any()) }
    }

    @Test
    fun `startup recovery registers unknown old files once and leaves existing files and new files alone`() = runTest {
        val f = Fixture()
        val known = audio("audio_known.m4a")
        val orphan = audio("audio_orphan.m4a")
        val recent = audio("audio_recent.m4a")
        val existing = f.repo.saveAudioOnly(known)
        val cutoff = System.currentTimeMillis() - 10_000
        assertTrue(orphan.setLastModified(cutoff - 10_000))
        assertTrue(recent.setLastModified(cutoff + 1_000))
        f.repo.recoverRecordings(recordings.root, cutoff)
        f.repo.recoverRecordings(recordings.root, cutoff)
        assertEquals(2, f.notes.size)
        assertEquals(known.absolutePath, f.notes.getValue(existing).audioPath)
        assertEquals(1, f.notes.values.count { it.audioPath == orphan.absolutePath })
        assertTrue(f.notes.values.none { it.audioPath == recent.absolutePath })
    }

    @Test
    fun `deletion failure leaves trashed row available for retry`() = runTest {
        val f = Fixture()
        val directory = recordings.newFolder("not_an_audio_file")
        val id = f.repo.saveAudioOnly(directory)
        f.repo.moveToTrash(id)
        val error = runCatching { f.repo.deleteNotePermanently(id) }.exceptionOrNull()
        assertTrue(error is IOException)
        assertNotNull(f.notes[id])
        assertNotNull(f.notes[id]?.deletedAt)
        coVerify(exactly = 0) { f.dao.deleteNote(id) }
    }

    @Test
    fun `permanent deletion removes only trashed audio and rows`() = runTest {
        val f = Fixture()
        val file = audio()
        val id = f.repo.saveAudioOnly(file)
        f.repo.deleteNotePermanently(id)
        assertTrue(file.exists())
        assertNotNull(f.notes[id])
        f.repo.moveToTrash(id)
        f.repo.deleteNotePermanently(id)
        assertFalse(file.exists())
        assertNull(f.notes[id])
    }

    @Test
    fun `retry can explicitly choose local mode despite cloud preference`() = runTest {
        val f = Fixture()
        f.prefs = cloudPrefs()
        val id = f.repo.saveAudioOnly(audio())
        val pending = checkNotNull(f.repo.prepareRetry(id, forceLocal = true))
        assertEquals("LOCAL", pending.requestedMode)
        f.run(pending)
        assertEquals("LOCAL", f.notes.getValue(id).processingMode)
        coVerify(exactly = 1) { f.local.transcribe(any(), "ru_fast") }
        coVerify(exactly = 0) { f.cloud.processNote(any(), any(), any(), any()) }
    }

    @Test
    fun `authorized cloud processing saves server result after upload guard`() = runTest {
        assumeTrue(BuildConfig.CLOUD_API_BASE_URL.isNotBlank())
        val f = Fixture()
        f.prefs = cloudPrefs()
        var guarded = false
        coEvery { f.cloud.processNote(any(), any(), any(), any()) } coAnswers {
            arg<suspend () -> Unit>(3).invoke()
            guarded = true
            CloudProcessResult("Cloud transcript", "Cloud title", "Cloud summary", 15, quota())
        }
        val note = f.pending(audio())
        f.run(note)
        assertTrue(guarded)
        val result = f.notes.getValue(note.id)
        assertEquals(NoteStatus.SYNCED, result.status)
        assertEquals("CLOUD", result.processingMode)
        assertEquals("Cloud transcript", result.rawText)
        assertEquals("Cloud summary", result.summary)
        coVerify(exactly = 0) { f.local.transcribe(any(), any()) }
    }

    private fun cloudPrefs() = UserPreferences(
        inferenceMode = InferenceMode.CLOUD,
        selectedLocalModelId = "ru_fast",
        cloudPurchaseToken = "purchase",
        cloudConsentId = "consent",
        cloudQuota = quota()
    )

    private fun quota() = CloudQuotaSnapshot(
        entitlementId = "ent-1", paymentProvider = "google_play", tier = "standard",
        billingPeriod = "monthly", status = "active", isTrial = false,
        periodEndIso = "2099-07-01T00:00:00Z", monthlyLimitSec = 24000,
        monthlyUsedSec = 100, monthlyRemainingSec = 23900, extraBalanceSec = 0,
        totalRemainingSec = 23900
    )

    @Test
    fun `revoked cloud consent before work blocks upload`() = runTest {
        assumeTrue(BuildConfig.CLOUD_API_BASE_URL.isNotBlank())
        val f = Fixture()
        f.prefs = cloudPrefs()
        val note = f.pending(audio())
        assertEquals("CLOUD", note.requestedMode)
        f.prefs = f.prefs.copy(inferenceMode = InferenceMode.LOCAL)
        runCatching { f.run(note) }
        coVerify(exactly = 0) { f.cloud.processNote(any(), any(), any(), any()) }
        assertEquals("INTERRUPTED", f.notes.getValue(note.id).processingErrorCode)
    }

    @Test
    fun `revocation at upload boundary blocks bytes and timed out retries keep operation key`() = runTest {
        assumeTrue(BuildConfig.CLOUD_API_BASE_URL.isNotBlank())
        val f = Fixture()
        f.prefs = cloudPrefs()
        var uploadCount = 0
        val keys = mutableListOf<String>()
        coEvery { f.cloud.processNote(any(), any(), any(), any()) } coAnswers {
            keys += secondArg<String>()
            arg<suspend () -> Unit>(3).invoke()
            uploadCount++
            throw SocketTimeoutException("timed out")
        }
        val note = f.pending(audio())
        runCatching { f.run(note) }
        val retry = checkNotNull(f.repo.prepareRetry(note.id, forceLocal = false))
        runCatching { f.run(retry) }
        assertEquals(keys[0], keys[1])
        assertEquals(2, uploadCount)

        val third = checkNotNull(f.repo.prepareRetry(note.id, forceLocal = false))
        coEvery { f.cloud.processNote(any(), any(), any(), any()) } coAnswers {
            f.prefs = f.prefs.copy(cloudConsentId = "revoked")
            arg<suspend () -> Unit>(3).invoke()
            uploadCount++
            CloudProcessResult("Transcript", "Title", "Summary", 1, quota())
        }
        runCatching { f.run(third) }
        assertEquals(2, uploadCount)
        assertEquals("INTERRUPTED", f.notes.getValue(note.id).processingErrorCode)
    }
}

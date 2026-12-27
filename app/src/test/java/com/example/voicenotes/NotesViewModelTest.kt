package com.example.voicenotes

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import com.example.voicenotes.data.NoteEntity
import com.example.voicenotes.data.NoteProcessingScheduler
import com.example.voicenotes.data.NoteRepository
import com.example.voicenotes.data.NoteStatus
import com.example.voicenotes.ui.NoteDetailsViewModel
import com.example.voicenotes.util.AppError
import com.example.voicenotes.util.AudioPlayer
import com.example.voicenotes.util.DateFormatter
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NotesViewModelTest {

    private lateinit var viewModel: NotesViewModel
    private lateinit var noteRepository: NoteRepository
    private lateinit var dateFormatter: DateFormatter
    private lateinit var tempDir: File
    private val scheduler = RecordingScheduler()

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        noteRepository = mockk(relaxed = true)
        dateFormatter = mockk(relaxed = true)
        tempDir = Files.createTempDirectory("voicenotes-vm-test").toFile()
        coEvery { noteRepository.getAllNotes() } returns flowOf(emptyList())
        coEvery { noteRepository.createPendingNote(any(), any(), any()) } returns 42L
        viewModel = NotesViewModel(noteRepository, dateFormatter, scheduler, computationDispatcher = testDispatcher)
        viewModel.recordingDispatcher = testDispatcher
    }

    @After
    fun tearDown() {
        viewModel.cancelRecording()
        tempDir.deleteRecursively()
        Dispatchers.resetMain()
    }

    @Test
    fun errorFromPreviousRecorderCannotStopNextSession() = runTest(testDispatcher) {
        val first = FakeVoiceRecorder(writeBytesOnStart = true)
        val second = FakeVoiceRecorder(writeBytesOnStart = true)
        val context = mockk<Context>(relaxed = true)
        viewModel.recorderFactory = { first }
        viewModel.startRecording(context, tempDir)
        runCurrent()
        viewModel.cancelRecording()
        runCurrent()
        viewModel.recorderFactory = { second }
        viewModel.startRecording(context, tempDir)
        runCurrent()
        checkNotNull(first.errorListener).invoke()
        runCurrent()
        assertTrue(viewModel.uiState.value.isRecording)
        assertFalse(second.stopped)
        checkNotNull(second.errorListener).invoke()
        runCurrent()
        assertTrue(second.stopped)
        assertFalse(viewModel.uiState.value.isRecording)
    }

    @Test
    fun undoIsOfferedOnlyAfterSuccessfulMoveToTrash() = runTest(testDispatcher) {
        val gate = CompletableDeferred<Unit>()
        coEvery { noteRepository.moveToTrash(1L) } coAnswers { gate.await() }
        coEvery { noteRepository.moveToTrash(2L) } throws java.io.IOException()
        val successes = mutableListOf<Long>()
        viewModel.moveToTrash(1L) { successes += 1L }
        viewModel.moveToTrash(2L) { successes += 2L }
        runCurrent()
        assertTrue(successes.isEmpty())
        assertTrue(viewModel.uiState.value.error is AppError.DeleteFailed)
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf(1L), successes)
    }

    @Test
    fun `startRecording and stopRecording after minimum duration processes file and resets state`() = runTest(testDispatcher) {
        var nowMs = 1_000L
        val fakeRecorder = FakeVoiceRecorder(nextAmplitude = 10_000, writeBytesOnStart = true)
        viewModel.monotonicTimeMs = { nowMs }
        viewModel.recorderFactory = { fakeRecorder }

        viewModel.startRecording(mockk<Context>(relaxed = true), tempDir)
        runCurrent()
        assertTrue(viewModel.uiState.value.isRecording)

        nowMs = 4_200L
        viewModel.stopRecording()
        runCurrent()

        assertFalse(viewModel.uiState.value.isRecording)
        assertEquals(0L, viewModel.recordingDurationMs.value)
        assertEquals(0f, viewModel.recordingAmplitude.value)
        assertTrue(fakeRecorder.stopped)
        coVerify(exactly = 1) { noteRepository.createPendingNote(fakeRecorder.lastFile!!, any(), null) }
        assertEquals("processing is queued, not run in the ViewModel", listOf(42L to false), scheduler.enqueued)
    }

    @Test
    fun `short recording is saved without spending minutes and emits notice`() = runTest(testDispatcher) {
        var nowMs = 10_000L
        val fakeRecorder = FakeVoiceRecorder(nextAmplitude = 6_000, writeBytesOnStart = true)
        viewModel.monotonicTimeMs = { nowMs }
        viewModel.recorderFactory = { fakeRecorder }

        viewModel.startRecording(mockk<Context>(relaxed = true), tempDir)
        runCurrent()
        val recordedFile = fakeRecorder.lastFile!!
        assertTrue(recordedFile.exists())

        nowMs = 12_000L
        viewModel.stopRecording()
        runCurrent()

        assertFalse(viewModel.uiState.value.isRecording)
        assertTrue(viewModel.uiState.value.recordingTooShortNotice)
        assertNull(viewModel.uiState.value.error)
        assertTrue(recordedFile.exists())
        coVerify(exactly = 1) { noteRepository.saveAudioOnly(recordedFile) }
        coVerify(exactly = 0) { noteRepository.createPendingNote(any(), any(), any()) }
        assertTrue(scheduler.enqueued.isEmpty())
    }

    @Test
    fun `short interrupted recording is saved without processing`() = runTest(testDispatcher) {
        var nowMs = 1_000L
        val recorder = FakeVoiceRecorder(writeBytesOnStart = true)
        viewModel.monotonicTimeMs = { nowMs }
        viewModel.recorderFactory = { recorder }
        viewModel.startRecording(mockk<Context>(relaxed = true), tempDir)
        runCurrent()
        nowMs = 2_000L
        viewModel.stopRecording(interrupted = true)
        runCurrent()
        coVerify(exactly = 1) { noteRepository.saveAudioOnly(recorder.lastFile!!) }
        coVerify(exactly = 0) { noteRepository.createPendingNote(any(), any(), any()) }
        assertTrue(recorder.lastFile!!.exists())
        assertTrue(scheduler.enqueued.isEmpty())
    }

    @Test
    fun `background during startup stops and saves the recording`() = runTest(testDispatcher) {
        val recorder = FakeVoiceRecorder(writeBytesOnStart = true)
        viewModel.recorderFactory = { recorder }
        viewModel.startRecording(mockk<Context>(relaxed = true), tempDir)
        viewModel.stopRecording(interrupted = true)
        runCurrent()
        assertFalse(viewModel.uiState.value.isRecording)
        assertTrue(recorder.stopped)
        coVerify(exactly = 1) { noteRepository.saveAudioOnly(recorder.lastFile!!) }
        assertTrue(scheduler.enqueued.isEmpty())
    }

    @Test
    fun `cancelRecording deletes temporary file and skips processing`() = runTest(testDispatcher) {
        val fakeRecorder = FakeVoiceRecorder(nextAmplitude = 8_000, writeBytesOnStart = true)
        viewModel.recorderFactory = { fakeRecorder }

        viewModel.startRecording(mockk<Context>(relaxed = true), tempDir)
        runCurrent()
        val recordedFile = fakeRecorder.lastFile!!

        viewModel.cancelRecording()
        runCurrent()

        assertFalse(viewModel.uiState.value.isRecording)
        assertTrue(fakeRecorder.cancelled)
        assertFalse(recordedFile.exists())
        coVerify(exactly = 0) { noteRepository.createPendingNote(any(), any(), any()) }
        assertTrue(scheduler.enqueued.isEmpty())
    }

    @Test
    fun `stop failure retains file and reports error`() = runTest(testDispatcher) {
        var nowMs = 10_000L
        val shortFailRecorder = FakeVoiceRecorder(writeBytesOnStart = true, failStopWith = RuntimeException("stop failed: -1007"))
        viewModel.monotonicTimeMs = { nowMs }
        viewModel.recorderFactory = { shortFailRecorder }

        viewModel.startRecording(mockk<Context>(relaxed = true), tempDir)
        runCurrent()
        nowMs = 10_350L
        viewModel.stopRecording()
        runCurrent()

        assertFalse(viewModel.uiState.value.isRecording)
        assertEquals(AppError.RecordingStop, viewModel.uiState.value.error)
        assertTrue(shortFailRecorder.lastFile!!.exists())

        val longFailVm = NotesViewModel(noteRepository, dateFormatter, scheduler, computationDispatcher = testDispatcher)
        nowMs = 20_000L
        val longFailRecorder = FakeVoiceRecorder(writeBytesOnStart = true, failStopWith = RuntimeException("hardware error"))
        longFailVm.recordingDispatcher = testDispatcher
        longFailVm.monotonicTimeMs = { nowMs }
        longFailVm.recorderFactory = { longFailRecorder }

        longFailVm.startRecording(mockk<Context>(relaxed = true), tempDir)
        runCurrent()
        nowMs = 23_500L
        longFailVm.stopRecording()
        runCurrent()

        assertFalse(longFailVm.uiState.value.isRecording)
        assertFalse(longFailVm.uiState.value.recordingTooShortNotice)
        assertEquals(AppError.RecordingStop, longFailVm.uiState.value.error)
        assertTrue(longFailRecorder.lastFile!!.exists())
        coVerify(exactly = 0) { noteRepository.createPendingNote(any(), any(), any()) }
        assertTrue(scheduler.enqueued.isEmpty())
    }

    @Test
    fun `loading does not emit a false empty library and a search keeps all notes available`() = runTest(testDispatcher) {
        val records = MutableSharedFlow<List<NoteEntity>>()
        val repo = mockk<NoteRepository>(relaxed = true)
        coEvery { repo.getAllNotes() } returns records
        val vm = NotesViewModel(repo, dateFormatter, scheduler, computationDispatcher = testDispatcher)
        backgroundScope.launch { vm.library.collect {} }
        runCurrent()
        assertNull(vm.library.value)
        records.emit(listOf(NoteEntity(id = 1, title = "One", rawText = "text", summary = "", audioPath = "")))
        runCurrent()
        val loaded = requireNotNull(vm.library.value)
        assertEquals(1, loaded.filtered.size)
        vm.updateSearchQuery("missing")
        runCurrent()
        val result = requireNotNull(vm.library.value)
        assertEquals(loaded.all, result.all)
        assertTrue(result.filtered.isEmpty())
        records.emit(emptyList())
        runCurrent()
        assertTrue(requireNotNull(vm.library.value).all.isEmpty())
    }

    @Test
    fun `day change re-formats note dates without a database change`() = runTest(testDispatcher) {
        val dayChanges = MutableSharedFlow<Unit>()
        val repo = mockk<NoteRepository>(relaxed = true)
        coEvery { repo.getAllNotes() } returns flowOf(listOf(NoteEntity(id = 1, title = "A", rawText = "", summary = "", audioPath = "")))
        var label = "Today"
        val formatter = mockk<DateFormatter>(relaxed = true) { every { formatTimestamp(any()) } answers { label } }
        val vm = NotesViewModel(repo, formatter, scheduler, dayChanges, testDispatcher)
        backgroundScope.launch { vm.library.collect {} }
        runCurrent()
        assertEquals("Today", requireNotNull(vm.library.value).all.single().formattedDate)

        label = "Yesterday"
        dayChanges.emit(Unit)
        runCurrent()
        assertEquals("Yesterday", requireNotNull(vm.library.value).all.single().formattedDate)
    }

    @Test
    fun `retry from the list and from note details queues processing instead of running it`() = runTest(testDispatcher) {
        viewModel.retryNote(NoteUi(1L, "A", "", "", "", "", NoteStatus.DRAFT))
        val detailsVm = NoteDetailsViewModel(SavedStateHandle(mapOf("noteId" to 2L)), noteRepository, mockk(relaxed = true), dateFormatter, scheduler)
        detailsVm.retryNoteLocally()

        assertEquals(listOf(1L to false, 2L to true), scheduler.enqueued)
        coVerify(exactly = 0) { noteRepository.runPending(any(), any()) }
    }

    @Test
    fun `multi-select toggles selectAll, computes mixed vs all-pinned toggle, and bulk trashes with restore`() = runTest(testDispatcher) {
        val entities = listOf(
            NoteEntity(id = 1L, title = "One", rawText = "a", summary = "a", audioPath = "", isPinned = false),
            NoteEntity(id = 2L, title = "Two", rawText = "b", summary = "b", audioPath = "", isPinned = true),
            NoteEntity(id = 3L, title = "Three", rawText = "c", summary = "c", audioPath = "", isPinned = true)
        )
        val repo = mockk<NoteRepository>(relaxed = true)
        coEvery { repo.getAllNotes() } returns flowOf(entities)
        val vm = NotesViewModel(repo, dateFormatter, scheduler, computationDispatcher = testDispatcher)
        val collector = launch { vm.library.collect {} }
        runCurrent()

        vm.enterSelectionMode(1L)
        vm.toggleNoteSelection(2L)
        vm.selectAllVisible(listOf(1L, 2L, 3L))
        assertEquals(setOf(1L, 2L, 3L), vm.selectedNoteIds.value)

        // Mixed pinned state -> pins all selected notes
        vm.pinSelected()
        runCurrent()
        assertFalse(vm.isSelectionMode.value)
        coVerify(exactly = 1) { repo.setNotesPinned(match { it.toSet() == setOf(1L, 2L, 3L) }, true) }

        // All selected already pinned -> unpins all
        vm.enterSelectionMode(2L)
        vm.toggleNoteSelection(3L)
        vm.pinSelected()
        runCurrent()
        coVerify(exactly = 1) { repo.setNotesPinned(match { it.toSet() == setOf(2L, 3L) }, false) }

        // Bulk move to trash + restore
        vm.enterSelectionMode(1L)
        vm.toggleNoteSelection(3L)
        val moved = vm.moveSelectedToTrash()
        runCurrent()
        assertEquals(setOf(1L, 3L), moved.toSet())
        assertFalse(vm.isSelectionMode.value)
        coVerify(exactly = 1) { repo.moveNotesToTrash(match { it.toSet() == setOf(1L, 3L) }) }

        vm.restoreNotesFromTrash(moved)
        runCurrent()
        coVerify(exactly = 1) { repo.restoreNotesFromTrash(match { it.toSet() == setOf(1L, 3L) }) }

        // Selecting all visible twice toggles selection off
        vm.enterSelectionMode()
        vm.selectAllVisible(listOf(1L, 2L))
        vm.selectAllVisible(listOf(1L, 2L))
        assertTrue(vm.selectedNoteIds.value.isEmpty())
        vm.clearSelection()
        assertFalse(vm.isSelectionMode.value)

        collector.cancel()
    }

    @Test
    fun `noteDetailsViewModel delegates file validation and prepares audio idempotently across updates`() = runTest(testDispatcher) {
        val file1 = File(tempDir, "detail1.m4a").apply { writeBytes(byteArrayOf(1, 2)) }
        val file2 = File(tempDir, "detail2.m4a").apply { writeBytes(byteArrayOf(3, 4)) }
        val missing = File(tempDir, "missing.m4a")
        val flow = MutableSharedFlow<NoteEntity?>()
        val repo = mockk<NoteRepository>(relaxed = true) {
            every { observeNoteById(7L) } returns flow
        }
        val player = mockk<AudioPlayer>(relaxed = true)
        val formatter = mockk<DateFormatter> { every { formatTimestamp(any()) } returns "Today" }
        val detailsVm = NoteDetailsViewModel(SavedStateHandle(mapOf("noteId" to 7L)), repo, player, formatter, scheduler)
        val job = launch { detailsVm.uiState.collect {} }
        runCurrent()

        flow.emit(NoteEntity(7L, "V1", "R1", "S1", missing.absolutePath, NoteStatus.PROCESSING))
        runCurrent()
        verify(exactly = 1) { player.prepareFile(missing) }

        flow.emit(NoteEntity(7L, "V2", "R2", "S2", file1.absolutePath, NoteStatus.SYNCED))
        flow.emit(NoteEntity(7L, "V3", "R3", "S3", file1.absolutePath, NoteStatus.SYNCED))
        runCurrent()
        assertEquals("V3", detailsVm.uiState.value.note?.title)
        verify(exactly = 1) { player.prepareFile(file1) }

        flow.emit(NoteEntity(7L, "V4", "R4", "S4", file2.absolutePath, NoteStatus.SYNCED))
        runCurrent()
        verify(exactly = 1) { player.prepareFile(file2) }

        job.cancel()
    }

    private class FakeVoiceRecorder(
        private val nextAmplitude: Int = 0,
        private val writeBytesOnStart: Boolean = false,
        private val failStopWith: RuntimeException? = null
    ) : VoiceRecorder {
        var lastFile: File? = null
        var stopped = false
        var cancelled = false
        var errorListener: (() -> Unit)? = null
        override fun setOnError(listener: () -> Unit) { errorListener = listener }

        override fun start(outputFile: File) {
            lastFile = outputFile
            if (writeBytesOnStart) {
                outputFile.writeBytes(byteArrayOf(1, 2, 3, 4))
            }
        }

        override fun stop() {
            stopped = true
            failStopWith?.let { throw it }
        }

        override fun cancel() {
            // Deliberately leaves the file: the ViewModel must delete it itself.
            cancelled = true
        }

        override fun maxAmplitude(): Int = nextAmplitude
    }

    private class RecordingScheduler : NoteProcessingScheduler {
        val enqueued = mutableListOf<Pair<Long, Boolean>>()
        override fun enqueue(noteId: Long, forceLocal: Boolean) {
            enqueued += noteId to forceLocal
        }
    }
}

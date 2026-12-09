package com.example.voicenotes.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.voicenotes.R
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException

/** Queues transcription + summary of a note so it outlives the screen that started it. */
interface NoteProcessingScheduler {
    fun enqueue(noteId: Long, forceLocal: Boolean = false)
}

@Singleton
class WorkManagerNoteProcessingScheduler @Inject constructor(
    @ApplicationContext private val context: Context
) : NoteProcessingScheduler {
    override fun enqueue(noteId: Long, forceLocal: Boolean) {
        val request = OneTimeWorkRequestBuilder<NoteProcessingWorker>()
            .setInputData(
                workDataOf(
                    NoteProcessingWorker.KEY_NOTE_ID to noteId,
                    NoteProcessingWorker.KEY_FORCE_LOCAL to forceLocal
                )
            )
            .addTag(NoteProcessingWorker.TAG)
            .build()
        // KEEP: a second tap on "retry" while the note is still being processed is ignored.
        WorkManager.getInstance(context)
            .enqueueUniqueWork("${NoteProcessingWorker.TAG}-$noteId", ExistingWorkPolicy.KEEP, request)
    }
}

/**
 * Runs local (ASR + LLM) or cloud processing of one note as foreground work, so Android does
 * not kill the process when the app is backgrounded. If the system stops the work anyway,
 * WorkManager re-runs it and the repository resumes the note from its stored audio.
 */
class NoteProcessingWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Dependencies {
        fun noteRepository(): NoteRepository
    }

    override suspend fun doWork(): Result {
        val noteId = inputData.getLong(KEY_NOTE_ID, -1L)
        if (noteId < 0) return Result.failure()
        val forceLocal = inputData.getBoolean(KEY_FORCE_LOCAL, false)
        try {
            setForeground(getForegroundInfo())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Foreground start can be refused (e.g. background-start restrictions); still try to finish.
        }
        val repository = EntryPointAccessors.fromApplication(applicationContext, Dependencies::class.java).noteRepository()
        return try {
            if (forceLocal) repository.retryNoteLocally(noteId) else repository.retryNote(noteId)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The repository already stored the failure (status + error detail) on the note.
            Result.failure()
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            applicationContext.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    applicationContext.getString(R.string.processing_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
        val notificationId = NOTIFICATION_ID_BASE + (inputData.getLong(KEY_NOTE_ID, 0L) % 10_000L).toInt()
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(applicationContext.getString(R.string.processing_notification_title))
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(0, 0, true)
            .build()
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM ->
                ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else -> ForegroundInfo(notificationId, notification)
        }
    }

    companion object {
        const val TAG = "note-processing"
        const val KEY_NOTE_ID = "note_id"
        const val KEY_FORCE_LOCAL = "force_local"
        private const val CHANNEL_ID = "note_processing"
        private const val NOTIFICATION_ID_BASE = 20_000
    }
}

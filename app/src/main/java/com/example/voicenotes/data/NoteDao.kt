package com.example.voicenotes.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface NoteDao {
    @Insert suspend fun insertNote(note: NoteEntity): Long
    @Query("SELECT * FROM notes WHERE deletedAt IS NULL ORDER BY isPinned DESC, timestamp DESC") fun getAllNotes(): Flow<List<NoteEntity>>
    @Query("SELECT * FROM notes WHERE deletedAt IS NOT NULL ORDER BY deletedAt DESC") fun getTrashedNotes(): Flow<List<NoteEntity>>
    @Query("SELECT * FROM notes WHERE deletedAt IS NOT NULL") suspend fun getTrashedNotesSnapshot(): List<NoteEntity>
    @Query("SELECT COUNT(*) FROM notes WHERE deletedAt IS NOT NULL") fun countTrashedNotes(): Flow<Int>
    @Query("SELECT * FROM notes WHERE id = :noteId") suspend fun getNoteById(noteId: Long): NoteEntity?
    @Query("SELECT * FROM notes WHERE id = :noteId") fun observeNoteById(noteId: Long): Flow<NoteEntity?>
    @Query("DELETE FROM notes WHERE id = :noteId") suspend fun deleteNote(noteId: Long)
    @Query("UPDATE notes SET title = :newTitle WHERE id = :noteId") suspend fun updateNoteTitle(noteId: Long, newTitle: String)
    @Query("UPDATE notes SET isPinned = :isPinned WHERE id = :noteId") suspend fun updatePinned(noteId: Long, isPinned: Boolean)
    @Query("""UPDATE notes SET deletedAt = :deletedAt, requestId = NULL, requestedMode = NULL,
        requestedModelId = NULL, cloudConsentId = NULL,
        processingErrorCode = CASE WHEN status = 'PROCESSING' THEN 'INTERRUPTED' ELSE processingErrorCode END,
        processingError = CASE WHEN status = 'PROCESSING' THEN '' ELSE processingError END,
        title = CASE WHEN status = 'PROCESSING' AND title = 'Processing...' THEN 'Draft note' ELSE title END,
        status = CASE WHEN status = 'PROCESSING' THEN 'DRAFT' ELSE status END
        WHERE id = :noteId""") suspend fun moveToTrash(noteId: Long, deletedAt: Long)
    @Query("UPDATE notes SET deletedAt = NULL WHERE id = :noteId") suspend fun restoreFromTrash(noteId: Long)
    @Query("SELECT audioPath FROM notes") suspend fun knownAudioPaths(): List<String>
    @Query("SELECT * FROM notes WHERE requestId IS NOT NULL AND deletedAt IS NULL AND status = 'PROCESSING'")
    suspend fun pendingRequests(): List<NoteEntity>
    @Update suspend fun updateNote(note: NoteEntity)

    @Query("""UPDATE notes SET status = 'DRAFT', processingError = '', processingErrorCode = 'INTERRUPTED',
        title = CASE WHEN title = 'Processing...' THEN 'Draft note' ELSE title END
        WHERE status = 'PROCESSING' AND requestId IS NULL""")
    suspend fun recoverInterruptedProcessingNotes()

    @Transaction
    suspend fun setPinned(ids: List<Long>, pinned: Boolean) {
        ids.forEach { updatePinned(it, pinned) }
    }

    @Transaction
    suspend fun trash(ids: List<Long>, deletedAt: Long) {
        ids.forEach { moveToTrash(it, deletedAt) }
    }

    @Transaction
    suspend fun restore(ids: List<Long>) {
        ids.forEach { restoreFromTrash(it) }
    }
}

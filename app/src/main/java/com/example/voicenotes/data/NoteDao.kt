package com.example.voicenotes.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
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
    @Query("UPDATE notes SET deletedAt = :deletedAt WHERE id = :noteId") suspend fun moveToTrash(noteId: Long, deletedAt: Long)
    @Query("UPDATE notes SET deletedAt = NULL WHERE id = :noteId") suspend fun restoreFromTrash(noteId: Long)
    @Query("DELETE FROM notes WHERE deletedAt IS NOT NULL") suspend fun deleteAllTrashedNotes()
    @Query("UPDATE notes SET cloudOperationKey = :key WHERE id = :noteId")
    suspend fun updateCloudOperationKey(noteId: Long, key: String?)

    @Query(
        """
        UPDATE notes
        SET status = :draftStatus,
            title = CASE WHEN title = :processingTitle THEN :draftTitle ELSE title END,
            processingError = ''
        WHERE status = :processingStatus AND id NOT IN (:inFlightNoteIds)
        """
    )
    suspend fun recoverInterruptedProcessingNotes(
        inFlightNoteIds: List<Long>,
        processingStatus: NoteStatus,
        draftStatus: NoteStatus,
        processingTitle: String,
        draftTitle: String
    )

    @Update(entity = NoteEntity::class) suspend fun updateProcessingFields(fields: NoteProcessingFields)
}

data class NoteProcessingFields(
    val id: Long,
    val title: String,
    val rawText: String,
    val summary: String,
    val status: NoteStatus,
    val processingError: String? = null
)

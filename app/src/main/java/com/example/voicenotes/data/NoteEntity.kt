package com.example.voicenotes.data

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class NoteStatus { SYNCED, DRAFT, PROCESSING, FAILED }

@Entity(tableName = "notes")
data class NoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val rawText: String,
    val summary: String,
    val audioPath: String,
    val status: NoteStatus = NoteStatus.SYNCED,
    val isPinned: Boolean = false,
    val timestamp: Long = System.currentTimeMillis(),
    val deletedAt: Long? = null,
    val cloudOperationKey: String? = null,
    val processingError: String? = null,
    val processingErrorCode: String? = null,
    // Source of the last successful result, independent of the next attempt.
    val processingMode: String? = null,
    val requestId: String? = null,
    val requestedMode: String? = null,
    val requestedModelId: String? = null,
    val cloudConsentId: String? = null
)

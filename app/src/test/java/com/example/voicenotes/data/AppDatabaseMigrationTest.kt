package com.example.voicenotes.data

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import kotlin.random.Random
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Runs Room migrations against a real SQLite engine on the JVM (Robolectric native SQLite),
 * so no emulator is needed. A plain Application avoids booting the Hilt graph of App.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class AppDatabaseMigrationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    @After
    fun deleteTestDatabases() {
        for (version in 1..6) {
            context.deleteDatabase("$TEST_DATABASE-$version")
        }
    }

    @Test
    fun allSupportedMigrationsPreserveLegacyDataAndApplyDefaults() = runBlocking {
        for (version in 1..6) {
            assertMigrationPreservesNotes(version)
        }
    }

    @Test
    fun recoveredDraftsKeepCustomTitleAndCloudOperationKey() = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val dao = database.noteDao()
            val interrupted = NoteEntity(
                title = "Processing...", rawText = "Partial transcript", summary = "",
                audioPath = "/test.m4a", status = NoteStatus.PROCESSING, cloudOperationKey = "pending-key"
            )
            val defaultTitleId = dao.insertNote(interrupted)
            val customTitleId = dao.insertNote(interrupted.copy(title = "My title", summary = "Previous summary"))
            val activeId = dao.insertNote(interrupted.copy(requestId = "pending", requestedMode = "LOCAL"))

            dao.recoverInterruptedProcessingNotes()
            assertEquals(listOf(activeId), dao.pendingRequests().map { it.id })

            val restored = checkNotNull(dao.getNoteById(defaultTitleId))
            val custom = checkNotNull(dao.getNoteById(customTitleId))
            assertEquals(NoteStatus.DRAFT, restored.status)
            assertEquals("Draft note", restored.title)
            assertEquals("Partial transcript", restored.rawText)
            assertEquals("pending-key", restored.cloudOperationKey)
            assertEquals(NoteStatus.DRAFT, custom.status)
            assertEquals("My title", custom.title)
            assertEquals("Previous summary", custom.summary)
            assertEquals(NoteStatus.PROCESSING, dao.getNoteById(activeId)?.status)
        } finally {
            database.close()
        }
    }

    private suspend fun assertMigrationPreservesNotes(version: Int) {
        val random = Random(31_044)
        val rows = List(8) { index ->
            NoteEntity(
                id = 1L + index * 100_000_000L,
                title = if (version >= 2) listOf("", "Оригинал", "owner's title", "title $index")[index % 4] else "",
                rawText = "raw\n$index",
                summary = "摘要 ${random.nextInt()}",
                audioPath = "/data/audio $index.m4a",
                status = if (version >= 3) NoteStatus.entries[index % NoteStatus.entries.size] else NoteStatus.SYNCED,
                isPinned = version >= 4 && index % 3 == 0,
                timestamp = random.nextLong(),
                deletedAt = null,
                cloudOperationKey = if (version >= 6) "key-$index" else null,
                processingError = if (version >= 6) "error-$index" else null
            )
        }
        val name = "$TEST_DATABASE-$version"
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(name)
            .callback(
                object : SupportSQLiteOpenHelper.Callback(version) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        val columns = buildList {
                            addAll(listOf("id", "rawText", "summary", "audioPath", "timestamp"))
                            if (version >= 2) add("title")
                            if (version >= 3) add("status")
                            if (version >= 4) add("isPinned")
                            if (version >= 5) add("deletedAt")
                            if (version >= 6) addAll(listOf("cloudOperationKey", "processingError"))
                        }
                        db.execSQL(
                            """
                            CREATE TABLE notes (
                                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                rawText TEXT NOT NULL, summary TEXT NOT NULL,
                                audioPath TEXT NOT NULL, timestamp INTEGER NOT NULL
                                ${if (version >= 2) ", title TEXT NOT NULL" else ""}
                                ${if (version >= 3) ", status TEXT NOT NULL" else ""}
                                ${if (version >= 4) ", isPinned INTEGER NOT NULL DEFAULT 0" else ""}
                                ${if (version >= 5) ", deletedAt INTEGER DEFAULT NULL" else ""}
                                ${if (version >= 6) ", cloudOperationKey TEXT, processingError TEXT" else ""}
                            )
                            """.trimIndent()
                        )
                        rows.forEach { row ->
                            val values = buildList {
                                addAll(listOf(row.id, row.rawText, row.summary, row.audioPath, row.timestamp))
                                if (version >= 2) add(row.title)
                                if (version >= 3) add(row.status.name)
                                if (version >= 4) add(if (row.isPinned) 1 else 0)
                                if (version >= 5) add(null)
                                if (version >= 6) { add(row.cloudOperationKey); add(row.processingError) }
                            }
                            db.execSQL(
                                "INSERT INTO notes (${columns.joinToString()}) " +
                                    "VALUES (${columns.joinToString { "?" }})",
                                values.toTypedArray()
                            )
                        }
                    }

                    override fun onUpgrade(
                        db: SupportSQLiteDatabase,
                        oldVersion: Int,
                        newVersion: Int
                    ) = Unit
                }
            )
            .build()

        FrameworkSQLiteOpenHelperFactory().create(configuration).use { helper ->
            helper.writableDatabase
        }

        val database = AppDatabase.builder(context, name).build()

        try {
            assertEquals(
                "migration from version $version",
                rows.sortedWith(compareByDescending<NoteEntity> { it.isPinned }.thenByDescending { it.timestamp }),
                database.noteDao().getAllNotes().first()
            )
            assertEquals(
                "trashed notes empty after migration from version $version",
                emptyList<NoteEntity>(),
                database.noteDao().getTrashedNotes().first()
            )
        } finally {
            database.close()
        }
    }

    private companion object {
        const val TEST_DATABASE = "migration-test"
    }
}

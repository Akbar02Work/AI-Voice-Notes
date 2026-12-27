package com.example.voicenotes.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

class Converters {
    @TypeConverter fun toNoteStatus(value: String) = runCatching { enumValueOf<NoteStatus>(value) }.getOrDefault(NoteStatus.FAILED)
    @TypeConverter fun fromNoteStatus(value: NoteStatus) = value.name
}

@Database(entities = [NoteEntity::class], version = 7, exportSchema = false)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun noteDao(): NoteDao

    companion object {
        @Volatile private var INSTANCE: AppDatabase? = null

        private fun migration(from: Int, to: Int, sql: String) = object : Migration(from, to) {
            override fun migrate(database: SupportSQLiteDatabase) = database.execSQL(sql)
        }

        private val MIGRATIONS = arrayOf(
            migration(1, 2, "ALTER TABLE notes ADD COLUMN title TEXT NOT NULL DEFAULT ''"),
            migration(2, 3, "ALTER TABLE notes ADD COLUMN status TEXT NOT NULL DEFAULT 'SYNCED'"),
            migration(3, 4, "ALTER TABLE notes ADD COLUMN isPinned INTEGER NOT NULL DEFAULT 0"),
            migration(4, 5, "ALTER TABLE notes ADD COLUMN deletedAt INTEGER DEFAULT NULL"),
            object : Migration(5, 6) {
                override fun migrate(database: SupportSQLiteDatabase) {
                    database.execSQL("ALTER TABLE notes ADD COLUMN cloudOperationKey TEXT")
                    database.execSQL("ALTER TABLE notes ADD COLUMN processingError TEXT")
                }
            },
            object : Migration(6, 7) {
                override fun migrate(database: SupportSQLiteDatabase) {
                    for (column in listOf("processingErrorCode", "processingMode", "requestId",
                        "requestedMode", "requestedModelId", "cloudConsentId")) {
                        database.execSQL("ALTER TABLE notes ADD COLUMN $column TEXT")
                    }
                }
            }
        )

        fun getInstance(context: Context): AppDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: builder(context, "voicenotes_db").build().also { INSTANCE = it }
            }

        internal fun builder(context: Context, databaseName: String): RoomDatabase.Builder<AppDatabase> =
            Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, databaseName)
                .addMigrations(*MIGRATIONS)
    }
}

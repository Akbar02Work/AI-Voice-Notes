package com.example.voicenotes.di

import android.content.Context
import com.example.voicenotes.ai.GgufLocalLlmSummarizer
import com.example.voicenotes.ai.LocalLlmSummarizer
import com.example.voicenotes.data.AppDatabase
import com.example.voicenotes.data.NoteDao
import com.example.voicenotes.data.NoteProcessingScheduler
import com.example.voicenotes.data.WorkManagerNoteProcessingScheduler
import com.example.voicenotes.util.AudioPlayer
import com.example.voicenotes.util.DayChanges
import com.example.voicenotes.util.SystemDayChanges
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides @Singleton fun provideDatabase(@ApplicationContext context: Context): AppDatabase = AppDatabase.getInstance(context)
    @Provides @Singleton fun provideNoteDao(database: AppDatabase): NoteDao = database.noteDao()
    @Provides @Singleton fun provideLocalLlmSummarizer(implementation: GgufLocalLlmSummarizer): LocalLlmSummarizer =
        implementation
    @Provides fun provideNoteProcessingScheduler(implementation: WorkManagerNoteProcessingScheduler): NoteProcessingScheduler =
        implementation
    @Provides fun provideDayChanges(implementation: SystemDayChanges): DayChanges = implementation
    @Provides @Singleton fun provideAudioPlayer(@ApplicationContext context: Context): AudioPlayer = AudioPlayer(context)
}

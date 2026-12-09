package com.example.voicenotes

import android.app.Application
import android.util.Log
import com.example.voicenotes.billing.BillingRepository
import com.example.voicenotes.data.NoteRepository
import dagger.Lazy
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Application класс — точка входа приложения.
 * @HiltAndroidApp инициализирует Hilt DI.
 */
@HiltAndroidApp
class App : Application() {
    // Lazy: the repository graph (AI services, model manager, OkHttp) is built on IO, not in onCreate.
    @Inject lateinit var notes: Lazy<NoteRepository>
    @Inject lateinit var billing: Lazy<BillingRepository>
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        applicationScope.launch {
            try {
                notes.get().recoverInterruptedProcessingNotes()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e("AI Voice Notes", "Failed to recover interrupted notes", error)
            }
        }
        applicationScope.launch {
            try {
                // Reconnects Cloud Premium after a reinstall and finishes any purchase
                // the server could not verify last time.
                billing.get().syncPurchases()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e("AI Voice Notes", "Failed to sync Google Play purchases", error)
            }
        }
    }
}

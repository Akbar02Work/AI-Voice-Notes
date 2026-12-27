package com.example.voicenotes

import androidx.lifecycle.ViewModelStore
import com.example.voicenotes.ai.InferenceMode
import com.example.voicenotes.ai.LocalModelManager
import com.example.voicenotes.ai.LocalModelCatalog
import com.example.voicenotes.ai.LocalModelUnavailableException
import com.example.voicenotes.data.UserPreferences
import com.example.voicenotes.data.UserPreferencesRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    @Test
    fun `uninstalled models are rejected and concurrent saves keep isSaving true until all finish`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val preferences = mockk<UserPreferencesRepository>(relaxed = true) {
                every { userPreferences } returns flowOf(UserPreferences())
            }
            val modelManager = mockk<LocalModelManager>(relaxed = true) {
                every { modelStates } returns flowOf(emptyList())
                every { installedModel("missing") } throws LocalModelUnavailableException("missing")
                every { installedModel("ru_fast") } returns mockk { every { profile } returns LocalModelCatalog.findProfile("ru_fast")!! }
            }
            val viewModel = SettingsViewModel(preferences, modelManager, StandardTestDispatcher(testScheduler))
            store.put("settings", viewModel)

            // Guard: uninstalled model must not activate local mode or complete onboarding
            viewModel.activateLocalModel("missing")
            viewModel.completeLocalSetup("missing")
            runCurrent()
            assertFalse(viewModel.isSaving.value)
            coVerify(exactly = 0) { preferences.selectLocalModel(any(), any()) }
            coVerify(exactly = 0) { preferences.setInferenceMode(InferenceMode.LOCAL) }
            coVerify(exactly = 0) { preferences.setOnboardingCompleted(true) }

            // Reference-counted isSaving stays true until both concurrent saves finish
            val gate1 = CompletableDeferred<Unit>()
            val gate2 = CompletableDeferred<Unit>()
            coEvery { preferences.setOnboardingCompleted(true) } coAnswers { gate1.await() }
            coEvery { preferences.selectLocalModel("ru_fast", true) } coAnswers { gate2.await() }

            viewModel.completeOnboardingAsLocal()
            viewModel.completeLocalSetup("ru_fast")
            runCurrent()
            assertTrue(viewModel.isSaving.value)

            gate1.complete(Unit)
            runCurrent()
            assertTrue("isSaving must remain true while second save is still running", viewModel.isSaving.value)

            gate2.complete(Unit)
            runCurrent()
            assertFalse("isSaving must return false after all saves complete", viewModel.isSaving.value)
        } finally {
            store.clear()
            Dispatchers.resetMain()
        }
    }
}

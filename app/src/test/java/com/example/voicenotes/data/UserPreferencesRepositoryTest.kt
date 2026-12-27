package com.example.voicenotes.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.voicenotes.BuildConfig
import com.example.voicenotes.ai.InferenceMode
import com.example.voicenotes.network.CloudQuotaSnapshot
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UserPreferencesRepositoryTest {
    @get:Rule val temp = TemporaryFolder()

    private fun quota(status: String = "active", end: Instant = Instant.now().plusSeconds(3600)) =
        CloudQuotaSnapshot("ent-1", "google_play", "standard", "monthly", status, false,
            end.toString(), 24000, 0, 24000, 0, 24000)

    @Test
    fun `legacy cloud without explicit consent is reset`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val store = PreferenceDataStoreFactory.create(scope = scope) { temp.newFile("legacy.preferences_pb") }
            val mode = stringPreferencesKey("inference_mode")
            store.edit {
                it[mode] = "CLOUD"
                it[stringPreferencesKey("cloud_purchase_token")] = "token"
                it[stringPreferencesKey("cloud_quota_json")] = quota().toJsonString()
            }
            val prefs = UserPreferencesRepository(store).getPreferences()
            assertEquals(InferenceMode.LOCAL, prefs.inferenceMode)
            assertNull(prefs.cloudConsentId)
            assertEquals("LOCAL", store.data.first()[mode])
        } finally { scope.cancel() }
    }

    @Test
    fun `revocation clears consent and a later restore does not select cloud`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val store = PreferenceDataStoreFactory.create(scope = scope) { temp.newFile("revocation.preferences_pb") }
            val repo = UserPreferencesRepository(store)
            val active = quota()
            repo.saveCloudSession("token", "jwt", Long.MAX_VALUE, active)
            repo.setInferenceMode(InferenceMode.CLOUD)
            if (BuildConfig.CLOUD_API_BASE_URL.isNotBlank()) {
                assertEquals(InferenceMode.CLOUD, repo.getPreferences().effectiveInferenceMode)
                assertNotNull(repo.getPreferences().cloudConsentId)
            } else {
                assertEquals(InferenceMode.LOCAL, repo.getPreferences().effectiveInferenceMode)
            }
            repo.updateCloudQuota(active.copy(status = "expired"))
            assertEquals(InferenceMode.LOCAL, repo.getPreferences().inferenceMode)
            assertNull(repo.getPreferences().cloudConsentId)
            repo.saveCloudSession("token", "new-jwt", Long.MAX_VALUE, active)
            assertEquals(InferenceMode.LOCAL, repo.getPreferences().effectiveInferenceMode)
            assertNull(repo.getPreferences().cloudConsentId)
            repo.setInferenceMode(InferenceMode.CLOUD)
            assertEquals(if (BuildConfig.CLOUD_API_BASE_URL.isBlank()) InferenceMode.LOCAL else InferenceMode.CLOUD,
                repo.getPreferences().effectiveInferenceMode)
            repo.selectLocalModel("ru_fast", completeOnboarding = true)
            val selected = repo.getPreferences()
            assertEquals("ru_fast", selected.selectedLocalModelId)
            assertTrue(selected.isOnboardingCompleted)
            assertEquals(InferenceMode.LOCAL, selected.effectiveInferenceMode)
            assertNull(selected.cloudConsentId)
            assertEquals("token", selected.cloudPurchaseToken)
            repo.clearCloudSession()
            assertEquals(InferenceMode.LOCAL, repo.getPreferences().effectiveInferenceMode)
            assertNull(repo.getPreferences().cloudConsentId)
        } finally { scope.cancel() }
    }

    @Test
    fun `late refresh neither reconnects a disconnected account nor replaces a new one`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val store = PreferenceDataStoreFactory.create(scope = scope) { temp.newFile("refresh.preferences_pb") }
            val repo = UserPreferencesRepository(store)
            val active = quota()
            repo.saveCloudSession("old", "first", Long.MAX_VALUE, active)
            val previous = repo.getPreferences()
            repo.clearCloudSession()
            suspend fun lateRefresh() {
                val error = runCatching {
                    repo.saveCloudSession("old", "late", Long.MAX_VALUE, active, refreshing = previous)
                }.exceptionOrNull()
                assertTrue(error is com.example.voicenotes.network.CloudAuthExpiredException)
            }
            lateRefresh()
            assertNull(repo.getPreferences().cloudPurchaseToken)
            repo.saveCloudSession("new", "second", Long.MAX_VALUE, active)
            lateRefresh()
            assertEquals("second", repo.getPreferences().cloudAccessToken)
        } finally { scope.cancel() }
    }

    @Test
    fun `expired active quota cannot retain cloud mode or consent`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val store = PreferenceDataStoreFactory.create(scope = scope) { temp.newFile("expired.preferences_pb") }
            val repo = UserPreferencesRepository(store)
            repo.saveCloudSession("token", "jwt", Long.MAX_VALUE, quota(end = Instant.now().minusSeconds(1)))
            repo.setInferenceMode(InferenceMode.CLOUD)
            val prefs = repo.getPreferences()
            assertEquals(InferenceMode.LOCAL, prefs.effectiveInferenceMode)
            assertNull(prefs.cloudConsentId)
        } finally { scope.cancel() }
    }
}

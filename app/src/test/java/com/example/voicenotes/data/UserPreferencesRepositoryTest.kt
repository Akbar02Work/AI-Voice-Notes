package com.example.voicenotes.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.voicenotes.ai.InferenceMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UserPreferencesRepositoryTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun `legacy cloud mode falls back to local but a purchase can reconnect`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val file = temp.newFile("user.preferences_pb")
            val store = PreferenceDataStoreFactory.create(scope = scope) { file }
            val modeKey = stringPreferencesKey("inference_mode")
            val tokenKey = stringPreferencesKey("cloud_purchase_token")
            val quotaKey = stringPreferencesKey("cloud_quota_json")
            val repository = UserPreferencesRepository(store)

            store.edit {
                it[modeKey] = "CLOUD"
                it[tokenKey] = "  "
                it[quotaKey] = """{"status":"expired"}"""
            }
            assertEquals(InferenceMode.LOCAL, repository.getPreferences().inferenceMode)
            assertEquals("LOCAL", store.data.first()[modeKey])

            store.edit {
                it[modeKey] = "CLOUD"
                it[tokenKey] = "purchase-token"
            }
            assertEquals(InferenceMode.CLOUD, repository.getPreferences().inferenceMode)

            store.edit {
                it.remove(tokenKey)
                it[quotaKey] = """{"status":"active"}"""
            }
            assertEquals(InferenceMode.CLOUD, repository.getPreferences().inferenceMode)
        } finally {
            scope.cancel()
        }
    }
}

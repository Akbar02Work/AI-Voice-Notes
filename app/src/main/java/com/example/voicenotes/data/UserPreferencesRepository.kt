package com.example.voicenotes.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import com.example.voicenotes.ai.InferenceMode
import com.example.voicenotes.network.CloudQuotaSnapshot
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.*

enum class ThemeMode {
    SYSTEM, LIGHT, DARK, BLACK;

    fun isDark(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        LIGHT -> false
        DARK, BLACK -> true
    }
}

enum class NoteCardDensity { COMPACT, DETAILED }

enum class AppColor(val argb: Int?) {
    DEFAULT(null),
    RED(0xFFD25C65.toInt()),
    GOLD(0xFFD39E35.toInt()),
    GREEN(0xFF72A372.toInt()),
    TEAL(0xFF4AA59E.toInt()),
    BLUE(0xFF548ECD.toInt()),
    VIOLET(0xFF9875C8.toInt()),
    GRAY(0xFF979590.toInt()),
    MONOCHROME(null),
    CUSTOM(null)
}

internal const val DEFAULT_USE_DYNAMIC_COLOR = false
internal const val DEFAULT_CUSTOM_APP_COLOR_ARGB = 0xFFC52C5E.toInt()

data class AppColorPreference(
    val useSystem: Boolean = DEFAULT_USE_DYNAMIC_COLOR,
    val manual: AppColor = AppColor.DEFAULT,
    val customArgb: Int = DEFAULT_CUSTOM_APP_COLOR_ARGB
)

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "user_preferences")

data class UserPreferences(
    val inferenceMode: InferenceMode = InferenceMode.LOCAL,
    val selectedLocalModelId: String? = null,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val appColor: AppColorPreference = AppColorPreference(),
    val noteCardDensity: NoteCardDensity = NoteCardDensity.COMPACT,
    val isOnboardingCompleted: Boolean = false,
    val isLaunchWelcomeSeen: Boolean = false,
    val cloudPurchaseToken: String? = null,
    val cloudAccessToken: String? = null,
    val cloudTokenExpiresAtMs: Long = 0L,
    val cloudQuota: CloudQuotaSnapshot? = null
)

@Singleton
class UserPreferencesRepository internal constructor(
    private val dataStore: DataStore<Preferences>
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(context.dataStore)

    val userPreferences: Flow<UserPreferences> = dataStore.data.map { stored ->
        val p = if (isLegacyCloudSelection(stored)) {
            dataStore.edit { latest ->
                if (isLegacyCloudSelection(latest)) latest[Keys.INFERENCE_MODE] = InferenceMode.LOCAL.name
            }
        } else {
            stored
        }
        val useSystemColor = p[Keys.USE_DYNAMIC_COLOR] ?: DEFAULT_USE_DYNAMIC_COLOR
        UserPreferences(
            inferenceMode = enumOrDefault(p[Keys.INFERENCE_MODE], InferenceMode.LOCAL),
            selectedLocalModelId = p[Keys.SELECTED_LOCAL_MODEL_ID],
            themeMode = enumOrDefault(p[Keys.THEME_MODE], ThemeMode.SYSTEM),
            appColor = AppColorPreference(
                useSystem = useSystemColor,
                manual = enumOrDefault(p[Keys.MANUAL_APP_COLOR], AppColor.DEFAULT),
                customArgb = p[Keys.CUSTOM_APP_COLOR] ?: DEFAULT_CUSTOM_APP_COLOR_ARGB
            ),
            noteCardDensity = enumOrDefault(p[Keys.NOTE_CARD_DENSITY], NoteCardDensity.COMPACT),
            isOnboardingCompleted = p[Keys.IS_ONBOARDING_COMPLETED] ?: false,
            isLaunchWelcomeSeen = p[Keys.IS_LAUNCH_WELCOME_SEEN] ?: false,
            cloudPurchaseToken = p[Keys.CLOUD_PURCHASE_TOKEN],
            cloudAccessToken = p[Keys.CLOUD_ACCESS_TOKEN],
            cloudTokenExpiresAtMs = p[Keys.CLOUD_TOKEN_EXPIRES_AT_MS] ?: 0L,
            cloudQuota = CloudQuotaSnapshot.fromJsonString(p[Keys.CLOUD_QUOTA_JSON])
        )
    }

    private fun isLegacyCloudSelection(preferences: Preferences): Boolean =
        preferences[Keys.INFERENCE_MODE] == InferenceMode.CLOUD.name &&
            preferences[Keys.CLOUD_PURCHASE_TOKEN].isNullOrBlank() &&
            CloudQuotaSnapshot.fromJsonString(preferences[Keys.CLOUD_QUOTA_JSON])?.isActive != true

    suspend fun getPreferences(): UserPreferences = userPreferences.first()
    suspend fun setInferenceMode(mode: InferenceMode) = setPref(Keys.INFERENCE_MODE, mode.name)
    suspend fun setThemeMode(mode: ThemeMode) = setPref(Keys.THEME_MODE, mode.name)
    suspend fun setUseDynamicColor(enabled: Boolean) = setPref(Keys.USE_DYNAMIC_COLOR, enabled)
    suspend fun setManualAppColor(color: AppColor, customArgb: Int? = null) {
        dataStore.edit {
            it[Keys.MANUAL_APP_COLOR] = color.name
            it[Keys.USE_DYNAMIC_COLOR] = false
            if (customArgb != null) it[Keys.CUSTOM_APP_COLOR] = customArgb
        }
    }
    suspend fun setNoteCardDensity(density: NoteCardDensity) = setPref(Keys.NOTE_CARD_DENSITY, density.name)
    suspend fun setOnboardingCompleted(completed: Boolean) = setPref(Keys.IS_ONBOARDING_COMPLETED, completed)
    suspend fun setLaunchWelcomeSeen(seen: Boolean) = setPref(Keys.IS_LAUNCH_WELCOME_SEEN, seen)

    suspend fun setSelectedLocalModelId(modelId: String?) {
        dataStore.edit {
            if (modelId.isNullOrBlank()) it.remove(Keys.SELECTED_LOCAL_MODEL_ID) else it[Keys.SELECTED_LOCAL_MODEL_ID] = modelId
        }
    }

    suspend fun saveCloudSession(
        purchaseToken: String,
        accessToken: String,
        expiresAtMs: Long,
        quota: CloudQuotaSnapshot
    ) {
        dataStore.edit {
            it[Keys.CLOUD_PURCHASE_TOKEN] = purchaseToken
            it[Keys.CLOUD_ACCESS_TOKEN] = accessToken
            it[Keys.CLOUD_TOKEN_EXPIRES_AT_MS] = expiresAtMs
            it[Keys.CLOUD_QUOTA_JSON] = quota.toJsonString()
        }
    }

    suspend fun updateCloudQuota(quota: CloudQuotaSnapshot) {
        dataStore.edit {
            it[Keys.CLOUD_QUOTA_JSON] = quota.toJsonString()
        }
    }

    suspend fun clearCloudSession() {
        dataStore.edit {
            it.remove(Keys.CLOUD_PURCHASE_TOKEN)
            it.remove(Keys.CLOUD_ACCESS_TOKEN)
            it.remove(Keys.CLOUD_TOKEN_EXPIRES_AT_MS)
            it.remove(Keys.CLOUD_QUOTA_JSON)
            if (it[Keys.INFERENCE_MODE] == InferenceMode.CLOUD.name) {
                it[Keys.INFERENCE_MODE] = InferenceMode.LOCAL.name
            }
        }
    }

    private suspend fun <T> setPref(key: Preferences.Key<T>, value: T) { dataStore.edit { it[key] = value } }

    private inline fun <reified T : Enum<T>> enumOrDefault(raw: String?, default: T): T =
        raw?.let { runCatching { enumValueOf<T>(it) }.getOrNull() } ?: default

    private object Keys {
        val INFERENCE_MODE = stringPreferencesKey("inference_mode")
        val SELECTED_LOCAL_MODEL_ID = stringPreferencesKey("selected_local_model_id")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val USE_DYNAMIC_COLOR = booleanPreferencesKey("use_dynamic_color")
        val MANUAL_APP_COLOR = stringPreferencesKey("manual_app_color")
        val CUSTOM_APP_COLOR = intPreferencesKey("custom_app_color")
        val NOTE_CARD_DENSITY = stringPreferencesKey("note_card_density")
        val IS_ONBOARDING_COMPLETED = booleanPreferencesKey("is_onboarding_completed")
        val IS_LAUNCH_WELCOME_SEEN = booleanPreferencesKey("is_launch_welcome_seen")
        val CLOUD_PURCHASE_TOKEN = stringPreferencesKey("cloud_purchase_token")
        val CLOUD_ACCESS_TOKEN = stringPreferencesKey("cloud_access_token")
        val CLOUD_TOKEN_EXPIRES_AT_MS = longPreferencesKey("cloud_token_expires_at_ms")
        val CLOUD_QUOTA_JSON = stringPreferencesKey("cloud_quota_json")
    }
}

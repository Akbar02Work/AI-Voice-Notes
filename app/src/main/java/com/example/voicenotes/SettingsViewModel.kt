package com.example.voicenotes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.voicenotes.ai.*
import com.example.voicenotes.data.*
import com.example.voicenotes.network.CloudNotConfiguredException
import com.example.voicenotes.network.CloudQuotaSnapshot
import com.example.voicenotes.ui.launch.LaunchSession
import com.example.voicenotes.util.AppError
import com.example.voicenotes.util.ErrorHandler
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

@HiltViewModel
class SettingsViewModel : ViewModel {
    private val userPreferencesRepository: UserPreferencesRepository
    private val localModelManager: LocalModelGateway
    private val cloudAiService: CloudAiService?

    @Inject
    constructor(
        userPreferencesRepository: UserPreferencesRepository,
        localModelManager: LocalModelManager,
        cloudAiService: CloudAiService
    ) : super() {
        this.userPreferencesRepository = userPreferencesRepository
        this.localModelManager = localModelManager
        this.cloudAiService = cloudAiService
    }

    internal constructor(
        userPreferencesRepository: UserPreferencesRepository,
        localModelManager: LocalModelGateway
    ) : super() {
        this.userPreferencesRepository = userPreferencesRepository
        this.localModelManager = localModelManager
        this.cloudAiService = null
    }

    internal val launchSession = LaunchSession()

    val userPreferences: StateFlow<UserPreferences?>
        get() = _userPreferences
    val localModels: StateFlow<List<LocalModelState>>
        get() = _localModels
    val cloudQuota: StateFlow<CloudQuotaSnapshot?>
        get() = _cloudQuota

    private val _userPreferences: StateFlow<UserPreferences?> by lazy {
        userPreferencesRepository.userPreferences
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    }
    private val _localModels: StateFlow<List<LocalModelState>> by lazy {
        localModelManager.modelStates
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    }
    private val _cloudQuota: StateFlow<CloudQuotaSnapshot?> by lazy {
        userPreferencesRepository.userPreferences
            .map { it.cloudQuota }
            .distinctUntilChanged()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    }

    private val savingCounter = AtomicInteger(0)
    private val _isSaving = MutableStateFlow(false)
    val isSaving: StateFlow<Boolean> = _isSaving.asStateFlow()

    private val _isRefreshingQuota = MutableStateFlow(false)
    val isRefreshingQuota: StateFlow<Boolean> = _isRefreshingQuota.asStateFlow()

    private val _cloudError = MutableStateFlow<AppError?>(null)
    val cloudError: StateFlow<AppError?> = _cloudError.asStateFlow()

    val cloudBaseUrl: String
        get() = cloudAiService?.baseUrl ?: BuildConfig.CLOUD_API_BASE_URL

    fun setThemeMode(mode: ThemeMode) { viewModelScope.launch { userPreferencesRepository.setThemeMode(mode) } }
    fun setUseDynamicColor(enabled: Boolean) { viewModelScope.launch { userPreferencesRepository.setUseDynamicColor(enabled) } }
    fun setManualAppColor(color: AppColor, customArgb: Int? = null) { viewModelScope.launch { userPreferencesRepository.setManualAppColor(color, customArgb) } }
    fun setNoteCardDensity(density: NoteCardDensity) { viewModelScope.launch { userPreferencesRepository.setNoteCardDensity(density) } }
    fun setInferenceMode(mode: InferenceMode) { viewModelScope.launch { userPreferencesRepository.setInferenceMode(mode) } }
    fun clearCloudError() { _cloudError.value = null }

    fun refreshCloudQuota() {
        if (_isRefreshingQuota.value) return
        viewModelScope.launch {
            _isRefreshingQuota.value = true
            _cloudError.value = null
            try {
                val service = cloudAiService ?: throw CloudNotConfiguredException()
                service.refreshQuota()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _cloudError.value = ErrorHandler.fromException(e)
            } finally {
                _isRefreshingQuota.value = false
            }
        }
    }

    fun disconnectCloud() {
        viewModelScope.launch {
            _cloudError.value = null
            try {
                if (cloudAiService != null) {
                    cloudAiService.disconnect()
                } else {
                    userPreferencesRepository.clearCloudSession()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _cloudError.value = ErrorHandler.fromException(e)
            }
        }
    }

    fun debugConnectCloud(purchaseToken: String) {
        if (!BuildConfig.DEBUG) return
        if (_isRefreshingQuota.value) return
        viewModelScope.launch {
            _isRefreshingQuota.value = true
            _cloudError.value = null
            try {
                val service = cloudAiService ?: throw CloudNotConfiguredException()
                service.authenticate(purchaseToken = purchaseToken)
                userPreferencesRepository.setInferenceMode(InferenceMode.CLOUD)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _cloudError.value = ErrorHandler.fromException(e)
            } finally {
                _isRefreshingQuota.value = false
            }
        }
    }

    fun completeOnboardingAsLocal() = runSaving {
        userPreferencesRepository.setInferenceMode(InferenceMode.LOCAL)
        userPreferencesRepository.setOnboardingCompleted(true)
    }

    /** Onboarding finished by buying Cloud Premium; the purchase already switched to CLOUD. */
    fun completeCloudSetup() = runSaving {
        userPreferencesRepository.setInferenceMode(InferenceMode.CLOUD)
        userPreferencesRepository.setOnboardingCompleted(true)
    }

    fun markLaunchWelcomeSeen() { viewModelScope.launch { runCatching { userPreferencesRepository.setLaunchWelcomeSeen(true) } } }
    // download/pause/cancel touch the disk and block on WorkManager; run them off the main
    // thread, one at a time, so rapid taps are applied in the order they were made.
    private val modelOpsDispatcher = Dispatchers.IO.limitedParallelism(1)
    fun downloadLocalModel(modelId: String) { viewModelScope.launch(modelOpsDispatcher) { localModelManager.download(modelId) } }
    fun pauseLocalModel(modelId: String) { viewModelScope.launch(modelOpsDispatcher) { localModelManager.pause(modelId) } }
    fun cancelLocalModel(modelId: String) { viewModelScope.launch(modelOpsDispatcher) { localModelManager.cancel(modelId) } }

    fun deleteLocalModel(modelId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val resolvedId = LocalModelCatalog.resolveProfileId(modelId) ?: modelId
            val prefs = userPreferencesRepository.getPreferences()
            val currentResolved = LocalModelCatalog.resolveProfileId(prefs.selectedLocalModelId) ?: prefs.selectedLocalModelId
            if (currentResolved == resolvedId) {
                userPreferencesRepository.setSelectedLocalModelId(null)
            }
            localModelManager.delete(resolvedId)
        }
    }

    fun activateLocalModel(modelId: String) {
        viewModelScope.launch {
            if (runCatching { localModelManager.installedModel(modelId) }.isFailure) return@launch
            val resolvedId = LocalModelCatalog.resolveProfileId(modelId) ?: modelId
            userPreferencesRepository.setSelectedLocalModelId(resolvedId)
            userPreferencesRepository.setInferenceMode(InferenceMode.LOCAL)
        }
    }

    fun completeLocalSetup(modelId: String?) = runSaving {
        if (runCatching { localModelManager.installedModel(modelId) }.isFailure) return@runSaving
        val resolvedId = LocalModelCatalog.resolveProfileId(modelId) ?: modelId
        userPreferencesRepository.setInferenceMode(InferenceMode.LOCAL)
        userPreferencesRepository.setSelectedLocalModelId(resolvedId)
        userPreferencesRepository.setOnboardingCompleted(true)
    }

    private fun runSaving(block: suspend () -> Unit) {
        viewModelScope.launch {
            savingCounter.incrementAndGet(); _isSaving.value = true
            try { block() } catch (e: CancellationException) { throw e }
            finally { _isSaving.value = savingCounter.decrementAndGet().coerceAtLeast(0) > 0 }
        }
    }
}

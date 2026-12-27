package com.example.voicenotes.ai

import com.example.voicenotes.data.UserPreferences
import com.example.voicenotes.data.UserPreferencesRepository
import com.example.voicenotes.network.CloudApiClient
import com.example.voicenotes.network.CloudAuthExpiredException
import com.example.voicenotes.network.CloudAuthSession
import com.example.voicenotes.network.CloudNotConfiguredException
import com.example.voicenotes.network.CloudProcessResult
import com.example.voicenotes.network.CloudQuotaSnapshot
import com.example.voicenotes.network.CloudSubscriptionInactiveException
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal interface CloudAiGateway {
    val isConfigured: Boolean
    suspend fun processNote(
        audioFile: File,
        idempotencyKey: String,
        languageHint: String? = null,
        beforeUpload: suspend () -> Unit
    ): CloudProcessResult
}

@Singleton
class CloudAiService internal constructor(
    private val apiClient: CloudApiClient,
    private val userPreferences: UserPreferencesRepository,
    private val clockMs: () -> Long
) : CloudAiGateway {
    @Inject
    constructor(
        apiClient: CloudApiClient,
        userPreferences: UserPreferencesRepository
    ) : this(
        apiClient = apiClient,
        userPreferences = userPreferences,
        clockMs = System::currentTimeMillis
    )

    private val authMutex = Mutex()

    val baseUrl: String
        get() = apiClient.baseUrl

    override val isConfigured: Boolean
        get() = apiClient.isConfigured

    suspend fun authenticate(
        purchaseToken: String,
        productId: String? = CloudApiClient.DEFAULT_SUBSCRIPTION_PRODUCT_ID,
        promoCode: String? = null
    ): CloudAuthSession = requestSession(purchaseToken, productId, promoCode, refreshing = null)

    private suspend fun requestSession(
        purchaseToken: String,
        productId: String?,
        promoCode: String?,
        refreshing: UserPreferences?
    ): CloudAuthSession {
        if (!apiClient.isConfigured) throw CloudNotConfiguredException()
        val session = try {
            apiClient.authenticateGooglePlay(
                purchaseToken = purchaseToken,
                productId = productId,
                promoCode = promoCode
            )
        } catch (e: CloudSubscriptionInactiveException) {
            userPreferences.invalidateCloudAccess(purchaseToken.trim())
            throw e
        }
        userPreferences.saveCloudSession(
            purchaseToken = purchaseToken.trim(),
            accessToken = session.accessToken,
            expiresAtMs = session.expiresAtMs,
            quota = session.quota,
            refreshing = refreshing
        )
        return session
    }

    suspend fun refreshQuota(): CloudQuotaSnapshot {
        val quota = withValidToken { token -> apiClient.getQuota(token) }
        userPreferences.updateCloudQuota(quota)
        return quota
    }

    override suspend fun processNote(
        audioFile: File,
        idempotencyKey: String,
        languageHint: String?,
        beforeUpload: suspend () -> Unit
    ): CloudProcessResult {
        val result = withValidToken { token ->
            val quota = apiClient.getQuota(token)
            val current = userPreferences.getPreferences()
            if (current.cloudAccessToken != token || current.cloudQuota?.entitlementId != quota.entitlementId) {
                throw CloudAuthExpiredException()
            }
            userPreferences.updateCloudQuota(quota)
            if (!quota.isActive) throw CloudSubscriptionInactiveException(status = quota.status)
            beforeUpload()
            apiClient.processNote(
                accessToken = token,
                audioFile = audioFile,
                idempotencyKey = idempotencyKey,
                languageHint = languageHint
            )
        }
        userPreferences.updateCloudQuota(result.quota)
        return result
    }

    suspend fun disconnect() {
        userPreferences.clearCloudSession()
    }

    private suspend fun <T> withValidToken(block: suspend (accessToken: String) -> T): T {
        if (!apiClient.isConfigured) throw CloudNotConfiguredException()
        val purchase = userPreferences.getPreferences().cloudPurchaseToken
        try {
            return executeWithRefresh(block)
        } catch (e: CloudSubscriptionInactiveException) {
            userPreferences.invalidateCloudAccess(purchase)
            throw e
        }
    }

    private suspend fun <T> executeWithRefresh(block: suspend (String) -> T): T {
        val initialToken = resolveAccessToken(forceRefresh = false)
        return try {
            block(initialToken)
        } catch (expired: CloudAuthExpiredException) {
            val prefs = userPreferences.getPreferences()
            if (prefs.cloudPurchaseToken.isNullOrBlank()) throw expired
            val refreshedToken = resolveAccessToken(forceRefresh = true)
            block(refreshedToken)
        }
    }

    private suspend fun resolveAccessToken(forceRefresh: Boolean): String {
        val current = userPreferences.getPreferences()
        if (!forceRefresh && hasUsableAccessToken(current)) {
            return current.cloudAccessToken!!
        }
        return authMutex.withLock {
            val latest = userPreferences.getPreferences()
            if (!forceRefresh && hasUsableAccessToken(latest)) {
                return@withLock latest.cloudAccessToken!!
            }
            val purchaseToken = latest.cloudPurchaseToken?.takeIf(String::isNotBlank)
                ?: throw CloudSubscriptionInactiveException(message = "Cloud AI subscription is not connected")
            requestSession(
                purchaseToken, CloudApiClient.DEFAULT_SUBSCRIPTION_PRODUCT_ID, promoCode = null, refreshing = latest
            ).accessToken
        }
    }

    private fun hasUsableAccessToken(prefs: UserPreferences): Boolean =
        !prefs.cloudAccessToken.isNullOrBlank() &&
            prefs.cloudTokenExpiresAtMs > clockMs() + TOKEN_REFRESH_MARGIN_MS

    private companion object {
        const val TOKEN_REFRESH_MARGIN_MS = 60_000L
    }
}

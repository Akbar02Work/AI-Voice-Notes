package com.example.voicenotes.network

import com.example.voicenotes.BuildConfig
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.OffsetDateTime
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody

data class CloudQuotaSnapshot(
    val entitlementId: String,
    val paymentProvider: String,
    val tier: String,
    val billingPeriod: String,
    val status: String,
    val isTrial: Boolean,
    val periodEndIso: String,
    val monthlyLimitSec: Int,
    val monthlyUsedSec: Int,
    val monthlyRemainingSec: Int,
    val extraBalanceSec: Int,
    val totalRemainingSec: Int,
    val quotaPeriodEndIso: String? = null
) {
    val isActive: Boolean
        get() = status.lowercase() in ACTIVE_STATUSES &&
            runCatching { OffsetDateTime.parse(periodEndIso).toInstant().isAfter(Instant.now()) }
                .getOrDefault(false)

    fun toJsonString(): String = buildJsonObject {
        put("entitlement_id", entitlementId)
        put("payment_provider", paymentProvider)
        put("tier", tier)
        put("billing_period", billingPeriod)
        put("status", status)
        put("is_trial", isTrial)
        put("period_end", periodEndIso)
        quotaPeriodEndIso?.let { put("quota_period_end", it) }
        put("monthly_limit_sec", monthlyLimitSec)
        put("monthly_used_sec", monthlyUsedSec)
        put("monthly_remaining_sec", monthlyRemainingSec)
        put("extra_balance_sec", extraBalanceSec)
        put("total_remaining_sec", totalRemainingSec)
    }.toString()

    companion object {
        private val ACTIVE_STATUSES = setOf("active", "in_grace_period", "canceled")
        private val json = Json { isLenient = true; ignoreUnknownKeys = true }

        fun fromJsonObject(obj: JsonObject): CloudQuotaSnapshot = CloudQuotaSnapshot(
            entitlementId = obj.requiredText("entitlement_id"),
            paymentProvider = obj.stringField("payment_provider") ?: "google_play",
            tier = obj.stringField("tier") ?: "standard",
            billingPeriod = obj.stringField("billing_period") ?: "monthly",
            status = obj.requiredText("status"),
            isTrial = obj.booleanField("is_trial") ?: false,
            periodEndIso = obj.requiredText("period_end"),
            monthlyLimitSec = obj.intField("monthly_limit_sec") ?: 0,
            monthlyUsedSec = obj.intField("monthly_used_sec") ?: 0,
            monthlyRemainingSec = obj.intField("monthly_remaining_sec") ?: 0,
            extraBalanceSec = obj.intField("extra_balance_sec") ?: 0,
            totalRemainingSec = obj.intField("total_remaining_sec") ?: 0,
            quotaPeriodEndIso = obj.stringField("quota_period_end")
        )

        fun fromJsonString(raw: String?): CloudQuotaSnapshot? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val obj = json.parseToJsonElement(raw).jsonObject
                fromJsonObject(obj)
            }.getOrNull()
        }
    }
}

data class CloudAuthSession(
    val accessToken: String,
    val expiresAtIso: String,
    val expiresAtMs: Long,
    val quota: CloudQuotaSnapshot
)

data class CloudProcessResult(
    val rawText: String,
    val title: String,
    val summary: String,
    val durationSec: Int,
    val quota: CloudQuotaSnapshot
)

class CloudNotConfiguredException(
    message: String = "Cloud AI server URL is not configured"
) : RuntimeException(message)

class CloudAuthExpiredException(
    message: String = "Cloud AI session expired"
) : RuntimeException(message)

class CloudSubscriptionInactiveException(
    val status: String? = null,
    message: String = "Cloud subscription is not active"
) : RuntimeException(message)

class CloudQuotaExceededException(
    val requiredSec: Int = 0,
    val remainingSec: Int = 0,
    message: String = "Cloud quota exceeded"
) : RuntimeException(message)

class CloudAudioTooLongException(
    val durationSec: Int? = null,
    val maxAudioSec: Int? = null,
    message: String = "Audio recording exceeds the Cloud AI limit"
) : RuntimeException(message)

class CloudProcessingException(
    val code: String? = null,
    val refunded: Boolean = false,
    message: String = "Cloud AI processing failed"
) : RuntimeException(message)

@Singleton
class CloudApiClient internal constructor(
    private val okHttpClient: OkHttpClient,
    private val baseUrlProvider: () -> String,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    @Inject
    constructor() : this(
        okHttpClient = NetworkModule.okHttpClient,
        baseUrlProvider = { BuildConfig.CLOUD_API_BASE_URL }
    )

    val baseUrl: String
        get() = baseUrlProvider().trim().trimEnd('/')

    val isConfigured: Boolean
        get() = baseUrl.isNotBlank()

    suspend fun authenticateGooglePlay(
        purchaseToken: String,
        productId: String? = DEFAULT_SUBSCRIPTION_PRODUCT_ID,
        promoCode: String? = null
    ): CloudAuthSession = withContext(ioDispatcher) {
        val url = requireBaseUrl() + "/v1/auth/google-play"
        val payload = buildJsonObject {
            put("purchase_token", purchaseToken.trim())
            if (productId.isNullOrBlank()) put("product_id", JsonNull) else put("product_id", productId.trim())
            if (promoCode.isNullOrBlank()) put("promo_code", JsonNull) else put("promo_code", promoCode.trim())
        }.toString()

        val request = Request.Builder()
            .url(url)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        executeAndParse(request) { body ->
            val obj = parseObject(body)
            val token = obj.stringField("access_token")?.takeIf(String::isNotBlank)
                ?: throw CloudProcessingException(message = "Missing access_token in auth response")
            val expiresAtIso = obj.stringField("expires_at").orEmpty()
            val quotaObj = obj["quota"] as? JsonObject
                ?: throw CloudProcessingException(message = "Missing quota in auth response")
            CloudAuthSession(
                accessToken = token,
                expiresAtIso = expiresAtIso,
                expiresAtMs = parseIsoTimestampMs(expiresAtIso),
                quota = CloudQuotaSnapshot.fromJsonObject(quotaObj)
            )
        }
    }

    suspend fun getQuota(accessToken: String): CloudQuotaSnapshot = withContext(ioDispatcher) {
        val url = requireBaseUrl() + "/v1/account/quota"
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()

        executeAndParse(request) { body ->
            CloudQuotaSnapshot.fromJsonObject(parseObject(body))
        }
    }

    suspend fun processNote(
        accessToken: String,
        audioFile: File,
        idempotencyKey: String,
        languageHint: String? = null
    ): CloudProcessResult = withContext(ioDispatcher) {
        if (!audioFile.exists() || audioFile.length() == 0L) {
            throw IOException("Audio file is missing or empty: ${audioFile.absolutePath}")
        }
        val url = requireBaseUrl() + "/v1/notes/process"
        val mimeType = guessAudioMimeType(audioFile.name).toMediaType()
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                name = "audio",
                filename = audioFile.name,
                body = audioFile.asRequestBody(mimeType)
            )
            .apply {
                if (!languageHint.isNullOrBlank()) {
                    addFormDataPart("language_hint", languageHint.trim())
                }
            }
            .build()

        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .header("Idempotency-Key", idempotencyKey)
            .post(multipart)
            .build()

        executeAndParse(request) { body ->
            val obj = parseObject(body)
            val quotaObj = obj["quota"] as? JsonObject
                ?: throw CloudProcessingException(message = "Missing quota in process response")
            CloudProcessResult(
                rawText = obj.requiredText("raw_text"),
                title = obj.requiredText("title"),
                summary = obj.stringField("summary") ?: throw CloudProcessingException(),
                durationSec = obj.intField("duration_sec")?.takeIf { it > 0 } ?: throw CloudProcessingException(),
                quota = CloudQuotaSnapshot.fromJsonObject(quotaObj)
            )
        }
    }

    /** Reports a category only. Requests never include an audio file, note content or purchase token. */
    suspend fun reportResult(reason: String) = withContext(ioDispatcher) {
        val body = buildJsonObject { put("reason", reason) }.toString()
        val request = Request.Builder().url(requireBaseUrl() + "/v1/feedback")
            .post(body.toRequestBody(JSON_MEDIA_TYPE)).build()
        executeAndParse(request) { Unit }
    }

    private fun requireBaseUrl(): String {
        val resolved = baseUrl
        if (resolved.isBlank()) throw CloudNotConfiguredException()
        return resolved
    }

    // All callers use the IO dispatcher. Link coroutine cancellation to the socket as well.
    private suspend fun <T> executeAndParse(request: Request, parser: (String) -> T): T =
        suspendCancellableCoroutine { continuation ->
            val call = okHttpClient.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            continuation.resumeWith(runCatching {
                call.execute().use { response ->
                    val rawBody = response.body?.string().orEmpty()
                    if (!response.isSuccessful) throw mapHttpError(response.code, rawBody)
                    parser(rawBody)
                }
            })
        }

    private fun parseObject(raw: String): JsonObject = try {
        json.parseToJsonElement(raw).jsonObject
    } catch (e: Exception) {
        throw CloudProcessingException()
    }

    internal fun mapHttpError(httpCode: Int, rawBody: String): Throwable {
        val root = runCatching { json.parseToJsonElement(rawBody) as? JsonObject }.getOrNull()
        val detailElement = root?.get("detail")
        val detailObj = detailElement as? JsonObject
        val detailMessage = detailObj?.stringField("message")
            ?: (detailElement as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content?.trim()
            ?: root?.stringField("message")
        val code = detailObj?.stringField("code")?.uppercase()

        return when {
            httpCode == 401 || code == "AUTH_REQUIRED" || code == "INVALID_TOKEN" ->
                CloudAuthExpiredException(detailMessage ?: "Cloud AI session expired")

            httpCode == 402 || code == "QUOTA_EXCEEDED" ->
                CloudQuotaExceededException(
                    requiredSec = detailObj?.intField("required_sec") ?: 0,
                    remainingSec = detailObj?.intField("remaining_sec") ?: 0,
                    message = detailMessage ?: "Cloud quota exceeded"
                )

            httpCode == 403 || code == "SUBSCRIPTION_INACTIVE" ->
                CloudSubscriptionInactiveException(
                    status = detailObj?.stringField("status"),
                    message = detailMessage ?: "Cloud subscription is not active"
                )

            httpCode == 413 || code == "FILE_TOO_LARGE" || code == "AUDIO_TOO_LONG" ||
                (httpCode == 422 && detailMessage?.contains("long", ignoreCase = true) == true) ->
                CloudAudioTooLongException(
                    durationSec = detailObj?.intField("duration_sec"),
                    maxAudioSec = detailObj?.intField("max_audio_sec"),
                    message = detailMessage ?: "Audio recording exceeds the Cloud AI limit"
                )

            code == "AI_PROCESSING_FAILED" || code == "REQUEST_ALREADY_REFUNDED" ->
                CloudProcessingException(
                    refunded = true,
                    message = detailMessage ?: "Cloud AI processing failed; your minutes were refunded"
                )

            else ->
                CloudProcessingException(
                    code = code,
                    refunded = false,
                    message = detailMessage ?: "Cloud AI request failed (HTTP $httpCode)"
                )
        }
    }

    companion object {
        const val DEFAULT_SUBSCRIPTION_PRODUCT_ID = "cloud_ai_subscription"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val json = Json { isLenient = true; ignoreUnknownKeys = true }

        internal fun parseIsoTimestampMs(iso: String): Long {
            if (iso.isBlank()) return System.currentTimeMillis() + DEFAULT_TOKEN_TTL_MS
            return runCatching { Instant.parse(iso).toEpochMilli() }
                .recoverCatching { OffsetDateTime.parse(iso).toInstant().toEpochMilli() }
                .getOrElse { System.currentTimeMillis() + DEFAULT_TOKEN_TTL_MS }
        }

        internal fun guessAudioMimeType(filename: String): String = when (filename.substringAfterLast('.', "").lowercase()) {
            "m4a", "mp4" -> "audio/mp4"
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "aac" -> "audio/aac"
            "ogg" -> "audio/ogg"
            "webm" -> "audio/webm"
            "flac" -> "audio/flac"
            else -> "application/octet-stream"
        }

        private const val DEFAULT_TOKEN_TTL_MS = 60 * 60 * 1000L
    }
}

private fun JsonObject.stringField(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content?.trim()

private fun JsonObject.intField(key: String): Int? =
    (this[key] as? JsonPrimitive)?.intOrNull

private fun JsonObject.booleanField(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.booleanOrNull

private fun JsonObject.requiredText(key: String): String =
    stringField(key)?.takeIf(String::isNotBlank) ?: throw CloudProcessingException()

package com.example.voicenotes.network

import com.example.voicenotes.ai.CloudAiService
import com.example.voicenotes.data.UserPreferences
import com.example.voicenotes.data.UserPreferencesRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import java.io.File
import java.time.Instant
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CloudApiClientTest {
    @get:Rule val temp = TemporaryFolder()

    private val sampleQuotaJson = """
        {
          "entitlement_id": "ent-123",
          "payment_provider": "google_play",
          "tier": "standard",
          "billing_period": "monthly",
          "status": "active",
          "is_trial": true,
          "period_end": "2099-06-01T00:00:00Z",
          "quota_period_end": "2026-05-01T00:00:00Z",
          "monthly_limit_sec": 24000,
          "monthly_used_sec": 6000,
          "monthly_remaining_sec": 18000,
          "extra_balance_sec": 3600,
          "total_remaining_sec": 21600
        }
    """.trimIndent()

    @Test
    fun `authenticateGooglePlay sends expected payload and parses session and quota`() = runTest {
        var capturedRequest: Request? = null
        var capturedBody = ""
        val client = buildClient { request ->
            capturedRequest = request
            val buffer = Buffer()
            request.body?.writeTo(buffer)
            capturedBody = buffer.readUtf8()
            jsonResponse(
                request,
                200,
                """
                {
                  "access_token": "jwt-abc-123",
                  "token_type": "Bearer",
                  "expires_at": "2026-06-01T12:00:00Z",
                  "quota": $sampleQuotaJson
                }
                """.trimIndent()
            )
        }

        val session = client.authenticateGooglePlay(
            purchaseToken = "fake:standard-monthly:trial",
            productId = "cloud_ai_subscription",
            promoCode = "LAUNCH20"
        )

        assertEquals("http://127.0.0.1:8000/v1/auth/google-play", capturedRequest?.url?.toString())
        assertTrue(capturedBody.contains("\"purchase_token\":\"fake:standard-monthly:trial\""))
        assertTrue(capturedBody.contains("\"product_id\":\"cloud_ai_subscription\""))
        assertTrue(capturedBody.contains("\"promo_code\":\"LAUNCH20\""))
        assertEquals("jwt-abc-123", session.accessToken)
        assertEquals("2026-06-01T12:00:00Z", session.expiresAtIso)
        assertEquals(1_780_315_200_000L, session.expiresAtMs)
        assertEquals("standard", session.quota.tier)
        assertTrue(session.quota.isTrial)
        assertTrue(session.quota.isActive)
        assertEquals("2026-05-01T00:00:00Z", session.quota.quotaPeriodEndIso)
        assertEquals(3600, session.quota.extraBalanceSec)

        // JSON roundtrip for DataStore cache
        val roundtrip = CloudQuotaSnapshot.fromJsonString(session.quota.toJsonString())
        assertEquals(session.quota, roundtrip)
    }

    @Test
    fun `getQuota sends Bearer header and computes isActive across statuses`() = runTest {
        var authHeader: String? = null
        val client = buildClient { request ->
            authHeader = request.header("Authorization")
            jsonResponse(request, 200, sampleQuotaJson.replace("\"active\"", "\"in_grace_period\""))
        }

        val quota = client.getQuota("jwt-token-99")
        assertEquals("Bearer jwt-token-99", authHeader)
        assertEquals("in_grace_period", quota.status)
        assertTrue(quota.isActive)
        assertFalse(quota.copy(status = "expired").isActive)
        assertTrue(quota.copy(status = "canceled", periodEndIso = Instant.now().plusSeconds(3600).toString()).isActive)
        assertFalse(quota.copy(status = "canceled", periodEndIso = Instant.now().minusSeconds(1).toString()).isActive)
    }

    @Test
    fun `processNote sends Bearer Idempotency-Key and multipart audio with optional language_hint`() = runTest {
        var capturedAuth: String? = null
        var capturedIdemKey: String? = null
        var capturedMultipart = ""
        val audio = temp.newFile("note.m4a").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }

        val client = buildClient { request ->
            capturedAuth = request.header("Authorization")
            capturedIdemKey = request.header("Idempotency-Key")
            val buffer = Buffer()
            request.body?.writeTo(buffer)
            capturedMultipart = buffer.readUtf8()
            jsonResponse(
                request,
                200,
                """
                {
                  "raw_text": "Hello cloud world",
                  "title": "Cloud Greeting",
                  "summary": "A short greeting processed in the cloud.",
                  "duration_sec": 12,
                  "stt_provider": "groq_turbo",
                  "stt_model": "whisper-large-v3-turbo",
                  "llm_provider": "gemini",
                  "llm_model": "gemini-2.5-flash",
                  "stt_latency_ms": 210,
                  "llm_latency_ms": 340,
                  "quota": $sampleQuotaJson
                }
                """.trimIndent()
            )
        }

        val result = client.processNote(
            accessToken = "jwt-xyz",
            audioFile = audio,
            idempotencyKey = "idem-42",
            languageHint = "ru"
        )

        assertEquals("Bearer jwt-xyz", capturedAuth)
        assertEquals("idem-42", capturedIdemKey)
        assertTrue(capturedMultipart.contains("name=\"audio\""))
        assertTrue(capturedMultipart.contains("filename=\"note.m4a\""))
        assertTrue(capturedMultipart.contains("name=\"language_hint\""))
        assertTrue(capturedMultipart.contains("ru"))
        assertEquals("Hello cloud world", result.rawText)
        assertEquals("Cloud Greeting", result.title)
        assertEquals("A short greeting processed in the cloud.", result.summary)
        assertEquals(12, result.durationSec)
        assertEquals("ent-123", result.quota.entitlementId)
    }

    @Test
    fun `error responses map 401 402 403 413 422 and 502 to typed exceptions`() = runTest {
        val client = buildClient { request -> jsonResponse(request, 200, "{}") }

        val e401 = client.mapHttpError(401, """{"detail":{"code":"INVALID_TOKEN","message":"Expired"}}""")
        assertTrue(e401 is CloudAuthExpiredException)

        val e402 = client.mapHttpError(
            402,
            """{"detail":{"code":"QUOTA_EXCEEDED","required_sec":120,"remaining_sec":30,"message":"Not enough quota"}}"""
        )
        assertTrue(e402 is CloudQuotaExceededException)
        assertEquals(120, (e402 as CloudQuotaExceededException).requiredSec)
        assertEquals(30, e402.remainingSec)

        val e403 = client.mapHttpError(
            403,
            """{"detail":{"code":"SUBSCRIPTION_INACTIVE","status":"expired","message":"Subscription expired"}}"""
        )
        assertTrue(e403 is CloudSubscriptionInactiveException)
        assertEquals("expired", (e403 as CloudSubscriptionInactiveException).status)

        val e413 = client.mapHttpError(
            413,
            """{"detail":{"code":"FILE_TOO_LARGE","message":"Too large"}}"""
        )
        assertTrue(e413 is CloudAudioTooLongException)

        val e422 = client.mapHttpError(
            422,
            """{"detail":{"code":"AUDIO_TOO_LONG","duration_sec":5400,"max_audio_sec":3600,"message":"Audio too long"}}"""
        )
        assertTrue(e422 is CloudAudioTooLongException)
        assertEquals(5400, (e422 as CloudAudioTooLongException).durationSec)
        assertEquals(3600, e422.maxAudioSec)

        val e502 = client.mapHttpError(
            502,
            """{"detail":{"code":"AI_PROCESSING_FAILED","message":"Provider failed; refunded"}}"""
        )
        assertTrue(e502 is CloudProcessingException)
        assertTrue((e502 as CloudProcessingException).refunded)
        val genericGatewayError = client.mapHttpError(502, "Bad Gateway")
        val refundedRetry = client.mapHttpError(409, """{"detail":{"code":"REQUEST_ALREADY_REFUNDED"}}""")
        assertFalse((genericGatewayError as CloudProcessingException).refunded)
        assertTrue((refundedRetry as CloudProcessingException).refunded)
    }

    @Test
    fun `cloudAiService refreshes expired JWT on 401 and persists updated quota`() = runTest {
        val quota = CloudQuotaSnapshot(
            entitlementId = "ent-1",
            paymentProvider = "google_play",
            tier = "pro",
            billingPeriod = "yearly",
            status = "active",
            isTrial = false,
            periodEndIso = "2027-01-01T00:00:00Z",
            monthlyLimitSec = 90_000,
            monthlyUsedSec = 1_200,
            monthlyRemainingSec = 88_800,
            extraBalanceSec = 0,
            totalRemainingSec = 88_800
        )
        val api = mockk<CloudApiClient>()
        val prefs = mockk<UserPreferencesRepository>(relaxed = true)
        var currentPrefs = UserPreferences(
            cloudPurchaseToken = "fake:pro-yearly:active",
            cloudAccessToken = "stale-jwt",
            cloudTokenExpiresAtMs = 10_000_000L,
            cloudQuota = quota
        )
        coEvery { api.isConfigured } returns true
        coEvery { prefs.getPreferences() } answers { currentPrefs }
        coEvery { api.getQuota("stale-jwt") } throws CloudAuthExpiredException()
        coEvery {
            api.authenticateGooglePlay("fake:pro-yearly:active", any(), any())
        } returns CloudAuthSession("fresh-jwt", "2027-01-01T00:00:00Z", 20_000_000L, quota)
        coEvery {
            prefs.saveCloudSession("fake:pro-yearly:active", "fresh-jwt", 20_000_000L, quota, currentPrefs)
        } coAnswers {
            currentPrefs = currentPrefs.copy(cloudAccessToken = "fresh-jwt", cloudTokenExpiresAtMs = 20_000_000L, cloudQuota = quota)
        }
        val refreshedQuota = quota.copy(monthlyUsedSec = 1_800, monthlyRemainingSec = 88_200, totalRemainingSec = 88_200)
        coEvery { api.getQuota("fresh-jwt") } returns refreshedQuota

        val service = CloudAiService(apiClient = api, userPreferences = prefs, clockMs = { 5_000_000L })
        val result = service.refreshQuota()

        assertNotNull(result)
        assertEquals(1_800, result.monthlyUsedSec)
        coVerify(exactly = 1) { api.authenticateGooglePlay("fake:pro-yearly:active", any(), any()) }
        coVerify(exactly = 1) { prefs.updateCloudQuota(refreshedQuota) }
    }

    @Test
    fun `process response validates text title summary and quota`() = runTest {
        val audio = temp.newFile("validate.m4a").apply { writeBytes(byteArrayOf(1)) }
        val valid = """{"raw_text":"Speech","title":"Title","summary":"","duration_sec":1,"quota":$sampleQuotaJson}"""
        var response = valid
        val client = buildClient { request -> jsonResponse(request, 200, response) }
        assertEquals("", client.processNote("token", audio, "op").summary)
        val invalid = listOf(
            valid.replace("\"raw_text\":\"Speech\"", "\"raw_text\":\"  \""),
            valid.replace("\"title\":\"Title\"", "\"title\":\"\""),
            valid.replace("\"summary\":\"\",", ""),
            valid.replace("\"summary\":\"\"", "\"summary\":null"),
            valid.replace("\"entitlement_id\": \"ent-123\",", ""),
            valid.replace("\"period_end\": \"2099-06-01T00:00:00Z\",", ""),
            valid.replace("\"status\": \"active\",", "")
        )
        for (body in invalid) {
            response = body
            assertTrue("invalid response accepted: $body", runCatching {
                client.processNote("token", audio, "op")
            }.isFailure)
        }
    }

    @Test
    fun `expired active quota is not active and cached malformed quota is rejected`() {
        val valid = CloudQuotaSnapshot.fromJsonString(sampleQuotaJson)!!
        assertTrue(valid.isActive)
        assertFalse(valid.copy(periodEndIso = Instant.now().minusSeconds(1).toString()).isActive)
        assertFalse(valid.copy(periodEndIso = "invalid").isActive)
        for (field in listOf("entitlement_id", "status", "period_end")) {
            val malformed = kotlinx.serialization.json.Json.parseToJsonElement(sampleQuotaJson)
                .let { it as kotlinx.serialization.json.JsonObject }
                .filterKeys { it != field }
            val text = kotlinx.serialization.json.JsonObject(malformed).toString()
            assertEquals(null, CloudQuotaSnapshot.fromJsonString(text))
        }
    }

    @Test
    fun `expired request result maps to its error code and feedback sends only reason`() = runTest {
        var captured: Request? = null
        var body = ""
        val client = buildClient { request ->
            captured = request
            val buffer = Buffer()
            request.body?.writeTo(buffer)
            body = buffer.readUtf8()
            jsonResponse(request, 200, "{}")
        }
        val error = client.mapHttpError(409, """{"detail":{"code":"REQUEST_RESULT_EXPIRED"}}""")
        assertTrue(error is CloudProcessingException)
        assertEquals("REQUEST_RESULT_EXPIRED", (error as CloudProcessingException).code)
        assertFalse(error.refunded)
        client.reportResult("unsafe")
        assertEquals("POST", captured?.method)
        assertEquals("/v1/feedback", captured?.url?.encodedPath)
        assertEquals("""{"reason":"unsafe"}""", body)
        assertEquals(null, captured?.header("Authorization"))
    }

    private fun TestScope.buildClient(handler: (Request) -> Response): CloudApiClient {
        val okHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain -> handler(chain.request()) })
            .build()
        return CloudApiClient(
            okHttpClient = okHttp,
            baseUrlProvider = { "http://127.0.0.1:8000" },
            ioDispatcher = StandardTestDispatcher(testScheduler)
        )
    }

    private fun jsonResponse(request: Request, code: Int, body: String): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("HTTP $code")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()
}

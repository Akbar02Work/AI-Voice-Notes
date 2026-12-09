package com.example.voicenotes.util

import android.content.Context
import com.example.voicenotes.R
import com.example.voicenotes.ai.LocalInferenceException
import com.example.voicenotes.ai.LocalModelUnavailableException
import com.example.voicenotes.network.CloudAudioTooLongException
import com.example.voicenotes.network.CloudAuthExpiredException
import com.example.voicenotes.network.CloudProcessingException
import com.example.voicenotes.network.CloudQuotaExceededException
import com.example.voicenotes.network.CloudSubscriptionInactiveException
import io.mockk.every
import io.mockk.mockk
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ErrorHandlerTest {

    @Test
    fun `fromException classifies IOException messages and local exceptions`() {
        assertEquals(AppError.AudioFileMissing, ErrorHandler.fromException(IOException("Audio file not found: /tmp/a.m4a")))
        assertEquals(AppError.Timeout, ErrorHandler.fromException(IOException("Read TiMeOuT occurred")))
        assertEquals(AppError.NoInternet, ErrorHandler.fromException(IOException("Network unreachable")))
        assertEquals(AppError.LocalModeNotReady, ErrorHandler.fromException(LocalModelUnavailableException("Model not downloaded")))
        assertEquals(AppError.LocalInferenceFailed("Decoder failed"), ErrorHandler.fromException(LocalInferenceException("Decoder failed")))
    }

    @Test
    fun `fromException unwraps nested causes and terminates safely on cyclic cause chains`() {
        val wrappedModel = RuntimeException("wrapper", LocalModelUnavailableException("missing"))
        assertEquals(AppError.LocalModeNotReady, ErrorHandler.fromException(wrappedModel))

        val wrappedTimeout = RuntimeException("wrapper", SocketTimeoutException("timed out"))
        assertEquals(AppError.Timeout, ErrorHandler.fromException(wrappedTimeout))

        val wrappedDns = RuntimeException("wrapper", UnknownHostException("dns"))
        assertEquals(AppError.NoInternet, ErrorHandler.fromException(wrappedDns))

        val cyclic = object : Throwable("cycle") {
            override val cause: Throwable get() = this
        }
        assertTrue(ErrorHandler.fromException(cyclic) is AppError.Unknown)
    }

    @Test
    fun `fromException maps cloud exceptions and getLocalizedMessage never returns blank`() {
        val quotaErr = ErrorHandler.fromException(CloudQuotaExceededException(requiredSec = 90, remainingSec = 20))
        assertEquals(AppError.CloudQuotaExceeded(90, 20), quotaErr)
        assertEquals(AppError.CloudSubscriptionInactive, ErrorHandler.fromException(CloudSubscriptionInactiveException(status = "expired")))
        assertEquals(AppError.CloudSubscriptionInactive, ErrorHandler.fromException(CloudAuthExpiredException()))

        val tooLongErr = ErrorHandler.fromException(CloudAudioTooLongException(durationSec = 4000, maxAudioSec = 3600))
        assertEquals(AppError.CloudAudioTooLong(4000, 3600), tooLongErr)

        val refundedErr = ErrorHandler.fromException(CloudProcessingException(refunded = true, message = "Provider error"))
        assertEquals(AppError.CloudProcessingFailed(refunded = true, message = "Provider error"), refundedErr)

        val wrappedCloud = RuntimeException("outer", CloudQuotaExceededException(60, 10))
        assertEquals(AppError.CloudQuotaExceeded(60, 10), ErrorHandler.fromException(wrappedCloud))

        val ctx = mockk<Context>()
        every { ctx.getString(any()) } answers { "str_${firstArg<Int>()}" }
        every { ctx.getString(any(), *anyVararg()) } answers { "fmt_${firstArg<Int>()}" }
        every { ctx.getString(R.string.error_cloud_processing_refunded) } returns "Minutes refunded"
        every { ctx.getString(R.string.error_cloud_audio_too_long_limit, 60) } returns "Max 60 min"

        assertEquals("Minutes refunded", ErrorHandler.getLocalizedMessage(ctx, refundedErr))
        assertEquals("Max 60 min", ErrorHandler.getLocalizedMessage(ctx, tooLongErr))

        // Blank/null detail messages must fall back to non-blank localized resources
        val blankErrors = listOf(null, "", "   ", "\n\t").flatMap {
            listOf(AppError.LocalInferenceFailed(it), AppError.Unknown(it), AppError.CloudProcessingFailed(false, it))
        }
        for (err in blankErrors) {
            assertTrue("Blank localized message for $err", ErrorHandler.getLocalizedMessage(ctx, err).isNotBlank())
        }
    }
}

package com.example.voicenotes.util

import android.content.Context
import com.example.voicenotes.R
import com.example.voicenotes.ai.LocalInferenceException
import com.example.voicenotes.ai.LocalModelUnavailableException
import com.example.voicenotes.network.CloudAudioTooLongException
import com.example.voicenotes.network.CloudAuthExpiredException
import com.example.voicenotes.network.CloudNotConfiguredException
import com.example.voicenotes.network.CloudProcessingException
import com.example.voicenotes.network.CloudQuotaExceededException
import com.example.voicenotes.network.CloudSubscriptionInactiveException
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Collections
import java.util.IdentityHashMap

sealed class AppError {
    data object NoInternet : AppError()
    data object Timeout : AppError()
    data object ModelDeletionFailed : AppError()
    data object LocalModeNotReady : AppError()
    data class LocalInferenceFailed(val message: String?) : AppError()
    data class CloudQuotaExceeded(val requiredSec: Int = 0, val remainingSec: Int = 0) : AppError()
    data object CloudSubscriptionInactive : AppError()
    data class CloudAudioTooLong(val durationSec: Int? = null, val maxAudioSec: Int? = null) : AppError()
    data class CloudProcessingFailed(val refunded: Boolean = false, val message: String? = null) : AppError()
    data object RecordingStart : AppError()
    data object RecordingStop : AppError()
    data class DeleteFailed(val cause: String?) : AppError()
    data class UpdateFailed(val cause: String?) : AppError()
    data object AudioFileMissing : AppError()
    data class Unknown(val message: String?) : AppError()
}

object ErrorHandler {
    fun fromException(e: Throwable): AppError = when (e) {
        is com.example.voicenotes.ai.LocalModelDeletionException -> AppError.ModelDeletionFailed
        is LocalModelUnavailableException -> AppError.LocalModeNotReady
        is LocalInferenceException -> AppError.LocalInferenceFailed(e.message)
        is CloudQuotaExceededException -> AppError.CloudQuotaExceeded(e.requiredSec, e.remainingSec)
        is CloudSubscriptionInactiveException -> AppError.CloudSubscriptionInactive
        is CloudAuthExpiredException -> AppError.CloudSubscriptionInactive
        is CloudAudioTooLongException -> AppError.CloudAudioTooLong(e.durationSec, e.maxAudioSec)
        is CloudNotConfiguredException -> AppError.CloudProcessingFailed(refunded = false, message = e.message)
        is CloudProcessingException -> AppError.CloudProcessingFailed(refunded = e.refunded, message = e.message)
        is UnknownHostException -> AppError.NoInternet
        is SocketTimeoutException -> AppError.Timeout
        is IOException -> e.message.orEmpty().let {
            when {
                it.contains("Audio file", ignoreCase = true) -> AppError.AudioFileMissing
                it.contains("timeout", ignoreCase = true) -> AppError.Timeout
                else -> AppError.NoInternet
            }
        }
        else -> findWrappedCause(e)?.let(::fromException) ?: AppError.Unknown(e.message)
    }

    private fun findWrappedCause(e: Throwable): Throwable? {
        val seen = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>()).apply { add(e) }
        var cur = e.cause
        while (cur != null && seen.add(cur)) {
            if (cur is IOException ||
                cur is LocalModelUnavailableException ||
                cur is LocalInferenceException ||
                cur is CloudQuotaExceededException ||
                cur is CloudSubscriptionInactiveException ||
                cur is CloudAuthExpiredException ||
                cur is CloudAudioTooLongException ||
                cur is CloudNotConfiguredException ||
                cur is CloudProcessingException
            ) {
                return cur
            }
            cur = cur.cause
        }
        return null
    }

    fun getLocalizedMessage(context: Context, error: AppError): String = when (error) {
        is AppError.NoInternet -> context.getString(R.string.error_no_internet)
        is AppError.Timeout -> context.getString(R.string.error_timeout)
        is AppError.ModelDeletionFailed -> context.getString(R.string.error_model_delete)
        is AppError.LocalModeNotReady -> context.getString(R.string.error_local_mode_not_ready)
        is AppError.LocalInferenceFailed -> context.getString(R.string.note_status_failed)
        is AppError.CloudQuotaExceeded -> context.getString(R.string.error_cloud_quota_exceeded)
        is AppError.CloudSubscriptionInactive -> context.getString(R.string.error_cloud_subscription_inactive)
        is AppError.CloudAudioTooLong -> {
            val maxSec = error.maxAudioSec
            if (maxSec != null && maxSec > 0) {
                context.getString(R.string.error_cloud_audio_too_long_limit, (maxSec + 59) / 60)
            } else {
                context.getString(R.string.error_cloud_audio_too_long)
            }
        }
        is AppError.CloudProcessingFailed -> when {
            error.refunded -> context.getString(R.string.error_cloud_processing_refunded)
            else -> context.getString(R.string.error_cloud_processing_failed)
        }
        is AppError.RecordingStart -> context.getString(R.string.error_recording_start)
        is AppError.RecordingStop -> context.getString(R.string.error_recording_stop)
        is AppError.DeleteFailed -> context.getString(R.string.error_delete_failed)
        is AppError.UpdateFailed -> context.getString(R.string.error_update_failed)
        is AppError.AudioFileMissing -> context.getString(R.string.error_audio_file_missing)
        is AppError.Unknown -> context.getString(R.string.error_unknown)
    }
}

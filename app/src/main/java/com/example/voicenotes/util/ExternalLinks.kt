package com.example.voicenotes.util

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri

internal const val SUPPORT_EMAIL = "Akbar02work@gmail.com"

fun openExternalUrl(context: Context, url: String): Boolean = try {
    val uri = url.toUri()
    val action = if (uri.scheme == "mailto") Intent.ACTION_SENDTO else Intent.ACTION_VIEW
    context.startActivity(Intent(action, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (_: ActivityNotFoundException) {
    false
}

package com.example.voicenotes.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.core.content.edit
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.voicenotes.BuildConfig
import com.example.voicenotes.R
import com.example.voicenotes.SettingsViewModel
import com.example.voicenotes.ai.InferenceMode
import com.example.voicenotes.network.CloudApiClient
import com.example.voicenotes.util.SUPPORT_EMAIL
import com.example.voicenotes.util.openExternalUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun rememberDownloadAction(onDownload: (String) -> Unit): (String) -> Unit {
    val context = LocalContext.current
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        // Notification permission is optional. Denying it must not block a download.
        pending?.let(onDownload)
        pending = null
    }
    return { id ->
        val prefs = context.getSharedPreferences("download_permissions", Context.MODE_PRIVATE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !prefs.getBoolean("asked", false)
        ) {
            pending = id
            prefs.edit { putBoolean("asked", true) }
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else onDownload(id)
    }
}

@Composable
internal fun CloudConsentDialog(onDismiss: () -> Unit, onEnable: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.cloud_consent_title)) },
        text = { Text(stringResource(R.string.cloud_consent_body), Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = onEnable) { Text(stringResource(R.string.cloud_consent_enable)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cloud_consent_keep_local)) } }
    )
}

@Composable
internal fun ReprocessDialog(onDismiss: () -> Unit, onConfirm: (forceLocal: Boolean) -> Unit) {
    val vm: SettingsViewModel = hiltViewModel()
    val prefs by vm.userPreferences.collectAsStateWithLifecycle()
    val current = prefs ?: return
    if (current.effectiveInferenceMode == InferenceMode.LOCAL) {
        LaunchedEffect(Unit) { onConfirm(true) }
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.retry_cloud_title)) },
        text = { Text(stringResource(R.string.retry_cloud_body), Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = {
            TextButton(onClick = { onConfirm(false) }) { Text(stringResource(R.string.retry_cloud_send)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        }
    )
}

@Composable
internal fun ReportResultDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val byEmail = BuildConfig.CLOUD_API_BASE_URL.isBlank()
    val reasons = listOf("inaccurate" to R.string.report_inaccurate, "offensive" to R.string.report_offensive, "other" to R.string.report_other)
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    var sent by rememberSaveable { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.details_report_result)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (sent) {
                    Text(stringResource(R.string.report_thanks))
                } else {
                    Text(stringResource(if (byEmail) R.string.report_by_email else R.string.report_privacy))
                    for ((key, label) in reasons) {
                        Row(
                            Modifier.fillMaxWidth().selectable(selected == key, enabled = !sending,
                                role = Role.RadioButton, onClick = { selected = key }),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected == key, onClick = null, modifier = Modifier.minimumInteractiveComponentSize())
                            Text(stringResource(label))
                        }
                    }
                    if (failed) Text(
                        if (byEmail) stringResource(R.string.details_no_email_app, SUPPORT_EMAIL)
                        else stringResource(R.string.report_error), color = MaterialTheme.colorScheme.error
                    )
                    if (sending) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            if (sent) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
            } else {
                TextButton(enabled = selected != null && !sending, onClick = {
                    val reason = selected ?: return@TextButton
                    failed = false
                    if (byEmail) {
                        val subject = Uri.encode("AI Voice Notes — $reason")
                        if (openExternalUrl(context, "mailto:$SUPPORT_EMAIL?subject=$subject")) onDismiss()
                        else failed = true
                    } else {
                        sending = true
                        scope.launch {
                            try {
                                CloudApiClient().reportResult(reason)
                                sent = true
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                failed = true
                            } finally {
                                sending = false
                            }
                        }
                    }
                }) { Text(stringResource(if (byEmail) R.string.report_email_action else R.string.report_send)) }
            }
        },
        dismissButton = {
            if (!sent) TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        }
    )
}

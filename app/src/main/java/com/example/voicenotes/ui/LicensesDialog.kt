package com.example.voicenotes.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import android.widget.Toast
import com.example.voicenotes.util.openExternalUrl
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.voicenotes.R
import com.example.voicenotes.ai.LocalModelCatalog

private data class LibraryNotice(val name: String, val license: String, val url: String)

// Native engines and app libraries shipped in the APK.
private val libraryNotices = listOf(
    LibraryNotice("sherpa-onnx (k2-fsa)", "Apache-2.0", "https://github.com/k2-fsa/sherpa-onnx"),
    LibraryNotice("ONNX Runtime", "MIT", "https://github.com/microsoft/onnxruntime"),
    LibraryNotice("llama.cpp / ggml", "MIT", "https://github.com/ggml-org/llama.cpp"),
    LibraryNotice("Android Jetpack (Compose, Room, WorkManager, DataStore)", "Apache-2.0", "https://developer.android.com/jetpack"),
    LibraryNotice("Kotlin & kotlinx.coroutines", "Apache-2.0", "https://github.com/Kotlin/kotlinx.coroutines"),
    LibraryNotice("Dagger Hilt", "Apache-2.0", "https://github.com/google/dagger"),
    LibraryNotice("OkHttp", "Apache-2.0", "https://github.com/square/okhttp")
)

/** Models come from the catalog, so a new model brings its license notice along automatically. */
@Composable
internal fun LicensesDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    fun openNotice(url: String) {
        if (!openExternalUrl(context, url)) {
            Toast.makeText(context, R.string.license_link_error, Toast.LENGTH_LONG).show()
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_licenses_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                LicenseHeading(stringResource(R.string.licenses_models_heading))
                LocalModelCatalog.artifacts.forEach { artifact ->
                    LicenseRow(
                        name = stringResource(artifact.nameRes),
                        license = artifact.license,
                        onClick = { openNotice(artifact.sourcePageUrl) }
                    )
                }
                LicenseHeading(stringResource(R.string.licenses_libraries_heading))
                libraryNotices.forEach { notice ->
                    LicenseRow(
                        name = notice.name,
                        license = notice.license,
                        onClick = { openNotice(notice.url) }
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
        },
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
    )
}

@Composable
private fun LicenseHeading(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp).semantics { heading() }
    )
}

@Composable
private fun LicenseRow(name: String, license: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 6.dp)
    ) {
        Text(name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        Text(license, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

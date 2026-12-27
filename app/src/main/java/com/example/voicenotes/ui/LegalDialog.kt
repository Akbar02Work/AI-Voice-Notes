package com.example.voicenotes.ui

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.voicenotes.R
import com.example.voicenotes.util.SUPPORT_EMAIL
import com.example.voicenotes.util.openExternalUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A local, scrollable version of the same four legal documents linked in the store. */
@Composable
internal fun rememberLegalDocumentOpener(): (String) -> Unit {
    val context = LocalContext.current
    var document by rememberSaveable { mutableStateOf<String?>(null) }
    document?.let { name ->
        val content by produceState<String?>(null, name) {
            value = withContext(Dispatchers.IO) {
                try {
                    context.assets.open("legal/$name.txt").bufferedReader().use { it.readText() }
                } catch (_: java.io.IOException) {
                    context.getString(R.string.error_unknown)
                }
            }
        }
        Dialog(onDismissRequest = { document = null }) {
            Surface(shape = MaterialTheme.shapes.extraLarge) {
                Column(Modifier.fillMaxWidth().padding(20.dp)) {
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                        SelectionContainer {
                            Text(content.orEmpty(), style = MaterialTheme.typography.bodyMedium)
                        }
                        TextButton(onClick = {
                            if (!openExternalUrl(context, "mailto:$SUPPORT_EMAIL")) {
                                val message = context.getString(R.string.details_no_email_app, SUPPORT_EMAIL)
                                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                            }
                        }) { Text(stringResource(R.string.details_contact_support)) }
                    }
                    HorizontalDivider()
                    TextButton(onClick = { document = null }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.common_close))
                    }
                }
            }
        }
    }
    return { url ->
        val name = url.substringAfterLast('/').removeSuffix(".html")
        if (name in setOf("privacy", "privacy-ru", "terms", "terms-ru")) document = name
        else openExternalUrl(context, url)
    }
}

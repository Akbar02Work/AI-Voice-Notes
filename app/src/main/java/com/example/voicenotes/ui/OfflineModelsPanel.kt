package com.example.voicenotes.ui

import android.os.SystemClock
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.voicenotes.R
import com.example.voicenotes.ai.*
import com.example.voicenotes.ui.theme.AIVoiceNotesMotion
import com.example.voicenotes.ui.theme.AIVoiceNotesPillShape
import com.example.voicenotes.ui.theme.spacing
import java.util.Locale

@Composable
fun OfflineModelsPanel(
    states: List<LocalModelState>,
    activeModelId: String?,
    onDownload: (String) -> Unit,
    onPause: (String) -> Unit,
    onCancel: (String) -> Unit,
    onDelete: (String) -> Unit,
    onActivate: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    OfflineProfilesSelector(
        states = states,
        selectedProfileId = activeModelId,
        onSelect = onActivate,
        onDownload = onDownload,
        onPause = onPause,
        onCancel = onCancel,
        onDelete = onDelete,
        modifier = modifier
    )
}

@Composable
internal fun OfflineProfilesSelector(
    states: List<LocalModelState>,
    selectedProfileId: String?,
    onSelect: (String) -> Unit,
    onDownload: (String) -> Unit,
    onPause: (String) -> Unit,
    onCancel: (String) -> Unit,
    onDelete: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val spacing = MaterialTheme.spacing
    val resolvedSelectedId = remember(selectedProfileId) {
        LocalModelCatalog.resolveProfileId(selectedProfileId)
    }
    val defaultLanguage = remember(resolvedSelectedId) {
        val selectedLang = LocalModelCatalog.findProfile(resolvedSelectedId)?.language
        if (selectedLang != null) {
            selectedLang
        } else {
            val appLocale = AppCompatDelegate.getApplicationLocales()[0]?.language
                ?: Locale.getDefault().language
            LocalModelCatalog.defaultLanguageForLocale(appLocale)
        }
    }
    var selectedLanguageName by rememberSaveable { mutableStateOf(defaultLanguage.name) }
    val selectedLanguage = remember(selectedLanguageName, defaultLanguage) {
        runCatching { OfflineLanguage.valueOf(selectedLanguageName) }.getOrDefault(defaultLanguage)
    }

    val visibleStates = remember(states, selectedLanguage) {
        states.filter { it.profile.language == selectedLanguage }
    }
    val recommendedCompatible = remember(visibleStates) {
        visibleStates.any { it.profile.tier == OfflineTier.RECOMMENDED && it.isCompatible }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(spacing.medium)
    ) {
        OfflineLanguagePillBar(
            selectedLanguage = selectedLanguage,
            onSelectLanguage = { selectedLanguageName = it.name }
        )

        if (visibleStates.isNotEmpty() && visibleStates.none { it.isCompatible }) {
            Text(stringResource(R.string.local_model_none_compatible), style = MaterialTheme.typography.bodyMedium)
        }

        visibleStates.forEach { state ->
            val id = state.id
            val isSelected = id == resolvedSelectedId && state.isInstalled
            OfflineProfileCard(
                state = state,
                isSelected = isSelected,
                recommendedCompatible = recommendedCompatible,
                onSelect = { onSelect(id) },
                onDownload = { onDownload(id) },
                onPause = { onPause(id) },
                onCancel = { onCancel(id) },
                onDelete = { onDelete(id) }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OfflineProfileCard(
    state: LocalModelState,
    isSelected: Boolean,
    recommendedCompatible: Boolean,
    onSelect: () -> Unit,
    onDownload: () -> Unit,
    onPause: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val spacing = MaterialTheme.spacing
    val profile = state.profile

    val containerColor by animateColorAsState(
        targetValue = if (isSelected) cs.secondaryContainer else cs.surfaceContainer,
        animationSpec = AIVoiceNotesMotion.fadeTween(),
        label = "profile_card_bg"
    )
    val contentColor by animateColorAsState(
        targetValue = if (isSelected) cs.onSecondaryContainer else cs.onSurface,
        animationSpec = AIVoiceNotesMotion.fadeTween(),
        label = "profile_card_fg"
    )
    val supportingColor = if (isSelected) cs.onSecondaryContainer.copy(alpha = 0.80f) else cs.onSurfaceVariant
    val chipBg = if (isSelected) cs.onSecondaryContainer.copy(alpha = 0.12f) else cs.surfaceContainerHighest

    val highlightPrimary = when (profile.tier) {
        OfflineTier.RECOMMENDED -> state.isCompatible
        OfflineTier.FAST -> !recommendedCompatible && state.isCompatible
    }

    val sizeLabel = formatByteSize(
        if (state.isInstalled) profile.asrArtifact.installedSizeBytes +
            (if (state.hasSummaryModel) profile.llmArtifact.installedSizeBytes else 0L)
        else state.remainingDownloadBytes
    )
    val downloadedLabel = formatByteSize(state.downloadedBytes)
    val totalLabel = formatByteSize(state.downloadTotalBytes)
    val etaSeconds = rememberDownloadEtaSeconds(
        isDownloading = state.status == LocalModelInstallStatus.DOWNLOADING,
        downloadedBytes = state.downloadedBytes,
        totalBytes = state.downloadTotalBytes
    )
    val etaLabel = when {
        etaSeconds == null -> null
        etaSeconds < 60L -> stringResource(R.string.download_eta_under_minute)
        else -> {
            val minutes = ((etaSeconds + 59L) / 60L).toInt()
            pluralStringResource(R.plurals.download_eta_minutes, minutes, minutes)
        }
    }

    val statusText = when (state.status) {
        LocalModelInstallStatus.NOT_INSTALLED -> null
        LocalModelInstallStatus.QUEUED -> stringResource(R.string.local_model_queued)
        LocalModelInstallStatus.DOWNLOADING -> listOfNotNull(
            stringResource(R.string.local_model_downloading, downloadedLabel, totalLabel),
            etaLabel
        ).joinToString(" · ")
        LocalModelInstallStatus.VERIFYING -> stringResource(R.string.local_model_verifying)
        LocalModelInstallStatus.PAUSED -> stringResource(R.string.local_model_paused, downloadedLabel, totalLabel)
        LocalModelInstallStatus.INSTALLED -> stringResource(
            if (isSelected) R.string.setup_model_selected_status else R.string.setup_model_ready_status
        )
        LocalModelInstallStatus.FAILED -> stringResource(
            if (state.error == "STORAGE") R.string.local_model_storage else R.string.local_model_failed
        )
    }

    Surface(
        onClick = { if (state.isInstalled) onSelect() },
        enabled = state.isInstalled,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = containerColor,
        contentColor = contentColor,
        tonalElevation = if (isSelected) 1.dp else 0.dp,
        border = if (isSelected) BorderStroke(1.5.dp, cs.primary.copy(alpha = 0.7f)) else null
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(spacing.medium)
        ) {
            // Header: tier title + language badge + selection check
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = stringResource(profile.nameRes),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (highlightPrimary) {
                        Surface(
                            shape = CircleShape,
                            color = cs.primaryContainer,
                            contentColor = cs.onPrimaryContainer
                        ) {
                            Text(
                                text = stringResource(R.string.offline_best_for_device),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                if (state.isInstalled) {
                    Icon(
                        imageVector = if (isSelected) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                        contentDescription = stringResource(
                            if (isSelected) R.string.cd_selection_checkbox_selected else R.string.cd_selection_checkbox_unselected
                        ),
                        tint = if (isSelected) cs.primary else supportingColor,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            // Concise human-friendly description (Speech recognition + AI summary)
            Text(
                text = stringResource(if (profile.tier == OfflineTier.FAST && !state.hasSummaryModel) R.string.offline_fast_asr_desc else profile.descriptionRes),
                style = MaterialTheme.typography.bodyMedium,
                color = contentColor.copy(alpha = 0.88f)
            )

            // Compact metadata chips
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ProfileMetaChip(
                    icon = if (state.isInstalled) Icons.Outlined.Storage else Icons.Outlined.FileDownload,
                    text = sizeLabel,
                    containerColor = chipBg,
                    contentColor = supportingColor
                )
                ProfileMetaChip(
                    icon = Icons.Outlined.Memory,
                    text = stringResource(R.string.setup_model_ram_chip, profile.minRamMb / 1024),
                    containerColor = chipBg,
                    contentColor = supportingColor
                )
                if (state.isSharedLlmAlreadyInstalled) {
                    ProfileMetaChip(
                        icon = Icons.Outlined.AutoAwesome,
                        text = stringResource(R.string.offline_shared_llm_ready),
                        containerColor = cs.primaryContainer.copy(alpha = 0.7f),
                        contentColor = cs.onPrimaryContainer
                    )
                }
            }

            // Compatibility warning
            if (!state.isCompatible) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Outlined.ErrorOutline, null, Modifier.size(16.dp), tint = cs.error)
                    Text(
                        text = stringResource(R.string.local_model_incompatible, profile.minRamMb / 1024),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.error
                    )
                }
            }

            // Progress / status indicator
            if (statusText != null) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelMedium,
                        color = when (state.status) {
                            LocalModelInstallStatus.FAILED -> cs.error
                            else -> if (isSelected) cs.onSecondaryContainer else cs.primary
                        }
                    )
                    when (state.status) {
                        LocalModelInstallStatus.QUEUED, LocalModelInstallStatus.VERIFYING -> {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                                color = cs.primary,
                                trackColor = cs.surfaceContainerHighest
                            )
                        }
                        LocalModelInstallStatus.DOWNLOADING, LocalModelInstallStatus.PAUSED -> {
                            LinearProgressIndicator(
                                progress = { (state.progressPercent / 100f).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                                color = cs.primary,
                                trackColor = cs.surfaceContainerHighest
                            )
                        }
                        else -> Unit
                    }
                }
            }

            // Lifecycle actions
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(spacing.small),
                verticalArrangement = Arrangement.spacedBy(spacing.small)
            ) {
                when (state.status) {
                    LocalModelInstallStatus.NOT_INSTALLED -> {
                        if (highlightPrimary) {
                            Button(
                                onClick = onDownload,
                                enabled = state.isCompatible,
                                shape = AIVoiceNotesPillShape,
                                modifier = Modifier.heightIn(min = 44.dp)
                            ) {
                                IconLabel(
                                    Icons.Default.Download,
                                    stringResource(R.string.setup_model_download_with_size, sizeLabel),
                                    ButtonDefaults.IconSize
                                )
                            }
                        } else {
                            FilledTonalButton(
                                onClick = onDownload,
                                enabled = state.isCompatible,
                                shape = AIVoiceNotesPillShape,
                                modifier = Modifier.heightIn(min = 44.dp)
                            ) {
                                IconLabel(
                                    Icons.Default.Download,
                                    stringResource(R.string.setup_model_download_with_size, sizeLabel),
                                    ButtonDefaults.IconSize
                                )
                            }
                        }
                    }
                    LocalModelInstallStatus.FAILED -> {
                        Button(
                            onClick = onDownload,
                            enabled = state.isCompatible,
                            shape = AIVoiceNotesPillShape,
                            modifier = Modifier.heightIn(min = 44.dp)
                        ) {
                            IconLabel(Icons.Default.Refresh, stringResource(R.string.note_action_retry), ButtonDefaults.IconSize)
                        }
                    }
                    LocalModelInstallStatus.QUEUED, LocalModelInstallStatus.DOWNLOADING -> {
                        OutlinedButton(
                            onClick = onPause,
                            shape = AIVoiceNotesPillShape,
                            modifier = Modifier.heightIn(min = 44.dp)
                        ) {
                            IconLabel(Icons.Default.Pause, stringResource(R.string.local_model_pause), ButtonDefaults.IconSize)
                        }
                        TextButton(
                            onClick = onCancel,
                            shape = AIVoiceNotesPillShape,
                            modifier = Modifier.heightIn(min = 44.dp)
                        ) {
                            IconLabel(Icons.Default.Stop, stringResource(R.string.local_model_cancel), ButtonDefaults.IconSize)
                        }
                    }
                    LocalModelInstallStatus.VERIFYING -> {
                        TextButton(
                            onClick = onCancel,
                            shape = AIVoiceNotesPillShape,
                            modifier = Modifier.heightIn(min = 44.dp)
                        ) {
                            IconLabel(Icons.Default.Stop, stringResource(R.string.local_model_cancel), ButtonDefaults.IconSize)
                        }
                    }
                    LocalModelInstallStatus.PAUSED -> {
                        Button(
                            onClick = onDownload,
                            shape = AIVoiceNotesPillShape,
                            modifier = Modifier.heightIn(min = 44.dp)
                        ) {
                            IconLabel(Icons.Default.PlayArrow, stringResource(R.string.local_model_resume), ButtonDefaults.IconSize)
                        }
                        TextButton(
                            onClick = onCancel,
                            shape = AIVoiceNotesPillShape,
                            modifier = Modifier.heightIn(min = 44.dp)
                        ) {
                            IconLabel(Icons.Default.Stop, stringResource(R.string.local_model_cancel), ButtonDefaults.IconSize)
                        }
                    }
                    LocalModelInstallStatus.INSTALLED -> {
                        if (profile.tier == OfflineTier.FAST && !state.hasSummaryModel) {
                            FilledTonalButton(
                                onClick = onDownload,
                                enabled = state.isCompatible,
                                shape = AIVoiceNotesPillShape,
                                modifier = Modifier.heightIn(min = 44.dp)
                            ) {
                                IconLabel(Icons.Default.Download, stringResource(R.string.offline_add_summary, formatByteSize(state.remainingDownloadBytes)), ButtonDefaults.IconSize)
                            }
                        }
                        if (!isSelected) {
                            FilledTonalButton(
                                onClick = onSelect,
                                shape = AIVoiceNotesPillShape,
                                modifier = Modifier.heightIn(min = 44.dp)
                            ) {
                                IconLabel(Icons.Default.Check, stringResource(R.string.local_model_use), ButtonDefaults.IconSize)
                            }
                        }
                        TextButton(
                            onClick = onDelete,
                            shape = AIVoiceNotesPillShape,
                            colors = ButtonDefaults.textButtonColors(contentColor = cs.error),
                            modifier = Modifier.heightIn(min = 44.dp)
                        ) {
                            IconLabel(Icons.Outlined.Delete, stringResource(R.string.local_model_delete), ButtonDefaults.IconSize)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OfflineLanguagePillBar(
    selectedLanguage: OfflineLanguage,
    onSelectLanguage: (OfflineLanguage) -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.fillMaxWidth().height(48.dp),
        shape = CircleShape,
        color = cs.surfaceContainer
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(4.dp)
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            OfflineLanguage.entries.forEach { lang ->
                val selected = lang == selectedLanguage
                val bg by animateColorAsState(
                    targetValue = if (selected) cs.secondaryContainer else Color.Transparent,
                    animationSpec = AIVoiceNotesMotion.fadeTween(),
                    label = "offline_lang_bg"
                )
                val fg by animateColorAsState(
                    targetValue = if (selected) cs.onSecondaryContainer else cs.onSurfaceVariant,
                    animationSpec = AIVoiceNotesMotion.fadeTween(),
                    label = "offline_lang_fg"
                )
                val label = stringResource(
                    when (lang) {
                        OfflineLanguage.RU -> R.string.offline_lang_ru
                        OfflineLanguage.EN -> R.string.offline_lang_en
                    }
                )
                Surface(
                    shape = CircleShape,
                    color = bg,
                    contentColor = fg,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .selectable(
                            selected = selected,
                            role = Role.Tab,
                            onClick = { onSelectLanguage(lang) }
                        )
                ) {
                    Box(Modifier.fillMaxSize().padding(horizontal = 12.dp), Alignment.Center) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileMetaChip(
    icon: ImageVector,
    text: String,
    containerColor: Color,
    contentColor: Color
) {
    Surface(
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(icon, null, Modifier.size(14.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun formatByteSize(bytes: Long): String {
    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
    val mbPattern = stringResource(R.string.size_megabytes)
    val gbPattern = stringResource(R.string.size_gigabytes)
    return remember(bytes, locale, mbPattern, gbPattern) {
        LocalModelCatalog.formatByteSize(
            bytes = bytes,
            locale = locale,
            megabytes = { String.format(locale, mbPattern, it) },
            gigabytes = { String.format(locale, gbPattern, it) }
        )
    }
}

/**
 * Remaining download time from a smoothed transfer rate. Null until two progress samples arrive,
 * so the label never shows a made-up number.
 */
@Composable
private fun rememberDownloadEtaSeconds(isDownloading: Boolean, downloadedBytes: Long, totalBytes: Long): Long? {
    var lastBytes by remember { mutableLongStateOf(-1L) }
    var lastAtMs by remember { mutableLongStateOf(0L) }
    var bytesPerMs by remember { mutableDoubleStateOf(0.0) }
    LaunchedEffect(isDownloading, downloadedBytes) {
        if (!isDownloading) {
            lastBytes = -1L
            bytesPerMs = 0.0
            return@LaunchedEffect
        }
        val now = SystemClock.elapsedRealtime()
        val elapsed = now - lastAtMs
        if (lastBytes in 0 until downloadedBytes && elapsed > 0) {
            val instant = (downloadedBytes - lastBytes).toDouble() / elapsed
            bytesPerMs = if (bytesPerMs == 0.0) instant else bytesPerMs * 0.75 + instant * 0.25
        }
        lastBytes = downloadedBytes
        lastAtMs = now
    }
    if (!isDownloading || bytesPerMs <= 0.0) return null
    val remaining = (totalBytes - downloadedBytes).coerceAtLeast(0L)
    return (remaining / bytesPerMs / 1000.0).toLong()
}

package com.example.voicenotes.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Subject
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BrightnessAuto
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Gavel
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.NightsStay
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.voicenotes.BuildConfig
import com.example.voicenotes.R
import com.example.voicenotes.SettingsViewModel
import com.example.voicenotes.ai.InferenceMode
import com.example.voicenotes.ai.LocalModelCatalog
import com.example.voicenotes.billing.SubscriptionCatalog
import com.example.voicenotes.data.AppColor
import com.example.voicenotes.data.NoteCardDensity
import com.example.voicenotes.data.ThemeMode
import com.example.voicenotes.network.CloudQuotaSnapshot
import com.example.voicenotes.ui.theme.isDynamicColorSupported
import com.example.voicenotes.ui.theme.spacing
import com.example.voicenotes.util.ErrorHandler
import com.example.voicenotes.util.openExternalUrl
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class AppLanguage(val code: String?, val displayNameResId: Int) {
    SYSTEM(null, R.string.settings_language_system),
    ENGLISH("en", R.string.settings_language_english),
    RUSSIAN("ru", R.string.settings_language_russian)
}

internal fun resolveAppLanguage(languageCode: String?): AppLanguage =
    if (languageCode.isNullOrBlank()) AppLanguage.SYSTEM
    else AppLanguage.entries.find { it.code == languageCode.substringBefore('-').lowercase() } ?: AppLanguage.SYSTEM

fun getCurrentLanguage(): AppLanguage =
    AppCompatDelegate.getApplicationLocales().let { if (it.isEmpty) AppLanguage.SYSTEM else resolveAppLanguage(it[0]?.language) }

fun setAppLanguage(language: AppLanguage) {
    AppCompatDelegate.setApplicationLocales(language.code?.let(LocaleListCompat::forLanguageTags) ?: LocaleListCompat.getEmptyLocaleList())
}

private val orderedThemeModes = listOf(ThemeMode.LIGHT, ThemeMode.DARK, ThemeMode.BLACK, ThemeMode.SYSTEM)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBackClick: () -> Unit, viewModel: SettingsViewModel = hiltViewModel()) {
    val prefs = viewModel.userPreferences.collectAsStateWithLifecycle().value ?: return
    val localModels by viewModel.localModels.collectAsStateWithLifecycle()
    val downloadModel = rememberDownloadAction(viewModel::downloadLocalModel)
    val cloudQuota by viewModel.cloudQuota.collectAsStateWithLifecycle()
    val isRefreshingQuota by viewModel.isRefreshingQuota.collectAsStateWithLifecycle()
    val settingsError by viewModel.settingsError.collectAsStateWithLifecycle()
    val spacing = MaterialTheme.spacing
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val openDocument = rememberLegalDocumentOpener()
    val snackbarHostState = remember { SnackbarHostState() }

    var currentLanguage by remember { mutableStateOf(getCurrentLanguage()) }
    var themeMenuExpanded by rememberSaveable { mutableStateOf(false) }
    var languageMenuExpanded by rememberSaveable { mutableStateOf(false) }
    var densityMenuExpanded by rememberSaveable { mutableStateOf(false) }
    var colorSheetOpen by rememberSaveable { mutableStateOf(false) }
    var showLicenses by rememberSaveable { mutableStateOf(false) }
    var showPaywall by rememberSaveable { mutableStateOf(false) }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val compactHeight = isCompactTopBarHeight()
    val supportsSystemColor = isDynamicColorSupported
    val appColor = prefs.appColor
    val currentColorLabel = stringResource(
        when {
            appColor.useSystem && supportsSystemColor -> R.string.settings_accent_system
            appColor.useSystem -> R.string.settings_accent_default
            else -> appColor.manual.labelRes
        }
    )

    var askCloudConsent by rememberSaveable { mutableStateOf(false) }
    if (askCloudConsent) {
        CloudConsentDialog(
            onDismiss = { askCloudConsent = false },
            onEnable = {
                askCloudConsent = false
                viewModel.setInferenceMode(InferenceMode.CLOUD)
            }
        )
    }

    if (showPaywall) {
        CloudPaywallSheet(
            onDismiss = { showPaywall = false },
            onActivated = { viewModel.setInferenceMode(InferenceMode.CLOUD); showPaywall = false }
        )
    }

    LaunchedEffect(settingsError) {
        settingsError?.let { err ->
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(
                message = ErrorHandler.getLocalizedMessage(context, err),
                duration = SnackbarDuration.Short
            )
            viewModel.clearSettingsError()
        }
    }

    if (colorSheetOpen) {
        SettingsColorSheet(
            preference = appColor,
            supportsSystemColor = supportsSystemColor,
            onUseSystem = viewModel::setUseDynamicColor,
            onSelectColor = viewModel::setManualAppColor,
            onDismiss = { colorSheetOpen = false }
        )
    }

    Scaffold(
        modifier = Modifier.adaptiveTopBarNestedScroll(scrollBehavior, compactHeight),
        containerColor = cs.surface,
        snackbarHost = { AppSnackbarHost(snackbarHostState) },
        topBar = {
            AdaptiveCollapsingTopBar(
                title = stringResource(R.string.settings_title),
                scrollBehavior = scrollBehavior,
                onBackClick = onBackClick
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(
                    start = spacing.screenHorizontal,
                    end = spacing.screenHorizontal,
                    top = spacing.small,
                    bottom = spacing.huge
                ),
            verticalArrangement = Arrangement.spacedBy(spacing.extraLarge)
        ) {
            // 1. Processing mode (On-device + Cloud AI with quota when subscribed)
            Column(verticalArrangement = Arrangement.spacedBy(spacing.small)) {
                SettingsSectionHeading(stringResource(R.string.settings_inference_mode))
                ProcessingModeSelector(
                    inferenceMode = prefs.effectiveInferenceMode,
                    hasLocalModel = localModels.any { it.isInstalled && it.id == LocalModelCatalog.resolveProfileId(prefs.selectedLocalModelId) },
                    cloudEnabled = BuildConfig.CLOUD_API_BASE_URL.isNotBlank(),
                    cloudQuota = cloudQuota ?: prefs.cloudQuota,
                    isRefreshingQuota = isRefreshingQuota,
                    onSelectMode = { mode ->
                        if (mode == InferenceMode.LOCAL) viewModel.setInferenceMode(mode)
                        else if (prefs.effectiveInferenceMode != mode) askCloudConsent = true
                    },
                    onRefreshQuota = viewModel::refreshCloudQuota,
                    onOpenPaywall = { showPaywall = true },
                    onManageSubscription = { openPlaySubscriptions(context) }
                )
            }

            // 2. Offline models directly on surface (no card-in-card wrapper)
            Column(verticalArrangement = Arrangement.spacedBy(spacing.medium)) {
                SettingsSectionHeading(stringResource(R.string.settings_section_offline_models))
                OfflineModelsPanel(
                    states = localModels,
                    activeModelId = prefs.selectedLocalModelId,
                    onDownload = downloadModel,
                    onPause = viewModel::pauseLocalModel,
                    onCancel = viewModel::cancelLocalModel,
                    onDelete = viewModel::deleteLocalModel,
                    onActivate = viewModel::activateLocalModel
                )
            }

            // 3. Appearance (Lumingo-style list group with dropdown menus & color sheet)
            Column(verticalArrangement = Arrangement.spacedBy(spacing.small)) {
                SettingsSectionHeading(stringResource(R.string.settings_section_appearance))
                SettingsListGroup {
                    AppearanceMenuRow(
                        title = stringResource(R.string.settings_theme_title),
                        icon = themeModeIcon(prefs.themeMode),
                        value = stringResource(themeModeLabel(prefs.themeMode)),
                        onClick = { themeMenuExpanded = true },
                        expanded = themeMenuExpanded,
                        onDismiss = { themeMenuExpanded = false }
                    ) {
                        orderedThemeModes.forEach { option ->
                            val selected = option == prefs.themeMode
                            AppOverflowMenuItem(
                                text = stringResource(themeModeLabel(option)),
                                icon = themeModeIcon(option),
                                onClick = {
                                    themeMenuExpanded = false
                                    if (!selected) viewModel.setThemeMode(option)
                                },
                                trailingContent = if (selected) {
                                    { Icon(Icons.Default.Check, null, Modifier.size(20.dp), tint = cs.primary) }
                                } else null
                            )
                        }
                    }

                    SettingsListDivider()

                    AppearanceMenuRow(
                        title = stringResource(R.string.settings_language_title),
                        icon = Icons.Outlined.Translate,
                        value = stringResource(currentLanguage.displayNameResId),
                        onClick = { languageMenuExpanded = true },
                        expanded = languageMenuExpanded,
                        onDismiss = { languageMenuExpanded = false }
                    ) {
                        AppLanguage.entries.forEach { lang ->
                            val selected = lang == currentLanguage
                            AppOverflowMenuItem(
                                text = stringResource(lang.displayNameResId),
                                icon = null,
                                onClick = {
                                    languageMenuExpanded = false
                                    if (!selected) {
                                        currentLanguage = lang
                                        setAppLanguage(lang)
                                    }
                                },
                                trailingContent = if (selected) {
                                    { Icon(Icons.Default.Check, null, Modifier.size(20.dp), tint = cs.primary) }
                                } else null
                            )
                        }
                    }

                    SettingsListDivider()

                    ListItem(
                        headlineContent = { Text(stringResource(R.string.settings_accent_color)) },
                        modifier = Modifier
                            .clickable(role = Role.Button) { colorSheetOpen = true }
                            .semantics { stateDescription = currentColorLabel },
                        leadingContent = { Icon(Icons.Outlined.Palette, null) },
                        trailingContent = {
                            AppearanceIndicator {
                                if (!(appColor.useSystem && supportsSystemColor) && appColor.manual == AppColor.MONOCHROME) {
                                    MonochromeSwatch(Modifier.size(18.dp))
                                } else {
                                    AppColorSwatch(cs.primary, Modifier.size(18.dp))
                                }
                            }
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )

                    SettingsListDivider()

                    AppearanceMenuRow(
                        title = stringResource(R.string.settings_card_density_title),
                        icon = noteCardDensityIcon(prefs.noteCardDensity),
                        value = stringResource(noteCardDensityLabel(prefs.noteCardDensity)),
                        onClick = { densityMenuExpanded = true },
                        expanded = densityMenuExpanded,
                        onDismiss = { densityMenuExpanded = false }
                    ) {
                        NoteCardDensity.entries.forEach { density ->
                            val selected = density == prefs.noteCardDensity
                            AppOverflowMenuItem(
                                text = stringResource(noteCardDensityLabel(density)),
                                icon = noteCardDensityIcon(density),
                                onClick = {
                                    densityMenuExpanded = false
                                    if (!selected) viewModel.setNoteCardDensity(density)
                                },
                                trailingContent = if (selected) {
                                    { Icon(Icons.Default.Check, null, Modifier.size(20.dp), tint = cs.primary) }
                                } else null
                            )
                        }
                    }
                }
            }

            // 4. About
            Column(verticalArrangement = Arrangement.spacedBy(spacing.small)) {
                SettingsSectionHeading(stringResource(R.string.settings_section_about))
                SettingsListGroup {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.app_name)) },
                        supportingContent = {
                            Text(
                                text = stringResource(R.string.settings_version, BuildConfig.VERSION_NAME),
                                color = cs.onSurfaceVariant
                            )
                        },
                        leadingContent = { Icon(Icons.Outlined.Info, null) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                    SettingsListDivider()
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.settings_privacy_title)) },
                        supportingContent = {
                            Text(
                                text = stringResource(if (BuildConfig.CLOUD_API_BASE_URL.isBlank()) R.string.settings_privacy_body_local else R.string.settings_privacy_body),
                                color = cs.onSurfaceVariant
                            )
                        },
                        leadingContent = { Icon(Icons.Outlined.Lock, null) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable(role = Role.Button) {
                            openDocument(context.getString(R.string.legal_privacy_url))
                        }
                    )
                    SettingsListDivider()
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.settings_terms_title)) },
                        supportingContent = {
                            Text(
                                text = stringResource(R.string.settings_terms_subtitle),
                                color = cs.onSurfaceVariant
                            )
                        },
                        leadingContent = { Icon(Icons.Outlined.Gavel, null) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable(role = Role.Button) {
                            openDocument(context.getString(R.string.legal_terms_url))
                        }
                    )
                    SettingsListDivider()
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.settings_licenses_title)) },
                        supportingContent = {
                            Text(
                                text = stringResource(R.string.settings_licenses_subtitle),
                                color = cs.onSurfaceVariant
                            )
                        },
                        leadingContent = { Icon(Icons.Outlined.Description, null) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable(role = Role.Button) { showLicenses = true }
                    )
                }
            }
            if (showLicenses) {
                LicensesDialog(onDismiss = { showLicenses = false })
            }

            if (BuildConfig.DEBUG) {
                DebugToolEntries()
                DebugCloudTestSection(
                    baseUrl = viewModel.cloudBaseUrl,
                    cloudQuota = cloudQuota ?: prefs.cloudQuota,
                    isBusy = isRefreshingQuota,
                    onConnect = viewModel::debugConnectCloud,
                    onRefresh = viewModel::refreshCloudQuota,
                    onDisconnect = viewModel::disconnectCloud
                )
            }
        }
    }
}

@Composable
private fun DebugToolEntries() {
    val context = LocalContext.current
    val tools = remember(context) {
        val intent = Intent("${context.packageName}.DEBUG_TOOL").setPackage(context.packageName)
        context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
    }
    if (tools.isEmpty()) return

    SettingsListGroup {
        for (tool in tools) {
            val activity = tool.activityInfo
            ListItem(
                headlineContent = { Text(tool.loadLabel(context.packageManager).toString()) },
                supportingContent = activity.descriptionRes.takeIf { it != 0 }?.let { description ->
                    { Text(stringResource(description)) }
                },
                leadingContent = { Icon(Icons.Outlined.Smartphone, null) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.clickable(role = Role.Button) {
                    context.startActivity(Intent().setClassName(activity.packageName, activity.name))
                }
            )
        }
    }
}

@Composable
private fun SettingsSectionHeading(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = MaterialTheme.spacing.large)
    )
}

@Composable
private fun SettingsListGroup(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(content = content)
    }
}

@Composable
private fun SettingsListDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 56.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    )
}

@Composable
private fun ProcessingModeSelector(
    inferenceMode: InferenceMode,
    cloudQuota: CloudQuotaSnapshot?,
    hasLocalModel: Boolean,
    cloudEnabled: Boolean,
    isRefreshingQuota: Boolean,
    onSelectMode: (InferenceMode) -> Unit,
    onRefreshQuota: () -> Unit,
    onOpenPaywall: () -> Unit,
    onManageSubscription: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val spacing = MaterialTheme.spacing
    val cloudActive = cloudQuota?.isActive == true
    val localSelected = !cloudActive || inferenceMode != InferenceMode.CLOUD
    val cloudSelected = cloudActive && inferenceMode == InferenceMode.CLOUD
    val shape = MaterialTheme.shapes.medium

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(spacing.small)
    ) {
        // On-device option
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .then(
                    if (cloudActive) {
                        Modifier
                            .clickable(role = Role.RadioButton) { onSelectMode(InferenceMode.LOCAL) }
                            .semantics { selected = localSelected }
                    } else {
                        Modifier
                    }
                ),
            shape = shape,
            color = if (localSelected) cs.secondaryContainer else cs.surfaceContainerLow,
            contentColor = if (localSelected) cs.onSecondaryContainer else cs.onSurface,
            border = BorderStroke(
                width = if (localSelected) 1.5.dp else 1.dp,
                color = if (localSelected) cs.primary.copy(alpha = 0.55f) else cs.outlineVariant.copy(alpha = 0.45f)
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = if (localSelected) cs.primary else cs.surfaceContainerHighest,
                    contentColor = if (localSelected) cs.onPrimary else cs.onSurfaceVariant
                ) {
                    Box(Modifier.size(40.dp), Alignment.Center) {
                        Icon(Icons.Outlined.Smartphone, null, Modifier.size(20.dp))
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = stringResource(R.string.settings_inference_local),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = stringResource(if (hasLocalModel) R.string.settings_mode_local_subtitle else R.string.settings_record_only),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (localSelected) cs.onSecondaryContainer.copy(alpha = 0.80f) else cs.onSurfaceVariant
                    )
                }
                if (localSelected) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = stringResource(R.string.settings_accent_selected),
                        tint = cs.primary,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }

        // Cloud option: interactive with quota when subscribed, otherwise muted Premium placeholder
        if (!cloudEnabled) {
            // Cloud is absent from this build.
        } else if (cloudQuota != null && cloudQuota.isActive) {
            ActiveCloudModeCard(
                quota = cloudQuota,
                selected = cloudSelected,
                isRefreshing = isRefreshingQuota,
                onSelect = { onSelectMode(InferenceMode.CLOUD) },
                onRefresh = onRefreshQuota,
                onManageSubscription = onManageSubscription
            )
        } else {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .clickable(role = Role.Button, onClick = onOpenPaywall),
                shape = shape,
                color = cs.surfaceContainerLow,
                contentColor = cs.onSurface,
                border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.45f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = cs.surfaceContainerHighest,
                        contentColor = cs.onSurfaceVariant
                    ) {
                        Box(Modifier.size(40.dp), Alignment.Center) {
                            Icon(Icons.Outlined.Cloud, null, Modifier.size(20.dp))
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.settings_mode_cloud_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = cs.onSurface
                        )
                        Text(
                            text = stringResource(R.string.settings_mode_cloud_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant
                        )
                    }
                    Surface(
                        shape = CircleShape,
                        color = cs.tertiaryContainer,
                        contentColor = cs.onTertiaryContainer
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(13.dp))
                            Text(
                                text = stringResource(R.string.setup_badge_premium),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActiveCloudModeCard(
    quota: CloudQuotaSnapshot,
    selected: Boolean,
    isRefreshing: Boolean,
    onSelect: () -> Unit,
    onRefresh: () -> Unit,
    onManageSubscription: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    val secondaryTextColor = if (selected) cs.onSecondaryContainer.copy(alpha = 0.80f) else cs.onSurfaceVariant
    val progress = if (quota.monthlyLimitSec > 0) {
        (quota.monthlyUsedSec.toFloat() / quota.monthlyLimitSec.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val quotaPeriodEnd = quota.quotaPeriodEndIso
        ?: quota.periodEndIso.takeUnless { quota.billingPeriod == "yearly" && !quota.isTrial }
    val formattedPeriodEnd = remember(quotaPeriodEnd, Locale.getDefault()) {
        quotaPeriodEnd?.let(::formatShortIsoDate)
    }
    val remaining = quota.totalRemainingSec.coerceAtLeast(0)
    val remainingText = if (remaining in 1..59) {
        stringResource(R.string.settings_cloud_remaining_seconds, remaining)
    } else {
        stringResource(R.string.settings_cloud_remaining_minutes, remaining / 60)
    }
    val usageText = if (formattedPeriodEnd != null) {
        stringResource(R.string.settings_cloud_remaining_until, remainingText, formattedPeriodEnd)
    } else remainingText

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(role = Role.RadioButton, onClick = onSelect)
            .semantics { this.selected = selected },
        shape = shape,
        color = if (selected) cs.secondaryContainer else cs.surfaceContainerLow,
        contentColor = if (selected) cs.onSecondaryContainer else cs.onSurface,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) cs.primary.copy(alpha = 0.55f) else cs.outlineVariant.copy(alpha = 0.45f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = if (selected) cs.primary else cs.surfaceContainerHighest,
                    contentColor = if (selected) cs.onPrimary else cs.onSurfaceVariant
                ) {
                    Box(Modifier.size(40.dp), Alignment.Center) {
                        Icon(Icons.Outlined.Cloud, null, Modifier.size(20.dp))
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.settings_mode_cloud_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Surface(
                            shape = CircleShape,
                            color = if (selected) cs.primary.copy(alpha = 0.16f) else cs.primaryContainer,
                            contentColor = if (selected) cs.primary else cs.onPrimaryContainer
                        ) {
                            Text(
                                text = stringResource(cloudTierLabelRes(quota.tier)),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                maxLines = 1
                            )
                        }
                        if (quota.isTrial) {
                            Surface(
                                shape = CircleShape,
                                color = cs.tertiaryContainer,
                                contentColor = cs.onTertiaryContainer
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_cloud_badge_trial),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
                if (selected) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = stringResource(R.string.settings_accent_selected),
                        tint = cs.primary,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            // Monthly quota progress bar + usage text + compact refresh
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(CircleShape),
                    color = cs.primary,
                    trackColor = if (selected) cs.onSecondaryContainer.copy(alpha = 0.16f) else cs.surfaceContainerHighest
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = usageText,
                            style = MaterialTheme.typography.bodySmall,
                            color = secondaryTextColor
                        )
                        if (quota.extraBalanceSec > 0) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.AddCircleOutline,
                                    contentDescription = null,
                                    tint = cs.primary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = stringResource(R.string.settings_cloud_extra_minutes, quota.extraBalanceSec / 60),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.primary,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                    IconButton(
                        onClick = onRefresh,
                        enabled = !isRefreshing,
                        modifier = Modifier.size(40.dp)
                    ) {
                        if (isRefreshing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = cs.primary
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = stringResource(R.string.cd_refresh_cloud_quota),
                                tint = secondaryTextColor,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            TextButton(
                onClick = onManageSubscription,
                contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp),
                modifier = Modifier.heightIn(min = 36.dp)
            ) {
                Text(
                    text = stringResource(R.string.settings_cloud_manage_subscription),
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}

/** Opens this app's subscription in Google Play, where the user can cancel or change it. */
private fun openPlaySubscriptions(context: Context) {
    openExternalUrl(
        context,
        "https://play.google.com/store/account/subscriptions" +
            "?sku=${SubscriptionCatalog.PRODUCT_ID}&package=${context.packageName}"
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DebugCloudTestSection(
    baseUrl: String,
    cloudQuota: CloudQuotaSnapshot?,
    isBusy: Boolean,
    onConnect: (String) -> Unit,
    onRefresh: () -> Unit,
    onDisconnect: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val spacing = MaterialTheme.spacing

    Column(verticalArrangement = Arrangement.spacedBy(spacing.small)) {
        SettingsSectionHeading(stringResource(R.string.settings_debug_cloud_section))
        SettingsListGroup {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(spacing.large),
                verticalArrangement = Arrangement.spacedBy(spacing.medium)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.settings_debug_cloud_url, baseUrl.ifBlank { "—" }),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant
                    )
                    Text(
                        text = if (cloudQuota != null) {
                            stringResource(
                                R.string.settings_debug_cloud_status_connected,
                                cloudQuota.tier,
                                cloudQuota.status
                            )
                        } else {
                            stringResource(R.string.settings_debug_cloud_status_disconnected)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = if (cloudQuota?.isActive == true) cs.primary else cs.onSurfaceVariant
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = { onConnect("fake:standard-monthly:trial") },
                        enabled = !isBusy,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(stringResource(R.string.settings_debug_cloud_btn_trial), style = MaterialTheme.typography.labelMedium)
                    }
                    FilledTonalButton(
                        onClick = { onConnect("fake:standard-monthly:active") },
                        enabled = !isBusy,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(stringResource(R.string.settings_debug_cloud_btn_standard), style = MaterialTheme.typography.labelMedium)
                    }
                    FilledTonalButton(
                        onClick = { onConnect("fake:pro-yearly:active") },
                        enabled = !isBusy,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(stringResource(R.string.settings_debug_cloud_btn_pro), style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(
                        onClick = onRefresh,
                        enabled = !isBusy && cloudQuota != null,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(stringResource(R.string.settings_debug_cloud_btn_refresh), style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(
                        onClick = onDisconnect,
                        enabled = !isBusy && cloudQuota != null,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(stringResource(R.string.settings_debug_cloud_btn_disconnect), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@StringRes
private fun cloudTierLabelRes(tier: String): Int = when (tier.lowercase()) {
    "lite" -> R.string.settings_cloud_tier_lite
    "pro" -> R.string.settings_cloud_tier_pro
    else -> R.string.settings_cloud_tier_standard
}

internal fun formatShortIsoDate(iso: String, locale: Locale = Locale.getDefault()): String? {
    if (iso.isBlank()) return null
    val instant = runCatching { Instant.parse(iso) }
        .recoverCatching { OffsetDateTime.parse(iso).toInstant() }
        .getOrNull() ?: return null
    val formatter = DateTimeFormatter.ofPattern("d MMM", locale).withZone(ZoneId.systemDefault())
    return formatter.format(instant)
}

@Composable
private fun AppearanceIndicator(content: @Composable () -> Unit) {
    Box(Modifier.width(32.dp), contentAlignment = Alignment.CenterStart) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { content() }
    }
}

@Composable
private fun AppearanceMenuRow(
    title: String,
    icon: ImageVector,
    value: String,
    onClick: () -> Unit,
    expanded: Boolean,
    onDismiss: () -> Unit,
    options: @Composable ColumnScope.() -> Unit
) {
    val configuration = LocalConfiguration.current
    val stack = configuration.fontScale >= 1.35f || configuration.screenWidthDp < 350
    val cs = MaterialTheme.colorScheme

    Box(contentAlignment = Alignment.CenterEnd) {
        ListItem(
            headlineContent = { Text(title) },
            modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
            leadingContent = { Icon(icon, null) },
            supportingContent = if (stack) ({ Text(value, color = cs.onSurfaceVariant) }) else null,
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!stack) {
                        Text(
                            text = value,
                            modifier = Modifier.widthIn(max = 132.dp),
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    AppearanceIndicator {
                        Icon(Icons.Outlined.ArrowDropDown, null, tint = cs.onSurfaceVariant)
                    }
                }
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent)
        )
        Box(Modifier.padding(end = 8.dp)) {
            AppOverflowMenu(
                expanded = expanded,
                onDismissRequest = onDismiss,
                content = options
            )
        }
    }
}

private fun themeModeIcon(mode: ThemeMode): ImageVector = when (mode) {
    ThemeMode.LIGHT -> Icons.Outlined.LightMode
    ThemeMode.DARK -> Icons.Outlined.DarkMode
    ThemeMode.BLACK -> Icons.Outlined.NightsStay
    ThemeMode.SYSTEM -> Icons.Outlined.BrightnessAuto
}

@StringRes
private fun themeModeLabel(mode: ThemeMode): Int = when (mode) {
    ThemeMode.LIGHT -> R.string.settings_theme_light
    ThemeMode.DARK -> R.string.settings_theme_dark
    ThemeMode.BLACK -> R.string.settings_theme_black
    ThemeMode.SYSTEM -> R.string.settings_theme_system
}

private fun noteCardDensityIcon(density: NoteCardDensity): ImageVector = when (density) {
    NoteCardDensity.COMPACT -> Icons.Outlined.ViewAgenda
    NoteCardDensity.DETAILED -> Icons.AutoMirrored.Outlined.Subject
}

@StringRes
private fun noteCardDensityLabel(density: NoteCardDensity): Int = when (density) {
    NoteCardDensity.COMPACT -> R.string.settings_card_density_compact
    NoteCardDensity.DETAILED -> R.string.settings_card_density_detailed
}

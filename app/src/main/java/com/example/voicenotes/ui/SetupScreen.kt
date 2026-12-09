package com.example.voicenotes.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.voicenotes.R
import com.example.voicenotes.ai.LocalModelCatalog
import com.example.voicenotes.ai.LocalModelState
import com.example.voicenotes.ai.OfflineTier
import com.example.voicenotes.ui.launch.ReportLaunchContentReady
import com.example.voicenotes.ui.launch.isSystemReduceMotionEnabled
import com.example.voicenotes.ui.theme.AIVoiceNotesMotion
import com.example.voicenotes.ui.theme.AIVoiceNotesPillShape
import com.example.voicenotes.ui.theme.spacing

private enum class OnboardingStep { MODE_CHOICE, LOCAL_MODEL }

@Composable
private fun rememberSetupReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) { context.isSystemReduceMotionEnabled() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetupScreen(
    selectedLocalModelId: String?,
    localModelStates: List<LocalModelState>,
    isSaving: Boolean,
    onLocalModelSelected: (String) -> Unit,
    onLocalModelDownload: (String) -> Unit,
    onLocalModelPause: (String) -> Unit,
    onLocalModelCancel: (String) -> Unit,
    onLocalModelDelete: (String) -> Unit,
    onCompleteLocalSetup: (String) -> Unit,
    onSkipClick: () -> Unit
) {
    ReportLaunchContentReady(true)

    val cs = MaterialTheme.colorScheme
    val reducedMotion = rememberSetupReducedMotion()
    var step by rememberSaveable { mutableStateOf(OnboardingStep.MODE_CHOICE) }
    var showPremiumSheet by rememberSaveable { mutableStateOf(false) }

    val resolvedSelectedId = remember(selectedLocalModelId) {
        LocalModelCatalog.resolveProfileId(selectedLocalModelId)
    }
    val installedProfiles = remember(localModelStates) { localModelStates.filter { it.isInstalled } }
    val validSelectedProfileId = remember(installedProfiles, resolvedSelectedId) {
        resolvedSelectedId?.takeIf { id -> installedProfiles.any { it.id == id } }
    }
    var previousInstalledIds by remember {
        mutableStateOf(installedProfiles.map(LocalModelState::id).toSet())
    }

    LaunchedEffect(installedProfiles, validSelectedProfileId) {
        val currentInstalledIds = installedProfiles.map(LocalModelState::id).toSet()
        val newlyInstalled = currentInstalledIds - previousInstalledIds
        previousInstalledIds = currentInstalledIds

        when {
            newlyInstalled.isNotEmpty() -> onLocalModelSelected(newlyInstalled.first())
            validSelectedProfileId == null && installedProfiles.isNotEmpty() -> {
                val preferred = installedProfiles.firstOrNull { it.profile.tier == OfflineTier.RECOMMENDED }
                    ?: installedProfiles.first()
                onLocalModelSelected(preferred.id)
            }
        }
    }

    BackHandler(enabled = step == OnboardingStep.LOCAL_MODEL) {
        step = OnboardingStep.MODE_CHOICE
    }

    if (showPremiumSheet) {
        PremiumCloudSheet(
            onDismiss = { showPremiumSheet = false },
            onContinueOnDevice = {
                showPremiumSheet = false
                step = OnboardingStep.LOCAL_MODEL
            }
        )
    }

    Scaffold(
        containerColor = cs.surface,
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
        topBar = {
            OnboardingTopBar(
                step = step,
                reducedMotion = reducedMotion,
                onBackClick = { step = OnboardingStep.MODE_CHOICE }
            )
        },
        bottomBar = {
            OnboardingBottomBar(
                step = step,
                canCompleteLocal = validSelectedProfileId != null && !isSaving,
                hasReadyModel = validSelectedProfileId != null,
                isSaving = isSaving,
                onContinueLocal = { step = OnboardingStep.LOCAL_MODEL },
                onGetStarted = {
                    val profileId = validSelectedProfileId ?: return@OnboardingBottomBar
                    onCompleteLocalSetup(profileId)
                },
                onSkip = onSkipClick
            )
        }
    ) { innerPadding ->
        val topContentPadding = innerPadding.calculateTopPadding()
        val bottomContentPadding = innerPadding.calculateBottomPadding()
        AnimatedContent(
            targetState = step,
            modifier = Modifier
                .fillMaxSize()
                .consumeWindowInsets(innerPadding),
            transitionSpec = {
                if (reducedMotion) {
                    fadeIn(snap()) togetherWith fadeOut(snap())
                } else {
                    val forward = targetState.ordinal > initialState.ordinal
                    val enter = slideInHorizontally(AIVoiceNotesMotion.navTween()) { width ->
                        if (forward) width / 4 else -width / 4
                    } + fadeIn(tween(220))
                    val exit = slideOutHorizontally(AIVoiceNotesMotion.navTween()) { width ->
                        if (forward) -width / 5 else width / 5
                    } + fadeOut(tween(140))
                    enter togetherWith exit
                }
            },
            label = "onboarding_step_content"
        ) { currentStep ->
            when (currentStep) {
                OnboardingStep.MODE_CHOICE -> ProcessingModeChoiceStep(
                    topPadding = topContentPadding,
                    bottomPadding = bottomContentPadding,
                    onSelectOnDevice = { step = OnboardingStep.LOCAL_MODEL },
                    onSelectCloud = { showPremiumSheet = true }
                )
                OnboardingStep.LOCAL_MODEL -> LocalModelSetupStep(
                    topPadding = topContentPadding,
                    bottomPadding = bottomContentPadding,
                    localModelStates = localModelStates,
                    selectedProfileId = validSelectedProfileId,
                    onSelect = onLocalModelSelected,
                    onDownload = onLocalModelDownload,
                    onPause = onLocalModelPause,
                    onCancel = onLocalModelCancel,
                    onDelete = onLocalModelDelete
                )
            }
        }
    }
}

@Composable
private fun OnboardingTopBar(
    step: OnboardingStep,
    reducedMotion: Boolean,
    onBackClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val stepNumber = step.ordinal + 1

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    0.0f to cs.surface,
                    0.78f to cs.surface,
                    1.0f to Color.Transparent
                )
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .height(56.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(48.dp), Alignment.Center) {
                if (step == OnboardingStep.LOCAL_MODEL) {
                    HeaderPillIconButton(
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.cd_back_button),
                        onClick = onBackClick
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OnboardingStep.entries.forEach { entry ->
                        val active = entry == step
                        val width by animateDpAsState(
                            targetValue = if (active) 24.dp else 8.dp,
                            animationSpec = if (reducedMotion) snap() else AIVoiceNotesMotion.snappySpring(),
                            label = "step_dot_w"
                        )
                        val color by animateColorAsState(
                            targetValue = if (active) cs.primary else cs.outlineVariant.copy(alpha = 0.65f),
                            animationSpec = if (reducedMotion) snap() else AIVoiceNotesMotion.fadeTween(),
                            label = "step_dot_c"
                        )
                        Box(
                            modifier = Modifier
                                .width(width)
                                .height(6.dp)
                                .clip(CircleShape)
                                .background(color)
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.setup_step_indicator, stepNumber, OnboardingStep.entries.size),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant
                )
            }

            Spacer(Modifier.size(48.dp))
        }
    }
}

@Composable
private fun ProcessingModeChoiceStep(
    topPadding: Dp,
    bottomPadding: Dp,
    onSelectOnDevice: () -> Unit,
    onSelectCloud: () -> Unit
) {
    val spacing = MaterialTheme.spacing
    val cs = MaterialTheme.colorScheme

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(
                start = spacing.screenHorizontal,
                end = spacing.screenHorizontal,
                top = topPadding + spacing.small,
                bottom = bottomPadding + spacing.small
            ),
        verticalArrangement = Arrangement.spacedBy(spacing.large)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(top = spacing.small),
            verticalArrangement = Arrangement.spacedBy(spacing.small)
        ) {
            Text(
                text = stringResource(R.string.setup_step1_title),
                style = MaterialTheme.typography.headlineMedium,
                color = cs.onSurface,
                modifier = Modifier.semantics { heading() }
            )
            Text(
                text = stringResource(R.string.setup_step1_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant
            )
        }

        ModeChoiceCard(
            title = stringResource(R.string.setup_mode_local_title),
            badgeText = stringResource(R.string.setup_badge_free),
            badgeIcon = null,
            badgeContainerColor = cs.primaryContainer,
            badgeContentColor = cs.onPrimaryContainer,
            leadingIcon = Icons.Outlined.Smartphone,
            leadingContainerColor = cs.primary,
            leadingContentColor = cs.onPrimary,
            containerColor = cs.secondaryContainer,
            contentColor = cs.onSecondaryContainer,
            border = BorderStroke(1.5.dp, cs.primary.copy(alpha = 0.45f)),
            bulletTint = cs.primary,
            bullets = listOf(
                Icons.Outlined.WifiOff to stringResource(R.string.setup_local_benefit_offline),
                Icons.Outlined.Lock to stringResource(R.string.setup_local_benefit_private),
                Icons.Outlined.CheckCircle to stringResource(R.string.setup_local_benefit_free)
            ),
            onClick = onSelectOnDevice
        )

        ModeChoiceCard(
            title = stringResource(R.string.setup_mode_cloud_title),
            badgeText = stringResource(R.string.setup_badge_premium),
            badgeIcon = Icons.Outlined.AutoAwesome,
            badgeContainerColor = cs.tertiaryContainer,
            badgeContentColor = cs.onTertiaryContainer,
            leadingIcon = Icons.Outlined.Cloud,
            leadingContainerColor = cs.surfaceContainerHighest,
            leadingContentColor = cs.onSurfaceVariant,
            containerColor = cs.surfaceContainerLow,
            contentColor = cs.onSurface,
            border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.55f)),
            bulletTint = cs.onSurfaceVariant,
            bullets = listOf(
                Icons.Outlined.AutoAwesome to stringResource(R.string.setup_cloud_benefit_accuracy),
                Icons.Outlined.Bolt to stringResource(R.string.setup_cloud_benefit_speed),
                Icons.Outlined.Storage to stringResource(R.string.setup_cloud_benefit_storage)
            ),
            onClick = onSelectCloud
        )

        Spacer(Modifier.height(spacing.small))
    }
}

@Composable
private fun ModeChoiceCard(
    title: String,
    badgeText: String,
    badgeIcon: ImageVector?,
    badgeContainerColor: Color,
    badgeContentColor: Color,
    leadingIcon: ImageVector,
    leadingContainerColor: Color,
    leadingContentColor: Color,
    containerColor: Color,
    contentColor: Color,
    border: BorderStroke,
    bulletTint: Color,
    bullets: List<Pair<ImageVector, String>>,
    onClick: () -> Unit
) {
    val spacing = MaterialTheme.spacing
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = containerColor,
        contentColor = contentColor,
        border = border
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(spacing.medium)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = leadingContainerColor,
                    contentColor = leadingContentColor
                ) {
                    Box(Modifier.size(44.dp), Alignment.Center) {
                        Icon(leadingIcon, null, Modifier.size(22.dp))
                    }
                }

                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                Surface(
                    shape = CircleShape,
                    color = badgeContainerColor,
                    contentColor = badgeContentColor
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (badgeIcon != null) {
                            Icon(badgeIcon, null, Modifier.size(14.dp))
                        }
                        Text(
                            text = badgeText,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                bullets.forEach { (icon, text) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = bulletTint,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = text,
                            style = MaterialTheme.typography.bodyMedium,
                            color = contentColor.copy(alpha = 0.88f)
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PremiumCloudSheet(
    onDismiss: () -> Unit,
    onContinueOnDevice: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val spacing = MaterialTheme.spacing
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = cs.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.medium)
        ) {
            Surface(
                shape = CircleShape,
                color = cs.tertiaryContainer,
                contentColor = cs.onTertiaryContainer
            ) {
                Box(Modifier.size(64.dp), Alignment.Center) {
                    Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(30.dp))
                }
            }

            Text(
                text = stringResource(R.string.setup_premium_dialog_title),
                style = MaterialTheme.typography.headlineSmall,
                color = cs.onSurface,
                textAlign = TextAlign.Center
            )

            Text(
                text = stringResource(R.string.setup_premium_dialog_body),
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            Spacer(Modifier.height(4.dp))

            Button(
                onClick = onContinueOnDevice,
                modifier = Modifier.fillMaxWidth().height(56.dp),
                shape = AIVoiceNotesPillShape
            ) {
                Text(
                    text = stringResource(R.string.setup_continue_on_device),
                    style = MaterialTheme.typography.titleMedium
                )
            }

            TextButton(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                shape = AIVoiceNotesPillShape
            ) {
                Text(
                    text = stringResource(R.string.setup_premium_dialog_later),
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}

@Composable
private fun LocalModelSetupStep(
    topPadding: Dp,
    bottomPadding: Dp,
    localModelStates: List<LocalModelState>,
    selectedProfileId: String?,
    onSelect: (String) -> Unit,
    onDownload: (String) -> Unit,
    onPause: (String) -> Unit,
    onCancel: (String) -> Unit,
    onDelete: (String) -> Unit
) {
    val spacing = MaterialTheme.spacing
    val cs = MaterialTheme.colorScheme

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(
                start = spacing.screenHorizontal,
                end = spacing.screenHorizontal,
                top = topPadding + spacing.small,
                bottom = bottomPadding + spacing.small
            ),
        verticalArrangement = Arrangement.spacedBy(spacing.medium)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(top = spacing.small),
            verticalArrangement = Arrangement.spacedBy(spacing.small)
        ) {
            Text(
                text = stringResource(R.string.setup_step2_title),
                style = MaterialTheme.typography.headlineMedium,
                color = cs.onSurface,
                modifier = Modifier.semantics { heading() }
            )
            Text(
                text = stringResource(R.string.setup_step2_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant
            )
        }

        OfflineProfilesSelector(
            states = localModelStates,
            selectedProfileId = selectedProfileId,
            onSelect = onSelect,
            onDownload = onDownload,
            onPause = onPause,
            onCancel = onCancel,
            onDelete = onDelete
        )

        Spacer(Modifier.height(spacing.medium))
    }
}

@Composable
private fun OnboardingBottomBar(
    step: OnboardingStep,
    canCompleteLocal: Boolean,
    hasReadyModel: Boolean,
    isSaving: Boolean,
    onContinueLocal: () -> Unit,
    onGetStarted: () -> Unit,
    onSkip: () -> Unit
) {
    val spacing = MaterialTheme.spacing
    val cs = MaterialTheme.colorScheme
    val isStepOne = step == OnboardingStep.MODE_CHOICE
    val primaryEnabled = if (isStepOne) !isSaving else canCompleteLocal

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    0.0f to Color.Transparent,
                    0.26f to cs.surface.copy(alpha = 0.88f),
                    0.52f to cs.surface,
                    1.0f to cs.surface
                )
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(
                    start = spacing.screenHorizontal,
                    end = spacing.screenHorizontal,
                    top = 20.dp,
                    bottom = spacing.small
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.extraSmall)
        ) {
            Button(
                onClick = if (isStepOne) onContinueLocal else onGetStarted,
                modifier = Modifier.fillMaxWidth().height(56.dp),
                enabled = primaryEnabled,
                shape = AIVoiceNotesPillShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = cs.primary,
                    contentColor = cs.onPrimary,
                    disabledContainerColor = cs.surfaceContainerHighest,
                    disabledContentColor = cs.onSurface.copy(alpha = 0.42f)
                )
            ) {
                AnimatedContent(
                    targetState = isSaving,
                    transitionSpec = {
                        fadeIn(AIVoiceNotesMotion.fadeTween()) togetherWith fadeOut(AIVoiceNotesMotion.fadeTween())
                    },
                    label = "onboarding_cta"
                ) { saving ->
                    if (saving) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            strokeWidth = 2.dp,
                            color = if (primaryEnabled) cs.onPrimary else cs.onSurfaceVariant
                        )
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = stringResource(
                                    if (isStepOne) R.string.setup_continue_on_device else R.string.setup_get_started
                                ),
                                style = MaterialTheme.typography.titleMedium
                            )
                            Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = stringResource(R.string.cd_setup_arrow_icon),
                                modifier = Modifier.size(ButtonDefaults.IconSize)
                            )
                        }
                    }
                }
            }

            // Once a model is ready, "download later" no longer makes sense: the primary button finishes setup.
            if (isStepOne || !hasReadyModel) {
                TextButton(
                    onClick = onSkip,
                    enabled = !isSaving,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = AIVoiceNotesPillShape
                ) {
                    Text(
                        text = stringResource(
                            if (isStepOne) R.string.setup_set_up_later else R.string.setup_download_later
                        ),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}

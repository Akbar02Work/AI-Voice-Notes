package com.example.voicenotes.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.voicenotes.R
import com.example.voicenotes.billing.PaywallCatalogState
import com.example.voicenotes.billing.PaywallPlan
import com.example.voicenotes.billing.PaywallViewModel
import com.example.voicenotes.billing.PurchaseStatus
import com.example.voicenotes.billing.SubscriptionCatalog
import com.example.voicenotes.billing.SubscriptionPeriod
import com.example.voicenotes.ui.theme.AIVoiceNotesPillShape
import com.example.voicenotes.ui.theme.spacing
import com.example.voicenotes.util.ErrorHandler

/**
 * Cloud Premium paywall. Prices and the free trial come from Google Play; nothing is
 * hard-coded. [onActivated] runs once the backend has verified the purchase.
 * [secondaryActionLabel] replaces "Not now", for example with "Continue on device".
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CloudPaywallSheet(
    onDismiss: () -> Unit,
    onActivated: () -> Unit,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
    viewModel: PaywallViewModel = hiltViewModel()
) {
    val cs = MaterialTheme.colorScheme
    val spacing = MaterialTheme.spacing
    val context = LocalContext.current
    val openDocument = rememberLegalDocumentOpener()
    val catalog by viewModel.catalog.collectAsStateWithLifecycle()
    val status by viewModel.purchaseStatus.collectAsStateWithLifecycle()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var askCloudConsent by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        viewModel.clearStatus()
        viewModel.load()
    }
    LaunchedEffect(status) {
        if (status is PurchaseStatus.Activated) {
            viewModel.clearStatus()
            askCloudConsent = true
        }
    }

    val busy = status is PurchaseStatus.Working || status is PurchaseStatus.Activating
    val plans = (catalog as? PaywallCatalogState.Ready)?.plans.orEmpty()
    val yearly = plans.firstOrNull { it.period == SubscriptionPeriod.YEARLY }
    val monthly = plans.firstOrNull { it.period == SubscriptionPeriod.MONTHLY }
    var selectedBasePlan by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = plans.firstOrNull { it.basePlanId == selectedBasePlan } ?: yearly ?: monthly
    val savings = SubscriptionCatalog.yearlySavingsPercent(monthly, yearly)

    if (askCloudConsent) {
        CloudConsentDialog(
            onDismiss = { askCloudConsent = false; onDismiss() },
            onEnable = { askCloudConsent = false; onActivated() }
        )
    }

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = sheetState,
        containerColor = cs.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.medium)
        ) {
            Surface(shape = CircleShape, color = cs.tertiaryContainer, contentColor = cs.onTertiaryContainer) {
                Box(Modifier.size(64.dp), Alignment.Center) {
                    Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(30.dp))
                }
            }
            Text(
                text = stringResource(R.string.paywall_title),
                style = MaterialTheme.typography.headlineSmall,
                color = cs.onSurface,
                textAlign = TextAlign.Center
            )
            Text(
                text = stringResource(R.string.paywall_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                PaywallBenefit(Icons.Outlined.GraphicEq, stringResource(R.string.paywall_benefit_accuracy))
                PaywallBenefit(Icons.AutoMirrored.Outlined.Notes, stringResource(R.string.paywall_benefit_summaries))
                PaywallBenefit(Icons.Outlined.Timer, stringResource(R.string.paywall_benefit_minutes))
            }

            when (val state = catalog) {
                PaywallCatalogState.Loading -> Box(
                    Modifier.fillMaxWidth().heightIn(min = 120.dp),
                    Alignment.Center
                ) { CircularProgressIndicator() }

                is PaywallCatalogState.Unavailable -> Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(unavailableMessage(state.reason)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    if (state.reason == PaywallCatalogState.Unavailable.Reason.ERROR ||
                        state.reason == PaywallCatalogState.Unavailable.Reason.BILLING_UNAVAILABLE) {
                        TextButton(onClick = viewModel::load, shape = AIVoiceNotesPillShape) {
                            Text(stringResource(R.string.paywall_retry))
                        }
                    }
                }

                is PaywallCatalogState.Ready -> {
                    Column(
                        modifier = Modifier.fillMaxWidth().selectableGroup(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        state.plans.forEach { plan ->
                            PaywallPlanCard(
                                plan = plan,
                                selected = plan.basePlanId == selected?.basePlanId,
                                savingsPercent = savings.takeIf { plan.period == SubscriptionPeriod.YEARLY },
                                enabled = !busy,
                                onClick = { selectedBasePlan = plan.basePlanId }
                            )
                        }
                    }

                    val chosen = selected
                    if (chosen != null && status !is PurchaseStatus.Pending && status !is PurchaseStatus.ActivationFailed && status !is PurchaseStatus.PurchaseUncertain) {
                        Button(
                            onClick = { context.findActivity()?.let { viewModel.purchase(it, chosen) } },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth().height(56.dp),
                            shape = AIVoiceNotesPillShape
                        ) {
                            if (busy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(22.dp),
                                    strokeWidth = 2.dp,
                                    color = LocalContentColor.current
                                )
                            } else {
                                Text(
                                    text = chosen.freeTrialDays?.let {
                                        pluralStringResource(R.plurals.paywall_cta_trial, it, it)
                                    } ?: stringResource(R.string.paywall_cta_subscribe),
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }
                        }
                        Text(
                            text = renewalTerms(chosen),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }

            statusMessage(status, context)?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (status is PurchaseStatus.Pending || status is PurchaseStatus.Activating) {
                        cs.onSurfaceVariant
                    } else {
                        cs.error
                    },
                    textAlign = TextAlign.Center
                )
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val privacyUrl = stringResource(R.string.legal_privacy_url)
                val termsUrl = stringResource(R.string.legal_terms_url)
                TextButton(onClick = { openDocument(privacyUrl) }) {
                    Text(stringResource(R.string.paywall_privacy_link), style = MaterialTheme.typography.labelMedium)
                }
                TextButton(onClick = { openDocument(termsUrl) }) {
                    Text(stringResource(R.string.paywall_terms_link), style = MaterialTheme.typography.labelMedium)
                }
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (catalog !is PaywallCatalogState.Unavailable ||
                    (catalog as PaywallCatalogState.Unavailable).reason != PaywallCatalogState.Unavailable.Reason.CLOUD_NOT_CONFIGURED
                ) {
                    TextButton(
                        onClick = viewModel::restore,
                        enabled = !busy,
                        shape = AIVoiceNotesPillShape
                    ) { Text(stringResource(R.string.paywall_restore)) }
                }
                TextButton(
                    onClick = { (onSecondaryAction ?: onDismiss)() },
                    enabled = !busy,
                    shape = AIVoiceNotesPillShape
                ) {
                    Text(secondaryActionLabel ?: stringResource(R.string.paywall_not_now))
                }
            }
        }
    }
}

@Composable
private fun PaywallBenefit(icon: ImageVector, text: String) {
    val cs = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = cs.primary)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = cs.onSurface)
    }
}

@Composable
private fun PaywallPlanCard(
    plan: PaywallPlan,
    selected: Boolean,
    savingsPercent: Int?,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    val title = stringResource(
        if (plan.period == SubscriptionPeriod.YEARLY) R.string.paywall_plan_yearly else R.string.paywall_plan_monthly
    )
    val priceLine = stringResource(
        if (plan.period == SubscriptionPeriod.YEARLY) R.string.paywall_price_per_year else R.string.paywall_price_per_month,
        plan.formattedPrice
    )
    val monthlyEquivalent = remember(plan) {
        if (plan.period == SubscriptionPeriod.YEARLY) SubscriptionCatalog.formatMonthlyEquivalent(plan) else null
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = selected },
        shape = shape,
        color = if (selected) cs.secondaryContainer else cs.surfaceContainer,
        contentColor = if (selected) cs.onSecondaryContainer else cs.onSurface,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) cs.primary.copy(alpha = 0.55f) else cs.outlineVariant.copy(alpha = 0.45f)
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (savingsPercent != null) {
                        Surface(shape = CircleShape, color = cs.tertiaryContainer, contentColor = cs.onTertiaryContainer) {
                            Text(
                                text = stringResource(R.string.paywall_badge_savings, savingsPercent),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Text(priceLine, style = MaterialTheme.typography.bodyMedium)
                if (monthlyEquivalent != null) {
                    Text(
                        text = stringResource(R.string.paywall_price_equivalent, monthlyEquivalent),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (selected) cs.onSecondaryContainer.copy(alpha = 0.8f) else cs.onSurfaceVariant
                    )
                }
                plan.freeTrialDays?.let { days ->
                    Text(
                        text = pluralStringResource(R.plurals.paywall_trial_included, days, days),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.primary
                    )
                }
            }
            if (selected) {
                Icon(Icons.Filled.CheckCircle, null, Modifier.size(22.dp), tint = cs.primary)
            }
        }
    }
}

@Composable
private fun renewalTerms(plan: PaywallPlan): String {
    val periodPrice = stringResource(
        if (plan.period == SubscriptionPeriod.YEARLY) R.string.paywall_price_per_year else R.string.paywall_price_per_month,
        plan.formattedPrice
    )
    return plan.freeTrialDays?.let { days ->
        pluralStringResource(R.plurals.paywall_terms_trial, days, days, periodPrice)
    } ?: stringResource(R.string.paywall_terms, periodPrice)
}

private fun unavailableMessage(reason: PaywallCatalogState.Unavailable.Reason): Int = when (reason) {
    PaywallCatalogState.Unavailable.Reason.CLOUD_NOT_CONFIGURED -> R.string.paywall_unavailable_cloud
    PaywallCatalogState.Unavailable.Reason.BILLING_UNAVAILABLE -> R.string.paywall_unavailable_billing
    PaywallCatalogState.Unavailable.Reason.NO_PLANS -> R.string.billing_no_supported_plans
    PaywallCatalogState.Unavailable.Reason.ERROR -> R.string.paywall_unavailable_error
}

private fun statusMessage(status: PurchaseStatus, context: Context): String? = when (status) {
    PurchaseStatus.Pending -> context.getString(R.string.paywall_status_pending)
    PurchaseStatus.Activating -> context.getString(R.string.paywall_status_activating)
    PurchaseStatus.NothingToRestore -> context.getString(R.string.paywall_status_nothing_to_restore)
    PurchaseStatus.BillingFailed -> context.getString(R.string.paywall_status_billing_failed)
    PurchaseStatus.PurchaseUncertain -> context.getString(R.string.billing_purchase_uncertain)
    is PurchaseStatus.ActivationFailed -> context.getString(
        R.string.paywall_status_activation_failed,
        ErrorHandler.getLocalizedMessage(context, status.error)
    )
    else -> null
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

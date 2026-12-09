package com.example.voicenotes.billing

import android.app.Activity
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.StateFlow

@HiltViewModel
class PaywallViewModel @Inject constructor(
    private val billing: BillingRepository
) : ViewModel() {
    val catalog: StateFlow<PaywallCatalogState> = billing.catalog
    val purchaseStatus: StateFlow<PurchaseStatus> = billing.purchaseStatus

    fun load() = billing.loadCatalog()
    fun purchase(activity: Activity, plan: PaywallPlan) = billing.launchPurchase(activity, plan)
    fun restore() = billing.restorePurchases()
    fun clearStatus() = billing.acknowledgeStatus()
}

package com.example.voicenotes.billing

import android.app.Activity
import android.content.Context
import android.util.Log
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClient.BillingResponseCode
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.example.voicenotes.ai.CloudAiService
import com.example.voicenotes.ai.InferenceMode
import com.example.voicenotes.data.UserPreferencesRepository
import com.example.voicenotes.util.AppError
import com.example.voicenotes.util.ErrorHandler
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What the paywall can offer right now. */
sealed interface PaywallCatalogState {
    data object Loading : PaywallCatalogState
    data class Unavailable(val reason: Reason) : PaywallCatalogState {
        enum class Reason {
            /** This build has no Cloud API server configured. */
            CLOUD_NOT_CONFIGURED,
            /** Google Play Billing is missing or not signed in on this device. */
            BILLING_UNAVAILABLE,
            /** Play returned no plans: products not set up yet or not available in this country. */
            NO_PLANS,
            /** Temporary failure; the user can try again. */
            ERROR
        }
    }
    data class Ready(val plans: List<PaywallPlan>) : PaywallCatalogState
}

/** Progress of a purchase or restore the user started. */
sealed interface PurchaseStatus {
    data object Idle : PurchaseStatus
    /** Google Play's purchase screen is open, or purchases are being looked up. */
    data object Working : PurchaseStatus
    /** Paid with a method that settles later; access starts once Play confirms it. */
    data object Pending : PurchaseStatus
    /** Paid; the server is verifying the purchase and opening the cloud session. */
    data object Activating : PurchaseStatus
    data object Activated : PurchaseStatus
    data object NothingToRestore : PurchaseStatus
    data object BillingFailed : PurchaseStatus
    /** Paid, but the server could not activate it yet; the purchase is retried on next launch. */
    data class ActivationFailed(val error: AppError) : PurchaseStatus
}

/**
 * Google Play Billing for the Cloud Premium subscription.
 *
 * The client never decides access by itself: every purchase token goes to the backend
 * (`POST /v1/auth/google-play`), which verifies it with Google, acknowledges it and opens
 * the cloud session. If that fails after payment, the purchase stays unacknowledged and
 * [syncPurchases] retries it on the next launch, before Play's 3-day refund window ends.
 */
@Singleton
class BillingRepository @Inject constructor(
    @ApplicationContext context: Context,
    private val cloudAiService: CloudAiService,
    private val userPreferences: UserPreferencesRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val connectMutex = Mutex()
    private val activationMutex = Mutex()

    private val _catalog = MutableStateFlow<PaywallCatalogState>(PaywallCatalogState.Loading)
    val catalog: StateFlow<PaywallCatalogState> = _catalog.asStateFlow()

    private val _purchaseStatus = MutableStateFlow<PurchaseStatus>(PurchaseStatus.Idle)
    val purchaseStatus: StateFlow<PurchaseStatus> = _purchaseStatus.asStateFlow()

    /** Kept from the last catalog load: launching a purchase needs the original object. */
    @Volatile
    private var productDetails: ProductDetails? = null

    private val purchasesListener = PurchasesUpdatedListener { result, purchases ->
        when (result.responseCode) {
            BillingResponseCode.OK -> scope.launch {
                handlePurchases(purchases.orEmpty(), userInitiated = true)
            }
            BillingResponseCode.USER_CANCELED -> _purchaseStatus.value = PurchaseStatus.Idle
            BillingResponseCode.ITEM_ALREADY_OWNED -> restorePurchases()
            else -> {
                Log.w(TAG, "Purchase failed: ${result.responseCode} ${result.debugMessage}")
                _purchaseStatus.value = PurchaseStatus.BillingFailed
            }
        }
    }

    private val billingClient: BillingClient = BillingClient.newBuilder(context)
        .setListener(purchasesListener)
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .enableAutoServiceReconnection()
        .build()

    /** Loads the plans for the paywall. Safe to call repeatedly. */
    fun loadCatalog() {
        scope.launch {
            if (!cloudAiService.isConfigured) {
                _catalog.value = PaywallCatalogState.Unavailable(
                    PaywallCatalogState.Unavailable.Reason.CLOUD_NOT_CONFIGURED
                )
                return@launch
            }
            if (_catalog.value !is PaywallCatalogState.Ready) {
                _catalog.value = PaywallCatalogState.Loading
            }
            _catalog.value = queryCatalog()
        }
    }

    /** Opens Google Play's purchase screen for [plan]. Call from the main thread. */
    fun launchPurchase(activity: Activity, plan: PaywallPlan) {
        val details = productDetails
        if (details == null || !billingClient.isReady) {
            _purchaseStatus.value = PurchaseStatus.BillingFailed
            loadCatalog()
            return
        }
        _purchaseStatus.value = PurchaseStatus.Working
        val params = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(
                listOf(
                    BillingFlowParams.ProductDetailsParams.newBuilder()
                        .setProductDetails(details)
                        .setOfferToken(plan.offerToken)
                        .build()
                )
            )
            .build()
        val result = billingClient.launchBillingFlow(activity, params)
        if (result.responseCode != BillingResponseCode.OK) {
            Log.w(TAG, "launchBillingFlow failed: ${result.responseCode} ${result.debugMessage}")
            if (result.responseCode == BillingResponseCode.ITEM_ALREADY_OWNED) {
                restorePurchases()
            } else {
                _purchaseStatus.value = PurchaseStatus.BillingFailed
            }
        }
    }

    /** "Restore purchases": finds an existing subscription on this Google account. */
    fun restorePurchases() {
        scope.launch {
            _purchaseStatus.value = PurchaseStatus.Working
            val purchases = queryActivePurchases()
            if (purchases == null) {
                _purchaseStatus.value = PurchaseStatus.BillingFailed
                return@launch
            }
            if (purchases.none { it.isCloudSubscription() }) {
                _purchaseStatus.value = PurchaseStatus.NothingToRestore
                return@launch
            }
            handlePurchases(purchases, userInitiated = true)
        }
    }

    /**
     * Called once per app launch. Reconnects a subscription after a reinstall and finishes
     * activation of a purchase the server could not verify earlier. Silent on failure.
     */
    fun syncPurchases() {
        scope.launch {
            if (!cloudAiService.isConfigured) return@launch
            val purchases = queryActivePurchases() ?: return@launch
            val savedToken = userPreferences.getPreferences().cloudPurchaseToken
            val needsActivation = purchases.filter {
                it.isCloudSubscription() &&
                    it.purchaseState == Purchase.PurchaseState.PURCHASED &&
                    (!it.isAcknowledged || it.purchaseToken != savedToken)
            }
            if (needsActivation.isNotEmpty()) {
                handlePurchases(needsActivation, userInitiated = false)
            }
        }
    }

    /** Lets the UI clear a finished status after showing it. */
    fun acknowledgeStatus() {
        val current = _purchaseStatus.value
        if (current !is PurchaseStatus.Working && current !is PurchaseStatus.Activating) {
            _purchaseStatus.value = PurchaseStatus.Idle
        }
    }

    private suspend fun handlePurchases(purchases: List<Purchase>, userInitiated: Boolean) {
        val subscription = purchases.firstOrNull {
            it.isCloudSubscription() && it.purchaseState == Purchase.PurchaseState.PURCHASED
        }
        if (subscription == null) {
            if (userInitiated) {
                val pending = purchases.any {
                    it.isCloudSubscription() && it.purchaseState == Purchase.PurchaseState.PENDING
                }
                _purchaseStatus.value = if (pending) PurchaseStatus.Pending else PurchaseStatus.Idle
            }
            return
        }
        activationMutex.withLock {
            if (userInitiated) _purchaseStatus.value = PurchaseStatus.Activating
            try {
                // The backend verifies and acknowledges the purchase with Google.
                cloudAiService.authenticate(
                    purchaseToken = subscription.purchaseToken,
                    productId = SubscriptionCatalog.PRODUCT_ID
                )
                if (userInitiated) {
                    userPreferences.setInferenceMode(InferenceMode.CLOUD)
                    _purchaseStatus.value = PurchaseStatus.Activated
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Cloud activation failed", e)
                if (userInitiated) {
                    _purchaseStatus.value = PurchaseStatus.ActivationFailed(ErrorHandler.fromException(e))
                }
            }
        }
    }

    private suspend fun queryCatalog(): PaywallCatalogState {
        if (!ensureConnected()) {
            return PaywallCatalogState.Unavailable(PaywallCatalogState.Unavailable.Reason.BILLING_UNAVAILABLE)
        }
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(
                listOf(
                    QueryProductDetailsParams.Product.newBuilder()
                        .setProductId(SubscriptionCatalog.PRODUCT_ID)
                        .setProductType(BillingClient.ProductType.SUBS)
                        .build()
                )
            )
            .build()
        val (result, details) = suspendCancellableCoroutine { cont ->
            billingClient.queryProductDetailsAsync(params) { billingResult, queryResult ->
                if (cont.isActive) {
                    cont.resume(billingResult to queryResult.productDetailsList.firstOrNull())
                }
            }
        }
        if (result.responseCode != BillingResponseCode.OK) {
            Log.w(TAG, "queryProductDetails failed: ${result.responseCode} ${result.debugMessage}")
            return PaywallCatalogState.Unavailable(PaywallCatalogState.Unavailable.Reason.ERROR)
        }
        productDetails = details
        val plans = SubscriptionCatalog.buildPlans(details?.toOffers().orEmpty())
        return if (plans.isEmpty()) {
            PaywallCatalogState.Unavailable(PaywallCatalogState.Unavailable.Reason.NO_PLANS)
        } else {
            PaywallCatalogState.Ready(plans)
        }
    }

    /** Active subscriptions on this Google account, or null when Play could not be reached. */
    private suspend fun queryActivePurchases(): List<Purchase>? {
        if (!ensureConnected()) return null
        val params = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.SUBS)
            .build()
        val (result, purchases) = suspendCancellableCoroutine { cont ->
            billingClient.queryPurchasesAsync(params) { billingResult, list ->
                if (cont.isActive) cont.resume(billingResult to list)
            }
        }
        if (result.responseCode != BillingResponseCode.OK) {
            Log.w(TAG, "queryPurchases failed: ${result.responseCode} ${result.debugMessage}")
            return null
        }
        return purchases
    }

    private suspend fun ensureConnected(): Boolean = connectMutex.withLock {
        if (billingClient.isReady) return@withLock true
        val result: BillingResult = suspendCancellableCoroutine { cont ->
            billingClient.startConnection(object : BillingClientStateListener {
                override fun onBillingSetupFinished(billingResult: BillingResult) {
                    if (cont.isActive) cont.resume(billingResult)
                }

                override fun onBillingServiceDisconnected() {
                    // Auto service reconnection is enabled; the next call reconnects.
                }
            })
        }
        if (result.responseCode != BillingResponseCode.OK) {
            Log.w(TAG, "Billing setup failed: ${result.responseCode} ${result.debugMessage}")
        }
        result.responseCode == BillingResponseCode.OK
    }

    private fun Purchase.isCloudSubscription(): Boolean =
        products.contains(SubscriptionCatalog.PRODUCT_ID)

    private fun ProductDetails.toOffers(): List<SubscriptionOffer> =
        subscriptionOfferDetails.orEmpty().map { offer ->
            SubscriptionOffer(
                basePlanId = offer.basePlanId,
                offerId = offer.offerId,
                offerToken = offer.offerToken,
                phases = offer.pricingPhases.pricingPhaseList.map { phase ->
                    OfferPhase(
                        priceMicros = phase.priceAmountMicros,
                        formattedPrice = phase.formattedPrice,
                        currencyCode = phase.priceCurrencyCode,
                        billingPeriod = phase.billingPeriod,
                        billingCycleCount = phase.billingCycleCount,
                        recurrenceMode = phase.recurrenceMode
                    )
                }
            )
        }

    private companion object {
        const val TAG = "Billing"
    }
}

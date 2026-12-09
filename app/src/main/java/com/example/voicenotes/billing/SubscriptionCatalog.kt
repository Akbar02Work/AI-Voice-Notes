package com.example.voicenotes.billing

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale

/** Billing period of a Cloud Premium plan as the paywall shows it. */
enum class SubscriptionPeriod { MONTHLY, YEARLY }

/**
 * One pricing phase of a Play offer, copied out of `ProductDetails.PricingPhase`
 * so the plan logic stays testable without the Billing library.
 */
data class OfferPhase(
    val priceMicros: Long,
    val formattedPrice: String,
    val currencyCode: String,
    /** ISO-8601 duration, for example `P1M`, `P1Y`, `P7D`. */
    val billingPeriod: String,
    val billingCycleCount: Int,
    val recurrenceMode: Int
)

/** One subscription offer, copied out of `ProductDetails.SubscriptionOfferDetails`. */
data class SubscriptionOffer(
    val basePlanId: String,
    val offerId: String?,
    val offerToken: String,
    val phases: List<OfferPhase>
)

/** A plan ready to be shown on the paywall and bought. */
data class PaywallPlan(
    val period: SubscriptionPeriod,
    val basePlanId: String,
    val offerToken: String,
    /** The recurring price after any trial, already formatted by Google Play. */
    val formattedPrice: String,
    val priceMicros: Long,
    val currencyCode: String,
    /** Length of the free trial in days, or null when this account is not offered one. */
    val freeTrialDays: Int?
)

object SubscriptionCatalog {
    /** Subscription product in Play Console. The backend checks the same ID. */
    const val PRODUCT_ID = "cloud_ai_subscription"

    /** Base plans in Play Console. The backend maps them to the Standard tier. */
    const val MONTHLY_BASE_PLAN_ID = "standard-monthly"
    const val YEARLY_BASE_PLAN_ID = "standard-yearly"

    /** `ProductDetails.RecurrenceMode.INFINITE_RECURRING`. */
    private const val INFINITE_RECURRING = 1

    /**
     * Picks one offer per base plan. Google Play only returns offers this account is eligible
     * for, so a free-trial offer is preferred when present; otherwise the base plan itself.
     * Plans are returned yearly first, the order the paywall lists them in.
     */
    fun buildPlans(offers: List<SubscriptionOffer>): List<PaywallPlan> =
        listOf(
            SubscriptionPeriod.YEARLY to YEARLY_BASE_PLAN_ID,
            SubscriptionPeriod.MONTHLY to MONTHLY_BASE_PLAN_ID
        ).mapNotNull { (period, basePlanId) ->
            val candidates = offers.filter { it.basePlanId == basePlanId && it.phases.isNotEmpty() }
            val chosen = candidates.firstOrNull { freeTrialDays(it) != null }
                ?: candidates.firstOrNull { it.offerId == null }
                ?: candidates.firstOrNull()
                ?: return@mapNotNull null
            val recurring = chosen.phases.lastOrNull { it.recurrenceMode == INFINITE_RECURRING }
                ?: chosen.phases.last()
            PaywallPlan(
                period = period,
                basePlanId = basePlanId,
                offerToken = chosen.offerToken,
                formattedPrice = recurring.formattedPrice,
                priceMicros = recurring.priceMicros,
                currencyCode = recurring.currencyCode,
                freeTrialDays = freeTrialDays(chosen)
            )
        }

    /** Whole-percent saving of the yearly plan over twelve monthly payments, or null if none. */
    fun yearlySavingsPercent(monthly: PaywallPlan?, yearly: PaywallPlan?): Int? {
        if (monthly == null || yearly == null) return null
        if (monthly.currencyCode != yearly.currencyCode || monthly.priceMicros <= 0) return null
        val twelveMonths = monthly.priceMicros * 12
        if (yearly.priceMicros >= twelveMonths) return null
        val percent = ((twelveMonths - yearly.priceMicros) * 100 / twelveMonths).toInt()
        return percent.takeIf { it > 0 }
    }

    /** The yearly price spread over twelve months, formatted in the plan's currency. */
    fun formatMonthlyEquivalent(yearly: PaywallPlan, locale: Locale = Locale.getDefault()): String? {
        val currency = runCatching { Currency.getInstance(yearly.currencyCode) }.getOrNull() ?: return null
        val perMonth = BigDecimal.valueOf(yearly.priceMicros)
            .divide(BigDecimal.valueOf(12_000_000L), 2, RoundingMode.HALF_UP)
        val format = NumberFormat.getCurrencyInstance(locale).apply {
            this.currency = currency
            maximumFractionDigits = currency.defaultFractionDigits.coerceAtLeast(0)
            minimumFractionDigits = currency.defaultFractionDigits.coerceAtLeast(0)
        }
        return format.format(perMonth)
    }

    private fun freeTrialDays(offer: SubscriptionOffer): Int? {
        val trial = offer.phases.firstOrNull { it.priceMicros == 0L } ?: return null
        val days = isoPeriodDays(trial.billingPeriod) ?: return null
        return (days * trial.billingCycleCount.coerceAtLeast(1)).takeIf { it > 0 }
    }

    /** Days in a simple ISO-8601 period such as `P7D`, `P2W`, `P1M` (30 days) or `P1Y`. */
    internal fun isoPeriodDays(period: String): Int? {
        val match = Regex("""P(?:(\d+)Y)?(?:(\d+)M)?(?:(\d+)W)?(?:(\d+)D)?""").matchEntire(period)
            ?: return null
        val (years, months, weeks, days) = match.destructured
        val total = (years.toIntOrNull() ?: 0) * 365 +
            (months.toIntOrNull() ?: 0) * 30 +
            (weeks.toIntOrNull() ?: 0) * 7 +
            (days.toIntOrNull() ?: 0)
        return total.takeIf { it > 0 }
    }
}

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
            val candidates = offers.filter { it.basePlanId == basePlanId }
                .mapNotNull { offer -> representablePlan(offer, period) }
            candidates.firstOrNull { it.freeTrialDays != null }
                ?: candidates.firstOrNull { plan -> offers.any { it.offerToken == plan.offerToken && it.offerId == null } }
        }

    /** Only expose offers whose full terms can be described by this paywall. */
    private fun representablePlan(offer: SubscriptionOffer, period: SubscriptionPeriod): PaywallPlan? {
        if (offer.offerToken.isBlank() || offer.phases.size !in 1..2) return null
        val recurring = offer.phases.last()
        val expectedPeriod = if (period == SubscriptionPeriod.MONTHLY) "P1M" else "P1Y"
        if (recurring.recurrenceMode != INFINITE_RECURRING || recurring.billingPeriod != expectedPeriod ||
            recurring.priceMicros <= 0 || recurring.formattedPrice.isBlank() || recurring.currencyCode.isBlank()
        ) return null
        val trial = if (offer.phases.size == 2) {
            val phase = offer.phases.first()
            val cycles = when (phase.recurrenceMode) {
                2 -> phase.billingCycleCount.takeIf { it > 0 } ?: return null
                3 -> if (phase.billingCycleCount in 0..1) 1 else return null
                else -> return null
            }
            if (phase.priceMicros != 0L ||
                !Regex("P(?:[0-9]+W)?(?:[0-9]+D)?").matches(phase.billingPeriod)
            ) return null
            val days = isoPeriodDays(phase.billingPeriod) ?: return null
            (days.toLong() * cycles).takeIf { it in 1L..Int.MAX_VALUE.toLong() }?.toInt() ?: return null
        } else null
        return PaywallPlan(period, offer.basePlanId, offer.offerToken, recurring.formattedPrice,
            recurring.priceMicros, recurring.currencyCode, trial)

    }

    /** Whole-percent saving of the yearly plan over twelve monthly payments, or null if none. */
    fun yearlySavingsPercent(monthly: PaywallPlan?, yearly: PaywallPlan?): Int? {
        if (monthly == null || yearly == null) return null
        if (monthly.currencyCode != yearly.currencyCode || monthly.priceMicros <= 0) return null
        if (yearly.priceMicros <= 0) return null
        val twelveMonths = BigDecimal.valueOf(monthly.priceMicros).multiply(BigDecimal.valueOf(12))
        val annual = BigDecimal.valueOf(yearly.priceMicros)
        if (annual >= twelveMonths) return null
        val percent = twelveMonths.subtract(annual).multiply(BigDecimal.valueOf(100))
            .divideToIntegralValue(twelveMonths).toInt()
        return percent.takeIf { it > 0 }
    }

    /** The yearly price spread over twelve months, formatted in the plan's currency. */
    fun formatMonthlyEquivalent(yearly: PaywallPlan, locale: Locale = Locale.getDefault()): String? {
        val currency = runCatching { Currency.getInstance(yearly.currencyCode) }.getOrNull() ?: return null
        val perMonth = BigDecimal.valueOf(yearly.priceMicros)
            .divide(BigDecimal.valueOf(12_000_000L), currency.defaultFractionDigits.coerceAtLeast(0), RoundingMode.HALF_UP)
        val format = NumberFormat.getCurrencyInstance(locale).apply {
            this.currency = currency
            maximumFractionDigits = currency.defaultFractionDigits.coerceAtLeast(0)
            minimumFractionDigits = currency.defaultFractionDigits.coerceAtLeast(0)
        }
        return format.format(perMonth)
    }

    /** Days in a simple ISO-8601 period such as `P7D`, `P2W`, `P1M` (30 days) or `P1Y`. */
    internal fun isoPeriodDays(period: String): Int? {
        val match = Regex("""P(?:(\d+)Y)?(?:(\d+)M)?(?:(\d+)W)?(?:(\d+)D)?""").matchEntire(period)
            ?: return null
        val (years, months, weeks, days) = match.destructured
        fun parsePart(value: String): Long? = if (value.isEmpty()) 0 else value.toLongOrNull()?.takeIf { it <= Int.MAX_VALUE }
        val total = (parsePart(years) ?: return null) * 365 +
            (parsePart(months) ?: return null) * 30 +
            (parsePart(weeks) ?: return null) * 7 +
            (parsePart(days) ?: return null)
        return total.takeIf { it in 1L..Int.MAX_VALUE.toLong() }?.toInt()
    }
}

package com.example.voicenotes.billing

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SubscriptionCatalogTest {

    private fun phase(micros: Long, period: String, cycles: Int = 0, recurrence: Int = 1) = OfferPhase(
        priceMicros = micros,
        formattedPrice = if (micros == 0L) "Free" else "$" + "%.2f".format(Locale.US, micros / 1_000_000.0),
        currencyCode = "USD",
        billingPeriod = period,
        billingCycleCount = cycles,
        recurrenceMode = recurrence
    )

    private val monthlyBase = SubscriptionOffer(
        basePlanId = SubscriptionCatalog.MONTHLY_BASE_PLAN_ID,
        offerId = null,
        offerToken = "monthly-base",
        phases = listOf(phase(4_990_000, "P1M"))
    )
    private val yearlyBase = SubscriptionOffer(
        basePlanId = SubscriptionCatalog.YEARLY_BASE_PLAN_ID,
        offerId = null,
        offerToken = "yearly-base",
        phases = listOf(phase(39_990_000, "P1Y"))
    )
    private val monthlyTrial = SubscriptionOffer(
        basePlanId = SubscriptionCatalog.MONTHLY_BASE_PLAN_ID,
        offerId = "free-trial",
        offerToken = "monthly-trial",
        phases = listOf(phase(0, "P7D", cycles = 1, recurrence = 2), phase(4_990_000, "P1M"))
    )

    @Test
    fun `yearly plan is listed first and base plans are used without offers`() {
        val plans = SubscriptionCatalog.buildPlans(listOf(monthlyBase, yearlyBase))

        assertEquals(listOf(SubscriptionPeriod.YEARLY, SubscriptionPeriod.MONTHLY), plans.map { it.period })
        assertEquals("yearly-base", plans[0].offerToken)
        assertNull(plans[1].freeTrialDays)
    }

    @Test
    fun `free trial offer wins over the base plan and keeps the recurring price`() {
        val plans = SubscriptionCatalog.buildPlans(listOf(monthlyBase, monthlyTrial))
        val monthly = plans.single()

        assertEquals("monthly-trial", monthly.offerToken)
        assertEquals(7, monthly.freeTrialDays)
        assertEquals(4_990_000L, monthly.priceMicros)
        assertEquals("$4.99", monthly.formattedPrice)
    }

    @Test
    fun `one time free phase uses its actual duration`() {
        val offer = monthlyTrial.copy(phases = listOf(phase(0, "P2W", 0, 3), phase(4_990_000, "P1M")))
        assertEquals(14, SubscriptionCatalog.buildPlans(listOf(offer)).single().freeTrialDays)
    }

    @Test
    fun `unknown base plans and empty offers are ignored`() {
        val other = monthlyBase.copy(basePlanId = "pro-monthly", offerToken = "pro")
        val empty = yearlyBase.copy(phases = emptyList())

        assertEquals(emptyList<PaywallPlan>(), SubscriptionCatalog.buildPlans(listOf(other, empty)))
    }

    @Test
    fun `unsupported introductory phases never hide full terms`() {
        val paidIntro = monthlyTrial.copy(phases = listOf(phase(990_000, "P1M", 1, 2), phase(4_990_000, "P1M")))
        val trialThenDiscount = monthlyTrial.copy(phases = listOf(phase(0, "P7D", 1, 2), phase(990_000, "P1M", 1, 2), phase(4_990_000, "P1M")))
        val calendarTrial = monthlyTrial.copy(phases = listOf(phase(0, "P1M", 1, 2), phase(4_990_000, "P1M")))
        val wrongRenewal = monthlyTrial.copy(phases = listOf(phase(0, "P7D", 1, 2), phase(4_990_000, "P3M")))
        for (unsupported in listOf(paidIntro, trialThenDiscount, calendarTrial, wrongRenewal)) {
            assertEquals("monthly-base", SubscriptionCatalog.buildPlans(listOf(unsupported, monthlyBase)).single().offerToken)
            assertEquals(emptyList<PaywallPlan>(), SubscriptionCatalog.buildPlans(listOf(unsupported)))
        }
    }

    @Test
    fun `trial must be finite and followed by a positive recurring price`() {
        val freeForever = monthlyTrial.copy(phases = listOf(phase(0, "P7D", 1, 1), phase(4_990_000, "P1M")))
        val noPaidRenewal = monthlyTrial.copy(phases = listOf(phase(0, "P7D", 1, 2), phase(0, "P1M")))
        assertEquals(emptyList<PaywallPlan>(), SubscriptionCatalog.buildPlans(listOf(freeForever, noPaidRenewal)))
    }

    @Test
    fun `yearly savings compare against twelve monthly payments`() {
        val plans = SubscriptionCatalog.buildPlans(listOf(monthlyBase, yearlyBase))
        val yearly = plans.first { it.period == SubscriptionPeriod.YEARLY }
        val monthly = plans.first { it.period == SubscriptionPeriod.MONTHLY }

        // 12 x 4.99 = 59.88; 39.99 is 33% less.
        assertEquals(33, SubscriptionCatalog.yearlySavingsPercent(monthly, yearly))
        assertNull(SubscriptionCatalog.yearlySavingsPercent(monthly, yearly.copy(priceMicros = 70_000_000)))
        assertNull(SubscriptionCatalog.yearlySavingsPercent(monthly, yearly.copy(currencyCode = "EUR")))
        assertNull(SubscriptionCatalog.yearlySavingsPercent(null, yearly))
    }

    @Test
    fun `monthly equivalent of the yearly price is formatted in its currency`() {
        val yearly = SubscriptionCatalog.buildPlans(listOf(yearlyBase)).single()

        assertEquals("$3.33", SubscriptionCatalog.formatMonthlyEquivalent(yearly, Locale.US))
    }

    @Test
    fun `iso periods convert to days`() {
        assertEquals(7, SubscriptionCatalog.isoPeriodDays("P7D"))
        assertEquals(14, SubscriptionCatalog.isoPeriodDays("P2W"))
        assertEquals(30, SubscriptionCatalog.isoPeriodDays("P1M"))
        assertEquals(365, SubscriptionCatalog.isoPeriodDays("P1Y"))
        assertNull(SubscriptionCatalog.isoPeriodDays("P"))
        assertNull(SubscriptionCatalog.isoPeriodDays("garbage"))
    }
}

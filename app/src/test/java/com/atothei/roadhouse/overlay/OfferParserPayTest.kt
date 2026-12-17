package com.atothei.roadhouse.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pay breakdown: verdict and $/mile are on the GRAND total, never base alone. */
class OfferParserPayTest {

    private fun eq(expected: Double, actual: Double?) =
        assertEquals(expected, actual ?: -1.0, 0.001)

    @Test fun sparkBreakdownWithTotalNoDoubleCount() {
        val screen = """
            Walmart Spark
            Estimated total ${'$'}35.00
            Base pay ${'$'}18.00
            Tip ${'$'}12.00
            Incentive ${'$'}5.00
            17.0 miles
            409 North Main Street
        """.trimIndent()
        val r = OfferParser.check(screen, 2.0)
        eq(18.0, r.breakdown.base); eq(12.0, r.breakdown.tip); eq(5.0, r.breakdown.incentive)
        eq(35.0, r.breakdown.grandTotal); eq(35.0, r.pay) // NOT 70: total already includes parts
        eq(35.0 / 17.0, r.perMile)
        assertEquals(Verdict.TAKE, r.verdict)
        val spoken = OfferParser.speakText(r, "Spark")
        assertTrue(spoken, spoken.contains("Base ${'$'}18.00, tip ${'$'}12.00, incentive ${'$'}5.00"))
        assertTrue(spoken, spoken.contains("Grand total ${'$'}35.00"))
        assertTrue(spoken, spoken.contains("Take it"))
    }

    @Test fun breakdownOnlySumsParts() {
        val screen = "Base pay ${'$'}10.00\nCustomer tip ${'$'}6.50\nBonus ${'$'}3.50\n10 miles"
        val r = OfferParser.check(screen, 2.0)
        eq(20.0, r.pay); eq(2.0, r.perMile); assertEquals(Verdict.TAKE, r.verdict)
    }

    @Test fun totalOnlyScreen() {
        val screen = "DoorDash\nGuaranteed total ${'$'}14.00\n7.0 miles\n123 Main Street"
        val r = OfferParser.check(screen, 2.0)
        assertTrue(r.breakdown.totalOnly); eq(14.0, r.pay); eq(2.0, r.perMile)
        assertTrue(OfferParser.speakText(r, "DoorDash").contains("Total only shown"))
    }

    @Test fun doorDashPeakPay() {
        val screen = "Base pay ${'$'}8.00\nPeak Pay ${'$'}4.00\nTip ${'$'}5.00\nTotal ${'$'}17.00\n8.5 miles"
        val r = OfferParser.check(screen, 2.0)
        eq(4.0, r.breakdown.incentive); eq(17.0, r.pay); eq(2.0, r.perMile)
    }

    @Test fun instacartStackedLabels() {
        // Label over value layout.
        val screen = "Instacart\nBatch pay\n${'$'}15.00\nTip\n${'$'}9.00\nBoost\n${'$'}6.00\n12 miles"
        val r = OfferParser.check(screen, 2.0)
        eq(15.0, r.breakdown.base); eq(9.0, r.breakdown.tip); eq(6.0, r.breakdown.incentive)
        eq(30.0, r.pay); eq(2.5, r.perMile); assertEquals(Verdict.TAKE, r.verdict)
    }

    @Test fun baseOnlyIsPartialNotInvented() {
        val screen = "Base pay ${'$'}18.00\n17 miles"
        val r = OfferParser.check(screen, 2.0)
        assertTrue(r.breakdown.partial); eq(18.0, r.pay)
        assertEquals(Verdict.SKIP, r.verdict) // 18/17 below $2 floor on known pay
    }

    @Test fun totalBiggerThanPartsWins() {
        // Screen itemises base only but total includes tip: grand = total.
        val screen = "Estimated total ${'$'}35.00\nBase pay ${'$'}18.00\n17 miles"
        val r = OfferParser.check(screen, 2.0)
        eq(18.0, r.breakdown.base); eq(35.0, r.pay); assertEquals(Verdict.TAKE, r.verdict)
    }

    @Test fun promoLineIgnored() {
        val screen = "Earn up to ${'$'}100 today\nTotal pay ${'$'}12.00\n6 miles"
        val r = OfferParser.check(screen, 2.0)
        eq(12.0, r.pay)
    }
}

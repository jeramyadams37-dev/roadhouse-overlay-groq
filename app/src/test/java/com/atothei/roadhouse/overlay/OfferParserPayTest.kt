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

    @Test fun sparkCardValueFirstLayout() {
        // Real Spark offer card (Dec 22, Sam's Club): the headline
        // total is a bare amount on its own line over "Total
        // includes", and the parts print value-first ("$3 estimated
        // tip"). The bug read the $3 tip as the whole pay.
        val screen = """
            Offers
            ${'$'}26.48
            Total includes
            ${'$'}3 estimated tip
            1 point
            ${'$'}5 incentive
            3 stops • 3.2 miles • 48 mins
            ASAP (arrive within 25 mins) • Shopping
            Sam's Club #8215.
            2 drop-offs
            Shopping
            Alcohol
        """.trimIndent()
        val r = OfferParser.check(screen, 2.0)
        eq(26.48, r.pay) // NOT 3.00 — the tip is not the total
        eq(3.0, r.breakdown.tip); eq(5.0, r.breakdown.incentive)
        eq(26.48, r.breakdown.grandTotal)
        eq(26.48 / 3.2, r.perMile)
        assertEquals(Verdict.TAKE, r.verdict)
        val spoken = OfferParser.speakText(r, "Spark")
        assertTrue(spoken, spoken.contains("tip ${'$'}3.00"))
        assertTrue(spoken, spoken.contains("incentive ${'$'}5.00"))
        assertTrue(spoken, spoken.contains("Grand total ${'$'}26.48"))
    }

    @Test fun sparkCardValueFirstLongHaul() {
        // Real Spark offer card (Dec 22, Walmart Springfield).
        val screen = """
            ${'$'}47.86
            Total includes
            ${'$'}4.72 estimated tip
            2 points
            ${'$'}5 incentive
            2 stops • 22.5 miles • 1 hr, 11 mins
            ASAP (arrive within 25 mins) • Shopping
            Walmart SPRINGFIELD #1602
            1 drop-off
            Shopping
            40-50 lb item
            Bulky item
        """.trimIndent()
        val r = OfferParser.check(screen, 2.0)
        eq(47.86, r.pay) // NOT 4.72 — the tip is not the total
        eq(4.72, r.breakdown.tip); eq(5.0, r.breakdown.incentive)
        eq(47.86, r.breakdown.grandTotal)
        eq(47.86 / 22.5, r.perMile)
    }

    @Test fun parsePayNeverReturnsTheTip() {
        // Fallback path: even with no breakdown recognised, the
        // "estimated" in "estimated tip" must not crown the tip.
        val screen = "${'$'}26.48\nTotal includes\n${'$'}3 estimated tip\n${'$'}5 incentive\n3.2 miles"
        eq(26.48, OfferParser.parsePay(screen))
    }

    @Test fun promoLineIgnored() {
        val screen = "Earn up to ${'$'}100 today\nTotal pay ${'$'}12.00\n6 miles"
        val r = OfferParser.check(screen, 2.0)
        eq(12.0, r.pay)
    }
}

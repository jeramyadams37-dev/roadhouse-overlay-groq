package com.atothei.roadhouse.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v16 audit regressions: Spark $26.16 math that didn't add up. */
class OfferParserAuditTest {
    private fun eq(expected: Double, actual: Double?) =
        assertEquals(expected, actual ?: -1.0, 0.001)

    @Test fun headlineTotalReReadAsBaseNotDoubleCounted() {
        // "Delivery pay" headline is the total; tip/incentive are inside it.
        val screen = """
            Walmart #3210
            Delivery pay ${'$'}26.16
            Estimated total ${'$'}26.16
            Tip ${'$'}8.00
            Incentive ${'$'}5.00
            14.2 miles
            3 stops
            45 min
        """.trimIndent()
        val r = OfferParser.check(screen, 2.0)
        eq(26.16, r.pay) // NOT 39.16
        assertNull(r.breakdown.base)
        eq(8.0, r.breakdown.tip); eq(5.0, r.breakdown.incentive)
        eq(26.16 / 14.2, r.perMile)
    }

    @Test fun combinedRowAmountAfterLabel() {
        val screen = "Estimated total ${'$'}26.16 includes incentive ${'$'}5.00\n" +
            "Tip ${'$'}8.00, base pay ${'$'}13.16\n14.2 miles"
        val r = OfferParser.check(screen, 2.0)
        eq(13.16, r.breakdown.base); eq(8.0, r.breakdown.tip)
        eq(5.0, r.breakdown.incentive); eq(26.16, r.pay)
    }

    @Test fun partsOverTotalTrustPrintedTotalAndSuppressBadSpeech() {
        val screen = "Base pay ${'$'}20.00\nTip ${'$'}8.00\nIncentive ${'$'}5.00\n" +
            "Estimated total ${'$'}26.16\n14.2 miles"
        val r = OfferParser.check(screen, 2.0)
        eq(26.16, r.pay) // NOT max(total, sum) = 33.00
        val spoken = OfferParser.speakText(r, "Spark")
        assertTrue(spoken, !spoken.contains("Base ${'$'}20.00"))
        assertTrue(spoken, spoken.contains("Grand total ${'$'}26.16"))
    }

    @Test fun groceryOrderTotalIsNotDriverPay() {
        val screen = "Walmart #3210\nOrder total ${'$'}112.40\n" +
            "Estimated total ${'$'}26.16\nBase pay ${'$'}13.16\nTip ${'$'}8.00\n" +
            "Incentive ${'$'}5.00\n14.2 miles"
        val r = OfferParser.check(screen, 2.0)
        eq(26.16, r.pay)
    }

    @Test fun stackedTotalDoesNotGlueToComponentAmount() {
        // Total label with no stacked value; next lines are components.
        val screen = "Estimated total\nBase pay\n${'$'}13.16\nTip\n${'$'}8.00\n" +
            "Incentive\n${'$'}5.00\n14.2 miles"
        val r = OfferParser.check(screen, 2.0)
        eq(13.16, r.breakdown.base); eq(26.16, r.pay)
    }

    @Test fun bareDistanceAndAwayLinesDoNotBeatTripMiles() {
        val screen = "Estimated total ${'$'}26.16\nDistance 0.6 mi\n" +
            "Walmart #3210\n0.8 mi away\n14.2 miles\n3 stops\n45 min"
        val r = OfferParser.check(screen, 2.0)
        eq(14.2, r.miles); eq(26.16 / 14.2, r.perMile)
        assertEquals(Verdict.SKIP, r.verdict)
    }

    @Test fun batchPerStopMilesSumWhenNoTripTotal() {
        val screen = """
            Spark batch
            Estimated total ${'$'}26.16
            Stop 1
            409 North Main Street
            4.1 mi
            Stop 2
            1220 South Fifth Street
            5.3 mi
            Stop 3
            88 West Oak Avenue
            4.8 mi
        """.trimIndent()
        val r = OfferParser.checkBatch(screen, 2.0)
        assertTrue(r.isBatch)
        eq(14.2, r.miles) // sum of stops, NOT largest stop 5.3
        eq(26.16 / 14.2, r.perMile)
    }

    @Test fun batchSanityHoldNotResurrected() {
        val screen = """
            Estimated total ${'$'}41.00
            Stop 1
            409 North Main Street
            0.3 mi
            Stop 2
            1220 South Fifth Street
            0.3 mi
        """.trimIndent()
        val r = OfferParser.checkBatch(screen, 2.0)
        assertNull(r.perMile)
        assertEquals(Verdict.UNKNOWN, r.verdict)
    }

    @Test fun centRoundedPerMileMatchesSpokenFloor() {
        // 26.16 / 13.1 = 1.9969... spoken "$2.00 a mile"
        val r = OfferParser.check("Estimated total ${'$'}26.16\n13.1 miles", 2.0)
        assertEquals(Verdict.TAKE, r.verdict)
        val spoken = OfferParser.speakText(r, "Spark")
        assertTrue(spoken, spoken.contains("${'$'}2.00 a mile"))
        assertTrue(spoken, spoken.contains("Above your ${'$'}2.00 floor"))
    }

    @Test fun gpsLegsUseDeliveryLegNotScreenTotal() {
        // Screen legs already sum to 17.0; GPS deadhead replaces the
        // screen to-store leg, it must not stack on the 17.0 total.
        val r = OfferParser.check(
            "Estimated total ${'$'}35.00\n3.2 mi to store\nDelivery distance 13.8 mi", 2.0)
        eq(17.0, r.miles); eq(13.8, r.milesBreakdown.delivery)
        val legs = Stores.legVerdictForPlatform(
            "spark", r.pay, 4.0, r.milesBreakdown.delivery, 2.0)
        eq(17.8, legs!!.total) // 4.0 GPS + 13.8 delivery, NOT 4.0 + 17.0
    }
}

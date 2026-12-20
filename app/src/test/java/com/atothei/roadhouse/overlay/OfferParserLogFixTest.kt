package com.atothei.roadhouse.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v17 regressions from the real Dec 19 2026 offer log. */
class OfferParserLogFixTest {
    private fun eq(expected: Double, actual: Double?) =
        assertEquals(expected, actual ?: -1.0, 0.001)

    @Test fun sparkHeadlineEqualsTipIsTotalNotTip() {
        // Log: tip 16.24, grand 16.24, base null.
        val screen = "Walmart\nEstimated total \$16.24 includes tip\n9.8 miles"
        val r = OfferParser.check(screen, 2.0)
        eq(16.24, r.pay); assertNull(r.breakdown.tip); assertNull(r.breakdown.base)
        assertTrue(!OfferParser.speakText(r, "Spark").contains("tip \$16.24"))
    }

    @Test fun sparkStackedTipEqualToTotalDropped() {
        val screen = "Walmart\nTip\n\$9.75\nEstimated total\n\$9.75\n3.5 miles"
        val r = OfferParser.check(screen, 2.0)
        eq(9.75, r.pay); assertNull(r.breakdown.tip)
    }

    @Test fun sparkTotalPlusIncentiveSpeaksPlusOtherPay() {
        // Log shape: headline total + incentive, "tip" was base+tip.
        val screen = "Walmart\nEstimated total \$20.24\nTip \$16.24\nIncentive \$4.00\n9.8 miles"
        val r = OfferParser.check(screen, 2.0)
        eq(20.24, r.pay); assertNull(r.breakdown.tip); eq(4.0, r.breakdown.incentive)
        val spoken = OfferParser.speakText(r, "Spark")
        assertTrue(spoken, spoken.contains("incentive \$4.00"))
        assertTrue(spoken, spoken.contains("plus other pay"))
    }

    @Test fun genuineTipPlusIncentivePartsKept() {
        // No printed total: parts sum to grand, labels are genuine.
        val screen = "Walmart\nBase pay \$8.24\nTip \$8.00\nIncentive \$4.00\n9.8 miles"
        val r = OfferParser.check(screen, 2.0)
        eq(8.24, r.breakdown.base); eq(8.0, r.breakdown.tip); eq(20.24, r.pay)
    }

    @Test fun fareLabelIsBase() {
        val screen = "Walmart\nFare \$8.24\nTip \$8.00\nEstimated total \$16.24\n9.8 miles"
        val r = OfferParser.check(screen, 2.0)
        eq(8.24, r.breakdown.base); eq(8.0, r.breakdown.tip); eq(16.24, r.pay)
    }

    @Test fun minutesAndItemsAreNotMiles() {
        val r = OfferParser.check(
            "Estimated total \$16.24\n49 min • 9.8 mi\n27 items\n3 stops", 2.0)
        eq(9.8, r.miles)
        val r2 = OfferParser.check("Estimated total \$16.24\n27 items\n49 minutes", 2.0)
        assertNull(r2.miles)
    }

    @Test fun routeCacheKeyIncludesStoreCoords() {
        val a = SavedStore("Schnucks", 39.80, -89.65)
        val b = SavedStore("Schnucks", 39.90, -89.70)
        val c = SavedStore("County Market", 39.80, -89.65)
        assertNotEquals(Stores.routeCacheKey(39.84, -89.60, a),
            Stores.routeCacheKey(39.84, -89.60, b))
        assertNotEquals(Stores.routeCacheKey(39.84, -89.60, a),
            Stores.routeCacheKey(39.84, -89.60, c))
        assertEquals(Stores.routeCacheKey(39.841, -89.601, a),
            Stores.routeCacheKey(39.844, -89.604, a))
    }

    @Test fun firstNamedStoreWinsOverLongerLaterName() {
        val schnucks = SavedStore("Schnucks", 39.80, -89.65)
        val county = SavedStore("County Market", 39.90, -89.70)
        val screen = "Schnucks\n\$9.14\n10.8 mi\nCounty Market"
        val cands = Stores.matchCandidates(screen, listOf(county, schnucks))
        assertEquals(listOf(schnucks), cands)
    }

    @Test fun loggedMilesRoundToOneDecimal() {
        eq(6.1, OfferMemory.round1(6.102128822995763))
        eq(16.9, OfferMemory.round1(16.902128822995763))
    }
}

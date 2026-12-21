package com.atothei.roadhouse.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EarningsAnalyticsTest {

    @Test
    fun profitAndMarginMath() {
        val p = EarningsAnalytics.compute(
            "Today", 4, 120.0, 60.0, 0.14,
            acceptedCount = 1, completedCount = 3
        )
        assertEquals(8.40, p.cost, 0.01)
        assertEquals(111.60, p.profit, 0.01)
        assertEquals(93.0, p.marginPct!!, 0.01)
        assertEquals(2.00, p.perMile!!, 0.001)
        assertEquals(1, p.acceptedCount)
        assertEquals(3, p.completedCount)
    }

    @Test
    fun zeroMilesAndZeroGrossGiveNullRates() {
        val p = EarningsAnalytics.compute("Today", 0, 0.0, 0.0, 0.14)
        assertNull(p.perMile)
        assertNull(p.marginPct)
        assertEquals(0.0, p.profit, 0.001)
    }

    @Test
    fun goalPercent() {
        assertEquals(50, EarningsAnalytics.goalPct(300.0, 600.0) ?: -1)
        assertEquals(175, EarningsAnalytics.goalPct(1054.84, 600.0) ?: -1)
        assertNull(EarningsAnalytics.goalPct(10.0, 0.0))
    }
}

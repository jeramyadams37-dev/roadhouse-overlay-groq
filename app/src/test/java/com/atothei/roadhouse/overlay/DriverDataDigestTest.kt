package com.atothei.roadhouse.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The user-data ask digest (v1.0.19): the Ask feature answers questions
 * about the driver's OWN logged data, not just the current screen. The
 * digest is computed on-device from the delivery log; these tests pin
 * its content with a fixed "today" (2026-12-21, a Monday).
 */
class DriverDataDigestTest {

    private val todayDate = "2026-12-21" // a Monday

    private fun entry(
        date: String,
        pay: Double?,
        miles: Double?,
        platform: String = "Spark",
        status: String? = "completed",
        finalPay: Double? = null,
        time: String = "10:00"
    ) = DeliveryEntry(date, time, platform, pay, miles, null, null, status, finalPay)

    private fun period(gross: Double, miles: Double, count: Int) =
        EarningsAnalytics.compute("P", count, gross, miles, 0.50)

    private fun digest(entries: List<DeliveryEntry>): String =
        DriverDataDigest.build(
            entries,
            period(25.0, 20.0, 2),   // today
            period(120.0, 90.0, 7),  // week
            period(400.0, 300.0, 20),// month
            dailyGoal = 50.0,
            weeklyGoal = 600.0,
            todayDate = todayDate
        )

    @Test
    fun emptyLogGivesEmptyDigest() {
        assertEquals(
            "",
            DriverDataDigest.build(
                emptyList(), period(0.0, 0.0, 0), period(0.0, 0.0, 0), period(0.0, 0.0, 0),
                0.0, 0.0, todayDate
            )
        )
    }

    @Test
    fun digestCarriesPeriodTotalsAndGoals() {
        val out = digest(listOf(entry(todayDate, 12.0, 8.0)))
        assertTrue(out.contains("Today: 2 deliveries, $25.00 gross, 20.0 miles"))
        assertTrue(out.contains("50% of the $50.00 goal"))
        assertTrue(out.contains("20% of the $600.00 goal"))
        assertTrue(out.contains("This month: 20 deliveries, $400.00 gross"))
    }

    @Test
    fun digestAnswersPerDayQuestions() {
        // 2026-12-20 is yesterday relative to the fixed today.
        val out = digest(
            listOf(
                entry("2026-12-20", 10.0, 5.0),
                entry("2026-12-20", 15.0, 7.5, platform = "DoorDash")
            )
        )
        assertTrue(out.contains("2026-12-20: 2 deliveries, $25.00 gross, 12.5 miles."))
        assertTrue(out.contains("2026-12-19: no deliveries logged."))
    }

    @Test
    fun digestNamesTheBestDeliveryUsingFinalPay() {
        val out = digest(
            listOf(
                entry(todayDate, 12.0, 8.0),
                entry(todayDate, 20.0, 9.0, finalPay = 26.50)
            )
        )
        assertTrue(out.contains("Best delivery today: $26.50 on Spark"))
        assertTrue(out.contains("Best delivery this week: $26.50 on Spark"))
    }

    @Test
    fun digestListsRecentEntriesNewestFirst() {
        val out = digest(
            listOf(
                entry("2026-12-20", 10.0, 5.0, time = "09:00"),
                entry(todayDate, 12.0, 8.0, time = "11:30")
            )
        )
        val recent = out.substringAfter("Most recent deliveries:")
        assertTrue(recent.indexOf("11:30") < recent.indexOf("09:00"))
    }

    @Test
    fun digestStaysCompact() {
        val many = (1..60).map { entry(todayDate, 10.0 + it, 5.0, time = "1%02d:00".format(it % 10)) }
        assertTrue(digest(many).length <= 3000)
    }
}

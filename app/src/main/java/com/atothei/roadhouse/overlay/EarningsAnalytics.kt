package com.atothei.roadhouse.overlay

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class PeriodEarnings(
    val label: String,
    val count: Int,
    val gross: Double,
    val miles: Double,
    val costPerMile: Double,
    val cost: Double,
    val profit: Double,
    val marginPct: Double?,
    val perMile: Double?,
    val acceptedCount: Int,
    val completedCount: Int
)

/**
 * GigInsight-style earnings analytics for the Earnings screen, computed
 * IN CODE from the local delivery log — never by the model, never sent
 * anywhere. The delivery log only ever contains deliveries the driver
 * took and logged (voice, card, accept-tap, or trip detection); offers
 * that were merely seen live in SeenOffers and are NEVER counted here.
 * Cost = miles x the driver's cost per mile (the Settings override, or
 * fuel price / MPG when unset — the same derivation FuelMath uses). A
 * completed trip counts at the platform's final pay when the app saw it
 * (final_pay in the log entry), otherwise at the accepted/logged value.
 * The log carries no per-trip durations, so no $/hr figure is shown —
 * inventing one would be fabrication.
 */
object EarningsAnalytics {

    /** Pure math, unit-tested. */
    fun compute(
        label: String,
        count: Int,
        gross: Double,
        miles: Double,
        costPerMile: Double,
        acceptedCount: Int = 0,
        completedCount: Int = 0
    ): PeriodEarnings {
        val cost = miles * costPerMile
        val profit = gross - cost
        return PeriodEarnings(
            label = label,
            count = count,
            gross = gross,
            miles = miles,
            costPerMile = costPerMile,
            cost = cost,
            profit = profit,
            marginPct = if (gross > 0.0) profit / gross * 100.0 else null,
            perMile = if (miles > 0.0) gross / miles else null,
            acceptedCount = acceptedCount,
            completedCount = completedCount
        )
    }

    /** Percent of a goal reached (can exceed 100), or null when no goal. */
    fun goalPct(gross: Double, goal: Double): Int? =
        if (goal > 0.0) (gross / goal * 100.0).toInt() else null

    fun period(context: Context, range: EarningsRange): PeriodEarnings {
        val tally = Earnings.tally(context, range)
        val (from, to) = bounds(range)
        var accepted = 0
        var completed = 0
        for (e in DeliveryLog.entries(context)) {
            if (e.date < from || e.date > to) continue
            when (e.status) {
                "accepted" -> accepted++
                "completed" -> completed++
            }
        }
        return compute(
            tally.label, tally.count, tally.totalPay, tally.totalMiles,
            Prefs.getCostPerMile(context), accepted, completed
        )
    }

    /** (fromDate, toDate) as yyyy-MM-dd — mirrors Earnings' bounds. */
    private fun bounds(range: EarningsRange): Pair<String, String> {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val today = fmt.format(Date())
        return when (range) {
            EarningsRange.TODAY -> today to today
            EarningsRange.WEEK -> {
                val cal = Calendar.getInstance().apply { firstDayOfWeek = Calendar.MONDAY }
                cal.set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)
                val monday = fmt.format(cal.time)
                cal.add(Calendar.DAY_OF_YEAR, 6)
                monday to fmt.format(cal.time)
            }
            EarningsRange.MONTH -> {
                val prefix = today.substring(0, 7)
                "$prefix-01" to "$prefix-31"
            }
        }
    }
}

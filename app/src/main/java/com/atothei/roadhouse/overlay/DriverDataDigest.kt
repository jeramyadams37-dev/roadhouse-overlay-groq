package com.atothei.roadhouse.overlay

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * The driver's OWN data, for the Ask feature (v1.0.19).
 *
 * Until now Ask could only see the current screen, so "how much did I
 * make this week?" failed whenever another app was open. This digest is
 * computed ON THE PHONE from the local delivery log (DeliveryLog +
 * EarningsAnalytics — the same code math as the Earnings screen) and is
 * handed to GroqClient.ask as extra context, alongside the screen text.
 *
 * Privacy boundary (locked): the digest travels only where the ask flow
 * already sends context — to the driver's own Groq account, under the
 * driver's own key, as part of a question the driver asked. It is never
 * sent to the RoadHouse backend or anywhere else, and nothing here is
 * stored beyond the log itself. Only the answer-relevant slice is
 * included: period totals, the last 7 days, the best delivery, and the
 * most recent entries — never the whole log.
 */
object DriverDataDigest {

    /** Context-built digest; "" when the log is empty. */
    fun forAsk(context: Context): String {
        val entries = DeliveryLog.entries(context)
        if (entries.isEmpty()) return ""
        return build(
            entries = entries,
            today = EarningsAnalytics.period(context, EarningsRange.TODAY),
            week = EarningsAnalytics.period(context, EarningsRange.WEEK),
            month = EarningsAnalytics.period(context, EarningsRange.MONTH),
            dailyGoal = Prefs.getDailyGoal(context),
            weeklyGoal = Prefs.getWeeklyGoal(context),
            todayDate = DeliveryLog.nowParts().first
        )
    }

    /** Pure formatting + light math over the log; unit-tested. */
    fun build(
        entries: List<DeliveryEntry>,
        today: PeriodEarnings,
        week: PeriodEarnings,
        month: PeriodEarnings,
        dailyGoal: Double,
        weeklyGoal: Double,
        todayDate: String
    ): String {
        if (entries.isEmpty()) return ""
        val sb = StringBuilder()
        sb.append("DRIVER'S OWN LOGGED DATA (computed on this phone from the driver's delivery log; ")
        sb.append("answer questions about the driver's earnings, miles and deliveries from this, ")
        sb.append("even when the current screen shows something else):\n")
        sb.append(periodLine("Today", today, dailyGoal))
        sb.append(periodLine("This week (Mon-Sun)", week, weeklyGoal))
        sb.append(
            "This month: ${month.count} deliveries, ${money(month.gross)} gross, " +
                "${num(month.miles)} miles, ${money(month.profit)} profit after costs.\n"
        )

        // Per-day totals for the last 7 days, newest first — answers
        // "how many miles Tuesday?" / "what did I make yesterday?".
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val cal = Calendar.getInstance()
        val last7 = (0..6).map {
            val d = fmt.format(cal.time)
            cal.add(Calendar.DAY_OF_YEAR, -1)
            d
        }
        sb.append("Last 7 days by day:\n")
        for (day in last7) {
            val dayEntries = entries.filter { it.date == day }
            if (dayEntries.isEmpty()) {
                sb.append("$day: no deliveries logged.\n")
            } else {
                sb.append(
                    "$day: ${dayEntries.size} deliveries, ${money(dayEntries.sumOf { effPay(it) })} gross, " +
                        "${num(dayEntries.sumOf { it.miles ?: 0.0 })} miles.\n"
                )
            }
        }

        // Best single delivery today and this week.
        val monday = mondayOf(todayDate)
        bestLine(entries.filter { it.date == todayDate }, "today")?.let { sb.append(it) }
        bestLine(entries.filter { it.date >= monday && it.date <= todayDate }, "this week")?.let { sb.append(it) }

        // Most recent entries, newest first.
        sb.append("Most recent deliveries:\n")
        for (e in entries.takeLast(8).asReversed()) {
            sb.append(
                "${e.date} ${e.time} ${e.platform}: ${e.pay?.let { money(effPay(e)) } ?: "pay unknown"}" +
                    (e.miles?.let { ", ${num(it)} mi" } ?: "") +
                    (e.status?.let { ", $it" } ?: "") + ".\n"
            )
        }
        return sb.toString().trim()
    }

    private fun periodLine(label: String, p: PeriodEarnings, goal: Double): String {
        val goalPart = EarningsAnalytics.goalPct(p.gross, goal)?.let { pct ->
            " (${pct}% of the ${money(goal)} goal)"
        } ?: ""
        return "$label: ${p.count} deliveries, ${money(p.gross)} gross, ${num(p.miles)} miles, " +
            "${money(p.cost)} costs, ${money(p.profit)} profit" +
            (p.perMile?.let { ", ${money(it)}/mile" } ?: "") + "$goalPart.\n"
    }

    private fun bestLine(entries: List<DeliveryEntry>, whenLabel: String): String? {
        val best = entries.filter { it.pay != null }.maxByOrNull { effPay(it) } ?: return null
        return "Best delivery $whenLabel: ${money(effPay(best))} on ${best.platform}" +
            (best.miles?.let { ", ${num(it)} miles" } ?: "") +
            (best.address?.let { ", to $it" } ?: "") + ".\n"
    }

    /** Monday (yyyy-MM-dd) of the week containing the given date. */
    private fun mondayOf(date: String): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val cal = Calendar.getInstance().apply { firstDayOfWeek = Calendar.MONDAY }
        cal.time = try {
            fmt.parse(date) ?: Date()
        } catch (e: Exception) {
            Date()
        }
        cal.set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)
        return fmt.format(cal.time)
    }

    /** What a delivery actually paid: final pay when the app saw it. */
    private fun effPay(e: DeliveryEntry): Double = e.finalPay ?: e.pay ?: 0.0

    private fun money(v: Double): String = "$" + String.format(Locale.US, "%.2f", v)
    private fun num(v: Double): String = String.format(Locale.US, "%.1f", v)
}

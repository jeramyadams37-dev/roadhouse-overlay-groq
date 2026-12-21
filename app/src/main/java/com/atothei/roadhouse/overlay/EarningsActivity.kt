package com.atothei.roadhouse.overlay

import android.graphics.Typeface
import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.util.Locale

/**
 * Earnings screen (v18) — GigInsight-style numbers for today and this
 * week, computed on-device from the delivery log by EarningsAnalytics:
 * gross, miles, cost (miles x cost per mile), profit, margin, $/mile,
 * and the weekly goal bar. Only deliveries the driver took and logged
 * count; offers that were merely seen never do. Accepted trips count
 * at the offer value, completed trips at the platform's final pay when
 * the app saw it. Nothing is sent anywhere. Reached from the
 * MainActivity "Earnings" button.
 */
class EarningsActivity : AppCompatActivity() {

    private lateinit var root: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val scroll = ScrollView(this)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 36, 36, 36)
        }
        scroll.addView(root)
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        root.removeAllViews()
        root.addView(TextView(this).apply {
            text = "Earnings"
            textSize = 26f
            setTypeface(typeface, Typeface.BOLD)
        })
        root.addView(body(
            "From your delivery log on this phone — deliveries you took and logged. " +
                "Accepted trips count at the offer value; completed trips count at the app's " +
                "final pay when it was seen. Offers you only saw are never counted. " +
                "Nothing leaves this phone."
        ))

        val today = EarningsAnalytics.period(this, EarningsRange.TODAY)
        root.addView(sectionTitle("Today"))
        if (today.count == 0) {
            root.addView(body("Nothing logged today yet. Log a delivery and it shows up here."))
        } else {
            root.addView(bigMoney(today.gross))
            root.addView(body(statsText(today)))
            statusText(today)?.let { root.addView(body(it)) }
        }
        val dailyGoal = Prefs.getDailyGoal(this)
        if (dailyGoal > 0.0) {
            root.addView(goalBlock("Daily goal", today.gross, dailyGoal))
        }

        val week = EarningsAnalytics.period(this, EarningsRange.WEEK)
        root.addView(sectionTitle("This week"))
        if (week.count == 0) {
            root.addView(body("Nothing logged this week yet."))
        } else {
            root.addView(bigMoney(week.gross))
            root.addView(body(statsText(week)))
            statusText(week)?.let { root.addView(body(it)) }
        }
        root.addView(goalBlock("Weekly goal", week.gross, Prefs.getWeeklyGoal(this)))
    }

    private fun sectionTitle(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 20f
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, 36, 0, 8)
    }

    private fun bigMoney(amount: Double): TextView = TextView(this).apply {
        text = "$%.2f".format(Locale.US, amount)
        textSize = 34f
        setTypeface(typeface, Typeface.BOLD)
    }

    private fun body(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 16f
        setPadding(0, 8, 0, 8)
    }

    private fun statsText(p: PeriodEarnings): String {
        val noun = if (p.count == 1) "delivery" else "deliveries"
        val sb = StringBuilder()
        sb.append("${p.count} $noun · ${"%.1f".format(Locale.US, p.miles)} miles\n")
        sb.append(
            "Cost ${"$%.2f".format(Locale.US, p.cost)} " +
                "(at ${"$%.3f".format(Locale.US, p.costPerMile)}/mi)\n"
        )
        sb.append("Profit ${"$%.2f".format(Locale.US, p.profit)}")
        if (p.marginPct != null) {
            sb.append(" · margin ${"%.0f".format(Locale.US, p.marginPct)}%")
        }
        if (p.perMile != null) {
            sb.append("\n${"$%.2f".format(Locale.US, p.perMile)}/mile gross")
        }
        return sb.toString()
    }

    private fun statusText(p: PeriodEarnings): String? {
        val parts = mutableListOf<String>()
        if (p.acceptedCount > 0) parts.add("${p.acceptedCount} accepted, in progress")
        if (p.completedCount > 0) parts.add("${p.completedCount} completed")
        return if (parts.isEmpty()) null else parts.joinToString(" · ")
    }

    /** GigInsight-style goal bar: "Gross $X / $Y" + bar + % line. */
    private fun goalBlock(label: String, gross: Double, goal: Double): LinearLayout {
        val block = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 16, 0, 8)
        }
        val pct = EarningsAnalytics.goalPct(gross, goal)
        block.addView(TextView(this).apply {
            text = if (pct != null) {
                "$label — Gross ${"$%.2f".format(Locale.US, gross)} / ${"$%.2f".format(Locale.US, goal)}"
            } else {
                "$label — not set"
            }
            textSize = 17f
            setTypeface(typeface, Typeface.BOLD)
        })
        if (pct != null) {
            block.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progress = pct.coerceIn(0, 100)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = 8; bottomMargin = 4 }
            })
            block.addView(TextView(this).apply {
                text = if (gross >= goal) {
                    "Goal achieved · $pct% · ${"$%.2f".format(Locale.US, gross - goal)} over"
                } else {
                    "$pct% of your goal · ${"$%.2f".format(Locale.US, goal - gross)} to go"
                }
                textSize = 16f
            })
        }
        return block
    }
}

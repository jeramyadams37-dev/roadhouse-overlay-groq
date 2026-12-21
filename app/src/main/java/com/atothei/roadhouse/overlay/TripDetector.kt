package com.atothei.roadhouse.overlay

import android.content.Context
import java.util.Locale

enum class TripSignalKind { ACCEPTED, TRIP_STARTED, COMPLETED, NONE }

data class TripSignal(
    val kind: TripSignalKind,
    val finalPay: Double?,
    /**
     * True when acceptance was inferred from a trip-in-progress screen
     * rather than an explicit "accepted" line — the log announcement
     * labels those estimated, never certain.
     */
    val estimated: Boolean
)

/**
 * Accepted / completed trip detection from delivery-app SCREEN TEXT —
 * the same text the accessibility reader already reads on window
 * changes. It only ever READS. It never taps, accepts, or declines
 * anything, in any app, ever.
 *
 * Signals, strongest first:
 * 1. The driver's own Accept tap (ScreenReaderService.onAcceptTap,
 *    opt-in) — not handled here; it already logs at the offer value
 *    with status "accepted".
 * 2. Explicit acceptance wording on screen ("you've accepted this
 *    delivery", "order accepted", …) → the freshest still-UNKNOWN seen
 *    offer for that platform (within 45 minutes) is logged as accepted
 *    at its offer (grand total) value and marked TOOK.
 * 3. Trip-in-progress wording ("start trip", "start shopping",
 *    "heading to the store", …) → same logging, but announced as
 *    ESTIMATED, because the wording proves a trip is running, not
 *    which offer it was; the match is the freshest unknown offer and
 *    the driver can correct it in Review offers / the delivery log.
 * 4. Completion wording ("delivery complete", "trip summary", "you
 *    earned $X", …) → the open accepted entry for that platform is
 *    marked completed; when an earned/final amount is readable on the
 *    completion screen it replaces the accepted value in earnings
 *    (final_pay), otherwise the accepted value stands.
 *
 * No match, no log — the same never-guess discipline as the rest of
 * the app. An already-open accepted trip blocks a second acceptance
 * for that platform, so a stacked offer shown mid-trip (which can
 * carry trip wording from the running trip) can't be logged as a
 * second acceptance.
 */
object TripDetector {

    private const val ACCEPT_WINDOW_MS = 45L * 60L * 1000L

    private val acceptedPhrases = listOf(
        "you've accepted", "you have accepted", "you accepted",
        "offer accepted", "order accepted", "batch accepted",
        "trip accepted", "accepted this offer", "accepted this batch",
        "accepted this order", "accepted this delivery",
        "acceptance confirmed"
    )

    private val tripStartedPhrases = listOf(
        "start trip", "trip started", "start shopping", "go to store",
        "heading to the store", "heading to store", "navigate to store",
        "arrived at the store", "at the store", "picked up the order",
        "order picked up", "heading to the customer",
        "on the way to the customer", "delivering to"
    )

    private val completedPhrases = listOf(
        "delivery complete", "delivery completed",
        "trip complete", "trip completed",
        "order complete", "order completed",
        "batch complete", "batch completed",
        "dash complete", "dash completed",
        "you've delivered", "you have delivered",
        "delivery summary", "trip summary"
    )

    private val earnedRegex = Regex(
        "(?:you(?:'ve| have)? earned|you made|total earnings|delivery total)" +
            "[:\\s]*\\$?\\s*(\\d+(?:\\.\\d{1,2})?)",
        RegexOption.IGNORE_CASE
    )

    /**
     * Pure classification of one screen's text. Completion is checked
     * first: a summary screen can quote the acceptance ("you accepted
     * this trip at 4:02 PM") and must not be read as a new acceptance.
     */
    fun classify(screenText: String): TripSignal {
        val lower = screenText.lowercase(Locale.US)
        val completed = completedPhrases.any { lower.contains(it) } ||
            lower.contains("you've earned") || lower.contains("you have earned") ||
            lower.contains("you earned")
        if (completed) {
            return TripSignal(TripSignalKind.COMPLETED, extractFinalPay(screenText), estimated = false)
        }
        if (acceptedPhrases.any { lower.contains(it) }) {
            return TripSignal(TripSignalKind.ACCEPTED, null, estimated = false)
        }
        if (tripStartedPhrases.any { lower.contains(it) }) {
            return TripSignal(TripSignalKind.TRIP_STARTED, null, estimated = true)
        }
        return TripSignal(TripSignalKind.NONE, null, estimated = false)
    }

    /** Final paid amount from a completion screen, or null if not shown. */
    fun extractFinalPay(screenText: String): Double? {
        val m = earnedRegex.find(screenText) ?: return null
        return m.groupValues[1].toDoubleOrNull()?.takeIf { it > 0.0 && it < 1000.0 }
    }

    /**
     * Apply a classified signal to the logs. Returns a short line for
     * the overlay to speak/show, or null when nothing was logged
     * (no match — never guess).
     */
    fun apply(context: Context, packageName: String, signal: TripSignal): String? {
        val tag = Platforms.tag(packageName)
        if (tag == "unknown") return null
        return when (signal.kind) {
            TripSignalKind.ACCEPTED -> applyAccepted(context, tag, estimated = false)
            TripSignalKind.TRIP_STARTED -> applyAccepted(context, tag, estimated = true)
            TripSignalKind.COMPLETED -> applyCompleted(context, tag, signal.finalPay)
            TripSignalKind.NONE -> null
        }
    }

    private fun applyAccepted(context: Context, tag: String, estimated: Boolean): String? {
        // Already on a trip for this platform: never stack a second
        // acceptance on top of it.
        if (DeliveryLog.openEntry(context, tag) != null) return null
        val now = System.currentTimeMillis()
        val candidate = SeenOffers.offers(context).lastOrNull {
            it.platform == tag && it.outcome == OfferOutcome.UNKNOWN &&
                now - it.createdAtMs in 0 until ACCEPT_WINDOW_MS
        } ?: return null
        val pay = candidate.grandTotal ?: candidate.pay
        val (date, time) = DeliveryLog.nowParts()
        val entry = DeliveryEntry(
            date, time, tag, pay, candidate.miles, candidate.perMile,
            candidate.address, status = "accepted"
        )
        return when (DeliveryLog.appendIfNew(context, entry)) {
            DeliveryLog.LogResult.LOGGED -> {
                SeenOffers.markOutcome(context, candidate.id, OfferOutcome.TOOK)
                val payPart = if (pay != null) "$%.2f".format(Locale.US, pay) else "unknown pay"
                val name = Platforms.displayFromTag(tag)
                if (estimated) {
                    "Trip started — logged the $payPart $name offer as accepted, " +
                        "estimated from the trip screen."
                } else {
                    "Accepted — the $payPart $name offer is in your log. " +
                        "It updates to final pay when the trip completes."
                }
            }
            DeliveryLog.LogResult.ALREADY_LOGGED -> {
                // Accept-tap or voice got there first; still resolve
                // the seen offer so it leaves the review list.
                SeenOffers.markOutcome(context, candidate.id, OfferOutcome.TOOK)
                null
            }
            DeliveryLog.LogResult.FAILED -> null
        }
    }

    private fun applyCompleted(context: Context, tag: String, finalPay: Double?): String? {
        val done = DeliveryLog.completeOpen(context, tag, finalPay) ?: return null
        SeenOffers.offers(context).lastOrNull {
            it.platform == tag && it.outcome == OfferOutcome.TOOK
        }?.let { SeenOffers.markOutcome(context, it.id, OfferOutcome.COMPLETED) }
        val name = Platforms.displayFromTag(tag)
        val effective = finalPay ?: done.pay
        val payPart = if (effective != null) "$%.2f".format(Locale.US, effective) else "unknown pay"
        return if (finalPay != null) {
            "$name delivery complete — final pay $payPart is in your earnings."
        } else {
            "$name delivery complete — counted at the accepted $payPart."
        }
    }
}

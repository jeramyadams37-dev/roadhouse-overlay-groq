package com.atothei.roadhouse.overlay

import java.util.Locale

/** Verdict from the in-code $/mile math. The model never decides this. */
enum class Verdict { TAKE, SKIP, UNKNOWN }

/**
 * Pay broken into its parts. grandTotal is what the driver actually
 * gets: base + tip + incentive. When the screen prints an estimated
 * total AND breakdown lines, the total already includes the parts —
 * it is used as the grand total, never added on top (no double-count).
 * totalOnly = screen showed only a total, no breakdown lines.
 * partial = only some parts shown (e.g. base with no tip line).
 */
data class PayBreakdown(
    val base: Double? = null,
    val tip: Double? = null,
    val incentive: Double? = null,
    val grandTotal: Double? = null,
    val totalOnly: Boolean = false,
    val partial: Boolean = false
) {
    val hasBreakdown: Boolean get() = base != null || tip != null || incentive != null
}

/**
 * Miles split into legs, only when the screen labels them.
 * toStore = current location to pickup (deadhead), delivery = store to
 * customer, total = whole trip the verdict is figured on. A leg is
 * derived (total minus the other leg) only when total itself is
 * explicitly labelled total/trip; unlabeled figures are never split
 * by guessing. All null = screen showed one miles figure, as before.
 */
data class MilesBreakdown(
    val toStore: Double? = null,
    val delivery: Double? = null,
    val total: Double? = null
) {
    val hasLegs: Boolean get() = toStore != null || delivery != null
}

data class OfferResult(
    val pay: Double?,
    val miles: Double?,
    val perMile: Double?,
    val address: String?,
    val verdict: Verdict,
    val floor: Double,
    val note: String,
    val breakdown: PayBreakdown = PayBreakdown(),
    val milesBreakdown: MilesBreakdown = MilesBreakdown()
)

/** One stop of a batch: address plus whatever the screen gives for it. */
data class BatchStop(
    val address: String,
    val miles: Double?,
    val pay: Double?
)

/** Batch-aware result. A single-stop offer is a batch of one stop. */
data class BatchResult(
    val pay: Double?,
    val miles: Double?,
    val perMile: Double?,
    val address: String?,
    val verdict: Verdict,
    val floor: Double,
    val note: String,
    val isBatch: Boolean,
    val stops: List<BatchStop>,
    val breakdown: PayBreakdown = PayBreakdown(),
    val milesBreakdown: MilesBreakdown = MilesBreakdown()
)

/**
 * Parses pay, miles and a delivery address out of raw screen text.
 * All math happens here, in code — never by the model — so the verdict is
 * exact and auditable. If the screen is ambiguous, the result says so
 * instead of guessing.
 */
object OfferParser {

    /** Above this $/mile the miles read is wrong, not a great offer. */
    const val MAX_SANE_PER_MILE = 10.0

    private val moneyRegex =
        Regex("""\$(\d{1,3}(?:,\d{3})*(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)""")
    private val milesRegex =
        Regex("""(\d+(?:\.\d+)?)\s*(?:miles|mi)(?![A-Za-z])""", RegexOption.IGNORE_CASE)
    private val payLabelRegex =
        Regex("""(total|pay|earn|payout|guaranteed|estimated)""", RegexOption.IGNORE_CASE)
    private val milesLabelRegex =
        Regex("""(total|trip)""", RegexOption.IGNORE_CASE)

    private val streetSuffix =
        """(?:Street|St|Avenue|Ave|Road|Rd|Boulevard|Blvd|Lane|Ln|Drive|Dr|Court|Ct|Way|Place|Pl|Highway|Hwy|Circle|Cir|Terrace|Ter|Parkway|Pkwy|Trail|Trl|Loop|Square|Sq)"""
    // House number must be followed by a capitalised word (street names are
    // capitalised; "32 min" or "5 miles" are not addresses). City is capped
    // at 3 words so the match cannot swallow the rest of the screen.
    private val addressRegex = Regex(
        """\b\d{1,6}\s+(?=[A-Z0-9])(?:[A-Za-z0-9.'-]+\s+){0,4}?$streetSuffix\b(?:\s*,?\s*[A-Za-z][A-Za-z.'-]*(?:\s+[A-Za-z][A-Za-z.'-]*){0,2})?(?:\s*,?\s*[A-Z]{2}\s*\d{5}(?:-\d{4})?)?"""
    )

    fun check(screenText: String, floor: Double): OfferResult {
        val parsed = parseBreakdown(screenText)
        // pay = GRAND total (base+tip+incentive). Verdict/$-per-mile are
        // always on the grand total, never on base alone.
        val pay = parsed.grandTotal ?: parsePay(screenText)
        val breakdown = if (parsed.grandTotal == null && pay != null) {
            PayBreakdown(grandTotal = pay, totalOnly = true)
        } else parsed
        val milesBreakdown = parseMilesBreakdown(screenText)
        val miles = milesBreakdown.total ?: parseMiles(screenText)
        val rawPerMile = if (pay != null && miles != null && miles > 0) pay / miles else null
        // Miles sanity: a tiny miles read (distance-to-store, flicker) paired
        // with real pay gives impossible $/mile ($43-$68/mi seen in the log).
        // Hold the verdict instead of a confident fake TAKE.
        val milesUnclear = rawPerMile != null &&
            (rawPerMile > MAX_SANE_PER_MILE || (miles!! < 1.0 && pay!! > 15.0))
        val perMile = if (milesUnclear) null else rawPerMile
        val address = parseAddress(screenText.replace('\n', ' '))
        val verdict = when {
            perMile == null -> Verdict.UNKNOWN
            // Compare at spoken cent precision: $1.996/mi is spoken
            // "$2.00 a mile" and must not then say "below your $2.00 floor".
            Math.round(perMile * 100.0) / 100.0 >= floor -> Verdict.TAKE
            else -> Verdict.SKIP
        }
        val note = when {
            milesUnclear ->
                "Miles unclear on this screen — the reading looks too short for the pay. Check the trip miles before deciding."
            pay == null && miles == null ->
                "I can't see a pay amount or miles on this screen. Open the offer first, then check again."
            pay == null -> "I can see the miles but not the pay on this screen."
            miles == null -> "I can see the pay but not the miles on this screen."
            else -> ""
        }
        return OfferResult(pay, miles, perMile, address, verdict, floor, note, breakdown,
            milesBreakdown.copy(total = miles))
    }

    private fun money(v: Double?): String = "$%.2f".format(Locale.US, v)

    /** "Base $18.00, tip $12.00, incentive $5.00. " — only parts shown. */
    fun breakdownSpeech(b: PayBreakdown): String {
        if (!b.hasBreakdown) return ""
        val sum = listOfNotNull(b.base, b.tip, b.incentive).sum()
        // Parts that add up to MORE than the grand total are a misread
        // (headline total re-read as a part). Never speak math that
        // doesn't add up — grand total alone is honest.
        if (b.grandTotal != null && sum > b.grandTotal + 0.51) return ""
        val parts = mutableListOf<String>()
        if (b.base != null) parts.add("Base ${money(b.base)}")
        if (b.tip != null) parts.add("tip ${money(b.tip)}")
        if (b.incentive != null) parts.add("incentive ${money(b.incentive)}")
        if (b.grandTotal != null && b.grandTotal > sum + 0.51) parts.add("plus other pay")
        return parts.joinToString(", ") + ". "
    }

    /**
     * "3.2 miles to store, 13.8 delivery miles, 17.0 total miles" —
     * only the legs the screen actually labelled (or safely derived
     * from a labelled total). Empty when no legs were shown, so the
     * plain announcement is unchanged. A leg at/over the total is a
     * misread and is dropped rather than spoken.
     */
    fun milesSpeech(mb: MilesBreakdown): String {
        val total = mb.total ?: return ""
        val parts = mutableListOf<String>()
        if (mb.toStore != null && mb.toStore > 0.0 && mb.toStore < total) {
            parts.add("${"%.1f".format(Locale.US, mb.toStore)} miles to store")
        }
        if (mb.delivery != null && mb.delivery > 0.0 && mb.delivery < total) {
            parts.add("${"%.1f".format(Locale.US, mb.delivery)} delivery miles")
        }
        if (parts.isEmpty()) return ""
        parts.add("${"%.1f".format(Locale.US, total)} total miles")
        return parts.joinToString(", ")
    }

    /** Spoken verdict — safe to read aloud while driving. $/mile is on the GRAND total. */
    fun speakText(result: OfferResult, platform: String): String {
        if (result.perMile == null) return result.note
        val milesStr = "%.1f".format(Locale.US, result.miles)
        val perMileStr = money(result.perMile)
        val floorStr = money(result.floor)
        val verdictPart = when (result.verdict) {
            Verdict.TAKE -> "Above your $floorStr floor. Take it."
            Verdict.SKIP -> "Below your $floorStr floor. Skip it."
            Verdict.UNKNOWN -> return result.note
        }
        val b = result.breakdown
        val legs = milesSpeech(result.milesBreakdown)
        val grandPart = when {
            legs.isNotEmpty() && (b.hasBreakdown || b.totalOnly) ->
                "Grand total ${money(result.pay)}. $legs, $perMileStr a mile on total."
            legs.isNotEmpty() ->
                "${money(result.pay)}. $legs, $perMileStr a mile on total."
            b.hasBreakdown ->
                "Grand total ${money(result.pay)} for $milesStr miles, $perMileStr a mile."
            b.totalOnly ->
                "Grand total ${money(result.pay)} for $milesStr miles, $perMileStr a mile. Total only shown, no breakdown."
            else ->
                "${money(result.pay)} for $milesStr miles, $perMileStr a mile."
        }
        return "$platform offer. ${breakdownSpeech(b)}$grandPart $verdictPart"
    }

    /** Spoken verdict for a batch check. Single-stop reads exactly like speakText. */
    fun speakBatchText(result: BatchResult, platform: String): String {
        if (result.perMile == null) return result.note
        if (!result.isBatch) {
            return speakText(
                OfferResult(result.pay, result.miles, result.perMile, result.address, result.verdict, result.floor, result.note, result.breakdown, result.milesBreakdown),
                platform
            )
        }
        val payStr = "$%.2f".format(Locale.US, result.pay)
        val milesStr = "%.1f".format(Locale.US, result.miles)
        val perMileStr = "$%.2f".format(Locale.US, result.perMile)
        val floorStr = "$%.2f".format(Locale.US, result.floor)
        val stopsPart = "${result.stops.size} stops"
        val verdictPart = when (result.verdict) {
            Verdict.TAKE -> "Above your $floorStr floor. Take it."
            Verdict.SKIP -> "Below your $floorStr floor. Skip it."
            Verdict.UNKNOWN -> result.note
        }
        val milesDetail = result.stops.mapNotNull { it.miles }
        val detail = if (milesDetail.size == result.stops.size && milesDetail.size > 1) {
            val joined = milesDetail.dropLast(1).joinToString(", ") { "%.1f".format(Locale.US, it) } +
                " and " + "%.1f".format(Locale.US, milesDetail.last())
            " Stops run $joined miles."
        } else {
            ""
        }
        val b = result.breakdown
        val grandWord = if (b.hasBreakdown || b.totalOnly) "grand total " else ""
        val legs = milesSpeech(result.milesBreakdown.copy(total = result.miles))
        return if (legs.isNotEmpty()) {
            "$platform batch: $stopsPart. ${breakdownSpeech(b)}${grandWord}$payStr. $legs, $perMileStr a mile on total. $verdictPart$detail"
        } else {
            "$platform batch: $stopsPart. ${breakdownSpeech(b)}${grandWord}$payStr for $milesStr miles, $perMileStr a mile. $verdictPart$detail"
        }
    }

    // ---- store identity (offer memory + store notes share this key) ----

    private val knownStores = listOf(
        "Sam's Club", "Walmart", "Target", "Kroger", "Meijer", "Aldi",
        "Dollar General", "Dollar Tree", "CVS", "Walgreens", "Best Buy",
        "Lowe's", "Home Depot", "Menards", "Hy-Vee", "Casey's", "Schnucks",
        "County Market", "Jewel-Osco", "Mariano's", "Whole Foods",
        "Amazon Fresh", "Family Dollar", "Rural King", "Tractor Supply"
    )

    /** First known store chain named on the screen, or null. */
    fun parseStoreName(text: String): String? {
        for (line in text.lines()) {
            for (store in knownStores) {
                if (line.contains(store, ignoreCase = true)) return store
            }
        }
        return null
    }

    /** Lowercase, punctuation-free key for matching stores across checks. */
    fun normalizeKey(s: String): String =
        s.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    /**
     * Store key for memory + notes: "store name | street address",
     * whichever parts the screen gives. Empty when the screen names
     * neither a store nor an address — then nothing can match reliably.
     */
    fun storeKey(text: String, platform: String): String {
        val flat = text.replace('\n', ' ')
        val name = parseStoreName(text)
        val address = parseAddress(flat)
        val parts = listOfNotNull(name, address)
        if (parts.isEmpty()) return ""
        return normalizeKey(parts.joinToString(" | "))
    }

    /** Display label for a store: "Walmart — 1234 S 5th St, Springfield, IL" or what exists. */
    fun storeLabel(text: String, platform: String): String {
        val name = parseStoreName(text)
        val address = parseAddress(text.replace('\n', ' '))
        return when {
            name != null && address != null -> "$name — $address"
            name != null -> name
            address != null -> address
            else -> platform
        }
    }

    // ---- batch parsing ----

    private val stopMarkerRegex =
        Regex("""\b(stop|drop-?off|delivery)\s*#?\s*\d+\b""", RegexOption.IGNORE_CASE)

    /**
     * Every distinct street address on the screen, in order, at most 6,
     * each with the line it was found on. Matched PER LINE, not on the
     * flattened text: flattening glues "Stop 1" to the next line's address
     * and the regex then reads the stop number as the house number
     * ("1 1234 S 5th St"). One address per line is how the delivery apps
     * lay the stops out.
     */
    fun parseAddressesWithLines(text: String): List<Pair<Int, String>> {
        val seen = LinkedHashSet<String>()
        val out = mutableListOf<Pair<Int, String>>()
        text.lines().forEachIndexed { idx, line ->
            val m = addressRegex.find(line) ?: return@forEachIndexed
            val a = m.value.trim().trimEnd(',', ' ').replace(Regex("\\s+"), " ")
            if (a.length >= 8 && seen.add(a)) out.add(idx to a)
            if (out.size >= 6) return out
        }
        return out
    }

    /** Every distinct street address on the screen, in order, at most 6. */
    fun parseAddresses(text: String): List<String> =
        parseAddressesWithLines(text).map { it.second }

    /** (line index, miles) for every miles figure on the screen. */
    fun parseMilesList(text: String): List<Pair<Int, Double>> {
        val out = mutableListOf<Pair<Int, Double>>()
        text.lines().forEachIndexed { idx, line ->
            val m = milesRegex.find(line) ?: return@forEachIndexed
            val v = m.groupValues[1].toDoubleOrNull() ?: return@forEachIndexed
            if (v > 0.0 && v <= 500.0) out.add(idx to v)
        }
        return out
    }

    /**
     * Batch-aware check. A batch is 2+ addresses, or 2+ numbered stops.
     * Totals come from the same labelled parsing as check() — the verdict
     * is always on the whole batch (total pay vs total miles vs floor).
     * Per-stop miles come from the miles figure nearest each address;
     * per-stop pay only when the screen prints a separate amount per stop.
     * Anything the screen does not show stays null — never invented.
     */
    fun checkBatch(screenText: String, floor: Double): BatchResult {
        val base = check(screenText, floor)
        val lines = screenText.lines()
        val addressLines = parseAddressesWithLines(screenText)
        val addresses = addressLines.map { it.second }
        val stopMarkers = lines.count { stopMarkerRegex.containsMatchIn(it) }
        val isBatch = addresses.size >= 2 || stopMarkers >= 2
        if (!isBatch) {
            val single = if (addresses.isNotEmpty()) {
                listOf(BatchStop(addresses[0], base.miles, base.pay))
            } else {
                emptyList()
            }
            return BatchResult(base.pay, base.miles, base.perMile, base.address, base.verdict, base.floor, base.note, false, single, base.breakdown, base.milesBreakdown)
        }
        val milesList = parseMilesList(screenText)
        val usedMiles = mutableSetOf<Int>()
        val stops = addressLines.map { (lineIdx, address) ->
            var miles: Double? = null
            // Nearest unused miles figure within 2 lines of the address.
            val nearby = milesList
                .filter { (idx, _) -> idx in (lineIdx - 2)..(lineIdx + 2) && idx !in usedMiles }
                .minByOrNull { (idx, _) -> kotlin.math.abs(idx - lineIdx) }
            if (nearby != null) {
                miles = nearby.second
                usedMiles.add(nearby.first)
            }
            // Per-stop pay only if the same line prints its own amount.
            var pay: Double? = null
            val amounts = moneyRegex.findAll(lines[lineIdx])
                .mapNotNull { it.groupValues[1].replace(",", "").toDoubleOrNull() }
                .filter { it > 0.0 && it <= 500.0 }
                .toList()
            if (amounts.size == 1) pay = amounts[0]
            BatchStop(address, miles, pay)
        }
        val stopMiles = stops.mapNotNull { it.miles }
        val stopSum = if (stopMiles.size == stops.size && stopMiles.size > 1) stopMiles.sum() else null
        // Per-stop miles with no printed trip total: base.miles is just
        // the largest single stop, so the batch total is the stop sum.
        // A printed total (labelled, or >= stop sum) always wins.
        val totalMiles = when {
            base.miles != null && stopSum != null && stopSum > base.miles * 1.2 -> stopSum
            else -> base.miles ?: stopSum
        }
        val rawPerMile = if (base.pay != null && totalMiles != null && totalMiles > 0) {
            base.pay / totalMiles
        } else {
            null
        }
        // Same miles-sanity hold as check(): batch path must not
        // resurrect an impossible $/mile check() already held.
        val milesUnclear = rawPerMile != null &&
            (rawPerMile > MAX_SANE_PER_MILE || (totalMiles!! < 1.0 && base.pay!! > 15.0))
        val perMile = if (milesUnclear) null else rawPerMile
        val verdict = when {
            perMile == null -> Verdict.UNKNOWN
            Math.round(perMile * 100.0) / 100.0 >= floor -> Verdict.TAKE
            else -> Verdict.SKIP
        }
        val note = when {
            milesUnclear ->
                "Miles unclear on this screen — the reading looks too short for the pay. Check the trip miles before deciding."
            base.pay == null && totalMiles == null ->
                "I can't see a pay amount or miles on this screen. Open the offer first, then check again."
            base.pay == null -> "I can see the miles but not the pay on this screen."
            totalMiles == null -> "I can see the pay but not the miles on this screen."
            stops.any { it.miles == null } -> "Per-stop miles aren't all shown separately, so the verdict is on the batch total."
            else -> ""
        }
        return BatchResult(base.pay, totalMiles, perMile, base.address, verdict, floor, note, true, stops, base.breakdown,
            base.milesBreakdown.copy(total = totalMiles))
    }


    // ---- pay breakdown: base + tip + incentive = grand total ----

    private val baseLabelRegex = Regex(
        """\b(base\s*pay|base\s*fare|base|delivery\s*pay|delivery\s*earnings|trip\s*pay|trip\s*fare|order\s*pay|batch\s*pay|guaranteed\s*base|fare)\b""",
        RegexOption.IGNORE_CASE
    )
    private val tipLabelRegex = Regex(
        """\b(customer\s*tip|tip|gratuity)\b""", RegexOption.IGNORE_CASE
    )
    private val incentiveLabelRegex = Regex(
        """\b(incentive|bonus|peak\s*pay|surge|boost|extra\s*pay|promotion|promo\s*pay|special\s*pay)\b""",
        RegexOption.IGNORE_CASE
    )
    private val totalLabelRegex = Regex(
        """\b(estimated\s*total|total\s*pay|total\s*earnings|guaranteed\s*total|grand\s*total|total|you'?ll\s*earn|estimated\s*earnings)\b""",
        RegexOption.IGNORE_CASE
    )

    /** First sane amount on a line, or null. */
    private fun amountOn(line: String): Double? =
        moneyRegex.findAll(line)
            .mapNotNull { it.groupValues[1].replace(",", "").toDoubleOrNull() }
            .firstOrNull { it > 0.0 && it <= 500.0 }

    /**
     * Amount for a label: same line first, else the next line when that
     * line is just an amount (apps often stack label over value).
     * Promo lines ("earn up to $100", "was $x") never count.
     */
    private fun labeledAmount(
        lines: List<String>,
        label: Regex,
        skipLine: (String) -> Boolean = { false },
        restrictIncludes: Boolean = false
    ): Double? {
        for (i in lines.indices) {
            val line = lines[i]
            if (line.contains("up to", ignoreCase = true)) continue
            if (skipLine(line)) continue
            val m = label.find(line) ?: continue
            // Amount AFTER the label, not first on the line: combined
            // rows like "Estimated total $26.16 includes incentive
            // $5.00" or "Tip $8.00, base pay $13.16" otherwise hand
            // every label the first figure on the line.
            val afterLabel = line.substring(m.range.last + 1)
            if (restrictIncludes &&
                Regex("""\binclud\w*\b""", RegexOption.IGNORE_CASE).containsMatchIn(line)
            ) {
                // Part label on an "includes" headline line: only an
                // amount immediately after the label is that part
                // ("includes incentive $5.00", "includes tip $8.00").
                // "includes tip" with no amount, or "includes tip,
                // incentive $5.00", must not hand the headline total
                // (or the next part's amount) to tip — that was the
                // Dec 19 log bug (tip == grand_total). No stacked
                // value either: the next line could be the total.
                val imm = Regex(
                    """^\s*(?:included|including)?\s*[:\-]?\s*\$(\d{1,3}(?:,\d{3})*(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)""",
                    RegexOption.IGNORE_CASE
                ).find(afterLabel)
                val v = imm?.groupValues?.get(1)?.replace(",", "")?.toDoubleOrNull()
                if (v != null && v > 0.0 && v <= 500.0) return v
                continue
            }
            amountOn(afterLabel)?.let { return it }
            // Value-first layout (Spark offer cards, Dec 22): "$3
            // estimated tip", "$5 incentive" — the amount LEADS the
            // line and the label follows it, so there is nothing after
            // the label to take. Accept the amount only when it starts
            // the line and ends before the label begins, so a combined
            // row ("Base pay $18.00 Tip $12.00") can't hand the base
            // figure to the tip label. Never on "includes" headline
            // rows — those keep the restrictIncludes rule above.
            if (!Regex("""\binclud\w*\b""", RegexOption.IGNORE_CASE).containsMatchIn(line)) {
                val lead = Regex(
                    """^\s*\$(\d{1,3}(?:,\d{3})*(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)"""
                ).find(line)
                if (lead != null && lead.range.last < m.range.first) {
                    val v = lead.groupValues[1].replace(",", "").toDoubleOrNull()
                    if (v != null && v > 0.0 && v <= 500.0) return v
                }
            }
            // Stacked value must be the ORIGINAL next line. Filtering
            // lines first (old total search) glued a label to a later
            // component amount and invented a total.
            val next = lines.getOrNull(i + 1)?.trim() ?: continue
            if (next.matches(Regex("""\$[\d,]+(?:\.\d{1,2})?"""))) {
                amountOn(next)?.let { return it }
            }
        }
        return null
    }

    /** Grocery/order values are not driver pay. */
    private fun isOrderValueLine(line: String): Boolean =
        Regex(
            """\b(order|item|items|merchandise|grocery|groceries|subtotal)\b[^$]*\btotal\b|\bsubtotal\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(line)

    /**
     * Parse base/tip/incentive/total lines. Rules, never double-count:
     * - breakdown parts + a total that matches their sum -> grand = total
     * - parts + a bigger total -> grand = total, parts kept as shown
     *   (the difference is something the screen didn't itemise)
     * - parts only -> grand = sum of parts (partial if base-only)
     * - total only -> grand = total, totalOnly
     * - neither -> empty; caller falls back to parsePay as total-only
     */
    fun parseBreakdown(text: String): PayBreakdown {
        val lines = text.lines().filter { it.isNotBlank() }
        // "Estimated total $16.24 includes tip" is the headline, not a
        // tip line (real log Dec 19: tip == grand_total, base null).
        // But "includes incentive $5.00" on the same combined row IS
        // a real part — restrictIncludes accepts only an amount
        // immediately after the part label on such lines.
        var base = labeledAmount(lines, baseLabelRegex, restrictIncludes = true)
        var tip = labeledAmount(lines, tipLabelRegex, restrictIncludes = true)
        var incentive = labeledAmount(lines, incentiveLabelRegex, restrictIncludes = true)
        // Total search keeps original adjacency; component-only lines
        // and grocery order totals never count as driver-pay total.
        // A combined line ("total $26.16 includes incentive $5") is
        // allowed: amount-after-label picks the right figure.
        var total = labeledAmount(lines, totalLabelRegex, skipLine = { line ->
            isOrderValueLine(line) ||
                (totalLabelRegex.find(line)?.let { m ->
                    // label is really a component label, e.g. "base pay"
                    baseLabelRegex.containsMatchIn(line) &&
                        !line.contains("total", ignoreCase = true)
                } ?: false)
        })
        // Headline-total-as-part: a part equal to the printed total
        // while other parts also exist is the total re-read under a
        // part label ("Delivery pay $26.16" + tip + incentive, total
        // $26.16). Drop that part; summing it double-counts.
        if (total != null) {
            val others = listOfNotNull(base, tip, incentive).count { it > 0.0 }
            if (others >= 2) {
                if (base != null && kotlin.math.abs(base!! - total) <= 0.01) base = null
                else if (tip != null && kotlin.math.abs(tip!! - total) <= 0.01) tip = null
                else if (incentive != null && kotlin.math.abs(incentive!! - total) <= 0.01) incentive = null
            }
        }
        // Headline-as-tip (Spark log Dec 19): tip equals the printed
        // total, or tip is the only/largest amount with no base found.
        // That figure is the headline total, not a tip. With an
        // incentive also shown, tip+incentive == headline means the
        // "tip" figure is really base+tip combined — drop the label,
        // keep incentive + "plus other pay", never invent tip=total.
        // No labelled total + incentive present: tip+incentive may be
        // genuine parts summing to grand — do not reclassify then.
        val headline = total ?: if (incentive == null) parsePay(text) else null
        if (tip != null && base == null && headline != null) {
            when {
                kotlin.math.abs(tip!! - headline) <= 0.01 -> {
                    if (total == null) total = tip
                    tip = null
                }
                incentive != null &&
                    kotlin.math.abs(tip!! + incentive!! - headline) <= 0.51 -> {
                    if (total == null) total = headline
                    tip = null
                }
            }
        }
        // Spark offer cards (Dec 22): the headline total is a bare
        // amount on its own line ("$26.48" printed over a separate
        // "Total includes" line) — no label carries an amount, so the
        // labelled total search above finds nothing, and the parts
        // alone would sum to a fake grand total ($8.00 of a $26.48
        // offer). When parts exist but no total was labelled, a
        // larger amount on a non-component line is that printed
        // headline: it wins as the total, and the unitemised
        // difference stays "plus other pay" in the announcement.
        if (total == null) {
            val partSum = listOfNotNull(base, tip, incentive).sum()
            if (partSum > 0.0) {
                val headlineAmt = lines
                    .filter { line ->
                        !line.contains("up to", ignoreCase = true) &&
                            !line.contains("was", ignoreCase = true) &&
                            !isOrderValueLine(line) &&
                            !baseLabelRegex.containsMatchIn(line) &&
                            !tipLabelRegex.containsMatchIn(line) &&
                            !incentiveLabelRegex.containsMatchIn(line)
                    }
                    .mapNotNull { amountOn(it) }
                    .maxOrNull()
                if (headlineAmt != null && headlineAmt > partSum + 0.51) total = headlineAmt
            }
        }
        val parts = listOfNotNull(base, tip, incentive)
        val sum = if (parts.isEmpty()) null else parts.sum()
        return when {
            // Printed total is authoritative. Old maxOf(total, sum)
            // inflated grand total whenever parts were misread high,
            // so spoken parts + grand + $/mile never added up.
            sum != null && total != null ->
                PayBreakdown(base, tip, incentive, grandTotal = total,
                    partial = kotlin.math.abs(total - sum) > 0.51)
            sum != null ->
                PayBreakdown(base, tip, incentive, grandTotal = sum,
                    partial = tip == null && incentive == null)
            total != null ->
                PayBreakdown(grandTotal = total, totalOnly = true)
            else -> PayBreakdown()
        }
    }

    /**
     * Pay = the largest labelled amount on a line mentioning total/pay/earn/
     * payout/guaranteed/estimated, else the largest dollar amount on screen.
     * Lines like "Earn up to $100" are promos, not the offer — skipped.
     */
    fun parsePay(text: String): Double? {
        val labeled = mutableListOf<Double>()
        val all = mutableListOf<Double>()
        for (line in text.lines()) {
            if (line.contains("up to", ignoreCase = true)) continue
            if (line.contains("was", ignoreCase = true)) continue
            if (isOrderValueLine(line)) continue
            for (m in moneyRegex.findAll(line)) {
                val v = m.groupValues[1].replace(",", "").toDoubleOrNull() ?: continue
                if (v <= 0.0 || v > 500.0) continue
                all.add(v)
                // A component line is not a total line: Spark's
                // "$3 estimated tip" matches "estimated" and used to
                // win the labelled set outright, so the fallback read
                // the tip as the whole pay (Dec 22). Tip/incentive
                // lines count toward "all" only, never "labeled".
                if (payLabelRegex.containsMatchIn(line) &&
                    !tipLabelRegex.containsMatchIn(line) &&
                    !incentiveLabelRegex.containsMatchIn(line)
                ) labeled.add(v)
            }
        }
        return labeled.maxOrNull() ?: all.maxOrNull()
    }

    // ---- miles legs: to-store (deadhead) + delivery = total ----

    private val toStoreLabelRegex = Regex(
        """\b(to\s+(the\s+)?store|to\s+pickup|pickup\s+(distance|miles)|pickup\s*:|distance\s+to\s+(store|pickup)|miles\s+to\s+(store|pickup)|store\s+distance|deadhead|drive\s+to\s+(store|pickup))(?![A-Za-z])""",
        RegexOption.IGNORE_CASE
    )
    private val deliveryMilesLabelRegex = Regex(
        """\b(delivery\s+(distance|miles)|delivery\s*:|miles\s+to\s+(customer|delivery|drop-?off)|distance\s+to\s+(customer|delivery|drop-?off)|drop-?off\s+(distance|miles)|to\s+(customer|drop-?off))(?![A-Za-z])""",
        RegexOption.IGNORE_CASE
    )
    private val totalMilesLabelRegex = Regex(
        """\b(total\s+(distance|miles)|trip\s+(distance|miles)|overall\s+(distance|miles)|round\s+trip)\b""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Miles figure for a label: same line ("3.2 mi to store",
     * "Pickup distance: 3.2 mi"), else the next line when that line is
     * just a miles figure (label stacked over value).
     */
    private fun labeledMiles(lines: List<String>, label: Regex): Double? {
        for (i in lines.indices) {
            val labelMatch = label.find(lines[i]) ?: continue
            // Miles figure after the label (combined rows again);
            // fall back to whole line for "3.2 mi to store" form.
            val afterLabel = lines[i].substring(labelMatch.range.last + 1)
            (milesRegex.find(afterLabel) ?: milesRegex.find(lines[i]))?.let { m ->
                val v = m.groupValues[1].toDoubleOrNull()
                if (v != null && v > 0.0 && v <= 500.0) return v
            }
            // "Total miles 17.0" / "17.0 total miles": label carries the
            // unit, value is bare. Never a dollar amount.
            if (lines[i].contains(Regex("""\b(miles|distance)\b""", RegexOption.IGNORE_CASE))) {
                val bare = Regex("""(?<!\$)\b(\d+(?:\.\d+)?)\b""").findAll(afterLabel)
                    .mapNotNull { it.groupValues[1].toDoubleOrNull() }
                    .firstOrNull { it > 0.0 && it <= 500.0 }
                if (bare != null) return bare
            }
            val next = lines.getOrNull(i + 1)?.trim() ?: continue
            // Stacked value: "3.2 mi", or bare decimal "3.2" (a bare
            // integer under a label could be an item count — skip it).
            if (next.matches(Regex("""\d+(?:\.\d+)?\s*(?:mi|miles)""", RegexOption.IGNORE_CASE))) {
                val v = milesRegex.find(next)?.groupValues?.get(1)?.toDoubleOrNull()
                if (v != null && v > 0.0 && v <= 500.0) return v
            }
            if (next.matches(Regex("""\d+\.\d+"""))) {
                val v = next.toDoubleOrNull()
                if (v != null && v > 0.0 && v <= 500.0) return v
            }
        }
        return null
    }

    /**
     * Split miles into to-store / delivery / total from labelled lines.
     * - both legs labelled, no total: total = leg sum (verdict on sum,
     *   so deadhead counts against the offer)
     * - total labelled + one leg: other leg = total - leg, when sane
     * - one leg only, no labelled total: leg kept for the announcement,
     *   total left to parseMiles — the other figure might already be
     *   the whole trip, so it is never added on top by guessing
     * - nothing labelled: empty, plain miles behaviour unchanged
     */
    fun parseMilesBreakdown(text: String): MilesBreakdown {
        val lines = text.lines().filter { it.isNotBlank() }
        val toStore = labeledMiles(lines, toStoreLabelRegex)
        val delivery = labeledMiles(lines, deliveryMilesLabelRegex)
        val total = labeledMiles(lines, totalMilesLabelRegex)
        return when {
            total != null && toStore != null && delivery == null && total > toStore ->
                MilesBreakdown(toStore, total - toStore, total)
            total != null && delivery != null && toStore == null && total > delivery ->
                MilesBreakdown(total - delivery, delivery, total)
            total != null ->
                MilesBreakdown(toStore, delivery, total)
            toStore != null && delivery != null ->
                MilesBreakdown(toStore, delivery, toStore + delivery)
            else ->
                MilesBreakdown(toStore, delivery, null)
        }
    }

    /**
     * Fallback total miles: a total/trip-labelled figure, else the
     * largest unlabeled figure. Leg-labelled lines (to store, delivery
     * distance) never count here — "distance to store 0.6" used to win
     * on the word "distance" and produce impossible $/mile.
     */
    fun parseMiles(text: String): Double? {
        var largest: Double? = null
        for (line in text.lines()) {
            if (toStoreLabelRegex.containsMatchIn(line)) continue
            if (deliveryMilesLabelRegex.containsMatchIn(line)) continue
            // "0.8 mi away" / "2.1 mi from you" is distance TO the
            // store, never the trip. A bare "Distance 0.6 mi" line is
            // likewise not authoritative (old code returned it first
            // and beat the real trip miles further down the card).
            if (Regex("""\b(away|from you)\b""", RegexOption.IGNORE_CASE).containsMatchIn(line)) continue
            // Every figure on the line: "49 min \u2022 9.8 mi" must pick
            // 9.8 (minutes/items/stops are never miles; unit adjacency
            // in milesRegex already rejects "49 min" / "27 items").
            for (m in milesRegex.findAll(line)) {
                val v = m.groupValues[1].toDoubleOrNull() ?: continue
                if (v <= 0.0 || v > 500.0) continue
                if (milesLabelRegex.containsMatchIn(line)) return v
                if (largest == null || v > largest!!) largest = v
            }
            // Unlabeled largest: trip miles beat distance-to-store.
        }
        return largest
    }

    /** First US street address found in the text, or null. */
    fun parseAddress(text: String): String? {
        val m = addressRegex.find(text) ?: return null
        return m.value.trim().trimEnd(',', ' ').replace(Regex("\\s+"), " ")
    }
}

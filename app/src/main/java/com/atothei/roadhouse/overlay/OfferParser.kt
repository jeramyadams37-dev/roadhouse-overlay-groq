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

data class OfferResult(
    val pay: Double?,
    val miles: Double?,
    val perMile: Double?,
    val address: String?,
    val verdict: Verdict,
    val floor: Double,
    val note: String,
    val breakdown: PayBreakdown = PayBreakdown()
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
    val breakdown: PayBreakdown = PayBreakdown()
)

/**
 * Parses pay, miles and a delivery address out of raw screen text.
 * All math happens here, in code — never by the model — so the verdict is
 * exact and auditable. If the screen is ambiguous, the result says so
 * instead of guessing.
 */
object OfferParser {

    private val moneyRegex =
        Regex("""\$(\d{1,3}(?:,\d{3})*(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)""")
    private val milesRegex =
        Regex("""(\d+(?:\.\d+)?)\s*(?:mi|miles)\b""", RegexOption.IGNORE_CASE)
    private val payLabelRegex =
        Regex("""(total|pay|earn|payout|guaranteed|estimated)""", RegexOption.IGNORE_CASE)
    private val milesLabelRegex =
        Regex("""(total|distance|trip|drive)""", RegexOption.IGNORE_CASE)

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
        val miles = parseMiles(screenText)
        val perMile = if (pay != null && miles != null && miles > 0) pay / miles else null
        val address = parseAddress(screenText.replace('\n', ' '))
        val verdict = when {
            perMile == null -> Verdict.UNKNOWN
            perMile >= floor -> Verdict.TAKE
            else -> Verdict.SKIP
        }
        val note = when {
            pay == null && miles == null ->
                "I can't see a pay amount or miles on this screen. Open the offer first, then check again."
            pay == null -> "I can see the miles but not the pay on this screen."
            miles == null -> "I can see the pay but not the miles on this screen."
            else -> ""
        }
        return OfferResult(pay, miles, perMile, address, verdict, floor, note, breakdown)
    }

    private fun money(v: Double?): String = "$%.2f".format(Locale.US, v)

    /** "Base $18.00, tip $12.00, incentive $5.00. " — only parts shown. */
    fun breakdownSpeech(b: PayBreakdown): String {
        if (!b.hasBreakdown) return ""
        val parts = mutableListOf<String>()
        if (b.base != null) parts.add("Base ${money(b.base)}")
        if (b.tip != null) parts.add("tip ${money(b.tip)}")
        if (b.incentive != null) parts.add("incentive ${money(b.incentive)}")
        return parts.joinToString(", ") + ". "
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
        val grandPart = when {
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
                OfferResult(result.pay, result.miles, result.perMile, result.address, result.verdict, result.floor, result.note, result.breakdown),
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
        return "$platform batch: $stopsPart. ${breakdownSpeech(b)}${grandWord}$payStr for $milesStr miles, $perMileStr a mile. $verdictPart$detail"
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
            return BatchResult(base.pay, base.miles, base.perMile, base.address, base.verdict, base.floor, base.note, false, single, base.breakdown)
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
        val totalMiles = base.miles
            ?: stops.mapNotNull { it.miles }.takeIf { it.isNotEmpty() }?.sum()
        val perMile = if (base.pay != null && totalMiles != null && totalMiles > 0) {
            base.pay / totalMiles
        } else {
            null
        }
        val verdict = when {
            perMile == null -> Verdict.UNKNOWN
            perMile >= floor -> Verdict.TAKE
            else -> Verdict.SKIP
        }
        val note = when {
            base.pay == null && totalMiles == null ->
                "I can't see a pay amount or miles on this screen. Open the offer first, then check again."
            base.pay == null -> "I can see the miles but not the pay on this screen."
            totalMiles == null -> "I can see the pay but not the miles on this screen."
            stops.any { it.miles == null } -> "Per-stop miles aren't all shown separately, so the verdict is on the batch total."
            else -> ""
        }
        return BatchResult(base.pay, totalMiles, perMile, base.address, verdict, floor, note, true, stops, base.breakdown)
    }


    // ---- pay breakdown: base + tip + incentive = grand total ----

    private val baseLabelRegex = Regex(
        """\b(base\s*pay|base|delivery\s*pay|trip\s*pay|order\s*pay|batch\s*pay|guaranteed\s*base)\b""",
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
    private fun labeledAmount(lines: List<String>, label: Regex): Double? {
        for (i in lines.indices) {
            val line = lines[i]
            if (line.contains("up to", ignoreCase = true)) continue
            if (!label.containsMatchIn(line)) continue
            amountOn(line)?.let { return it }
            val next = lines.getOrNull(i + 1)?.trim() ?: continue
            if (next.matches(Regex("""\$[\d,]+(?:\.\d{1,2})?"""))) {
                amountOn(next)?.let { return it }
            }
        }
        return null
    }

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
        // Total line must not be a component line ("base pay" is not total).
        val totalLines = lines.filter {
            !baseLabelRegex.containsMatchIn(it) &&
                !tipLabelRegex.containsMatchIn(it) &&
                !incentiveLabelRegex.containsMatchIn(it)
        }
        val base = labeledAmount(lines, baseLabelRegex)
        val tip = labeledAmount(lines, tipLabelRegex)
        val incentive = labeledAmount(lines, incentiveLabelRegex)
        val total = labeledAmount(totalLines, totalLabelRegex)
        val parts = listOfNotNull(base, tip, incentive)
        val sum = if (parts.isEmpty()) null else parts.sum()
        return when {
            sum != null && total != null ->
                PayBreakdown(base, tip, incentive, grandTotal = maxOf(total, sum),
                    partial = total > sum + 0.51)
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
            for (m in moneyRegex.findAll(line)) {
                val v = m.groupValues[1].replace(",", "").toDoubleOrNull() ?: continue
                if (v <= 0.0 || v > 500.0) continue
                all.add(v)
                if (payLabelRegex.containsMatchIn(line)) labeled.add(v)
            }
        }
        return labeled.maxOrNull() ?: all.maxOrNull()
    }

    /** Miles = the amount on a line mentioning total/distance/trip/drive, else the first miles figure. */
    fun parseMiles(text: String): Double? {
        var first: Double? = null
        for (line in text.lines()) {
            val m = milesRegex.find(line) ?: continue
            val v = m.groupValues[1].toDoubleOrNull() ?: continue
            if (v <= 0.0 || v > 500.0) continue
            if (first == null) first = v
            if (milesLabelRegex.containsMatchIn(line)) return v
        }
        return first
    }

    /** First US street address found in the text, or null. */
    fun parseAddress(text: String): String? {
        val m = addressRegex.find(text) ?: return null
        return m.value.trim().trimEnd(',', ' ').replace(Regex("\\s+"), " ")
    }
}

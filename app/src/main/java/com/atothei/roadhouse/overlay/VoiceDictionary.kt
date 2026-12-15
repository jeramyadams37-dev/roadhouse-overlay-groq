package com.atothei.roadhouse.overlay

/**
 * Custom dictionary cleanup (pattern ported from FED Dictate): fix names the
 * recognizer habitually mishears before command matching sees the text.
 * Pure logic — no Android deps — so it is unit-testable off-device.
 *
 * User entries (Settings, one per line):  heard = Correct
 * e.g.  auto hustle = AutoHustle
 */
object VoiceDictionary {

    /** Seeded mishearings -> correct spelling. Keys are lowercase. */
    val SEEDED: Map<String, String> = linkedMapOf(
        "auto hustle" to "AutoHustle",
        "auto-hustle" to "AutoHustle",
        "autohustle" to "AutoHustle",
        "road house" to "RoadHouse",
        "roadhouse" to "RoadHouse",
        "door dash" to "DoorDash",
        "doordash" to "DoorDash",
        "insta cart" to "Instacart",
        "instacart" to "Instacart",
        "spark" to "Spark",
        "face book" to "Facebook",
        "face-book" to "Facebook",
        "facebook" to "Facebook",
        "you tube" to "YouTube",
        "youtube" to "YouTube",
        "whats app" to "WhatsApp",
        "whatsapp" to "WhatsApp",
        "tick tock" to "TikTok",
        "tik tok" to "TikTok",
        "tiktok" to "TikTok",
        "snap chat" to "Snapchat",
        "snapchat" to "Snapchat",
        "insta gram" to "Instagram",
        "instagram" to "Instagram",
        "petersburg" to "Petersburg",
        "greenview" to "Greenview",
        "green view" to "Greenview",
        "riverton" to "Riverton",
        "river ton" to "Riverton"
    )

    /** Parse user lines "heard = Correct". Blank/# lines and junk are skipped. */
    fun parseUserEntries(raw: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (line in raw.lineSequence()) {
            val t = line.trim()
            if (t.isEmpty() || t.startsWith("#")) continue
            val idx = t.indexOf('=')
            if (idx <= 0) continue
            val heard = t.substring(0, idx).trim().lowercase()
            val correct = t.substring(idx + 1).trim()
            if (heard.isNotEmpty() && correct.isNotEmpty()) out[heard] = correct
        }
        return out
    }

    /** Seeded entries, overridden/extended by the user's. */
    fun merged(userRaw: String): Map<String, String> =
        LinkedHashMap(SEEDED).apply { putAll(parseUserEntries(userRaw)) }

    /**
     * Apply whole-word/phrase replacements, case-insensitive, longest key
     * first so "auto hustle" wins over any single-word entry inside it.
     */
    fun apply(text: String, entries: Map<String, String>): String {
        if (text.isBlank() || entries.isEmpty()) return text
        var result = text
        for ((heard, correct) in entries.entries.sortedByDescending { it.key.length }) {
            val pattern = Regex(
                "(?i)(?<![A-Za-z0-9])" + Regex.escape(heard) + "(?![A-Za-z0-9])"
            )
            result = pattern.replace(result, correct)
        }
        return result
    }

    fun clean(text: String, userRaw: String): String = apply(text, merged(userRaw))
}

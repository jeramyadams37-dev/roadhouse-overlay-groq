package com.atothei.roadhouse.overlay

import android.content.Context
import android.content.Intent

/**
 * Voice app switching. v10: any installed app opens by spoken name via
 * PackageManager label matching (not just what's visible on screen),
 * plus "open app drawer". Gig apps keep their exact package map.
 */
object AppSwitcher {

    private val ALLOWED = mapOf(
        "spark" to Platforms.SPARK,
        "doordash" to Platforms.DOORDASH,
        "dash" to Platforms.DOORDASH,
        "instacart" to Platforms.INSTACART
    )

    /** Package for a spoken app name, or null when it is not an allowed app. */
    fun packageFor(spokenName: String): String? {
        val key = spokenName.trim().lowercase()
        if (key.contains("music") || key.contains("spotify") || key.contains("youtube")) {
            return null // Music goes through MusicControl, not a bare launch.
        }
        for ((name, pkg) in ALLOWED) {
            if (key.contains(name)) return pkg
        }
        return null
    }

    /** "open the app drawer" / "show all apps" -> drawer intent. */
    fun drawerIntent(): Intent =
        Intent(Intent.ACTION_ALL_APPS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun isDrawerCommand(lower: String): Boolean =
        lower.contains("app drawer") || lower.contains("show all apps") ||
            lower.contains("show my apps") || lower.contains("all apps")

    /**
     * App names recognised even when the verb got clipped by the
     * recognizer ("open facebook" heard as "d face book"). Display
     * spelling; matching is on the normalized form.
     */
    val KNOWN_APP_NAMES = listOf(
        "Facebook", "Messenger", "Instagram", "WhatsApp", "TikTok",
        "Snapchat", "YouTube", "DoorDash", "Instacart", "Spark",
        "AutoHustle", "RoadHouse", "Gmail", "Chrome", "Maps",
        "Camera", "Settings", "Phone", "Messages", "Termux",
        "Walmart", "Spotify"
    )

    // Prefix fragments left when "open/launch/start" is clipped, plus
    // 1-char junk. Real short words ("my", "in", "to"...) are NOT junk,
    // so casual mentions like "my facebook" never launch anything.
    private val CLIPPED_VERB_FRAGMENTS = setOf(
        "op", "pe", "en", "la", "au", "st", "ta",
        "pen", "ope", "sta", "tar", "lau", "aun"
    )
    private val ALLOWED_SUFFIXES = setOf("", "please", "app", "now", "appplease")

    private fun isJunkPrefix(prefix: String): Boolean =
        prefix.isEmpty() || prefix.length == 1 || prefix in CLIPPED_VERB_FRAGMENTS

    /** Normalized misspellings -> display name ("ticktock" -> TikTok). */
    private val NAME_VARIANTS = mapOf(
        "ticktock" to "TikTok",
        "facebok" to "Facebook",
        "watsapp" to "WhatsApp",
        "utube" to "YouTube"
    )

    /**
     * Clipped-verb open command: a SHORT utterance (<= 4 words) that is
     * just an app name, optionally with a clipped-verb/junk prefix
     * ("d facebook", "pen face book", "op doordash") and/or a polite
     * suffix ("facebook please"). Returns the app display name or null.
     * Questions and longer/casual mentions return null. Pure + tested.
     * [extraLabels] are installed app labels, matched the same way.
     */
    fun clippedOpenAppName(lower: String, extraLabels: List<String> = emptyList()): String? {
        val t = lower.trim()
        if (t.isEmpty() || t.contains("?")) return null
        val words = t.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.size > 4) return null
        if (words.first() in listOf(
                "what", "how", "when", "where", "why", "can", "could",
                "do", "does", "is", "are", "who", "which"
            )
        ) return null
        // Existing non-app commands keep theirs.
        if (listOf("shift", "recording", "journal", "timer", "preshift", "pre shift")
                .any { t.contains(it) }) return null
        val heard = normalize(t)
        if (heard.isEmpty()) return null
        val candidates = (KNOWN_APP_NAMES + extraLabels)
            .filter { normalize(it).length >= 3 }
            .distinctBy { normalize(it) }
            .map { normalize(it) to it } + NAME_VARIANTS.entries.map { it.key to it.value }
        for ((name, display) in candidates.sortedByDescending { it.first.length }) {
            if (heard == name) return display
            val idx = heard.indexOf(name)
            if (idx < 0) continue
            val prefix = heard.substring(0, idx)
            val suffix = heard.substring(idx + name.length)
            if (suffix in ALLOWED_SUFFIXES && isJunkPrefix(prefix)) return display
        }
        return null
    }

    private var cachedLabels: List<String>? = null

    /** Installed launcher labels (cached; apps rarely change mid-shift). */
    fun installedLabels(context: Context): List<String> {
        cachedLabels?.let { return it }
        val labels = installedApps(context).map { it.second }
        cachedLabels = labels
        return labels
    }

    private fun installedApps(context: Context): List<Pair<String, String>> {
        val pm = context.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        return pm.queryIntentActivities(main, 0).map {
            it.activityInfo.packageName to it.loadLabel(pm).toString()
        }.distinctBy { it.first }
    }

    /** Strip the verb: "open google maps please" -> "google maps". */
    fun spokenAppName(command: String): String? {
        // Clipped verb ("d face book") resolves to the app name itself.
        clippedOpenAppName(command.trim().lowercase())?.let { return it.lowercase() }
        var name = command.trim().lowercase()
        for (verb in listOf("open ", "launch ", "start ", "go to ")) {
            val i = name.indexOf(verb)
            if (i >= 0) { name = name.substring(i + verb.length); break }
        }
        name = name.removePrefix("the ").removeSuffix(" app").removeSuffix(" please").trim()
        return name.ifEmpty { null }
    }

    /** Normalize for matching: lowercase alphanumerics only. */
    fun normalize(name: String): String = name.lowercase().filter { it.isLetterOrDigit() }

    /**
     * Best label match for a spoken name among (package, label) pairs.
     * Exact normalized match wins, then label-contains, then
     * spoken-contains-label. Pure + unit-tested.
     */
    fun bestMatch(spoken: String, apps: List<Pair<String, String>>): Pair<String, String>? {
        val want = normalize(spoken)
        if (want.isEmpty()) return null
        apps.firstOrNull { normalize(it.second) == want }?.let { return it }
        apps.firstOrNull { normalize(it.second).contains(want) }?.let { return it }
        return apps.firstOrNull {
            val label = normalize(it.second)
            label.length >= 3 && want.contains(label)
        }
    }

    private fun resolveInstalledApp(context: Context, name: String): Pair<String, String>? {
        val pm = context.packageManager
        val apps = installedApps(context)
        // Known aliases first.
        val alias = when (normalize(name)) {
            "maps", "googlemaps", "navigation" -> "com.google.android.apps.maps"
            "messages", "texts" -> "com.google.android.apps.messaging"
            "phone", "dialer" -> "com.google.android.dialer"
            "camera" -> "com.android.camera"
            "settings" -> "com.android.settings"
            "chrome", "browser" -> "com.android.chrome"
            "gmail", "email", "mail" -> "com.google.android.gm"
            "facebook" -> "com.facebook.katana"
            "messenger" -> "com.facebook.orca"
            "instagram" -> "com.instagram.android"
            "whatsapp" -> "com.whatsapp"
            "tiktok" -> "com.zhiliaoapp.musically"
            "snapchat" -> "com.snapchat.android"
            "youtube" -> "com.google.android.youtube"
            "autohustle" -> null // label match handles it
            else -> null
        }
        if (alias != null && pm.getLaunchIntentForPackage(alias) != null) {
            val label = apps.firstOrNull { it.first == alias }?.second ?: name
            return alias to label
        }
        return bestMatch(name, apps)
    }

    fun isAllowedPackage(pkg: String?): Boolean =
        pkg == Platforms.SPARK || pkg == Platforms.DOORDASH || pkg == Platforms.INSTACART ||
            MusicControl.isMusicPackage(pkg)

    /**
     * Launch intent for the spoken app, or null when the name is not an
     * allowed app or the app is not installed. The caller speaks the
     * matching message.
     */
    fun launchIntent(context: Context, spokenName: String): Pair<Intent?, String> {
        val lower = spokenName.lowercase()
        if (lower.contains("music") || lower.contains("spotify") || lower.contains("youtube music")) {
            val app = MusicControl.resolveMusicApp(context)
            if (app == null) {
                return null to "I couldn't find a music app on this phone to open."
            }
            val intent = context.packageManager.getLaunchIntentForPackage(app.first)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            } ?: return null to "I couldn't open ${app.second}."
            return intent to "Opening ${app.second}."
        }
        val pkg = packageFor(spokenName)
        if (pkg != null) {
            val intent = context.packageManager.getLaunchIntentForPackage(pkg)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            } ?: return null to "That app doesn't seem to be installed on this phone."
            val label = Platforms.displayFromTag(Platforms.tag(pkg))
            return intent to "Opening $label."
        }
        // Generic: match the spoken name against installed app labels.
        val name = spokenAppName(spokenName)
            ?: return null to "Say it like: open DoorDash, or open app drawer."
        val match = resolveInstalledApp(context, name)
            ?: return null to "I couldn't find an app called $name on this phone."
        val intent = context.packageManager.getLaunchIntentForPackage(match.first)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: return null to "I couldn't open ${match.second}."
        return intent to "Opening ${match.second}."
    }
}

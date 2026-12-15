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

    /** Strip the verb: "open google maps please" -> "google maps". */
    fun spokenAppName(command: String): String? {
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
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        val apps = pm.queryIntentActivities(main, 0).map {
            it.activityInfo.packageName to it.loadLabel(pm).toString()
        }.distinctBy { it.first }
        // Known aliases first.
        val alias = when (normalize(name)) {
            "maps", "googlemaps", "navigation" -> "com.google.android.apps.maps"
            "messages", "texts" -> "com.google.android.apps.messaging"
            "phone", "dialer" -> "com.google.android.dialer"
            "camera" -> "com.android.camera"
            "settings" -> "com.android.settings"
            "chrome", "browser" -> "com.android.chrome"
            "gmail", "email", "mail" -> "com.google.android.gm"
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

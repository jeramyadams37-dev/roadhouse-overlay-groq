package com.atothei.roadhouse.overlay

/**
 * Offline-first routing decision. Pure logic, unit-testable off-device.
 *
 * The offline (sherpa-onnx) result is used when it looks like real speech.
 * Empty/garbage offline results fall back to Android SpeechRecognizer
 * (cloud) only when the phone is online; offline with no result is a plain
 * "didn't catch that" — never a guessed command.
 */
object VoiceFallback {

    enum class Decision { USE_OFFLINE, FALLBACK_CLOUD, NO_RESULT }

    /** Heuristic low-confidence check: blank, <2 chars, or no letters at all. */
    fun isUsable(text: String): Boolean {
        val t = text.trim()
        return t.length >= 2 && t.any { it.isLetter() }
    }

    fun decide(offlineText: String, online: Boolean): Decision = when {
        isUsable(offlineText) -> Decision.USE_OFFLINE
        online -> Decision.FALLBACK_CLOUD
        else -> Decision.NO_RESULT
    }

    /** Which engine to try first when the mic is tapped. */
    fun firstEngine(modelReady: Boolean, offlineEnabled: Boolean): String =
        if (modelReady && offlineEnabled) "sherpa" else "cloud"
}

package com.atothei.roadhouse.overlay

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * Live detection for the setup wizard: which steps are already granted
 * on this phone right now. Re-checked every time the wizard or the main
 * screen resumes, so returning from a system settings screen updates
 * the step's status immediately. Read-only — detection never grants,
 * taps, or changes anything.
 */
object SetupChecks {

    fun detectedSteps(context: Context): Set<SetupStep> {
        val found = mutableSetOf<SetupStep>()
        if (Settings.canDrawOverlays(context)) found += SetupStep.OVERLAY
        if (isScreenReadingEnabled(context)) found += SetupStep.SCREEN_READING
        if (ContextCompat.checkSelfPermission(
                context, Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        ) found += SetupStep.MICROPHONE
        // Notification access is a real feature ("read my notifications"),
        // so it is a wizard step; the service's own check is the source.
        if (NotificationReaderService.isEnabled(context)) found += SetupStep.NOTIFICATIONS
        if (Prefs.hasApiKey(context)) found += SetupStep.GROQ_KEY
        // Extras count as set up when the driver has saved any store or a
        // cost-per-mile override; otherwise the step stays open until the
        // driver sets them or puts the step off in the wizard.
        if (Stores.list(context).isNotEmpty() ||
            Prefs.getCostPerMileOverride(context) > 0.0
        ) found += SetupStep.EXTRAS
        return found
    }

    /** Same check MainActivity uses for the ScreenReaderService. */
    fun isScreenReadingEnabled(context: Context): Boolean {
        val expected = ComponentName(context, ScreenReaderService::class.java)
            .flattenToString()
        val enabled = Settings.Secure.getString(
            context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
    }
}

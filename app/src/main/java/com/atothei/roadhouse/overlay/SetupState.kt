package com.atothei.roadhouse.overlay

/** Steps in the first-run setup wizard, in the order the driver hits them. */
enum class SetupStep {
    OVERLAY,
    SCREEN_READING,
    MICROPHONE,
    NOTIFICATIONS,
    GROQ_KEY,
    EXTRAS
}

/**
 * Pure setup-progress logic for the first-run wizard (v20). No Android
 * calls here: callers pass the set of steps live detection found granted
 * (see SetupChecks) plus the set of steps the driver explicitly skipped,
 * and this object decides what counts as done, what is next, and whether
 * the wizard or its "Setup: X of Y done" entry point should show.
 *
 * A step is resolved when it is detected granted, or when it is one of
 * the SKIPPABLE steps and the driver skipped it. Skips recorded for a
 * non-skippable step are ignored — the overlay, screen reading, and mic
 * grants are the app; there is no honest way to "skip" them and call
 * setup done.
 */
object SetupState {

    val STEPS: List<SetupStep> = SetupStep.values().toList()

    /**
     * Steps the driver may put off from inside the wizard: notification
     * access only powers "read my notifications" (the app works without
     * it), the Groq key can be pasted later in Settings, and stores /
     * cost-per-mile have sensible defaults.
     */
    val SKIPPABLE: Set<SetupStep> = setOf(
        SetupStep.NOTIFICATIONS,
        SetupStep.GROQ_KEY,
        SetupStep.EXTRAS
    )

    fun isResolved(
        step: SetupStep,
        detected: Set<SetupStep>,
        skipped: Set<SetupStep>
    ): Boolean = step in detected || (step in SKIPPABLE && step in skipped)

    fun resolved(
        detected: Set<SetupStep>,
        skipped: Set<SetupStep>
    ): Set<SetupStep> = STEPS.filter { isResolved(it, detected, skipped) }.toSet()

    fun doneCount(
        detected: Set<SetupStep>,
        skipped: Set<SetupStep>
    ): Int = resolved(detected, skipped).size

    fun totalCount(): Int = STEPS.size

    fun isComplete(
        detected: Set<SetupStep>,
        skipped: Set<SetupStep>
    ): Boolean = doneCount(detected, skipped) == STEPS.size

    /** First step still needing attention — where a resumed setup picks up. */
    fun nextStep(
        detected: Set<SetupStep>,
        skipped: Set<SetupStep>
    ): SetupStep? = STEPS.firstOrNull { !isResolved(it, detected, skipped) }

    /**
     * Auto-open the wizard once, on a genuinely new install only: never
     * if it already launched once, never for an existing user who
     * finished the old first-run flow (onboarding_done), and never when
     * detection already finds everything in place.
     */
    fun shouldAutoLaunch(
        launchedBefore: Boolean,
        legacyOnboardingDone: Boolean,
        detected: Set<SetupStep>,
        skipped: Set<SetupStep>
    ): Boolean =
        !launchedBefore && !legacyOnboardingDone && !isComplete(detected, skipped)

    /**
     * The persistent "Setup: X of Y done" entry point shows only while
     * setup is genuinely unfinished for this user. Once the wizard is
     * completed it never comes back; existing users who finished the old
     * flow never see it at all.
     */
    fun shouldShowEntryPoint(
        wizardDone: Boolean,
        legacyOnboardingDone: Boolean,
        detected: Set<SetupStep>,
        skipped: Set<SetupStep>
    ): Boolean =
        !wizardDone && !legacyOnboardingDone && !isComplete(detected, skipped)
}

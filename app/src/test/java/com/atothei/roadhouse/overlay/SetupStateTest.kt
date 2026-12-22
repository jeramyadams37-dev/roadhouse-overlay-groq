package com.atothei.roadhouse.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupStateTest {

    private val none = emptySet<SetupStep>()
    private val all = SetupStep.values().toSet()

    @Test fun stepOrderIsTheWizardOrder() {
        assertEquals(
            listOf(
                SetupStep.OVERLAY,
                SetupStep.SCREEN_READING,
                SetupStep.MICROPHONE,
                SetupStep.NOTIFICATIONS,
                SetupStep.GROQ_KEY,
                SetupStep.EXTRAS
            ),
            SetupState.STEPS
        )
        assertEquals(6, SetupState.totalCount())
    }

    @Test fun nothingGrantedNothingSkipped() {
        assertFalse(SetupState.isComplete(none, none))
        assertEquals(0, SetupState.doneCount(none, none))
        assertEquals(SetupStep.OVERLAY, SetupState.nextStep(none, none))
    }

    @Test fun everythingDetectedIsComplete() {
        assertTrue(SetupState.isComplete(all, none))
        assertEquals(6, SetupState.doneCount(all, none))
        assertNull(SetupState.nextStep(all, none))
    }

    @Test fun skippableStepsResolveBySkip() {
        val detected = setOf(
            SetupStep.OVERLAY, SetupStep.SCREEN_READING, SetupStep.MICROPHONE
        )
        val skipped = setOf(
            SetupStep.NOTIFICATIONS, SetupStep.GROQ_KEY, SetupStep.EXTRAS
        )
        assertTrue(SetupState.isComplete(detected, skipped))
        assertEquals(6, SetupState.doneCount(detected, skipped))
        assertNull(SetupState.nextStep(detected, skipped))
    }

    @Test fun skipDoesNotResolveANonSkippableStep() {
        // A recorded skip for a core grant must never count: the app
        // cannot work without overlay / screen reading / mic.
        val skipped = setOf(SetupStep.OVERLAY)
        assertFalse(SetupState.isResolved(SetupStep.OVERLAY, none, skipped))
        assertEquals(0, SetupState.doneCount(none, skipped))
        assertEquals(SetupStep.OVERLAY, SetupState.nextStep(none, skipped))
    }

    @Test fun resumePicksFirstUnresolvedInOrder() {
        // Mic granted early (e.g. from the tutorial) does not move the
        // resume point past the still-missing overlay grant.
        val detected = setOf(SetupStep.MICROPHONE, SetupStep.GROQ_KEY)
        assertEquals(SetupStep.OVERLAY, SetupState.nextStep(detected, none))
        assertEquals(2, SetupState.doneCount(detected, none))

        val further = detected + SetupStep.OVERLAY + SetupStep.SCREEN_READING
        assertEquals(SetupStep.NOTIFICATIONS, SetupState.nextStep(further, none))
        assertEquals(4, SetupState.doneCount(further, none))
        assertFalse(SetupState.isComplete(further, none))
    }

    @Test fun skippedStepStaysResolvedWhenDetectionIsEmpty() {
        val skipped = setOf(SetupStep.NOTIFICATIONS)
        assertTrue(
            SetupState.isResolved(SetupStep.NOTIFICATIONS, none, skipped)
        )
        val detected = setOf(
            SetupStep.OVERLAY, SetupStep.SCREEN_READING, SetupStep.MICROPHONE
        )
        assertEquals(SetupStep.GROQ_KEY, SetupState.nextStep(detected, skipped))
    }

    @Test fun autoLaunchOnlyForGenuineFirstRun() {
        assertTrue(SetupState.shouldAutoLaunch(false, false, none, none))
        // Already launched once: never auto-open again.
        assertFalse(SetupState.shouldAutoLaunch(true, false, none, none))
        // Existing user who finished the old first-run flow.
        assertFalse(SetupState.shouldAutoLaunch(false, true, none, none))
        // Everything already granted: detected complete, no wizard.
        assertFalse(SetupState.shouldAutoLaunch(false, false, all, none))
    }

    @Test fun entryPointShowsOnlyWhileUnfinished() {
        assertTrue(SetupState.shouldShowEntryPoint(false, false, none, none))
        // Wizard completed once: never nags again.
        assertFalse(SetupState.shouldShowEntryPoint(true, false, none, none))
        // Existing user from the old flow.
        assertFalse(SetupState.shouldShowEntryPoint(false, true, none, none))
        // Detected complete (everything granted outside the wizard).
        assertFalse(SetupState.shouldShowEntryPoint(false, false, all, none))
        // Partial progress still shows it, with the count to resume from.
        val partial = setOf(SetupStep.OVERLAY, SetupStep.MICROPHONE)
        assertTrue(SetupState.shouldShowEntryPoint(false, false, partial, none))
    }
}

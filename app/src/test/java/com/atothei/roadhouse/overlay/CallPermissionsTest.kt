package com.atothei.roadhouse.overlay

import android.Manifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Play build's manifest strips READ_SMS and CALL_PHONE
 * (src/play/AndroidManifest.xml), so Settings must never request
 * them there; the full build requests all three, as before.
 */
class CallPermissionsTest {

    @Test fun playBuildRequestsOnlyContacts() {
        val requested = CallPermissions.requested(playBuild = true)
        assertEquals(listOf(Manifest.permission.READ_CONTACTS), requested)
        assertFalse(requested.contains(Manifest.permission.READ_SMS))
        assertFalse(requested.contains(Manifest.permission.CALL_PHONE))
    }

    @Test fun fullBuildRequestsAllThree() {
        val requested = CallPermissions.requested(playBuild = false)
        assertEquals(
            listOf(
                Manifest.permission.CALL_PHONE,
                Manifest.permission.READ_SMS,
                Manifest.permission.READ_CONTACTS
            ),
            requested
        )
        assertTrue(requested.contains(Manifest.permission.READ_SMS))
        assertTrue(requested.contains(Manifest.permission.CALL_PHONE))
    }
}

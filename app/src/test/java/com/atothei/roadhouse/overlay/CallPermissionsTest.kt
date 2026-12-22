package com.atothei.roadhouse.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Play build's manifest strips READ_SMS and CALL_PHONE
 * (src/play/AndroidManifest.xml), so Settings must never request
 * them there; the full build requests all three, as before.
 *
 * Expected values are the literal permission strings, not
 * android.Manifest constants: unit tests run against AGP's mockable
 * android.jar, where Manifest.permission fields are null, so
 * assertions built from the constants cannot hold there.
 */
class CallPermissionsTest {

    @Test fun playBuildRequestsOnlyContacts() {
        val requested = CallPermissions.requested(playBuild = true)
        assertEquals(listOf("android.permission.READ_CONTACTS"), requested)
        assertFalse(requested.contains("android.permission.READ_SMS"))
        assertFalse(requested.contains("android.permission.CALL_PHONE"))
    }

    @Test fun fullBuildRequestsAllThree() {
        val requested = CallPermissions.requested(playBuild = false)
        assertEquals(
            listOf(
                "android.permission.CALL_PHONE",
                "android.permission.READ_SMS",
                "android.permission.READ_CONTACTS"
            ),
            requested
        )
        assertTrue(requested.contains("android.permission.READ_SMS"))
        assertTrue(requested.contains("android.permission.CALL_PHONE"))
    }
}

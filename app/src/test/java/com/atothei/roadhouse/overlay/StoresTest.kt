package com.atothei.roadhouse.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StoresTest {
    private val walmart = SavedStore("Walmart Springfield #3210", 39.85, -89.62)
    private val meijer = SavedStore("Meijer", 39.74, -89.71)
    private val aldi = SavedStore("ALDI Dirksen", 39.82, -89.62)
    private val stores = listOf(walmart, meijer, aldi)

    @Test fun sparkStoreNumberMatches() {
        val screen = "2 stops • 14.9 miles\nASAP • Shopping\nWalmart SPRINGFIELD #3210\n1 drop-off"
        assertEquals(walmart, Stores.match(screen, stores))
    }
    @Test fun instacartNameAndAddressMatches() {
        val screen = "Meijer\n4200 Conestoga Dr, Springfield\n10.5 mi"
        assertEquals(meijer, Stores.match(screen, stores))
    }
    @Test fun partialNameDoesNotMatch() {
        // Saved "ALDI Dirksen" needs both words; screen only says ALDI.
        assertNull(Stores.match("ALDI\n2731 North Dirksen Parkway", listOf(SavedStore("ALDI Sangamon", 0.0, 0.0))))
    }
    @Test fun noSavedStoresNoMatch() {
        assertNull(Stores.match("Walmart SPRINGFIELD #3210", emptyList()))
    }
    @Test fun wrongStoreNumberNoMatch() {
        assertNull(Stores.match("Walmart SPRINGFIELD #9999", listOf(walmart)))
    }
    @Test fun legVerdictOnTotal() {
        val legs = Stores.legVerdict(31.83, 6.2, 14.9, 2.0)!!
        assertEquals(21.1, legs.total, 0.001)
        assertEquals(1.51, legs.perMile, 0.01)
        assertEquals(Verdict.SKIP, legs.verdict)
    }
    @Test fun legVerdictTake() {
        val legs = Stores.legVerdict(35.0, 2.0, 10.0, 2.0)!!
        assertEquals(Verdict.TAKE, legs.verdict)
    }
    @Test fun legVerdictRejectsBadInputs() {
        assertNull(Stores.legVerdict(null, 2.0, 10.0, 2.0))
        assertNull(Stores.legVerdict(30.0, null, 10.0, 2.0))
        assertNull(Stores.legVerdict(30.0, 2.0, 0.0, 2.0))
        assertNull(Stores.legVerdict(41.0, 0.1, 0.6, 2.0)) // sanity ceiling
    }
    @Test fun spokenLegsIncludeAll() {
        val result = OfferResult(
            pay = 31.83, miles = 21.1, perMile = 31.83 / 21.1, address = null,
            verdict = Verdict.SKIP, floor = 2.0, note = "",
            breakdown = PayBreakdown(20.21, 6.62, 5.0, 31.83),
            milesBreakdown = MilesBreakdown(6.2, 14.9, 21.1)
        )
        val spoken = OfferParser.speakText(result, "Spark")
        assertTrue(spoken, spoken.contains("6.2 miles to store"))
        assertTrue(spoken, spoken.contains("14.9 delivery miles"))
        assertTrue(spoken, spoken.contains("21.1 total miles"))
        assertTrue(spoken, spoken.contains("Grand total $31.83"))
        assertTrue(spoken, spoken.contains("Skip it"))
    }
}

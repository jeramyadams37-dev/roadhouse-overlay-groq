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

    @Test fun chainLocationsBothKept() {
        val mcd1 = SavedStore("McDonald's", 39.80, -89.65)
        val mcd2 = SavedStore("McDonald's", 39.72, -89.70)
        var list = Stores.mergeSaved(emptyList(), mcd1)
        list = Stores.mergeSaved(list, mcd2)
        assertEquals(2, list.size)
        // Re-saving the same spot updates, does not duplicate.
        list = Stores.mergeSaved(list, mcd1)
        assertEquals(2, list.size)
        // Deleting one location leaves the other.
        list = Stores.removeSaved(list, mcd1)
        assertEquals(listOf(mcd2), list)
    }
    @Test fun nearestChainLocationPicked() {
        val mcd1 = SavedStore("McDonald's", 39.80, -89.65)
        val mcd2 = SavedStore("McDonald's", 39.72, -89.70)
        val cands = Stores.matchCandidates("McDonald's\n8.50 4.2 mi", listOf(mcd1, mcd2))
        assertEquals(2, cands.size)
        assertEquals(mcd2, Stores.nearest(cands, 39.73, -89.69))
    }
    @Test fun doorDashMilesNotDoubleCounted() {
        // DoorDash printed 8.0 mi already includes 3.0 to merchant.
        val legs = Stores.legVerdictForPlatform("doordash", 16.0, 3.0, 8.0, 2.0)!!
        assertEquals(8.0, legs.total, 0.001)
        assertEquals(5.0, legs.delivery, 0.001)
        assertEquals(2.0, legs.perMile, 0.001)
        assertEquals(Verdict.TAKE, legs.verdict)
    }
    @Test fun doorDashInconsistentFallsBack() {
        assertNull(Stores.legVerdictForPlatform("doordash", 16.0, 12.0, 8.0, 2.0))
    }
    @Test fun sparkStillAddsDeadhead() {
        val legs = Stores.legVerdictForPlatform("spark", 16.0, 3.0, 8.0, 2.0)!!
        assertEquals(11.0, legs.total, 0.001)
    }
}

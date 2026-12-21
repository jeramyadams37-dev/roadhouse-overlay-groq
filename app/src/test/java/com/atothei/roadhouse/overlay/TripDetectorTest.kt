package com.atothei.roadhouse.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TripDetectorTest {

    @Test
    fun explicitAcceptanceDetected() {
        val s = TripDetector.classify("You've accepted this delivery\nHead to the store")
        assertEquals(TripSignalKind.ACCEPTED, s.kind)
        assertFalse(s.estimated)
    }

    @Test
    fun tripStartedIsEstimatedAcceptance() {
        val s = TripDetector.classify("Order for Alex\nStart trip\nNavigate")
        assertEquals(TripSignalKind.TRIP_STARTED, s.kind)
        assertTrue(s.estimated)
    }

    @Test
    fun completionWithFinalPay() {
        val s = TripDetector.classify("Delivery complete\nYou earned $23.45\nThanks!")
        assertEquals(TripSignalKind.COMPLETED, s.kind)
        assertEquals(23.45, s.finalPay!!, 0.001)
    }

    @Test
    fun plainOfferScreenIsNoSignal() {
        val s = TripDetector.classify("New offer\n$25.00\n12.3 mi\nAccept\nDecline")
        assertEquals(TripSignalKind.NONE, s.kind)
        assertNull(s.finalPay)
    }

    @Test
    fun completionBeatsAcceptedWording() {
        val s = TripDetector.classify(
            "Trip summary\nYou accepted this trip at 4:02 PM\nDelivery complete\nYou earned $31.00"
        )
        assertEquals(TripSignalKind.COMPLETED, s.kind)
        assertEquals(31.00, s.finalPay!!, 0.001)
    }

    @Test
    fun completionWithoutPayKeepsAcceptedValue() {
        val s = TripDetector.classify("Delivery complete\nSee you next time")
        assertEquals(TripSignalKind.COMPLETED, s.kind)
        assertNull(s.finalPay)
    }
}

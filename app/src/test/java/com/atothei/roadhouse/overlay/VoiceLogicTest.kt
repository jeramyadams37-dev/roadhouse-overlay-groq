package com.atothei.roadhouse.overlay

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceLogicTest {

    @Test fun seededPhrase() =
        assertEquals("open AutoHustle", VoiceDictionary.clean("open auto hustle", ""))

    @Test fun caseInsensitive() =
        assertEquals("OPEN DoorDash", VoiceDictionary.clean("OPEN DOOR DASH", ""))

    @Test fun townNames() =
        assertEquals("navigate to Greenview", VoiceDictionary.clean("navigate to green view", ""))

    @Test fun noPartialWord() =
        assertEquals("sparks fly", VoiceDictionary.clean("sparks fly", ""))

    @Test fun userEntry() =
        assertEquals("call Ella Reed", VoiceDictionary.clean("call ella", "ella = Ella Reed"))

    @Test fun userOverridesSeed() = assertEquals(
        "AutoHustle Pro",
        VoiceDictionary.clean("auto hustle", "auto hustle = AutoHustle Pro")
    )

    @Test fun junkLinesSkipped() =
        assertEquals("hello", VoiceDictionary.clean("hello", "junk line\n# comment\n= bad"))

    @Test fun offlineUsableWithoutSignal() = assertEquals(
        VoiceFallback.Decision.USE_OFFLINE,
        VoiceFallback.decide("open doordash", online = false)
    )

    @Test fun emptyOnlineFallsBack() = assertEquals(
        VoiceFallback.Decision.FALLBACK_CLOUD,
        VoiceFallback.decide("", online = true)
    )

    @Test fun emptyOfflineNoGuess() = assertEquals(
        VoiceFallback.Decision.NO_RESULT,
        VoiceFallback.decide("", online = false)
    )

    @Test fun noLettersFallsBack() = assertEquals(
        VoiceFallback.Decision.FALLBACK_CLOUD,
        VoiceFallback.decide("123", online = true)
    )

    @Test fun firstEngineRouting() {
        assertEquals("sherpa", VoiceFallback.firstEngine(modelReady = true, offlineEnabled = true))
        assertEquals("cloud", VoiceFallback.firstEngine(modelReady = false, offlineEnabled = true))
        assertEquals("cloud", VoiceFallback.firstEngine(modelReady = true, offlineEnabled = false))
    }
}

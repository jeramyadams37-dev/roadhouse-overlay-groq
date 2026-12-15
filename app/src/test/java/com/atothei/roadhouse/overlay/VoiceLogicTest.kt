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

class VoiceEndpointTest {
    @org.junit.Test fun midSentencePauseDoesNotFinalize() =
        org.junit.Assert.assertFalse(
            VoiceEndpoint.shouldFinalize(4000, 900, heardSpeech = true, hasText = true))

    @org.junit.Test fun longSilenceFinalizes() =
        org.junit.Assert.assertTrue(
            VoiceEndpoint.shouldFinalize(4000, 1600, heardSpeech = true, hasText = true))

    @org.junit.Test fun noSpeechWaitsEightSeconds() {
        org.junit.Assert.assertFalse(
            VoiceEndpoint.shouldFinalize(3000, 3000, heardSpeech = false, hasText = false))
        org.junit.Assert.assertTrue(
            VoiceEndpoint.shouldFinalize(8100, 8100, heardSpeech = false, hasText = false))
    }

    @org.junit.Test fun maxThirtySeconds() =
        org.junit.Assert.assertTrue(
            VoiceEndpoint.shouldFinalize(30000, 0, heardSpeech = true, hasText = true))

    @org.junit.Test fun silenceWithoutTextKeepsListening() =
        org.junit.Assert.assertFalse(
            VoiceEndpoint.shouldFinalize(5000, 2000, heardSpeech = true, hasText = false))
}

class AppMatchTest {
    private val apps = listOf(
        "com.doordash.driverapp" to "Dasher",
        "com.google.android.apps.maps" to "Maps",
        "com.atothei.autohustle" to "AutoHustle",
        "com.spotify.music" to "Spotify"
    )

    @org.junit.Test fun exactLabel() =
        org.junit.Assert.assertEquals("com.atothei.autohustle",
            AppSwitcher.bestMatch("auto hustle", apps)?.first)

    @org.junit.Test fun labelContainsSpoken() =
        org.junit.Assert.assertEquals("com.spotify.music",
            AppSwitcher.bestMatch("spot", apps)?.first)

    @org.junit.Test fun unknownIsNull() =
        org.junit.Assert.assertNull(AppSwitcher.bestMatch("netflix", apps))

    @org.junit.Test fun spokenNameStripsVerb() {
        org.junit.Assert.assertEquals("google maps",
            AppSwitcher.spokenAppName("open google maps please"))
        org.junit.Assert.assertEquals("doordash",
            AppSwitcher.spokenAppName("launch the doordash app"))
    }

    @org.junit.Test fun drawerPhrases() {
        org.junit.Assert.assertTrue(AppSwitcher.isDrawerCommand("open app drawer"))
        org.junit.Assert.assertTrue(AppSwitcher.isDrawerCommand("show all apps"))
        org.junit.Assert.assertFalse(AppSwitcher.isDrawerCommand("open doordash"))
    }
}

class BubbleDragTest {
    @org.junit.Test fun tapIsNotDrag() {
        org.junit.Assert.assertFalse(BubbleDragLogic.isDrag(5, -8))
        org.junit.Assert.assertFalse(BubbleDragLogic.isDrag(24, 24))
    }

    @org.junit.Test fun movementIsDrag() {
        org.junit.Assert.assertTrue(BubbleDragLogic.isDrag(25, 0))
        org.junit.Assert.assertTrue(BubbleDragLogic.isDrag(0, -60))
    }

    @org.junit.Test fun overTargetDismisses() =
        org.junit.Assert.assertTrue(BubbleDragLogic.isOverRemoveTarget(
            540f, 2100f, 180, 540f, 2150f, 180))

    @org.junit.Test fun farFromTargetDoesNotDismiss() =
        org.junit.Assert.assertFalse(BubbleDragLogic.isOverRemoveTarget(
            100f, 800f, 180, 540f, 2150f, 180))

    @org.junit.Test fun snapNearestEdgeAndClampY() {
        org.junit.Assert.assertEquals(0 to 500,
            BubbleDragLogic.snap(80, 500, 180, 1080, 2400))
        org.junit.Assert.assertEquals(900 to 2220,
            BubbleDragLogic.snap(800, 3000, 180, 1080, 2400))
        org.junit.Assert.assertEquals(900 to 0,
            BubbleDragLogic.snap(950, -50, 180, 1080, 2400))
    }
}

class ClippedOpenAppTest {
    @org.junit.Test fun splitAppNamesCleaned() {
        assertEquals("open Facebook", VoiceDictionary.clean("open face book", ""))
        assertEquals("d Facebook", VoiceDictionary.clean("d face book", ""))
        assertEquals("open YouTube", VoiceDictionary.clean("open you tube", ""))
        assertEquals("open WhatsApp", VoiceDictionary.clean("open whats app", ""))
        assertEquals("open TikTok", VoiceDictionary.clean("open tick tock", ""))
        assertEquals("open Snapchat", VoiceDictionary.clean("open snap chat", ""))
    }

    @org.junit.Test fun clippedVerbStillOpens() {
        assertEquals("Facebook", AppSwitcher.clippedOpenAppName("d face book"))
        assertEquals("Facebook", AppSwitcher.clippedOpenAppName("d facebook"))
        assertEquals("Facebook", AppSwitcher.clippedOpenAppName("pen facebook"))
        assertEquals("Facebook", AppSwitcher.clippedOpenAppName("op facebook"))
        assertEquals("DoorDash", AppSwitcher.clippedOpenAppName("d door dash"))
        assertEquals("Facebook", AppSwitcher.clippedOpenAppName("facebook"))
        assertEquals("Facebook", AppSwitcher.clippedOpenAppName("facebook please"))
        assertEquals("facebook", AppSwitcher.spokenAppName("d face book"))
        assertEquals("TikTok", AppSwitcher.clippedOpenAppName("op tick tock"))
    }

    @org.junit.Test fun installedLabelClipped() =
        assertEquals("Cash App",
            AppSwitcher.clippedOpenAppName("d cash app", listOf("Cash App")))

    @org.junit.Test fun casualMentionsDoNotOpen() {
        org.junit.Assert.assertNull(AppSwitcher.clippedOpenAppName("my facebook"))
        org.junit.Assert.assertNull(
            AppSwitcher.clippedOpenAppName("i saw it on facebook yesterday"))
        org.junit.Assert.assertNull(
            AppSwitcher.clippedOpenAppName("check facebook for me please now"))
    }

    @org.junit.Test fun questionsAndCommandsKeepPriority() {
        org.junit.Assert.assertNull(AppSwitcher.clippedOpenAppName("what is facebook"))
        org.junit.Assert.assertNull(AppSwitcher.clippedOpenAppName("how is facebook?"))
        org.junit.Assert.assertNull(AppSwitcher.clippedOpenAppName("start my shift"))
        org.junit.Assert.assertNull(AppSwitcher.clippedOpenAppName("start recording"))
    }

    @org.junit.Test fun faceBookMatchesFacebookLabel() =
        assertEquals("com.facebook.katana",
            AppSwitcher.bestMatch("face book",
                listOf("com.facebook.katana" to "Facebook"))?.first)
}

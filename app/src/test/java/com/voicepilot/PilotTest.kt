package com.voicepilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WavTest {
    @Test
    fun headerIsAValidMono16kWav() {
        val pcm = ShortArray(SAMPLE_RATE) { (it % 100).toShort() }
        val w = Wav.encode(pcm)
        assertEquals(44 + pcm.size * 2, w.size)
        assertEquals("RIFF", String(w.copyOfRange(0, 4)))
        assertEquals("WAVE", String(w.copyOfRange(8, 12)))
        assertEquals(16, w[20].toInt() and 0xFF) // PCM
        assertEquals(1, w[22].toInt()) // mono
        assertEquals(SAMPLE_RATE, w[24].toInt() or (w[25].toInt() shl 8) or (w[26].toInt() shl 16) or (w[27].toInt() shl 24))
        assertEquals(pcm.size * 2, w[40].toInt() or (w[41].toInt() shl 8))
    }
}

class SegmenterTest {
    private fun feed(seg: Segmenter, ms: Int, loud: Boolean): Segmenter.Event {
        var last = Segmenter.Event.NONE
        repeat(ms / 30) {
            val f = ShortArray(FRAME) { if (loud) (4000 * ((it % 7) - 3)).toShort() else 3 }
            last = seg.feed(f)
        }
        return last
    }

    @Test
    fun findsAUtteranceBetweenSilences() {
        val seg = Segmenter()
        assertEquals(Segmenter.Event.NONE, feed(seg, 600, false))
        assertEquals(Segmenter.Event.NONE, feed(seg, 100, true).let { if (it == Segmenter.Event.STARTED) Segmenter.Event.NONE else it })
        assertEquals(Segmenter.Event.UTTERANCE, feed(seg, 1200, false))
        assertTrue(seg.utterance.size > SAMPLE_RATE / 2)
    }

    @Test
    fun ignoresAShortClick() {
        val seg = Segmenter()
        feed(seg, 400, false)
        feed(seg, 60, true)
        assertEquals(Segmenter.Event.TOO_SHORT, feed(seg, 1200, false))
        assertEquals(0, seg.utterance.size)
    }

    @Test
    fun staysSilentInAQuietRoom() {
        val seg = Segmenter()
        assertEquals(Segmenter.Event.NONE, feed(seg, 3000, false))
    }
}

class VoicePolicyTest {
    private fun vec(vararg v: Float) = v.toList().toFloatArray()

    @Test
    fun identicalVoicesPass() {
        val a = vec(1f, 0f, 0f)
        assertTrue(VoicePolicy.accept(1f, listOf(0.9f), VoicePolicy.DEFAULT_THRESHOLD))
        assertEquals(1f, Vec.cosine(a, a), 0.0001f)
    }

    @Test
    fun aDifferentVoiceFails() {
        assertFalse(VoicePolicy.accept(0.31f, listOf(0.44f), VoicePolicy.DEFAULT_THRESHOLD))
    }

    @Test
    fun anAppendedSecondSpeakerFails() {
        // whole clip still matches, but the last section does not
        assertFalse(VoicePolicy.accept(0.71f, listOf(0.20f), VoicePolicy.DEFAULT_THRESHOLD))
    }

    @Test
    fun threeRecordingsOfOnePersonAreConsistent() {
        val a = vec(1f, 0.1f, 0f)
        assertTrue(VoicePolicy.consistency(listOf(a, a, a)) > VoicePolicy.MIN_CONSISTENCY)
    }

    @Test
    fun readingsOfTwoPeopleAreNot() {
        val a = vec(1f, 0f, 0f)
        val b = vec(0f, 1f, 0f)
        assertTrue(VoicePolicy.consistency(listOf(a, a, b)) < VoicePolicy.MIN_CONSISTENCY)
    }
}

class CommandsTest {
    @Test
    fun stopIsRecognised() {
        assertTrue(Commands.isStop("stop"))
        assertTrue(Commands.isStop("Pilot, stop it"))
        assertTrue(Commands.isStop("cancel"))
    }

    @Test
    fun aTaskIsNotAStop() {
        assertFalse(Commands.isStop("open settings"))
        assertFalse(Commands.isStop("stop the alarm at 7"))
    }

    @Test
    fun yesIsRecognisedAndNoIsNot() {
        assertTrue(Commands.isYes("yes"))
        assertTrue(Commands.isYes("go ahead"))
        assertFalse(Commands.isYes("no"))
        assertFalse(Commands.isYes("not now"))
    }

    @Test
    fun wakeWordGivesTheCommand() {
        assertEquals("open settings", Commands.afterWake("Pilot, open settings"))
        assertEquals("turn on wifi", Commands.afterWake("hey pilot turn on wifi"))
        assertEquals(null, Commands.afterWake("open settings"))
    }
}

class SafetyTest {
    @Test
    fun sendingNeedsAGoAhead() {
        assertEquals(Verdict.CONFIRM, Safety.tap("Send", "send"))
        assertEquals(Verdict.CONFIRM, Safety.tap("Send message", "none"))
        assertEquals(Verdict.CONFIRM, Safety.tap("Delete", "none"))
    }

    @Test
    fun spendingIsBlocked() {
        assertEquals(Verdict.BLOCK, Safety.tap("Pay now", "money"))
        assertEquals(Verdict.BLOCK, Safety.tap("Pay now", "none"))
    }

    @Test
    fun plainClicksPass() {
        assertEquals(Verdict.ALLOW, Safety.tap("Wi-Fi", "none"))
        assertEquals(Verdict.ALLOW, Safety.tap("Open camera", "none"))
    }

    @Test
    fun theModelCanRaiseRiskButNotLowerIt() {
        assertEquals(Verdict.CONFIRM, Safety.tap("Continue", "security"))
        assertEquals(Verdict.BLOCK, Safety.tap("Continue", "money"))
    }

    @Test
    fun typingIntoSearchIsSafeButSendingIsNot() {
        assertEquals(Verdict.ALLOW, Safety.type("Search", true, "none"))
        assertEquals(Verdict.CONFIRM, Safety.type("Message", true, "none"))
        assertEquals(Verdict.BLOCK, Safety.type("Amount", false, "money"))
    }

    @Test
    fun ourOwnScreensAreProtected() {
        assertTrue(Safety.protectedPackage("com.voicepilot"))
        assertTrue(Safety.protectedPackage("com.android.permissioncontroller"))
        assertFalse(Safety.protectedPackage("com.whatsapp"))
    }
}

class StepParserTest {
    @Test
    fun readsATap() {
        val s = StepParser.parse("""{"action":"tap","id":4,"risk":"none"}""")
        assertEquals("tap", s.action)
        assertEquals(4, s.id)
    }

    @Test
    fun findsJsonInsideChatter() {
        val s = StepParser.parse("Sure! {\"action\":\"press\",\"text\":\"back\"} hope that helps")
        assertEquals("back", s.text)
    }

    @Test
    fun readsTyping() {
        val s = StepParser.parse("""{"action":"type","id":2,"text":"hello there","enter":true}""")
        assertTrue(s.enter)
        assertEquals("hello there", s.text)
    }

    @Test(expected = IllegalArgumentException::class)
    fun refusesATapWithNoTarget() {
        StepParser.parse("""{"action":"tap","risk":"none"}""")
    }

    @Test(expected = IllegalArgumentException::class)
    fun refusesAnUnknownAction() {
        StepParser.parse("""{"action":"teleport","id":1}""")
    }

    @Test(expected = IllegalArgumentException::class)
    fun refusesJunk() {
        StepParser.parse("I cannot do that.")
    }

    @Test
    fun unknownRiskIsTreatedAsCareful() {
        val s = StepParser.parse("""{"action":"tap","id":1}""")
        assertEquals(Verdict.CONFIRM, Safety.tap("Send", s.risk))
    }
}

class AppMatchTest {
    private val apps = listOf("Camera", "Clock", "Google Maps", "Messages", "Settings", "Wi-Fi")

    @Test
    fun findsAnExactName() {
        assertEquals(4, AppMatch.best(apps, "Settings"))
    }

    @Test
    fun findsIgnoringCaseAndSpacing() {
        assertEquals(3, AppMatch.best(apps, "messages"))
        assertEquals(2, AppMatch.best(apps, "googlemaps"))
    }

    @Test
    fun findsAPartialName() {
        assertEquals(0, AppMatch.best(apps, "cam"))
    }

    @Test
    fun saysSoWhenThereIsNoMatch() {
        assertEquals(-1, AppMatch.best(apps, "spotify"))
    }
}

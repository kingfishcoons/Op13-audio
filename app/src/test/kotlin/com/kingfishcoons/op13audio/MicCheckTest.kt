package com.kingfishcoons.op13audio

import com.kingfishcoons.op13audio.core.Bands
import com.kingfishcoons.op13audio.core.Capture
import com.kingfishcoons.op13audio.core.dbToPower
import org.junit.Assert.assertTrue
import org.junit.Test

class MicCheckTest {
    private val ambient = level(-90.0)

    private fun level(db: Double, clipped: Boolean = false) =
        Capture(DoubleArray(Bands.SIXTH_OCTAVE.size) { dbToPower(db) }, clipped)

    private fun check(vararg levels: Double, ownSpeaker: Boolean = false) =
        describeMicCheck(ambient, levels.map { level(it) }, ownSpeaker)

    @Test
    fun passesWhenEveryStepIsHeard() {
        val outcome = check(-40.0, -48.2, -56.0, -64.1)
        assertTrue(outcome, outcome.startsWith("Passed.") && "Lowered by 24 dB: heard 24.1 dB" in outcome)
    }

    @Test
    fun failsWhenLoudSoundIsHeldBack() {
        assertTrue(check(-43.0, -48.0, -56.0, -64.0).startsWith("Failed."))
        assertTrue(check(-43.0, -48.0, -56.0, -64.0, ownSpeaker = true).startsWith("Unclear."))
    }

    @Test
    fun leavesOutLevelsBelowTheRoom() {
        val outcome = check(-60.0, -68.0, -76.0, -84.0)
        assertTrue(outcome, outcome.startsWith("Passed.") && "24 dB" !in outcome && "louder speaker" in outcome)
        assertTrue(check(-85.0, -88.0, -89.0, -90.0).startsWith("The noise was too quiet"))
    }

    @Test
    fun reportsOverload() {
        val outcome = describeMicCheck(ambient, List(4) { level(-10.0, clipped = it == 0) }, false)
        assertTrue(outcome, outcome.startsWith("The noise overloaded"))
    }
}

package com.kingfishcoons.op13audio

import com.kingfishcoons.op13audio.core.Capture
import com.kingfishcoons.op13audio.core.PhoneCalibrator
import java.util.Locale
import kotlin.math.abs

/** How far below full level the mic check plays the noise each time, in dB. */
val MIC_CHECK_DROPS_DB = listOf(0.0, 8.0, 16.0, 24.0)

/**
 * Compares what the mic heard with [MIC_CHECK_DROPS_DB] and puts the verdict in words. [captures]
 * are in the same order. Levels too quiet for the room are left out.
 */
fun describeMicCheck(ambient: Capture, captures: List<Capture>, ownSpeaker: Boolean): String {
    if (captures.any { it.clipped }) {
        return "The noise overloaded the microphone. Turn the volume down and run the check again."
    }
    val heard = MIC_CHECK_DROPS_DB.zip(captures).drop(1).mapNotNull { (drop, capture) ->
        PhoneCalibrator.levelStep(ambient, captures.first(), capture)?.let { drop to it }
    }
    if (heard.isEmpty()) {
        return "The noise was too quiet compared with the room. Turn the volume up and run the check again."
    }
    val details = heard.joinToString("") { (drop, step) ->
        String.format(Locale.US, "\nLowered by %.0f dB: heard %.1f dB", drop, step)
    }
    val skipped = MIC_CHECK_DROPS_DB.size - 1 - heard.size
    val note = if (skipped > 0) "\nThe quietest levels were lost in the room's noise. A louder speaker would test more." else ""
    val verdict = when {
        heard.all { (drop, step) -> abs(step - drop) <= PhoneCalibrator.MAX_LINEARITY_ERROR_DB } ->
            "Passed. The mic followed every change, so a calibration should hold across these levels."
        ownSpeaker ->
            "Unclear. The phone's own speaker adjusts loudness by itself, so repeat this with a Bluetooth speaker."
        else ->
            "Failed. Something is adjusting the level, in the phone or in the speaker. Try another speaker or a lower volume."
    }
    return verdict + details + note
}

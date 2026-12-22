package com.kingfishcoons.op13audio.core

import kotlin.math.abs
import kotlin.math.exp

/** Levels for one frequency weighting, in dB SPL. The run values are null until the meter settles. */
data class Levels(
    val fast: Double,
    val slow: Double,
    val leq: Double?,
    val max: Double?,
    val min: Double?,
)

data class MeterReading(
    val levels: Map<Weighting, Levels>,
    val cPeak: Double?,
    /** Length of the Leq, max and min run. */
    val seconds: Double,
    /** True if the microphone hit full scale at any time in the run, so its levels read low. */
    val overloaded: Boolean,
)

/** Sound level meter fed by [PressureFilter] output. Max and min follow the Fast level. */
class SplMeter {
    private class Channel {
        var fast = 0.0
        var slow = 0.0
        var sum = 0.0
        var max = 0.0
        var min = Double.MAX_VALUE

        fun add(value: Double, running: Boolean) {
            val square = value * value
            fast += FAST * (square - fast)
            slow += SLOW * (square - slow)
            if (running) {
                sum += square
                if (fast > max) max = fast
                if (fast < min) min = fast
            }
        }

        fun levels(count: Long) = Levels(
            fast = powerToDb(fast),
            slow = powerToDb(slow),
            leq = if (count > 0) powerToDb(sum / count) else null,
            max = if (count > 0) powerToDb(max) else null,
            min = if (count > 0) powerToDb(min) else null,
        )
    }

    private val channels = Weighting.entries.associateWith { Channel() }
    private val a = channels.getValue(Weighting.A)
    private val c = channels.getValue(Weighting.C)
    private val z = channels.getValue(Weighting.Z)
    private val c1 = HighPass(Weighting.F1)
    private val c2 = HighPass(Weighting.F1)
    private val a1 = HighPass(Weighting.F2)
    private val a2 = HighPass(Weighting.F3)
    private val cGain = dbToAmplitude(Weighting.C_NORMALISATION_DB)
    private val aGain = dbToAmplitude(Weighting.A_NORMALISATION_DB)

    private var settling = SETTLE_SAMPLES
    private var count = 0L
    private var cPeak = 0.0
    private var overloaded = false

    fun process(flat: DoubleArray, rolledOff: DoubleArray, clipped: Boolean) {
        for (i in flat.indices) {
            val running = settling == 0
            if (running) count++ else settling--
            val cRaw = c2.next(c1.next(rolledOff[i]))
            val cValue = cRaw * cGain
            z.add(flat[i], running)
            c.add(cValue, running)
            a.add(a2.next(a1.next(cRaw)) * aGain, running)
            if (running && abs(cValue) > cPeak) cPeak = abs(cValue)
        }
        if (clipped && count > 0) overloaded = true
    }

    /** Starts a new Leq, max, min and peak run. The live levels carry on undisturbed. */
    fun resetRun() {
        for (channel in channels.values) {
            channel.sum = 0.0
            channel.max = 0.0
            channel.min = Double.MAX_VALUE
        }
        count = 0
        cPeak = 0.0
        overloaded = false
    }

    fun reading() = MeterReading(
        levels = channels.mapValues { it.value.levels(count) },
        cPeak = if (count > 0) powerToDb(cPeak * cPeak) else null,
        seconds = count.toDouble() / SAMPLE_RATE,
        overloaded = overloaded,
    )

    private companion object {
        val FAST = 1 - exp(-1 / (0.125 * SAMPLE_RATE))
        val SLOW = 1 - exp(-1 / (1.0 * SAMPLE_RATE))

        /** Skips the click many mics make on start-up, and the time Fast takes to rise. */
        const val SETTLE_SAMPLES = SAMPLE_RATE * 3 / 2
    }
}

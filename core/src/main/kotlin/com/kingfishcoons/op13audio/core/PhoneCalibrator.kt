package com.kingfishcoons.op13audio.core

import kotlin.math.abs

/** Average uncorrected spectrum of one recording, in 1/6-octave bands. */
class Capture(val bandPower: DoubleArray, val clipped: Boolean)

/** Averages a recording into a [Capture]. */
class CaptureBuilder {
    private val analyzer = SpectrumAnalyzer()
    private val total = DoubleArray(analyzer.power.size)
    private var frames = 0
    private var clipped = false

    fun add(samples: FloatArray) {
        for (sample in samples) {
            if (isClipped(sample)) clipped = true
            if (analyzer.add(sample.toDouble())) {
                for (k in total.indices) total[k] += analyzer.power[k]
                frames++
            }
        }
    }

    fun build(): Capture {
        check(frames > 0) { "The recording is too short" }
        val mean = DoubleArray(total.size) { total[it] / frames }
        return Capture(Bands.SIXTH_OCTAVE.sum(mean, analyzer.binWidth), clipped)
    }

    companion object {
        /**
         * Samples to record: 13 periods of [PinkNoise], about 9 seconds. This gives a multiple of
         * four overlapping frames, which cancels the interference between neighbouring bins.
         */
        const val SAMPLES = PinkNoise.PERIOD * 13 - PinkNoise.PERIOD / 4
    }
}

fun isClipped(sample: Float) = abs(sample) >= 0.999f

/**
 * One calibration session. The UMIK-1 is measured before and after the phone, at the same spot, so
 * that a change in the noise source shows up. The quieter captures check that the phone's level
 * tracks the UMIK-1's, which automatic gain control would break.
 */
class CalibrationSession(
    val umikAmbient: Capture,
    val phoneAmbient: Capture,
    val umikBefore: Capture,
    val phone: Capture,
    val umikAfter: Capture,
    val umikQuiet: Capture?,
    val phoneQuiet: Capture?,
)

enum class CalibrationProblem {
    /** Too little of the spectrum rose above the background noise. Fatal. */
    TOO_QUIET,
    /** A microphone hit full scale. Fatal. */
    CLIPPED,
    /** The two UMIK-1 measurements disagree. Fatal. */
    DRIFT,
    /** The phone's level does not follow the UMIK-1's. The calibration holds only near one level. */
    NOT_LINEAR,
}

class CalibrationResult(
    val calibration: MicCalibration?,
    val problems: Set<CalibrationProblem>,
    val lowestFrequency: Double,
    val highestFrequency: Double,
    /** Level at the measuring spot, A-weighted. */
    val levelDbA: Double,
    /** Largest change between the two UMIK-1 measurements in any mid-range band. */
    val driftDb: Double,
    /** Phone level step minus UMIK-1 level step, or null if not measured. */
    val linearityErrorDb: Double?,
)

object PhoneCalibrator {
    const val MAX_DRIFT_DB = 1.0
    const val MAX_LINEARITY_ERROR_DB = 1.0
    private const val MIN_SIGNAL_TO_NOISE_DB = 10.0

    private val bands = Bands.SIXTH_OCTAVE
    private val midRange = bands.centres.indices.filter { bands.centres[it] in 250.0..4000.0 }

    fun solve(session: CalibrationSession, umik: MicCalibration): CalibrationResult {
        val before = subtract(session.umikBefore, session.umikAmbient)
        val after = subtract(session.umikAfter, session.umikAmbient)
        val phone = subtract(session.phone, session.phoneAmbient)

        val truth = DoubleArray(bands.size) {
            powerToDb((before.power[it] + after.power[it]) / 2) +
                umik.fullScaleSpl - umik.response.at(bands.centres[it])
        }
        val sensitivity = DoubleArray(bands.size) { powerToDb(phone.power[it]) - truth[it] }
        val valid = bands.centres.indices.filter { before.valid[it] && after.valid[it] && phone.valid[it] }
        val validSet = valid.toSet()

        val problems = LinkedHashSet<CalibrationProblem>()
        val loud = listOf(session.umikBefore, session.phone, session.umikAfter)
        if (loud.any { it.clipped }) problems += CalibrationProblem.CLIPPED

        val drift = midRange.maxOf { abs(powerToDb(after.power[it]) - powerToDb(before.power[it])) }
        val midRangeHeard = midRange.all { it in validSet }
        if (!midRangeHeard) {
            problems += CalibrationProblem.TOO_QUIET
        } else if (drift > MAX_DRIFT_DB) {
            problems += CalibrationProblem.DRIFT
        }

        val linearity = linearityError(session, before, phone)
        if (linearity != null && abs(linearity) > MAX_LINEARITY_ERROR_DB) {
            problems += CalibrationProblem.NOT_LINEAR
        }

        val usable = problems.none { it != CalibrationProblem.NOT_LINEAR }
        val calibration = if (usable) {
            val reference = midRange.map { sensitivity[it] }.average()
            MicCalibration(
                fullScaleSpl = -reference,
                response = ResponseCurve(
                    DoubleArray(valid.size) { bands.centres[valid[it]] },
                    DoubleArray(valid.size) { sensitivity[valid[it]] - reference },
                ),
            )
        } else {
            null
        }
        return CalibrationResult(
            calibration = calibration,
            problems = problems,
            lowestFrequency = valid.firstOrNull()?.let { bands.centres[it] } ?: 0.0,
            highestFrequency = valid.lastOrNull()?.let { bands.centres[it] } ?: 0.0,
            levelDbA = powerToDb(
                bands.centres.indices.sumOf { dbToPower(truth[it] + Weighting.A.gainDb(bands.centres[it])) },
            ),
            driftDb = drift,
            linearityErrorDb = linearity,
        )
    }

    private fun linearityError(session: CalibrationSession, umikLoud: Cleaned, phoneLoud: Cleaned): Double? {
        val umikStep = step(umikLoud, subtract(session.umikQuiet ?: return null, session.umikAmbient)) ?: return null
        val phoneStep = step(phoneLoud, subtract(session.phoneQuiet ?: return null, session.phoneAmbient)) ?: return null
        return phoneStep - umikStep
    }

    /**
     * How far apart one mic hears two levels of the same noise, in dB. Comparing this with the
     * known step in the noise shows up gain control with no reference mic. Null if too quiet.
     */
    fun levelStep(ambient: Capture, loud: Capture, quiet: Capture): Double? =
        step(subtract(loud, ambient), subtract(quiet, ambient))

    /** Median over the mid-range bands. */
    private fun step(loud: Cleaned, quiet: Cleaned): Double? {
        val steps = midRange.filter { loud.valid[it] && quiet.valid[it] }
            .map { powerToDb(loud.power[it]) - powerToDb(quiet.power[it]) }
            .sorted()
        return if (steps.size < midRange.size / 2) null else steps[steps.size / 2]
    }

    private class Cleaned(val power: DoubleArray, val valid: BooleanArray)

    /** Removes background noise, and marks the bands that stood far enough above it to trust. */
    private fun subtract(signal: Capture, ambient: Capture): Cleaned {
        val threshold = dbToPower(MIN_SIGNAL_TO_NOISE_DB)
        return Cleaned(
            power = DoubleArray(bands.size) { (signal.bandPower[it] - ambient.bandPower[it]).coerceAtLeast(1e-30) },
            valid = BooleanArray(bands.size) { signal.bandPower[it] >= threshold * ambient.bandPower[it].coerceAtLeast(1e-20) },
        )
    }
}

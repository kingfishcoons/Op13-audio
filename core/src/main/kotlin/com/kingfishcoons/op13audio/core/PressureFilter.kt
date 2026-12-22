package com.kingfishcoons.op13audio.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp

/**
 * Turns raw samples into calibrated pressure by undoing the microphone's response.
 *
 * Output is scaled so that `20 * log10(rms)` is dB SPL. Two signals come out of each block:
 * [flat], with no weighting, and [rolledOff], with the high-frequency half of the A and C curves
 * already applied. Doing that half here matches the analogue curve exactly up to 20 kHz, which an
 * IIR filter at 48 kHz can't.
 */
class PressureFilter(calibration: MicCalibration) {
    val flat = DoubleArray(BLOCK)
    val rolledOff = DoubleArray(BLOCK)

    private val fft = Fft(FFT_SIZE)
    private val flatRe = DoubleArray(FFT_SIZE)
    private val flatIm = DoubleArray(FFT_SIZE)
    private val rolledRe = DoubleArray(FFT_SIZE)
    private val rolledIm = DoubleArray(FFT_SIZE)
    private val history = DoubleArray(FFT_SIZE)
    private val re = DoubleArray(FFT_SIZE)
    private val im = DoubleArray(FFT_SIZE)

    private val dcPole = exp(-2 * PI * DC_BLOCK_HZ / SAMPLE_RATE)
    private var dcInput = 0.0
    private var dcOutput = 0.0

    init {
        design(calibration, flatRe, flatIm) { 1.0 }
        design(calibration, rolledRe, rolledIm, Weighting::highFrequencyGain)
    }

    /** Filters exactly [BLOCK] samples of [input]. */
    fun process(input: FloatArray) {
        require(input.size == BLOCK)
        history.copyInto(history, 0, BLOCK, FFT_SIZE)
        for (i in 0 until BLOCK) {
            val x = input[i].toDouble()
            dcOutput = x - dcInput + dcPole * dcOutput
            dcInput = x
            history[FFT_SIZE - BLOCK + i] = dcOutput
        }
        history.copyInto(re)
        im.fill(0.0)
        fft.forward(re, im)
        // Both outputs are real, so one inverse transform can carry them as real and imaginary parts.
        for (k in 0 until FFT_SIZE) {
            val xr = re[k]
            val xi = im[k]
            val ar = xr * flatRe[k] - xi * flatIm[k]
            val ai = xr * flatIm[k] + xi * flatRe[k]
            val br = xr * rolledRe[k] - xi * rolledIm[k]
            val bi = xr * rolledIm[k] + xi * rolledRe[k]
            re[k] = ar - bi
            im[k] = ai + br
        }
        fft.inverse(re, im)
        re.copyInto(flat, 0, FFT_SIZE - BLOCK, FFT_SIZE)
        im.copyInto(rolledOff, 0, FFT_SIZE - BLOCK, FFT_SIZE)
    }

    private fun design(
        calibration: MicCalibration,
        outRe: DoubleArray,
        outIm: DoubleArray,
        extraGain: (Double) -> Double,
    ) {
        for (k in 0..FFT_SIZE / 2) {
            val frequency = k.toDouble() * SAMPLE_RATE / FFT_SIZE
            val correction = (-calibration.response.at(frequency)).coerceIn(-MAX_CUT_DB, MAX_BOOST_DB)
            val gain = dbToAmplitude(calibration.fullScaleSpl + correction) * extraGain(frequency)
            outRe[k] = gain
            if (k in 1 until FFT_SIZE / 2) outRe[FFT_SIZE - k] = gain
        }
        fft.inverse(outRe, outIm)
        // Centre the zero-phase impulse response inside TAPS samples and fade its ends out.
        val centred = DoubleArray(FFT_SIZE)
        val half = TAPS / 2
        for (n in 0 until TAPS) {
            val window = 0.5 + 0.5 * cos(PI * (n - half) / (half + 1))
            centred[n] = outRe[(n - half + FFT_SIZE) % FFT_SIZE] * window
        }
        centred.copyInto(outRe)
        outIm.fill(0.0)
        fft.forward(outRe, outIm)
    }

    companion object {
        /** Samples per block, 85 ms. */
        const val BLOCK = 4096
        const val MAX_BOOST_DB = 20.0
        const val MAX_CUT_DB = 30.0
        private const val FFT_SIZE = 16_384
        private const val TAPS = FFT_SIZE - BLOCK + 1
        private const val DC_BLOCK_HZ = 1.0
    }
}

package com.kingfishcoons.op13audio.core

import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.math.tan

/** IEC 61672-1 frequency weightings. */
enum class Weighting {
    A, C, Z;

    /** Weighting in dB at [frequency]. */
    fun gainDb(frequency: Double): Double {
        val f2 = frequency * frequency
        val c = highFrequencyGain(frequency) * f2 / (f2 + F1 * F1)
        return when (this) {
            Z -> 0.0
            C -> 20 * kotlin.math.log10(c.coerceAtLeast(1e-15)) + C_NORMALISATION_DB
            A -> {
                val a = c * f2 / sqrt((f2 + F2 * F2) * (f2 + F3 * F3))
                20 * kotlin.math.log10(a.coerceAtLeast(1e-15)) + A_NORMALISATION_DB
            }
        }
    }

    companion object {
        const val F1 = 20.598997
        const val F2 = 107.65265
        const val F3 = 737.86223
        const val F4 = 12194.217
        const val A_NORMALISATION_DB = 1.9997
        const val C_NORMALISATION_DB = 0.0619

        /** The double pole at 12.2 kHz that the A and C curves share. */
        fun highFrequencyGain(frequency: Double): Double = F4 * F4 / (frequency * frequency + F4 * F4)
    }
}

/** First-order high-pass, one pole of the low-frequency half of the A and C curves. */
internal class HighPass(cutoff: Double) {
    private val gain: Double
    private val pole: Double
    private var x1 = 0.0
    private var y1 = 0.0

    init {
        val k = tan(PI * cutoff / SAMPLE_RATE)
        gain = 1 / (1 + k)
        pole = (1 - k) / (1 + k)
    }

    fun next(x: Double): Double {
        y1 = gain * (x - x1) + pole * y1
        x1 = x
        return y1
    }
}

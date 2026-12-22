package com.kingfishcoons.op13audio.core

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** Overlapping Hann-windowed FFTs. Each frame's [power] sums to the signal's mean square. */
class SpectrumAnalyzer(val size: Int = 32_768, private val hop: Int = size / 4) {
    val binWidth = SAMPLE_RATE.toDouble() / size

    private val fft = Fft(size)
    private val window = DoubleArray(size) { 0.5 - 0.5 * cos(2 * PI * it / size) }
    private val scale = 2 / (size * window.sumOf { it * it })
    private val ring = DoubleArray(size)
    private var position = 0
    private var untilNext = size
    private val re = DoubleArray(size)
    private val im = DoubleArray(size)

    /** Power per bin of the latest frame. Reused between frames. */
    val power = DoubleArray(size / 2 + 1)

    /** Adds one sample and returns true when a new frame is ready in [power]. */
    fun add(sample: Double): Boolean {
        ring[position] = sample
        position = (position + 1) % size
        if (--untilNext > 0) return false
        untilNext = hop
        for (i in 0 until size) re[i] = ring[(position + i) % size] * window[i]
        im.fill(0.0)
        fft.forward(re, im)
        for (k in power.indices) power[k] = scale * (re[k] * re[k] + im[k] * im[k])
        return true
    }

    companion object {
        /** A steady tone spreads over three bins, and its peak bin holds this share of its power. */
        const val HANN_PEAK_TO_TONE = 2.0 / 3.0
    }
}

/** Logarithmic frequency bands with base-10 centres, as in IEC 61260-1. */
class Bands private constructor(val centres: DoubleArray, private val halfWidth: Double) {
    val size get() = centres.size

    fun lowerEdge(i: Int) = centres[i] / halfWidth

    fun upperEdge(i: Int) = centres[i] * halfWidth

    /** Adds up FFT [power] into bands, splitting the bins that straddle an edge. */
    fun sum(power: DoubleArray, binWidth: Double) = DoubleArray(size) { band ->
        val low = lowerEdge(band) / binWidth + 0.5
        val high = upperEdge(band) / binWidth + 0.5
        var total = 0.0
        for (k in floor(low).toInt()..min(ceil(high).toInt(), power.size - 1)) {
            total += power[k] * max(0.0, min(high, k + 1.0) - max(low, k.toDouble()))
        }
        total
    }

    companion object {
        private const val OCTAVE = 0.3 // log10 of the base-10 octave ratio

        /** The 31 third-octave bands from 20 Hz to 20 kHz. */
        val THIRD_OCTAVE = build(3, -17..13)

        /** Finer bands, 20 Hz to 20 kHz, for calibration curves. */
        val SIXTH_OCTAVE = build(6, -34..26)

        private fun build(perOctave: Int, steps: IntRange) = Bands(
            centres = steps.map { 1000 * 10.0.pow(OCTAVE * it / perOctave) }.toDoubleArray(),
            halfWidth = 10.0.pow(OCTAVE / (2 * perOctave)),
        )

        private val NOMINAL = doubleArrayOf(1.0, 1.25, 1.6, 2.0, 2.5, 3.15, 4.0, 5.0, 6.3, 8.0)

        /** Preferred name of a third-octave centre, such as "31.5" or "1.25k". */
        fun nominalName(centre: Double): String {
            val index = (10 * kotlin.math.log10(centre)).roundToInt()
            val value = NOMINAL[index.mod(10)] * 10.0.pow(index.floorDiv(10))
            val (scaled, suffix) = if (value >= 1000) value / 1000 to "k" else value to ""
            val rounded = (scaled * 100).roundToInt() / 100.0
            return (if (rounded == floor(rounded)) rounded.toInt().toString() else rounded.toString()) + suffix
        }
    }
}

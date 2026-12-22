package com.kingfishcoons.op13audio

import com.kingfishcoons.op13audio.core.Bands
import com.kingfishcoons.op13audio.core.MeterReading
import com.kingfishcoons.op13audio.core.MicCalibration
import com.kingfishcoons.op13audio.core.PressureFilter
import com.kingfishcoons.op13audio.core.SAMPLE_RATE
import com.kingfishcoons.op13audio.core.SpectrumAnalyzer
import com.kingfishcoons.op13audio.core.SplMeter
import com.kingfishcoons.op13audio.core.Weighting
import com.kingfishcoons.op13audio.core.dbToPower
import com.kingfishcoons.op13audio.core.isClipped
import com.kingfishcoons.op13audio.core.powerToDb
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

enum class Averaging(val label: String, val seconds: Double?) {
    LIVE("Live", 0.4),
    SLOW("Slow", 4.0),
    TOTAL("Average", null),
}

/** A spectrum ready to draw. Levels are unweighted dB SPL. */
class SpectrumView(
    val bands: DoubleArray,
    /** Level of a steady tone at each of [LINE_FREQUENCIES]. */
    val line: DoubleArray,
    /** The tone that sounds loudest, judged by A-weighted level so that rumble does not win. */
    val peakFrequency: Double,
    val peakLevel: Double,
) {
    companion object {
        private const val POINTS = 360

        /** Evenly spaced on a log axis from 20 Hz to 20 kHz. */
        val LINE_FREQUENCIES = logFrequencies(POINTS)
    }
}

/** Levels over time and frequency, unweighted dB SPL. Each column covers one recording block. */
object Spectrogram {
    /** Half a minute. */
    const val SECONDS = 30
    const val COLUMNS = SECONDS * SAMPLE_RATE / PressureFilter.BLOCK
    private const val ROWS = 200

    /** Lowest first, evenly spaced on a log axis from 20 Hz to 20 kHz. */
    val FREQUENCIES = logFrequencies(ROWS)
}

private fun logFrequencies(count: Int) = DoubleArray(count) { 20 * 1000.0.pow(it / (count - 1.0)) }

/** One second of the level log. */
class LogRow(val seconds: Int, val laf: Double, val las: Double, val lcs: Double, val lzs: Double, val laeq: Double?)

/** All the processing between the microphone and the screen. Runs on the recording thread. */
class MeterEngine(calibration: MicCalibration) {
    private val filter = PressureFilter(calibration)
    private val meter = SplMeter()
    private val analyzer = SpectrumAnalyzer(hop = PressureFilter.BLOCK)
    /** Shorter than [analyzer], so that quick changes stay sharp in the spectrogram. */
    private val quickAnalyzer = SpectrumAnalyzer(size = 8192, hop = PressureFilter.BLOCK)
    private var column: FloatArray? = null
    private val average = DoubleArray(analyzer.power.size)
    private val audibility = DoubleArray(average.size) { dbToPower(Weighting.A.gainDb(it * analyzer.binWidth)) }
    private var averagedFrames = 0
    private var averaging = Averaging.LIVE

    fun process(block: FloatArray): MeterReading {
        filter.process(block)
        meter.process(filter.flat, filter.rolledOff, block.any(::isClipped))
        for (sample in filter.flat) {
            if (analyzer.add(sample)) addFrame()
            if (quickAnalyzer.add(sample)) {
                val levels = toneLevels(quickAnalyzer.power, quickAnalyzer.binWidth, Spectrogram.FREQUENCIES)
                column = FloatArray(levels.size) { levels[it].toFloat() }
            }
        }
        return meter.reading()
    }

    fun resetRun() {
        meter.resetRun()
        averagedFrames = 0
    }

    fun setAveraging(value: Averaging) {
        if (value == averaging) return
        averaging = value
        averagedFrames = 0
    }

    private fun addFrame() {
        averagedFrames++
        val steady = averaging.seconds?.let { 1 - exp(-PressureFilter.BLOCK / (it * SAMPLE_RATE)) } ?: 0.0
        val weight = max(steady, 1.0 / averagedFrames)
        for (k in average.indices) average[k] += weight * (analyzer.power[k] - average[k])
    }

    /** The newest spectrogram column, if there is one that has not been taken yet. */
    fun takeColumn(): FloatArray? = column.also { column = null }

    fun spectrum(): SpectrumView? {
        if (averagedFrames == 0) return null
        val width = analyzer.binWidth
        var top = ceil(20 / width).toInt()
        for (k in top..(20_000 / width).toInt()) {
            if (average[k] * audibility[k] > average[top] * audibility[top]) top = k
        }
        return SpectrumView(
            bands = Bands.THIRD_OCTAVE.sum(average, width).map(::powerToDb).toDoubleArray(),
            line = toneLevels(average, width, SpectrumView.LINE_FREQUENCIES),
            peakFrequency = peakPosition(top) * width,
            peakLevel = powerToDb(average[top] / SpectrumAnalyzer.HANN_PEAK_TO_TONE),
        )
    }

    /** Finds a tone between bins by fitting a parabola to the levels around the peak bin. */
    private fun peakPosition(k: Int): Double {
        val a = powerToDb(average[k - 1])
        val b = powerToDb(average[k])
        val c = powerToDb(average[k + 1])
        val curvature = a - 2 * b + c
        return if (curvature < 0) k + 0.5 * (a - c) / curvature else k.toDouble()
    }
}

/** Highest level around each of the evenly log-spaced [frequencies], scaled to read a steady tone correctly. */
private fun toneLevels(power: DoubleArray, binWidth: Double, frequencies: DoubleArray): DoubleArray {
    val halfStep = (frequencies[1] / frequencies[0]).pow(0.5)
    return DoubleArray(frequencies.size) { i ->
        val low = (frequencies[i] / halfStep / binWidth).roundToInt()
        val high = max(low, (frequencies[i] * halfStep / binWidth).roundToInt()).coerceAtMost(power.size - 1)
        var peak = 0.0
        for (k in low..high) peak = max(peak, power[k])
        powerToDb(peak / SpectrumAnalyzer.HANN_PEAK_TO_TONE)
    }
}

fun MeterReading.logRow(second: Int): LogRow {
    val a = levels.getValue(Weighting.A)
    return LogRow(
        seconds = second,
        laf = a.fast,
        las = a.slow,
        lcs = levels.getValue(Weighting.C).slow,
        lzs = levels.getValue(Weighting.Z).slow,
        laeq = a.leq,
    )
}

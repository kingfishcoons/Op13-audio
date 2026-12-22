package com.kingfishcoons.op13audio.core

import java.util.Locale
import kotlin.math.ln

/** A microphone's response in dB against frequency, interpolated on a log-frequency axis. */
class ResponseCurve(val frequencies: DoubleArray, val gainsDb: DoubleArray) {
    init {
        require(frequencies.size == gainsDb.size && frequencies.size >= 2) { "A curve needs at least two points" }
        require(frequencies[0] > 0) { "Frequencies must be positive" }
        for (i in 1 until frequencies.size) {
            require(frequencies[i] > frequencies[i - 1]) { "Frequencies must increase" }
        }
    }

    /** Response at [frequency]. The end values are held outside the measured range. */
    fun at(frequency: Double): Double {
        if (frequency <= frequencies.first()) return gainsDb.first()
        if (frequency >= frequencies.last()) return gainsDb.last()
        var low = 0
        var high = frequencies.size - 1
        while (high - low > 1) {
            val mid = (low + high) / 2
            if (frequencies[mid] <= frequency) low = mid else high = mid
        }
        val t = ln(frequency / frequencies[low]) / ln(frequencies[high] / frequencies[low])
        return gainsDb[low] + t * (gainsDb[high] - gainsDb[low])
    }

    companion object {
        val FLAT = ResponseCurve(doubleArrayOf(20.0, 20_000.0), doubleArrayOf(0.0, 0.0))
    }
}

/**
 * Everything needed to turn a microphone's samples into sound pressure.
 *
 * [fullScaleSpl] is the SPL at which the samples would have an RMS of 1.0. A sine that just
 * reaches full scale has an RMS of 0.707, so the mic clips about 3 dB below this figure.
 */
class MicCalibration(val fullScaleSpl: Double, val response: ResponseCurve) {
    fun withTrim(trimDb: Double) = MicCalibration(fullScaleSpl + trimDb, response)

    companion object {
        /**
         * Starting point for an uncalibrated phone mic. Android asks for a 94 dB SPL tone to
         * record at -36 dBFS (CDD 5.11), but phones may miss that by many dB.
         */
        val PHONE_NOMINAL = MicCalibration(130.0, ResponseCurve.FLAT)
    }
}

/** A calibration text file: either a miniDSP UMIK-1 file or one this app wrote. */
class CalibrationFile(
    val response: ResponseCurve,
    val sensFactorDb: Double?,
    val analogGainDb: Double?,
    val serial: String?,
    val fullScaleSpl: Double?,
) {
    /**
     * Calibration for a UMIK-1.
     *
     * miniDSP's Sens Factor is the reading, in dBFS, for 100 dB SPL with 24 dB of digital gain
     * applied. At 0 dB gain that puts an RMS of 1.0 at 100 + 24 - Sens Factor. [trimDb] absorbs
     * whatever gain the phone's USB input adds, which Android does not report.
     */
    fun umik1(trimDb: Double = 0.0): MicCalibration {
        val sens = requireNotNull(sensFactorDb) { "This file has no Sens Factor line" }
        return MicCalibration(UMIK1_FULL_SCALE_SPL - sens + trimDb, response)
    }

    fun phone(): MicCalibration {
        val fullScale = requireNotNull(fullScaleSpl) { "This file has no Full Scale SPL line" }
        return MicCalibration(fullScale, response)
    }

    companion object {
        const val UMIK1_FULL_SCALE_SPL = 124.0

        private const val NUMBER = """([-+]?(?:\d+\.?\d*|\.\d+))"""
        private val SENS_FACTOR = Regex("""Sens\s*Factor\s*=\s*$NUMBER\s*dB""", RegexOption.IGNORE_CASE)
        private val ANALOG_GAIN = Regex("""AGain\s*=\s*$NUMBER\s*dB""", RegexOption.IGNORE_CASE)
        private val SERIAL = Regex("""SER\s*NO\s*:\s*([\w-]+)""", RegexOption.IGNORE_CASE)
        private val FULL_SCALE = Regex("""Full\s*Scale\s*SPL\s*=\s*$NUMBER\s*dB""", RegexOption.IGNORE_CASE)
        private val SEPARATOR = Regex("""[\s,;]+""")

        /** Reads a calibration file, or throws [IllegalArgumentException] saying what is wrong. */
        fun parse(text: String): CalibrationFile {
            val frequencies = ArrayList<Double>()
            val gains = ArrayList<Double>()
            val header = StringBuilder()
            for (rawLine in text.removePrefix("\uFEFF").lineSequence()) {
                val line = rawLine.trim()
                if (line.isEmpty()) continue
                val fields = line.split(SEPARATOR)
                val frequency = fields[0].toDoubleOrNull()
                if (frequency == null) {
                    header.append(line).append('\n')
                    continue
                }
                val gain = fields.getOrNull(1)?.toDoubleOrNull()
                require(gain != null && gain.isFinite() && frequency.isFinite()) { "Can't read this line: $line" }
                frequencies += frequency
                gains += gain
            }
            require(frequencies.size >= 2) { "No frequency and gain data found in this file" }
            fun number(pattern: Regex) = pattern.find(header)?.groupValues?.get(1)?.toDouble()
            return CalibrationFile(
                response = ResponseCurve(frequencies.toDoubleArray(), gains.toDoubleArray()),
                sensFactorDb = number(SENS_FACTOR),
                analogGainDb = number(ANALOG_GAIN),
                serial = SERIAL.find(header)?.groupValues?.get(1),
                fullScaleSpl = number(FULL_SCALE),
            )
        }

        /** Writes a calibration in the same layout, which REW and similar tools can also read. */
        fun format(calibration: MicCalibration, title: String): String = buildString {
            append("\"").append(title.replace('"', '\'').replace('\n', ' ')).append("\"\n")
            append(String.format(Locale.ROOT, "\"Full Scale SPL =%.3fdB\"\n", calibration.fullScaleSpl))
            val curve = calibration.response
            for (i in curve.frequencies.indices) {
                append(String.format(Locale.ROOT, "%.3f\t%.4f\n", curve.frequencies[i], curve.gainsDb[i]))
            }
        }
    }
}

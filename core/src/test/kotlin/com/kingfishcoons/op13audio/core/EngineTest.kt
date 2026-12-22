package com.kingfishcoons.op13audio.core

import java.io.ByteArrayOutputStream
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EngineTest {
    /** Feeds [signal] through the same chain the app uses. */
    private fun measure(signal: FloatArray, calibration: MicCalibration): MeterReading {
        val filter = PressureFilter(calibration)
        val meter = SplMeter()
        for (start in 0..signal.size - PressureFilter.BLOCK step PressureFilter.BLOCK) {
            val block = signal.copyOfRange(start, start + PressureFilter.BLOCK)
            filter.process(block)
            meter.process(filter.flat, filter.rolledOff, block.any(::isClipped))
        }
        return meter.reading()
    }

    private fun sine(frequency: Double, rmsDbfs: Double, seconds: Double = 5.0) =
        FloatArray((seconds * SAMPLE_RATE).toInt()) {
            (dbToAmplitude(rmsDbfs) * sqrt(2.0) * sin(2 * PI * frequency * it / SAMPLE_RATE)).toFloat()
        }

    @Test
    fun weightingCurvesMatchTheStandardTable() {
        // IEC 61672-1 table 3, to its 0.1 dB rounding.
        val table = mapOf(
            31.5 to (-39.4 to -3.0), 63.0 to (-26.2 to -0.8), 125.0 to (-16.1 to -0.2),
            1000.0 to (0.0 to 0.0), 4000.0 to (1.0 to -0.8), 8000.0 to (-1.1 to -3.0), 16000.0 to (-6.6 to -8.5),
        )
        for ((nominal, expected) in table) {
            val exact = 1000 * Math.pow(10.0, Math.round(10 * log10(nominal / 1000)) / 10.0)
            assertEquals(expected.first, Weighting.A.gainDb(exact), 0.06, "A at $nominal")
            assertEquals(expected.second, Weighting.C.gainDb(exact), 0.06, "C at $nominal")
        }
    }

    @Test
    fun meterReadsTonesAtTheRightLevelInEveryWeighting() {
        val calibration = MicCalibration(124.0, ResponseCurve.FLAT)
        for (frequency in listOf(31.5, 125.0, 1000.0, 4000.0, 8000.0, 16000.0)) {
            val reading = measure(sine(frequency, -30.0), calibration)
            for (weighting in Weighting.entries) {
                val expected = 94 + weighting.gainDb(frequency)
                val levels = reading.levels.getValue(weighting)
                assertEquals(expected, levels.fast, 0.15, "$weighting fast at $frequency")
                assertEquals(expected, assertNotNull(levels.leq), 0.1, "$weighting Leq at $frequency")
            }
        }
    }

    @Test
    fun peakIsThreeDbAboveASinesLevel() {
        val reading = measure(sine(1000.0, -30.0), MicCalibration(124.0, ResponseCurve.FLAT))
        assertEquals(97.0, assertNotNull(reading.cPeak), 0.1)
    }

    @Test
    fun slowDecaysAtTheStandardRate() {
        val signal = sine(1000.0, -30.0, 8.0) + FloatArray(PressureFilter.BLOCK * 12)
        val filter = PressureFilter(MicCalibration(124.0, ResponseCurve.FLAT))
        val meter = SplMeter()
        val history = ArrayList<Double>()
        for (start in 0..signal.size - PressureFilter.BLOCK step PressureFilter.BLOCK) {
            filter.process(signal.copyOfRange(start, start + PressureFilter.BLOCK))
            meter.process(filter.flat, filter.rolledOff, false)
            history += meter.reading().levels.getValue(Weighting.Z).slow
        }
        val seconds = 5.0 * PressureFilter.BLOCK / SAMPLE_RATE
        val rate = (history[history.size - 6] - history.last()) / seconds
        assertEquals(4.34, rate, 0.1)
    }

    @Test
    fun meterUndoesTheMicrophonesResponse() {
        val curve = ResponseCurve(doubleArrayOf(20.0, 100.0, 1000.0, 10_000.0), doubleArrayOf(-12.0, -2.0, 0.0, 6.0))
        val calibration = MicCalibration(120.0, curve)
        for (frequency in listOf(40.0, 100.0, 1000.0, 10_000.0)) {
            val reading = measure(sine(frequency, -40 + curve.at(frequency)), calibration)
            assertEquals(80.0, assertNotNull(reading.levels.getValue(Weighting.Z).leq), 0.2, "at $frequency")
        }
    }

    @Test
    fun overloadIsReportedUntilReset() {
        val meter = SplMeter()
        val silence = DoubleArray(SAMPLE_RATE * 2)
        meter.process(silence, silence, clipped = false)
        assertFalse(meter.reading().overloaded)
        meter.process(silence, silence, clipped = true)
        assertTrue(meter.reading().overloaded)
        meter.resetRun()
        assertFalse(meter.reading().overloaded)
        assertNull(meter.reading().cPeak)
    }

    @Test
    fun spectrumPutsAToneInItsBandAtItsLevel() {
        val analyzer = SpectrumAnalyzer()
        for (sample in sine(1000.0, -20.0, 1.0)) analyzer.add(sample.toDouble())
        val bands = Bands.THIRD_OCTAVE.sum(analyzer.power, analyzer.binWidth)
        val index = Bands.THIRD_OCTAVE.centres.indexOfFirst { abs(it - 1000) < 1 }
        assertEquals(-20.0, powerToDb(bands[index]), 0.05)
        assertTrue(powerToDb(bands[index + 2]) < -80)
    }

    @Test
    fun bandsTileTheSpectrumWithoutGaps() {
        for (bands in listOf(Bands.THIRD_OCTAVE, Bands.SIXTH_OCTAVE)) {
            for (i in 1 until bands.size) assertEquals(1.0, bands.lowerEdge(i) / bands.upperEdge(i - 1), 1e-9)
            val width = 3.0
            val total = bands.sum(DoubleArray(8001) { 1.0 }, width).sum() * width
            assertEquals(bands.upperEdge(bands.size - 1) - bands.lowerEdge(0), total, 1e-6)
        }
        assertEquals(31, Bands.THIRD_OCTAVE.size)
        assertEquals(
            listOf("20", "25", "31.5", "1k", "1.25k", "20k"),
            listOf(0, 1, 2, 17, 18, 30).map { Bands.nominalName(Bands.THIRD_OCTAVE.centres[it]) },
        )
    }

    @Test
    fun readsUmikFiles() {
        val text = "\"Sens Factor =-1.378dB, AGain =18dB, SERNO: 7000001\"\r\n10.054\t-5.4683\r\n1000\t0.0\r\n20016.816\t1.2\r\n"
        val file = CalibrationFile.parse(text)
        assertEquals(-1.378, file.sensFactorDb)
        assertEquals(18.0, file.analogGainDb)
        assertEquals("7000001", file.serial)
        assertEquals(125.378, file.umik1().fullScaleSpl, 1e-9)
        assertEquals(119.378, file.umik1(trimDb = -6.0).fullScaleSpl, 1e-9)
        assertEquals(-5.4683, file.response.at(5.0))
        assertEquals(.5, CalibrationFile.parse("Sens Factor =.5dB, SERNO: 1\n20 0\n30 1").sensFactorDb)
    }

    @Test
    fun rejectsFilesThatAreNotCalibrations() {
        assertFailsWith<IllegalArgumentException> { CalibrationFile.parse("hello\nworld") }
        assertFailsWith<IllegalArgumentException> { CalibrationFile.parse("100 0\n50 0") }
        assertFailsWith<IllegalArgumentException> { CalibrationFile.parse("20 0\n30 1").umik1() }
    }

    @Test
    fun phoneCalibrationSurvivesSaving() {
        val original = MicCalibration(121.25, ResponseCurve(doubleArrayOf(20.0, 500.0, 9000.0), doubleArrayOf(-9.5, 0.0, 3.25)))
        val restored = CalibrationFile.parse(CalibrationFile.format(original, "Phone mic")).phone()
        assertEquals(original.fullScaleSpl, restored.fullScaleSpl, 1e-3)
        assertEquals(original.response.at(3000.0), restored.response.at(3000.0), 1e-3)
    }

    @Test
    fun noiseFileIsAValidWav() {
        val out = ByteArrayOutputStream()
        PinkNoise.writeWav(out, 2)
        val bytes = out.toByteArray()
        assertEquals(44 + PinkNoise.PERIOD * 3 * 2, bytes.size)
        assertEquals("WAVEfmt ", String(bytes, 8, 8))
    }

    // --- Whole calibrations, with simulated microphones in a simulated room ---

    private val umikFile = CalibrationFile.parse("\"Sens Factor =-0.8dB, SERNO: 1\"\n20 -1.5\n1000 0\n8000 1\n20000 -2")

    /** A phone-like mic: rolled off in the bass, peaky in the treble, off nominal sensitivity. */
    private val truePhone = MicCalibration(
        117.3,
        ResponseCurve(
            doubleArrayOf(20.0, 60.0, 200.0, 1000.0, 4000.0, 9000.0, 14_000.0, 20_000.0),
            doubleArrayOf(-14.0, -4.0, 0.0, 0.0, 1.5, 9.0, 2.0, -10.0),
        ),
    )

    /** What [mic] records of the test noise at [spl] dB, with its own broadband hiss added. */
    private fun record(mic: MicCalibration, spl: Double?, seed: Long, hissDbfs: Double = -85.0): FloatArray {
        val n = PinkNoise.PERIOD
        val re = DoubleArray(n)
        val im = DoubleArray(n)
        if (spl != null) {
            val noise = PinkNoise.period()
            val rms = powerToDb(noise.sumOf { it.toDouble() * it } / n)
            for (i in 0 until n) re[i] = noise[i].toDouble()
            val fft = Fft(n)
            fft.forward(re, im)
            for (k in 0 until n) {
                val frequency = (if (k <= n / 2) k else n - k).toDouble() * SAMPLE_RATE / n
                val gain = dbToAmplitude(spl - rms - mic.fullScaleSpl + mic.response.at(frequency.coerceAtLeast(1.0)))
                re[k] *= gain
                im[k] *= gain
            }
            fft.inverse(re, im)
        }
        val random = Random(seed)
        val hiss = dbToAmplitude(hissDbfs)
        val offset = random.nextInt(n)
        return FloatArray(CaptureBuilder.SAMPLES) { (re[(it + offset) % n] + hiss * random.nextGaussian()).toFloat() }
    }

    private fun capture(samples: FloatArray) = CaptureBuilder().apply { add(samples) }.build()

    private fun session(
        level: Double = 80.0,
        levelAfter: Double = level,
        phoneQuietLevel: Double = level - 12,
    ): CalibrationSession {
        val umik = umikFile.umik1()
        return CalibrationSession(
            umikAmbient = capture(record(umik, null, 1)),
            phoneAmbient = capture(record(truePhone, null, 2)),
            umikBefore = capture(record(umik, level, 3)),
            phone = capture(record(truePhone, level, 4)),
            umikAfter = capture(record(umik, levelAfter, 5)),
            umikQuiet = capture(record(umik, level - 12, 6)),
            phoneQuiet = capture(record(truePhone, phoneQuietLevel, 7)),
        )
    }

    @Test
    fun calibratedPhoneAgreesWithTheTruth() {
        val result = PhoneCalibrator.solve(session(), umikFile.umik1())
        assertEquals(emptySet(), result.problems)
        assertEquals(0.0, assertNotNull(result.linearityErrorDb), 0.1)
        val found = assertNotNull(result.calibration)
        for (frequency in listOf(50.0, 100.0, 1000.0, 4000.0, 9000.0, 14_000.0)) {
            val expected = truePhone.response.at(frequency) - truePhone.fullScaleSpl
            val actual = found.response.at(frequency) - found.fullScaleSpl
            assertEquals(expected, actual, 0.5, "sensitivity at $frequency Hz")
        }
        // The point of it all: a different sound at a different level, heard by the phone.
        val heard = sine(3000.0, 65 - truePhone.fullScaleSpl + truePhone.response.at(3000.0))
        assertEquals(65.0, assertNotNull(measure(heard, found).levels.getValue(Weighting.Z).leq), 0.3)
    }

    @Test
    fun refusesAQuietSource() {
        val result = PhoneCalibrator.solve(session(level = 35.0), umikFile.umik1())
        assertTrue(CalibrationProblem.TOO_QUIET in result.problems)
        assertNull(result.calibration)
    }

    @Test
    fun refusesASourceThatChanged() {
        val result = PhoneCalibrator.solve(session(levelAfter = 82.0), umikFile.umik1())
        assertEquals(setOf(CalibrationProblem.DRIFT), result.problems)
        assertEquals(2.0, result.driftDb, 0.2)
        assertNull(result.calibration)
    }

    @Test
    fun noticesAutomaticGainControl() {
        val result = PhoneCalibrator.solve(session(phoneQuietLevel = 74.0), umikFile.umik1())
        assertEquals(setOf(CalibrationProblem.NOT_LINEAR), result.problems)
        assertEquals(-6.0, assertNotNull(result.linearityErrorDb), 0.2)
        assertNotNull(result.calibration)
    }

    @Test
    fun levelStepNeedsNoReferenceMic() {
        val ambient = capture(record(truePhone, null, 1))
        val loud = capture(record(truePhone, 80.0, 2))
        assertEquals(12.0, assertNotNull(PhoneCalibrator.levelStep(ambient, loud, capture(record(truePhone, 68.0, 3)))), 0.1)
        assertNull(PhoneCalibrator.levelStep(ambient, loud, ambient))
    }
}

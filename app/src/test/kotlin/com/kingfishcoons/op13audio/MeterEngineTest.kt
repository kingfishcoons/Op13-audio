package com.kingfishcoons.op13audio

import com.kingfishcoons.op13audio.core.MicCalibration
import com.kingfishcoons.op13audio.core.PressureFilter
import com.kingfishcoons.op13audio.core.ResponseCurve
import com.kingfishcoons.op13audio.core.SAMPLE_RATE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class MeterEngineTest {
    @Test
    fun strongestToneIgnoresRumble() {
        val engine = MeterEngine(MicCalibration(120.0, ResponseCurve.FLAT))
        for (n in 0 until 40) {
            engine.process(
                FloatArray(PressureFilter.BLOCK) {
                    val t = (n * PressureFilter.BLOCK + it).toDouble() / SAMPLE_RATE
                    (0.05 * sin(2 * PI * 25 * t) + 0.01 * sin(2 * PI * 1000 * t)).toFloat()
                },
            )
        }
        val spectrum = engine.spectrum()!!
        assertEquals(1000.0, spectrum.peakFrequency, 0.1)
        assertEquals("level is shown unweighted", 77.0, spectrum.peakLevel, 1.5)
    }

    @Test
    fun everyAnalyserViewAgreesOnATone() {
        val engine = MeterEngine(MicCalibration(120.0, ResponseCurve.FLAT))
        val frequency = 1500.0
        var column: FloatArray? = null
        for (n in 0 until 40) {
            engine.process(
                FloatArray(PressureFilter.BLOCK) {
                    val t = (n * PressureFilter.BLOCK + it).toDouble() / SAMPLE_RATE
                    (0.01 * sqrt(2.0) * sin(2 * PI * frequency * t)).toFloat()
                },
            )
            column = engine.takeColumn() ?: column
        }
        assertNull("a column is handed out once", engine.takeColumn())

        val spectrum = engine.spectrum()!!
        assertEquals(frequency, spectrum.peakFrequency, 0.1)
        assertEquals(80.0, spectrum.bands.max(), 0.1)
        // Up to 1.4 dB low when a tone falls between two bins.
        assertEquals(80.0, spectrum.line.max(), 1.5)
        val levels = column!!
        val loudest = levels.indices.maxBy { levels[it] }
        assertEquals(80.0, levels[loudest].toDouble(), 1.5)
        assertEquals(0.0, abs(Spectrogram.FREQUENCIES[loudest] / frequency - 1), 0.05)
    }
}

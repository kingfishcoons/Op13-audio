package com.kingfishcoons.op13audio

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.kingfishcoons.op13audio.audio.InputInfo
import com.kingfishcoons.op13audio.core.MicCalibration
import com.kingfishcoons.op13audio.core.PinkNoise
import com.kingfishcoons.op13audio.core.PressureFilter
import com.kingfishcoons.op13audio.core.SAMPLE_RATE
import com.kingfishcoons.op13audio.core.Weighting
import com.kingfishcoons.op13audio.ui.AnalyserScreen
import com.kingfishcoons.op13audio.ui.AnalyserView
import com.kingfishcoons.op13audio.ui.AppFrame
import com.kingfishcoons.op13audio.ui.AppTheme
import com.kingfishcoons.op13audio.ui.CalibrateActions
import com.kingfishcoons.op13audio.ui.CalibrateScreen
import com.kingfishcoons.op13audio.ui.MeterScreen
import com.kingfishcoons.op13audio.ui.Tab
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

/** Draws each screen with simulated sound and writes a picture to app/build/screenshots. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h914dp-xxhdpi")
class ScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private fun shoot(name: String, tab: Tab, content: @Composable () -> Unit) {
        compose.setContent { AppTheme { AppFrame(tab, onTab = {}, content = content) } }
        compose.onRoot().captureRoboImage("build/screenshots/$name.png")
    }

    /** What the meter shows after twenty seconds of quiet pink noise that rises and falls. */
    private fun simulated(): MeterState {
        val engine = MeterEngine(MicCalibration.PHONE_NOMINAL)
        engine.setAveraging(Averaging.SLOW)
        val noise = PinkNoise.period()
        val history = ArrayList<Double>()
        var state = MeterState()
        for (n in 0 until 240) {
            val gain = 0.012f * (1.2f + sin(n / 12f))
            val block = FloatArray(PressureFilter.BLOCK) { gain * noise[(n * PressureFilter.BLOCK + it) % noise.size] }
            val reading = engine.process(block)
            if (reading.seconds > 0) history += reading.levels.getValue(Weighting.A).fast
            state = state.copy(reading = reading)
        }
        return state.copy(
            history = history,
            spectrum = engine.spectrum(),
            averaging = Averaging.SLOW,
            input = InputInfo("the phone's microphone", 9, 1, emptyList()),
        )
    }

    @Test
    fun meter() = shoot("meter", Tab.METER) { MeterScreen(simulated(), SetupState(), {}, {}, {}, {}) }

    @Test
    fun analyserBands() = shoot("analyser", Tab.ANALYSER) { AnalyserScreen(simulated(), {}, {}, {}) }

    @Test
    fun analyserSpectrogram() = shoot("spectrogram", Tab.ANALYSER) {
        AnalyserScreen(simulated().copy(spectrogram = sweep()), {}, {}, {}, AnalyserView.SPECTROGRAM)
    }

    /** A tone that glides from 100 Hz to 10 kHz in 20 seconds, over quiet noise. */
    private fun sweep(): List<FloatArray> {
        val engine = MeterEngine(MicCalibration.PHONE_NOMINAL)
        val noise = PinkNoise.period()
        var phase = 0.0
        return (0 until 20 * SAMPLE_RATE / PressureFilter.BLOCK).mapNotNull { n ->
            val frequency = 100 * 100.0.pow(n * PressureFilter.BLOCK / (20.0 * SAMPLE_RATE))
            engine.process(
                FloatArray(PressureFilter.BLOCK) {
                    phase += 2 * PI * frequency / SAMPLE_RATE
                    (0.01 * sin(phase) + 0.0005 * noise[(n * PressureFilter.BLOCK + it) % noise.size]).toFloat()
                },
            )
            engine.takeColumn()
        }
    }

    @Test
    fun calibrateWithoutUmik() = shoot("calibrate-start", Tab.CALIBRATE) {
        CalibrateScreen(SetupState(), CalibrationState(), MicCheckState(), CalibrateActions())
    }

    @Test
    fun calibratePhoneStep() = shoot("calibrate-phone", Tab.CALIBRATE) {
        CalibrateScreen(
            SetupState(umikLoaded = true, umikSerial = "7000001"),
            CalibrationState(step = CalibrationStep.PHONE, activity = "Measuring with the phone", progress = 0.6f),
            MicCheckState(),
            CalibrateActions(),
        )
    }
}

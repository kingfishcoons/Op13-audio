package com.kingfishcoons.op13audio

import android.app.Application
import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kingfishcoons.op13audio.audio.InputInfo
import com.kingfishcoons.op13audio.audio.Mic
import com.kingfishcoons.op13audio.audio.MicException
import com.kingfishcoons.op13audio.audio.MicInput
import com.kingfishcoons.op13audio.audio.NoisePlayer
import com.kingfishcoons.op13audio.core.CalibrationProblem
import com.kingfishcoons.op13audio.core.CalibrationResult
import com.kingfishcoons.op13audio.core.CalibrationSession
import com.kingfishcoons.op13audio.core.Capture
import com.kingfishcoons.op13audio.core.CaptureBuilder
import com.kingfishcoons.op13audio.core.MeterReading
import com.kingfishcoons.op13audio.core.MicCalibration
import com.kingfishcoons.op13audio.core.PhoneCalibrator
import com.kingfishcoons.op13audio.core.PinkNoise
import com.kingfishcoons.op13audio.core.PressureFilter
import com.kingfishcoons.op13audio.core.SAMPLE_RATE
import com.kingfishcoons.op13audio.core.Weighting
import com.kingfishcoons.op13audio.data.CalibrationStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStream
import java.util.Locale
import kotlin.math.abs

data class MeterState(
    val mic: Mic = Mic.PHONE,
    val reading: MeterReading? = null,
    /** A-weighted Fast levels for the chart, oldest first. */
    val history: List<Double> = emptyList(),
    val spectrum: SpectrumView? = null,
    /** [Spectrogram] columns, oldest first. */
    val spectrogram: List<FloatArray> = emptyList(),
    val averaging: Averaging = Averaging.LIVE,
    val input: InputInfo? = null,
    val error: String? = null,
)

data class SetupState(
    val umikLoaded: Boolean = false,
    val umikSerial: String? = null,
    val umikTrimDb: Double? = null,
    val phoneCalibrated: Boolean = false,
    val phoneDate: String? = null,
    val phoneTrimDb: Double = 0.0,
)

enum class CalibrationStep { AMBIENT, UMIK_BEFORE, PHONE, UMIK_AFTER, RESULT }

data class CalibrationState(
    val step: CalibrationStep = CalibrationStep.AMBIENT,
    val noiseFromApp: Boolean = true,
    /** What is happening now, or null when waiting for the person. */
    val activity: String? = null,
    val progress: Float = 0f,
    val result: CalibrationResult? = null,
    val saved: Boolean = false,
    val error: String? = null,
)

data class MicCheckState(
    val activity: String? = null,
    val progress: Float = 0f,
    val outcome: String? = null,
)

class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val store = CalibrationStore(application)
    private val input = MicInput(application)
    private val player = NoisePlayer()

    private val _meter = MutableStateFlow(MeterState())
    val meter = _meter.asStateFlow()
    private val _setup = MutableStateFlow(SetupState())
    val setup = _setup.asStateFlow()
    private val _calibration = MutableStateFlow(CalibrationState())
    val calibration = _calibration.asStateFlow()
    private val _micCheck = MutableStateFlow(MicCheckState())
    val micCheck = _micCheck.asStateFlow()

    /** One-line result of the last file action. */
    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()

    /** Only one thing may use the microphone at a time. */
    private var audioJob: Job? = null
    private var metering = false

    @Volatile
    private var resetRequested = false
    private val log = ArrayList<LogRow>()

    private val captures = HashMap<String, Capture>()

    init {
        refreshSetup()
    }

    // --- Meter and analyser ---

    fun setMetering(on: Boolean) {
        if (on == metering) return
        metering = on
        if (on) startMeter() else stopAudio()
    }

    fun selectMic(mic: Mic) {
        if (mic == _meter.value.mic) return
        _meter.update { it.copy(mic = mic) }
        if (metering) startMeter()
    }

    fun retryMeter() = startMeter()

    fun resetRun() {
        resetRequested = true
    }

    fun setAveraging(averaging: Averaging) = _meter.update { it.copy(averaging = averaging) }

    private fun startMeter() {
        val mic = _meter.value.mic
        _meter.update { MeterState(mic = mic, averaging = it.averaging) }
        launchAudio {
            val calibration = calibrationFor(mic)
            if (calibration == null) {
                _meter.update { it.copy(error = "Load your UMIK-1's calibration file on the Calibrate tab first.") }
                return@launchAudio
            }
            val engine = withContext(Dispatchers.Default) { MeterEngine(calibration) }
            val history = ArrayDeque<Double>()
            val columns = ArrayDeque<FloatArray>()
            synchronized(log) { log.clear() }
            var lastSecond = 0
            resetRequested = false
            try {
                input.record(mic, sourceFor(mic), onInfo = { info -> _meter.update { it.copy(input = info) } }) { block ->
                    if (resetRequested) {
                        resetRequested = false
                        engine.resetRun()
                        columns.clear()
                        synchronized(log) { log.clear() }
                        lastSecond = 0
                    }
                    engine.setAveraging(_meter.value.averaging)
                    val reading = engine.process(block)
                    if (reading.seconds > 0) {
                        history.addLast(reading.levels.getValue(Weighting.A).fast)
                        if (history.size > HISTORY_POINTS) history.removeFirst()
                    }
                    if (reading.seconds.toInt() > lastSecond) {
                        lastSecond = reading.seconds.toInt()
                        synchronized(log) { if (log.size < MAX_LOG_ROWS) log += reading.logRow(lastSecond) }
                    }
                    engine.takeColumn()?.let {
                        columns.addLast(it)
                        if (columns.size > Spectrogram.COLUMNS) columns.removeFirst()
                    }
                    val spectrum = engine.spectrum()
                    _meter.update {
                        it.copy(reading = reading, history = history.toList(), spectrum = spectrum, spectrogram = columns.toList())
                    }
                    true
                }
            } catch (e: MicException) {
                _meter.update { it.copy(error = e.message) }
            }
        }
    }

    private fun calibrationFor(mic: Mic): MicCalibration? = when (mic) {
        Mic.PHONE -> (store.phone ?: MicCalibration.PHONE_NOMINAL).withTrim(store.phoneTrimDb)
        Mic.UMIK -> store.umikFile?.umik1(store.umikTrimDb ?: 0.0)
    }

    /** The phone's calibration only holds for the audio source it was made with. */
    private fun sourceFor(mic: Mic): Int =
        (if (mic == Mic.PHONE) store.phoneSource else null) ?: input.preferredSource

    // --- Calibration ---

    fun setNoiseFromApp(on: Boolean) = _calibration.update { it.copy(noiseFromApp = on) }

    fun restartCalibration() {
        stopAudio()
        captures.clear()
        _calibration.update { CalibrationState(noiseFromApp = it.noiseFromApp) }
    }

    /** Runs the measurement for the step on screen, and moves on if it works. */
    fun measureStep() {
        val state = _calibration.value
        val umik = store.umikFile?.umik1(store.umikTrimDb ?: 0.0) ?: return
        val withQuiet = state.noiseFromApp
        _calibration.update { it.copy(activity = "Starting", progress = 0f, error = null) }
        launchAudio {
            val report = { activity: String, progress: Float ->
                _calibration.update { it.copy(activity = activity, progress = progress) }
            }
            try {
                when (state.step) {
                    CalibrationStep.AMBIENT -> {
                        player.stop()
                        countDown(report)
                        captures["umikAmbient"] = capture(Mic.UMIK, "Listening to the room with the UMIK-1", report)
                        captures["phoneAmbient"] = capture(Mic.PHONE, "Listening to the room with the phone", report)
                    }
                    CalibrationStep.UMIK_BEFORE -> {
                        if (withQuiet) ensureNoise()
                        countDown(report)
                        captures["umikBefore"] = capture(Mic.UMIK, "Measuring with the UMIK-1", report)
                        if (withQuiet) captures["umikQuiet"] = captureQuiet(Mic.UMIK, report)
                    }
                    CalibrationStep.PHONE -> {
                        if (withQuiet) ensureNoise()
                        countDown(report)
                        captures["phone"] = capture(Mic.PHONE, "Measuring with the phone", report)
                        if (withQuiet) captures["phoneQuiet"] = captureQuiet(Mic.PHONE, report)
                    }
                    CalibrationStep.UMIK_AFTER -> {
                        if (withQuiet) ensureNoise()
                        countDown(report)
                        captures["umikAfter"] = capture(Mic.UMIK, "Checking with the UMIK-1 again", report)
                        player.stop()
                        val result = withContext(Dispatchers.Default) { PhoneCalibrator.solve(session(), umik) }
                        _calibration.update { it.copy(result = result) }
                    }
                    CalibrationStep.RESULT -> return@launchAudio
                }
                _calibration.update {
                    it.copy(step = CalibrationStep.entries[state.step.ordinal + 1], activity = null)
                }
            } catch (e: MicException) {
                _calibration.update { it.copy(activity = null, error = e.message) }
            } catch (e: CancellationException) {
                _calibration.update { it.copy(activity = null, error = "The measurement was interrupted. Start this step again.") }
                throw e
            }
        }
    }

    private fun session() = CalibrationSession(
        umikAmbient = captures.getValue("umikAmbient"),
        phoneAmbient = captures.getValue("phoneAmbient"),
        umikBefore = captures.getValue("umikBefore"),
        phone = captures.getValue("phone"),
        umikAfter = captures.getValue("umikAfter"),
        umikQuiet = captures["umikQuiet"],
        phoneQuiet = captures["phoneQuiet"],
    )

    fun saveCalibration() {
        val calibration = _calibration.value.result?.calibration ?: return
        store.savePhone(calibration, input.preferredSource)
        refreshSetup()
        _calibration.update { it.copy(saved = true) }
    }

    // --- Phone mic check, which needs no UMIK-1 ---

    fun runMicCheck() {
        _micCheck.value = MicCheckState(activity = "Starting")
        launchAudio {
            val report = { activity: String, progress: Float -> _micCheck.value = MicCheckState(activity, progress) }
            try {
                countDown(report)
                val ambient = capture(Mic.PHONE, "Listening to the quiet room", report)
                startNoise(allowPhoneSpeaker = true)
                val ownSpeaker = player.usesPhoneSpeaker()
                val loud = capture(Mic.PHONE, "Measuring the noise", report)
                val quiet = captureQuiet(Mic.PHONE, report)
                val step = PhoneCalibrator.levelStep(ambient, loud, quiet)
                _micCheck.value = MicCheckState(outcome = describeCheck(step, loud.clipped, ownSpeaker))
            } catch (e: MicException) {
                _micCheck.value = MicCheckState(outcome = e.message)
            } catch (e: CancellationException) {
                _micCheck.value = MicCheckState(outcome = "The check was interrupted.")
                throw e
            } finally {
                player.stop()
            }
        }
    }

    private fun describeCheck(step: Double?, clipped: Boolean, ownSpeaker: Boolean): String {
        if (clipped) return "The noise overloaded the microphone. Turn the volume down and run the check again."
        if (step == null) return "The noise was too quiet compared with the room. Turn the volume up and run the check again."
        val measured = String.format(Locale.US, "%.1f", step)
        val setup = "The noise dropped by ${QUIET_STEP_DB.toInt()} dB and the mic heard $measured dB."
        return when {
            abs(step - QUIET_STEP_DB) <= PhoneCalibrator.MAX_LINEARITY_ERROR_DB ->
                "Passed. $setup The mic follows level changes, so a calibration should hold at other levels."
            ownSpeaker ->
                "Unclear. $setup The phone's own speaker adjusts loudness by itself, so repeat this with a Bluetooth speaker."
            else ->
                "Failed. $setup Something is adjusting the level, in the phone or in the speaker. Try another speaker at a moderate volume."
        }
    }

    // --- Shared measuring steps ---

    private suspend fun startNoise(allowPhoneSpeaker: Boolean) {
        withContext(Dispatchers.Default) { player.start() }
        delay(NOISE_SETTLE_MS)
        if (!allowPhoneSpeaker && player.usesPhoneSpeaker()) {
            player.stop()
            throw MicException("The noise is coming from the phone itself. Connect a Bluetooth speaker, or play the noise file from another device.")
        }
    }

    /** The noise plays on between steps, but stops if the app leaves the screen. */
    private suspend fun ensureNoise() {
        if (!player.isPlaying) startNoise(allowPhoneSpeaker = false)
    }

    /** Time to put the phone down and step back. */
    private suspend fun countDown(report: (String, Float) -> Unit) {
        for (left in COUNTDOWN_SECONDS downTo 1) {
            report("Step back. Measuring in $left s", 0f)
            delay(1000)
        }
    }

    private suspend fun captureQuiet(mic: Mic, report: (String, Float) -> Unit): Capture {
        player.attenuate(QUIET_STEP_DB)
        try {
            delay(NOISE_SETTLE_MS)
            return capture(mic, "Measuring again at a lower level", report)
        } finally {
            player.attenuate(0.0)
        }
    }

    private suspend fun capture(mic: Mic, activity: String, report: (String, Float) -> Unit): Capture {
        report(activity, 0f)
        val builder = CaptureBuilder()
        val needed = CaptureBuilder.SAMPLES / PressureFilter.BLOCK
        var blocks = -SETTLE_BLOCKS
        input.record(mic, input.preferredSource, onInfo = {}) { block ->
            if (blocks >= 0) builder.add(block)
            blocks++
            report(activity, blocks.coerceAtLeast(0).toFloat() / needed)
            blocks < needed
        }
        return builder.build()
    }

    // --- Files and adjustments ---

    fun importCalibration(uri: Uri) = fileAction("Could not read that file.") {
        val text = open(uri) { resolver -> resolver.openInputStream(uri)?.use { it.readNBytes(MAX_FILE_BYTES).decodeToString() } }
        store.import(text)
    }

    fun exportPhoneCalibration(uri: Uri) = fileAction("Could not save the calibration.") {
        val text = requireNotNull(store.exportPhone()) { "There is no phone calibration to save yet." }
        write(uri) { it.write(text.toByteArray()) }
        "Phone calibration saved."
    }

    fun exportNoise(uri: Uri) = fileAction("Could not save the noise file.") {
        write(uri) { PinkNoise.writeWav(it, NOISE_FILE_SECONDS) }
        "Noise file saved. Play it on repeat from another device."
    }

    fun exportLog(uri: Uri) = fileAction("Could not save the log.") {
        val rows = synchronized(log) { log.toList() }
        write(uri) { out ->
            val text = buildString {
                append("seconds,LAF,LAS,LCS,LZS,LAeq\n")
                for (row in rows) {
                    append(row.seconds)
                    for (value in listOf(row.laf, row.las, row.lcs, row.lzs, row.laeq)) {
                        append(',')
                        if (value != null) append(String.format(Locale.ROOT, "%.1f", value))
                    }
                    append('\n')
                }
            }
            out.write(text.toByteArray())
        }
        "Saved ${rows.size} seconds of readings."
    }

    fun setUmikTrim(db: Double) {
        store.umikTrimDb = db
        refreshSetup()
    }

    fun setPhoneTrim(db: Double) {
        store.phoneTrimDb = db
        refreshSetup()
    }

    fun clearMessage() {
        _message.value = null
    }

    private fun fileAction(failure: String, action: () -> String) {
        viewModelScope.launch {
            _message.value = withContext(Dispatchers.IO) {
                try {
                    action()
                } catch (e: IllegalArgumentException) {
                    e.message ?: failure
                } catch (_: IOException) {
                    failure
                } catch (_: SecurityException) {
                    failure
                }
            }
            refreshSetup()
        }
    }

    private fun <T> open(uri: Uri, use: (ContentResolver) -> T?): T =
        use(getApplication<Application>().contentResolver) ?: throw IOException("Can't open $uri")

    private fun write(uri: Uri, body: (OutputStream) -> Unit) =
        open(uri) { resolver -> resolver.openOutputStream(uri, "wt")?.use(body) }

    private fun refreshSetup() {
        _setup.value = SetupState(
            umikLoaded = store.umikFile != null,
            umikSerial = store.umikFile?.serial,
            umikTrimDb = store.umikTrimDb,
            phoneCalibrated = store.phone != null,
            phoneDate = store.phoneDate,
            phoneTrimDb = store.phoneTrimDb,
        )
    }

    // --- Running things ---

    private fun launchAudio(block: suspend () -> Unit) {
        val previous = audioJob
        audioJob = viewModelScope.launch {
            previous?.cancelAndJoin()
            block()
        }
    }

    /** Stops any measurement, for example because the app left the screen. */
    fun stopAudio() {
        audioJob?.cancel()
        player.stop()
    }

    override fun onCleared() = stopAudio()

    companion object {
        /** One minute of Fast levels. */
        const val HISTORY_SECONDS = 60
        const val HISTORY_POINTS = HISTORY_SECONDS * SAMPLE_RATE / PressureFilter.BLOCK
        private const val MAX_LOG_ROWS = 24 * 3600
        private const val QUIET_STEP_DB = 12.0
        private const val COUNTDOWN_SECONDS = 5
        private const val NOISE_SETTLE_MS = 2500L
        private const val SETTLE_BLOCKS = 12
        private const val NOISE_FILE_SECONDS = 600
        private const val MAX_FILE_BYTES = 1 shl 20
    }
}

/** Why a calibration failed, or what to watch for, in words. */
fun CalibrationProblem.explain(): String = when (this) {
    CalibrationProblem.TOO_QUIET -> "The noise did not rise far enough above the room. Turn it up or find a quieter room."
    CalibrationProblem.CLIPPED -> "A microphone overloaded. Turn the noise down."
    CalibrationProblem.DRIFT -> "The two UMIK-1 measurements disagree. Keep the speaker's volume fixed and put the mic back in exactly the same spot."
    CalibrationProblem.NOT_LINEAR -> "The phone's level did not follow the UMIK-1's when the noise got quieter. Readings far from the calibration level may be off."
}

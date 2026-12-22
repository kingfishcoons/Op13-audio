package com.kingfishcoons.op13audio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.kingfishcoons.op13audio.CalibrationState
import com.kingfishcoons.op13audio.CalibrationStep
import com.kingfishcoons.op13audio.MicCheckState
import com.kingfishcoons.op13audio.SetupState
import com.kingfishcoons.op13audio.core.CalibrationResult
import com.kingfishcoons.op13audio.explain
import java.util.Locale
import kotlin.math.roundToInt

class CalibrateActions(
    val importFile: () -> Unit = {},
    val exportPhone: () -> Unit = {},
    val exportNoise: () -> Unit = {},
    val setUmikTrim: (Double) -> Unit = {},
    val setPhoneTrim: (Double) -> Unit = {},
    val setNoiseFromApp: (Boolean) -> Unit = {},
    val measure: () -> Unit = {},
    val cancel: () -> Unit = {},
    val restart: () -> Unit = {},
    val save: () -> Unit = {},
    val runMicCheck: () -> Unit = {},
)

@Composable
fun CalibrateScreen(setup: SetupState, calibration: CalibrationState, micCheck: MicCheckState, actions: CalibrateActions) = Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
) {
    val busy = calibration.activity != null || micCheck.activity != null

    Section("UMIK-1 file") {
        Text(
            when {
                !setup.umikLoaded -> "Load the calibration file miniDSP provides for your serial number."
                setup.umikSerial != null -> "Loaded, serial ${setup.umikSerial}."
                else -> "Loaded."
            },
        )
        SecondaryButton(actions.importFile, enabled = !busy) { Text("Load calibration file") }
    }

    if (setup.umikLoaded) {
        Section("Check the UMIK-1 level") {
            Text(
                "Phones can add gain to a USB mic without saying so. Once, compare the UMIK-1 reading on the Meter tab " +
                    "with REW on a computer or a 94 dB calibrator, and enter the difference here. Do this before you calibrate the phone.",
            )
            TrimField("Add to UMIK-1 readings", setup.umikTrimDb, enabled = !busy, actions.setUmikTrim)
        }
        Section("Calibrate the phone mic") { Wizard(calibration, busy, actions) }
    }

    Section("Check the phone mic") {
        Text(
            "No UMIK-1 needed. The app plays noise at four levels and checks that the mic follows each change. " +
                "Use a Bluetooth speaker in a quiet room. A louder volume tests more of the mic's range. It takes about a minute.",
        )
        if (micCheck.activity != null) {
            Progress(micCheck.activity, micCheck.progress, actions.cancel)
        } else {
            micCheck.outcome?.let { Text(it) }
            SecondaryButton(actions.runMicCheck, enabled = !busy) { Text("Run mic check") }
        }
    }

    Section("Phone mic level") {
        Text(
            if (setup.phoneCalibrated) {
                "Calibrated" + (setup.phoneDate?.let { " on $it" } ?: "") + ". You can still shift the level by hand."
            } else {
                "Until you calibrate, you can match the level to a sound level meter you trust."
            },
        )
        TrimField("Add to phone readings", setup.phoneTrimDb, enabled = !busy, actions.setPhoneTrim)
        if (setup.phoneCalibrated) {
            SecondaryButton(actions.exportPhone, enabled = !busy) { Text("Save calibration as a file") }
        }
    }
}

@Composable
private fun Wizard(state: CalibrationState, busy: Boolean, actions: CalibrateActions) {
    if (state.step == CalibrationStep.RESULT) {
        state.result?.let { Result(it, state.saved, actions) }
        return
    }
    Text("Step ${state.step.ordinal + 1} of 4", color = Palette.InkSoft, style = MaterialTheme.typography.labelLarge)
    Text(
        when (state.step) {
            CalibrationStep.AMBIENT ->
                "Set up a speaker about 1 m away and point the UMIK-1 at it. Plug the UMIK-1 into the phone. " +
                    "This step listens to the quiet room, so keep the noise off."
            CalibrationStep.UMIK_BEFORE ->
                "Leave the UMIK-1 where it is and mark where its tip sits. " +
                    if (state.noiseFromApp) {
                        "The app will play noise through your Bluetooth speaker. Set the volume to loud conversation, about 75 dB, and don't change it again."
                    } else {
                        "Start the noise file on repeat now, at about 75 dB, and don't change the volume again."
                    }
            CalibrationStep.PHONE ->
                "Move the UMIK-1 aside. Put the bottom edge of the phone, where its mic is, exactly where the UMIK-1's tip was, pointing at the speaker. " +
                    "You can unplug the UMIK-1 for this."
            CalibrationStep.UMIK_AFTER ->
                "Put the UMIK-1 back in the marked spot and plug it in. This checks that nothing changed."
            CalibrationStep.RESULT -> ""
        },
    )
    if (state.step == CalibrationStep.AMBIENT && !busy) {
        Choice(listOf(true, false), state.noiseFromApp, { if (it) "Bluetooth speaker" else "Other device" }, actions.setNoiseFromApp)
        if (!state.noiseFromApp) {
            Text("Copy the noise file to the device that will play it. The level-tracking check is skipped this way.", color = Palette.InkSoft)
            SecondaryButton(actions.exportNoise) { Text("Save noise file") }
        }
    }
    state.error?.let { Notice(it, Palette.Critical) }
    if (state.activity != null) {
        Progress(state.activity, state.progress, actions.cancel)
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(actions.measure, enabled = !busy) { Text("Measure") }
            if (state.step != CalibrationStep.AMBIENT) {
                SecondaryButton(actions.restart, enabled = !busy) { Text("Start over") }
            }
        }
    }
}

@Composable
private fun Result(result: CalibrationResult, saved: Boolean, actions: CalibrateActions) {
    for (problem in result.problems) {
        Notice(problem.explain(), if (result.calibration == null) Palette.Critical else Palette.Warning)
    }
    if (result.calibration != null) {
        Text(
            String.format(
                Locale.US,
                "Valid from %s to %s. Measured at %.0f dBA. The UMIK-1 repeated within %.1f dB%s.",
                hertz(result.lowestFrequency),
                hertz(result.highestFrequency),
                result.levelDbA,
                result.driftDb,
                result.linearityErrorDb?.let { String.format(Locale.US, ", and the phone tracked the level change within %.1f dB", kotlin.math.abs(it)) } ?: "",
            ),
        )
    }
    if (saved) Text("Saved. The phone mic now uses this calibration.")
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (result.calibration != null && !saved) Button(actions.save) { Text("Save") }
        SecondaryButton(actions.restart) { Text("Start over") }
    }
}

private fun hertz(value: Double) =
    if (value >= 1000) String.format(Locale.US, "%.1f kHz", value / 1000) else "${value.roundToInt()} Hz"

@Composable
private fun Progress(activity: String, progress: Float, onCancel: () -> Unit) {
    Text(activity)
    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), trackColor = Palette.Grid)
    SecondaryButton(onCancel) { Text("Cancel") }
}

@Composable
private fun TrimField(label: String, value: Double?, enabled: Boolean, onSet: (Double) -> Unit) {
    var text by remember(value) { mutableStateOf(value?.let { String.format(Locale.US, "%.1f", it) } ?: "") }
    val parsed = text.replace(',', '.').toDoubleOrNull()?.takeIf { it in -60.0..60.0 }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text(label) },
            placeholder = { Text("Not checked") },
            suffix = { Text("dB") },
            singleLine = true,
            enabled = enabled,
            isError = text.isNotEmpty() && parsed == null,
            // The number keypad has no minus sign on many keyboards.
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
            modifier = Modifier.weight(1f),
        )
        Button({ parsed?.let(onSet) }, enabled = enabled && parsed != null) { Text("Set") }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxWidth().background(Palette.Surface, RoundedCornerShape(12.dp)).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
) {
    Text(title, style = MaterialTheme.typography.titleMedium)
    content()
}

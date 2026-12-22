package com.kingfishcoons.op13audio.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kingfishcoons.op13audio.AppViewModel
import com.kingfishcoons.op13audio.MeterState
import com.kingfishcoons.op13audio.SetupState
import com.kingfishcoons.op13audio.audio.Mic
import com.kingfishcoons.op13audio.audio.sourceName
import com.kingfishcoons.op13audio.core.Weighting
import java.util.Locale

fun Double?.level(): String = if (this == null) "–" else String.format(Locale.US, "%.1f", this)

@Composable
fun MeterScreen(
    state: MeterState,
    setup: SetupState,
    onMic: (Mic) -> Unit,
    onReset: () -> Unit,
    onSaveLog: () -> Unit,
    onRetry: () -> Unit,
) = Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
) {
    var weighting by rememberSaveable { mutableStateOf(Weighting.A) }
    var slow by rememberSaveable { mutableStateOf(false) }

    Choice(Mic.entries, state.mic, { if (it == Mic.PHONE) "Phone mic" else "UMIK-1" }, onMic)
    val error = state.error
    if (error != null) {
        Notice(error, Palette.Critical)
        Button(onRetry) { Text("Try again") }
        return@Column
    }

    val levels = state.reading?.levels?.getValue(weighting)
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            (if (slow) levels?.slow else levels?.fast).level(),
            fontSize = 96.sp,
            lineHeight = 100.sp,
            fontWeight = FontWeight.Medium,
        )
        Text("dB$weighting, ${if (slow) "Slow" else "Fast"}", color = Palette.InkSoft)
    }
    Trust(state.mic, setup)
    if (state.reading?.overloaded == true) {
        Notice("Overload: the sound was too loud for this mic, so this run reads low. Tap Reset to start again.", Palette.Critical)
    }

    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Choice(Weighting.entries, weighting, { it.name }, { weighting = it }, Modifier.weight(3f))
        Choice(listOf(false, true), slow, { if (it) "Slow" else "Fast" }, { slow = it }, Modifier.weight(2.4f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Tile("Leq", levels?.leq.level(), Modifier.weight(1f))
        Tile("Max", levels?.max.level(), Modifier.weight(1f))
        Tile("Min", levels?.min.level(), Modifier.weight(1f))
        Tile("C peak", state.reading?.cPeak.level(), Modifier.weight(1f))
    }
    HistoryChart(state.history)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        SecondaryButton(onReset) { Text("Reset") }
        SecondaryButton(onSaveLog) { Text("Save log") }
        val seconds = state.reading?.seconds?.toInt() ?: 0
        Text(String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60), color = Palette.InkSoft)
    }
    state.input?.let { input ->
        Text(
            "Recording from ${input.device}. ${sourceName(input.source)} input, 48 kHz." +
                input.microphones.joinToString("") { "\nMic: $it" },
            color = Palette.InkSoft,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** Says how far to believe the number above it. */
@Composable
private fun Trust(mic: Mic, setup: SetupState) = when {
    mic == Mic.UMIK && setup.umikTrimDb == null ->
        Notice("UMIK-1 file applied. The phone's USB gain has not been checked yet: see the Calibrate tab.", Palette.Warning)
    mic == Mic.UMIK -> Note("UMIK-1 file applied, level checked")
    setup.phoneCalibrated -> Note("Calibrated" + (setup.phoneDate?.let { " $it" } ?: "") + adjustment(setup.phoneTrimDb))
    setup.phoneTrimDb != 0.0 -> Notice("Level adjusted by hand${adjustment(setup.phoneTrimDb)}. Tone is not calibrated.", Palette.Warning)
    else -> Notice("Not calibrated. Readings could be off by 10 dB or more.", Palette.Warning)
}

private fun adjustment(db: Double) = if (db == 0.0) "" else String.format(Locale.US, " (%+.1f dB)", db)

@Composable
private fun Note(text: String) =
    Text(text, Modifier.fillMaxWidth(), color = Palette.InkSoft, style = MaterialTheme.typography.bodyMedium)

@Composable
fun Notice(text: String, color: Color) = Row(
    Modifier.fillMaxWidth().background(Palette.Surface, RoundedCornerShape(8.dp)).padding(12.dp),
    horizontalArrangement = Arrangement.spacedBy(10.dp),
) {
    Text("!", color = color, fontWeight = FontWeight.Bold)
    Text(text, style = MaterialTheme.typography.bodyMedium)
}

@Composable
fun SecondaryButton(onClick: () -> Unit, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) = OutlinedButton(
    onClick,
    enabled = enabled,
    colors = ButtonDefaults.outlinedButtonColors(contentColor = Palette.Ink),
    content = content,
)

@Composable
private fun Tile(label: String, value: String, modifier: Modifier) =
    Column(modifier.background(Palette.Surface, RoundedCornerShape(8.dp)).padding(10.dp)) {
        Text(label, color = Palette.InkSoft, style = MaterialTheme.typography.labelMedium)
        Text(value, style = MaterialTheme.typography.titleLarge, maxLines = 1)
    }

@Composable
fun <T> Choice(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth(),
) = SingleChoiceSegmentedButtonRow(modifier) {
    options.forEachIndexed { index, option ->
        SegmentedButton(
            selected = option == selected,
            onClick = { onSelect(option) },
            shape = SegmentedButtonDefaults.itemShape(index, options.size),
            icon = {},
        ) { Text(label(option), maxLines = 1) }
    }
}

@Composable
private fun HistoryChart(history: List<Double>) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Text("Last minute, dBA Fast", color = Palette.InkSoft, style = MaterialTheme.typography.labelMedium)
    val measurer = rememberTextMeasurer()
    val labels = TextStyle(color = Palette.InkSoft, fontSize = 11.sp)
    Canvas(Modifier.fillMaxWidth().height(140.dp).semantics { contentDescription = "Level over the last minute" }) {
        val left = 30.dp.toPx()
        fun y(level: Double) = (size.height * (1 - (level - 20) / 100)).toFloat().coerceIn(0f, size.height)
        for (level in 20..120 step 20) {
            val lineY = y(level.toDouble())
            drawLine(Palette.Grid, Offset(left, lineY), Offset(size.width, lineY), 1.dp.toPx())
            val text = measurer.measure("$level", labels)
            drawText(text, topLeft = Offset(0f, (lineY - text.size.height / 2f).coerceIn(0f, size.height - text.size.height)))
        }
        if (history.size < 2) return@Canvas
        val step = (size.width - left) / (AppViewModel.HISTORY_POINTS - 1)
        val path = Path()
        history.forEachIndexed { i, level ->
            val x = size.width - (history.size - 1 - i) * step
            if (i == 0) path.moveTo(x, y(level)) else path.lineTo(x, y(level))
        }
        drawPath(path, Palette.Series, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round))
    }
}

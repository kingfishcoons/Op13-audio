package com.kingfishcoons.op13audio.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import com.kingfishcoons.op13audio.Averaging
import com.kingfishcoons.op13audio.MeterState
import com.kingfishcoons.op13audio.SpectrumView
import com.kingfishcoons.op13audio.core.Bands
import java.util.Locale
import kotlin.math.ln
import kotlin.math.roundToInt

private const val TOP_DB = 110.0
private const val BOTTOM_DB = 0.0

enum class AnalyserView(val label: String) { BANDS("1/3 octave"), FFT("FFT"), SPECTROGRAM("Spectrogram") }

internal fun frequencyText(hz: Double) =
    if (hz >= 1000) String.format(Locale.US, "%.2f kHz", hz / 1000) else String.format(Locale.US, "%.1f Hz", hz)

@Composable
fun AnalyserScreen(
    state: MeterState,
    onAveraging: (Averaging) -> Unit,
    onReset: () -> Unit,
    onRetry: () -> Unit,
    firstView: AnalyserView = AnalyserView.BANDS,
) = Column(
    Modifier.fillMaxSize().padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
) {
    var view by rememberSaveable { mutableStateOf(firstView) }
    /** Where the person last touched, as fractions of the plot's width and height. */
    var cursor by remember(view) { mutableStateOf<Offset?>(null) }

    Choice(AnalyserView.entries, view, { it.label }, { view = it })
    val error = state.error
    if (error != null) {
        Notice(error, Palette.Critical)
        Button(onRetry) { Text("Try again") }
        return@Column
    }
    val spectrum = state.spectrum
    val readout = when {
        spectrum == null -> "Listening"
        else -> cursor?.let { if (view == AnalyserView.SPECTROGRAM) readAt(state.spectrogram, it) else readAt(spectrum, view, it.x) }
            ?: "Strongest: ${frequencyText(spectrum.peakFrequency)} at ${spectrum.peakLevel.level()} dB"
    }
    Text(readout, style = MaterialTheme.typography.titleMedium)

    val measurer = rememberTextMeasurer()
    Canvas(
        Modifier
            .fillMaxWidth()
            .weight(1f)
            .semantics { contentDescription = "${view.label}. $readout" }
            .pointerInput(view) {
                val plot = plotArea(size.toSize())
                fun at(touch: Offset) = Offset(
                    ((touch.x - plot.left) / plot.width).coerceIn(0f, 1f),
                    ((touch.y - plot.top) / plot.height).coerceIn(0f, 1f),
                )
                awaitEachGesture {
                    cursor = at(awaitFirstDown().position)
                    while (true) {
                        val change = awaitPointerEvent().changes.first()
                        if (!change.pressed) break
                        cursor = at(change.position)
                        change.consume()
                    }
                }
            },
    ) {
        val plot = plotArea(size)
        val touch = cursor?.let { Offset(plot.left + it.x * plot.width, plot.top + it.y * plot.height) }
        when (view) {
            AnalyserView.BANDS -> {
                axes(plot, measurer)
                spectrum?.let { bars(plot, it, cursor?.let { at -> bandAt(at.x) }) }
            }
            AnalyserView.FFT -> {
                axes(plot, measurer)
                spectrum?.let { line(plot, it) }
                touch?.let { drawLine(Palette.Ink, Offset(it.x, plot.top), Offset(it.x, plot.bottom), 1.dp.toPx()) }
            }
            AnalyserView.SPECTROGRAM -> {
                spectrogram(plot, state.spectrogram, measurer)
                touch?.let {
                    drawLine(Palette.Ink, Offset(it.x, plot.top), Offset(it.x, plot.bottom), 1.dp.toPx())
                    drawLine(Palette.Ink, Offset(plot.left, it.y), Offset(plot.right, it.y), 1.dp.toPx())
                }
            }
        }
    }
    if (view == AnalyserView.SPECTROGRAM) {
        SpectrogramKey()
    } else {
        Choice(Averaging.entries, state.averaging, { it.label }, onAveraging)
    }
    SecondaryButton({
        cursor = null
        onReset()
    }) { Text("Reset") }
}

private fun Density.plotArea(size: Size) = Rect(30.dp.toPx(), 8.dp.toPx(), size.width, size.height - 20.dp.toPx())

private val bands = Bands.THIRD_OCTAVE
private val axisLow = bands.lowerEdge(0)
private val axisHigh = bands.upperEdge(bands.size - 1)

private fun position(frequency: Double) = (ln(frequency / axisLow) / ln(axisHigh / axisLow)).toFloat()

private fun bandAt(fraction: Float) = (fraction * bands.size).toInt().coerceIn(0, bands.size - 1)

private fun readAt(spectrum: SpectrumView, view: AnalyserView, fraction: Float): String {
    if (view == AnalyserView.BANDS) {
        val band = bandAt(fraction)
        val name = Bands.nominalName(bands.centres[band])
        val unit = if (name.endsWith("k")) "${name.dropLast(1)} kHz" else "$name Hz"
        return "$unit band: ${spectrum.bands[band].level()} dB"
    }
    val frequencies = SpectrumView.LINE_FREQUENCIES
    val start = position(frequencies.first())
    val end = position(frequencies.last())
    val index = ((fraction - start) / (end - start) * (frequencies.size - 1)).roundToInt().coerceIn(frequencies.indices)
    return "${frequencyText(frequencies[index])}: ${spectrum.line[index].level()} dB"
}

private fun levelY(plot: Rect, level: Double) =
    (plot.bottom - (level - BOTTOM_DB) / (TOP_DB - BOTTOM_DB) * plot.height).toFloat().coerceIn(plot.top, plot.bottom)

internal val OCTAVES = listOf(
    31.5 to "31", 63.0 to "63", 125.0 to "125", 250.0 to "250", 500.0 to "500",
    1000.0 to "1k", 2000.0 to "2k", 4000.0 to "4k", 8000.0 to "8k", 16_000.0 to "16k",
)

private fun DrawScope.axes(plot: Rect, measurer: TextMeasurer) {
    val style = TextStyle(color = Palette.InkSoft, fontSize = 11.sp)
    for (level in BOTTOM_DB.toInt()..TOP_DB.toInt() step 20) {
        val y = levelY(plot, level.toDouble())
        drawLine(Palette.Grid, Offset(plot.left, y), Offset(plot.right, y), 1.dp.toPx())
        val text = measurer.measure("$level", style)
        drawText(text, topLeft = Offset(0f, y - text.size.height / 2f))
    }
    for ((frequency, label) in OCTAVES) {
        val x = plot.left + position(frequency) * plot.width
        val text = measurer.measure(label, style)
        drawText(text, topLeft = Offset(x - text.size.width / 2f, plot.bottom + 4.dp.toPx()))
    }
}

private fun DrawScope.bars(plot: Rect, spectrum: SpectrumView, selected: Int?) {
    val slot = plot.width / bands.size
    val corner = CornerRadius(3.dp.toPx())
    spectrum.bands.forEachIndexed { i, level ->
        val left = plot.left + i * slot
        val top = levelY(plot, level)
        if (top >= plot.bottom) return@forEachIndexed
        val bar = Path().apply {
            addRoundRect(
                RoundRect(
                    Rect(Offset(left, top), Size(slot - 2.dp.toPx(), plot.bottom - top)),
                    topLeft = corner,
                    topRight = corner,
                ),
            )
        }
        drawPath(bar, if (i == selected) Palette.Ink else Palette.Series)
    }
}

private fun DrawScope.line(plot: Rect, spectrum: SpectrumView) {
    val path = Path()
    spectrum.line.forEachIndexed { i, level ->
        val x = plot.left + position(SpectrumView.LINE_FREQUENCIES[i]) * plot.width
        if (i == 0) path.moveTo(x, levelY(plot, level)) else path.lineTo(x, levelY(plot, level))
    }
    drawPath(path, Palette.Series, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round))
}

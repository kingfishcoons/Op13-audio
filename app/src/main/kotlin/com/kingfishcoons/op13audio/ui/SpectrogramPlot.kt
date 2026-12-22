package com.kingfishcoons.op13audio.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kingfishcoons.op13audio.Spectrogram
import java.util.Locale
import kotlin.math.ln
import kotlin.math.roundToInt

private const val QUIETEST_DB = 0
private const val LOUDEST_DB = 90

/** One hue from the background to near white, so brighter always means louder. */
private val RAMP = listOf(Palette.Surface, Color(0xFF0E3D7E), Color(0xFF257DE0), Color(0xFF84B9F3), Color(0xFFF2F8FF))

private val COLOURS = IntArray(256) {
    val position = it / 255f * (RAMP.size - 1)
    val from = position.toInt().coerceAtMost(RAMP.size - 2)
    lerp(RAMP[from], RAMP[from + 1], position - from).toArgb()
}

private fun colour(level: Float) =
    COLOURS[((level - QUIETEST_DB) / (LOUDEST_DB - QUIETEST_DB) * 255).roundToInt().coerceIn(0, 255)]

/** Time runs left to right with the newest sound at the right edge. High frequencies are at the top. */
internal fun DrawScope.spectrogram(plot: Rect, columns: List<FloatArray>, measurer: TextMeasurer) {
    val rows = Spectrogram.FREQUENCIES.size
    val width = Spectrogram.COLUMNS
    val pixels = IntArray(width * rows) { COLOURS[0] }
    columns.forEachIndexed { i, column ->
        val x = width - columns.size + i
        for (row in 0 until rows) pixels[(rows - 1 - row) * width + x] = colour(column[row])
    }
    drawImage(
        Bitmap.createBitmap(pixels, width, rows, Bitmap.Config.ARGB_8888).asImageBitmap(),
        dstOffset = IntOffset(plot.left.roundToInt(), plot.top.roundToInt()),
        dstSize = IntSize(plot.width.roundToInt(), plot.height.roundToInt()),
    )

    val style = TextStyle(color = Palette.InkSoft, fontSize = 11.sp)
    val lowest = Spectrogram.FREQUENCIES.first()
    val range = ln(Spectrogram.FREQUENCIES.last() / lowest)
    for ((frequency, label) in OCTAVES) {
        val y = plot.bottom - (ln(frequency / lowest) / range).toFloat() * plot.height
        val text = measurer.measure(label, style)
        drawText(text, topLeft = Offset(0f, y - text.size.height / 2f))
    }
    for (secondsAgo in 0..Spectrogram.SECONDS step 10) {
        val text = measurer.measure(if (secondsAgo == 0) "now" else "$secondsAgo s ago", style)
        val x = plot.right - plot.width * secondsAgo / Spectrogram.SECONDS - text.size.width / 2f
        drawText(text, topLeft = Offset(x.coerceIn(plot.left, plot.right - text.size.width), plot.bottom + 4.dp.toPx()))
    }
}

/** The sound at [cursor], given as fractions of the plot from its top left. */
internal fun readAt(columns: List<FloatArray>, cursor: Offset): String {
    val fromRight = ((1 - cursor.x) * (Spectrogram.COLUMNS - 1)).roundToInt()
    val row = ((1 - cursor.y) * (Spectrogram.FREQUENCIES.size - 1)).roundToInt()
    val place = String.format(
        Locale.US,
        "%s, %.0f s ago",
        frequencyText(Spectrogram.FREQUENCIES[row]),
        (1 - cursor.x) * Spectrogram.SECONDS,
    )
    val level = columns.getOrNull(columns.size - 1 - fromRight)?.get(row)?.toDouble() ?: return "$place: not measured yet"
    return "$place: ${level.level()} dB"
}

@Composable
internal fun SpectrogramKey() = Row(
    Modifier.fillMaxWidth().height(48.dp),
    horizontalArrangement = Arrangement.spacedBy(10.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text("$QUIETEST_DB dB", color = Palette.InkSoft, style = MaterialTheme.typography.labelMedium)
    Box(Modifier.weight(1f).height(10.dp).background(Brush.horizontalGradient(RAMP)))
    Text("$LOUDEST_DB dB", color = Palette.InkSoft, style = MaterialTheme.typography.labelMedium)
}

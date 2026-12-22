package com.kingfishcoons.op13audio.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** One dark theme: a meter is often read in dim rooms. */
object Palette {
    val Page = Color(0xFF0B0B0B)
    val Surface = Color(0xFF191919)
    val Raised = Color(0xFF262626)
    val Ink = Color(0xFFEFEFEF)
    val InkSoft = Color(0xFF9C9C9C)
    val Grid = Color(0xFF303030)
    val Series = Color(0xFF338CED)
    val SeriesSoft = Color(0xFF1757AC)
    val Warning = Color(0xFFFBB315)
    val Critical = Color(0xFFEB6263)
}

@Composable
fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Palette.Series,
        onPrimary = Palette.Page,
        secondaryContainer = Palette.SeriesSoft,
        onSecondaryContainer = Palette.Ink,
        background = Palette.Page,
        onBackground = Palette.Ink,
        surface = Palette.Page,
        onSurface = Palette.Ink,
        onSurfaceVariant = Palette.InkSoft,
        surfaceContainer = Palette.Surface,
        surfaceContainerHighest = Palette.Raised,
        outline = Palette.InkSoft,
        outlineVariant = Palette.Grid,
        error = Palette.Critical,
    ),
    content = content,
)

package edu.oakridge.campus.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val WarmCream = Color(0xFFFAF8F4)
val WarmParchment = Color(0xFFF3EFE6)
val ForestGreen = Color(0xFF1B4332)
val ForestGreenHover = Color(0xFF2D6A4F)
val GoldAccent = Color(0xFFD4A373)
val SlateInk = Color(0xFF1E293B)
val SlateMuted = Color(0xFF526071)
val HairlineBorder = Color(0xFFE5DFD3)

private val EduNexColorScheme = lightColorScheme(
    primary = ForestGreen,
    onPrimary = WarmCream,
    secondary = ForestGreenHover,
    onSecondary = WarmCream,
    tertiary = GoldAccent,
    background = WarmCream,
    onBackground = SlateInk,
    surface = Color.White,
    onSurface = SlateInk,
    surfaceVariant = WarmParchment,
    onSurfaceVariant = SlateMuted,
    outline = HairlineBorder,
)

@Composable
fun EduNexTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = EduNexColorScheme,
        content = content
    )
}

@Composable
fun OakridgeCampusTheme(content: @Composable () -> Unit) {
    EduNexTheme(content = content)
}

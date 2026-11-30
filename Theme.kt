package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val AviatorDarkColorScheme = darkColorScheme(
    primary = AviatorRed,
    onPrimary = TextPrimary,
    primaryContainer = AviatorCardElevated,
    onPrimaryContainer = TextPrimary,
    secondary = AviatorGreen,
    onSecondary = AviatorBgDeep,
    secondaryContainer = AviatorGreenDark,
    onSecondaryContainer = TextPrimary,
    tertiary = TierPurple,
    onTertiary = TextPrimary,
    background = AviatorBgDeep,
    onBackground = TextPrimary,
    surface = AviatorBgSurface,
    onSurface = TextPrimary,
    surfaceVariant = AviatorCardBg,
    onSurfaceVariant = TextSecondary,
    outline = AviatorBorder,
    outlineVariant = AviatorBorder,
    error = DangerCrimson,
    onError = TextPrimary,
)

private val AviatorShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
)

@Composable
fun AviatorCrashTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = AviatorDarkColorScheme,
        typography = AviatorTypography,
        shapes = AviatorShapes,
        content = content,
    )
}

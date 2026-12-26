package com.joaobueno13.nexo.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.joaobueno13.nexo.domain.Accent

internal fun colorScheme(accent: Accent, dark: Boolean): ColorScheme =
    if (dark) darkColors(Color(accent.base), Color(accent.light)) else lightColors(Color(accent.base))

private fun darkColors(base: Color, light: Color): ColorScheme {
    val background = Color(0xFF0C0F13)
    val selected = lerp(background, base, 0.7f)
    return darkColorScheme(
        primary = light,
        onPrimary = lerp(base, Color.Black, 0.4f),
        primaryContainer = base,
        onPrimaryContainer = Color.White,
        inversePrimary = base,
        secondary = light,
        onSecondary = lerp(base, Color.Black, 0.4f),
        secondaryContainer = selected,
        onSecondaryContainer = Color.White,
        tertiary = light,
        onTertiary = lerp(base, Color.Black, 0.4f),
        tertiaryContainer = selected,
        onTertiaryContainer = Color.White,
        background = background,
        onBackground = Color(0xFFE6E9ED),
        surface = background,
        onSurface = Color(0xFFE6E9ED),
        surfaceVariant = Color(0xFF2A3037),
        onSurfaceVariant = Color(0xFFB4BBC4),
        surfaceTint = light,
        inverseSurface = Color(0xFFE6E9ED),
        inverseOnSurface = Color(0xFF1B2026),
        outline = Color(0xFF7F8791),
        outlineVariant = Color(0xFF343B43),
        surfaceBright = Color(0xFF333A42),
        surfaceDim = background,
        surfaceContainerLowest = Color(0xFF07090C),
        surfaceContainerLow = Color(0xFF12161B),
        surfaceContainer = Color(0xFF161B21),
        surfaceContainerHigh = Color(0xFF1D232A),
        surfaceContainerHighest = Color(0xFF272E36),
    )
}

private fun lightColors(base: Color): ColorScheme {
    val background = Color(0xFFFAFBFD)
    val selected = lerp(background, base, 0.18f)
    return lightColorScheme(
        primary = base,
        onPrimary = Color.White,
        primaryContainer = base,
        onPrimaryContainer = Color.White,
        inversePrimary = lerp(base, Color.White, 0.7f),
        secondary = base,
        onSecondary = Color.White,
        secondaryContainer = selected,
        onSecondaryContainer = Color(0xFF181C20),
        tertiary = base,
        onTertiary = Color.White,
        tertiaryContainer = selected,
        onTertiaryContainer = Color(0xFF181C20),
        background = background,
        onBackground = Color(0xFF181C20),
        surface = background,
        onSurface = Color(0xFF181C20),
        surfaceVariant = Color(0xFFDFE3E8),
        onSurfaceVariant = Color(0xFF454C54),
        surfaceTint = base,
        inverseSurface = Color(0xFF2D3238),
        inverseOnSurface = Color(0xFFEFF1F4),
        outline = Color(0xFF70777F),
        outlineVariant = Color(0xFFC2C8CF),
        surfaceBright = background,
        surfaceDim = Color(0xFFD8DCE1),
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = Color(0xFFF4F6F8),
        surfaceContainer = Color(0xFFEEF0F3),
        surfaceContainerHigh = Color(0xFFE8EBEE),
        surfaceContainerHighest = Color(0xFFE2E5E9),
    )
}

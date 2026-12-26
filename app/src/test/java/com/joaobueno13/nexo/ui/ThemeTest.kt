package com.joaobueno13.nexo.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.joaobueno13.nexo.domain.Accent
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeTest {
    /** 4,5:1 é o mínimo das normas de acessibilidade para texto. */
    @Test
    fun `textos sao legiveis em todos os temas e cores`() {
        for (accent in Accent.entries) for (dark in listOf(true, false)) with(colorScheme(accent, dark)) {
            val pairs = mapOf(
                "primary/surface" to (primary to surface),
                "primary/surfaceContainerHigh" to (primary to surfaceContainerHigh),
                "primary/secondaryContainer" to (primary to secondaryContainer),
                "onPrimary/primary" to (onPrimary to primary),
                "onPrimaryContainer" to (onPrimaryContainer to primaryContainer),
                "onSecondaryContainer" to (onSecondaryContainer to secondaryContainer),
                "onSurfaceVariant/surface" to (onSurfaceVariant to surface),
                "onSurfaceVariant/secondaryContainer" to (onSurfaceVariant to secondaryContainer),
                "onSurface/surfaceContainerHighest" to (onSurface to surfaceContainerHighest),
                "inversePrimary/inverseSurface" to (inversePrimary to inverseSurface),
            )
            for ((name, colors) in pairs) {
                val contrast = contrast(colors.first, colors.second)
                assertTrue("$name em $accent, escuro=$dark: $contrast", contrast >= 4.5f)
            }
        }
    }

    private fun contrast(a: Color, b: Color): Float {
        val (low, high) = listOf(a.luminance(), b.luminance()).sorted()
        return (high + 0.05f) / (low + 0.05f)
    }
}

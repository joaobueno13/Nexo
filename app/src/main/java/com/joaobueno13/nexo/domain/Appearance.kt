package com.joaobueno13.nexo.domain

enum class Theme { DARK, LIGHT, SYSTEM }

/** [base] preenche botões; [light] é o tom legível em textos e ícones sobre fundo escuro. */
enum class Accent(val base: Long, val light: Long) {
    /** O azul da logo. */
    BLUE(0xFF1F3A5F, 0xFFA9C8F0),
    TEAL(0xFF0B4F54, 0xFF8FD3D8),
    GREEN(0xFF1F5130, 0xFF9DD6AC),
    ORANGE(0xFF7A3E00, 0xFFFFBC80),
    RED(0xFF7F1D2D, 0xFFFFB3BA),
    PURPLE(0xFF46307A, 0xFFCDBDFA),
}

data class Appearance(val theme: Theme = Theme.DARK, val accent: Accent = Accent.BLUE)

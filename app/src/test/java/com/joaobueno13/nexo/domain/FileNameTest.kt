package com.joaobueno13.nexo.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileNameTest {
    @Test
    fun `aceita nomes comuns`() {
        for (name in listOf("foto.jpg", "Relatório 2026", ".nomedia", "a")) assertTrue(name, isValidName(name))
    }

    @Test
    fun `recusa nomes perigosos ou invalidos`() {
        val invalid = listOf(
            "", " ", ".", "..", "a/b", "../fora", "a\\b", "a:b", "a?", "a\u0000", "a\n", "a.", "a ",
            "é".repeat(128),
        )
        for (name in invalid) assertFalse(name, isValidName(name))
    }

    @Test
    fun `numera antes da extensao`() {
        assertEquals("foto (1).jpg", numberedName("foto.jpg", 1, isDirectory = false))
        assertEquals(".nomedia (2)", numberedName(".nomedia", 2, isDirectory = false))
        assertEquals("v1.0 (1)", numberedName("v1.0", 1, isDirectory = true))
    }
}

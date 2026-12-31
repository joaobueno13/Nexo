package com.joaobueno13.nexo.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileNameTest {
    @Test
    fun `tipo comum entre arquivos`() {
        assertEquals("image/png", commonType(listOf("image/png", "image/png")))
        assertEquals("image/*", commonType(listOf("image/png", "image/jpeg")))
        assertEquals("*/*", commonType(listOf("image/png", "text/plain")))
        assertEquals("*/*", commonType(listOf("*/*", "text/plain")))
    }

    @Test
    fun `tipo de arquivo vem da extensao`() {
        val expected = mapOf(
            "foto.JPG" to FileKind.IMAGE, "a.mkv" to FileKind.VIDEO, "a.opus" to FileKind.AUDIO,
            "a.pdf" to FileKind.DOCUMENT, "notas.txt" to FileKind.DOCUMENT, "a.tar.gz" to FileKind.ARCHIVE,
            "app.apk" to FileKind.APP, "a.xyz" to null, "sem extensao" to null,
        )
        for ((name, kind) in expected) assertEquals(name, kind, fileKind(name))
    }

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

    @Test
    fun `formato e nome base vem da extensao`() {
        val expected = mapOf(
            "a.zip" to (ArchiveFormat.ZIP to "a"),
            "a.7Z" to (ArchiveFormat.SEVEN_ZIP to "a"),
            "fotos.part01.rar" to (ArchiveFormat.RAR to "fotos"),
            "fotos.2024.tar.gz" to (ArchiveFormat.TAR to "fotos.2024"),
            "a.tgz" to (ArchiveFormat.TAR to "a"),
            "notas.txt.gz" to (ArchiveFormat.SINGLE to "notas.txt"),
            ".zip" to (ArchiveFormat.ZIP to ".zip"),
            "foto.jpg" to (null to "foto.jpg"),
        )
        assertEquals(expected, expected.mapValues { (name, _) -> archiveFormat(name) to archiveBaseName(name) })
    }
}

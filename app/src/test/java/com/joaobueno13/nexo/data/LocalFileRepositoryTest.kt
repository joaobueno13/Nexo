package com.joaobueno13.nexo.data

import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalFileRepositoryTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val repository = LocalFileRepository()

    private fun list() = runBlocking { repository.list(temp.root.toPath()) }

    @Test
    fun `pastas vem primeiro e a ordem ignora maiusculas e acentos`() {
        listOf("zebra.txt", "Banana.txt", "água.txt", "abacaxi.txt").forEach { temp.newFile(it) }
        listOf("Videos", "documentos").forEach { temp.newFolder(it) }

        assertEquals(
            listOf("documentos", "Videos", "abacaxi.txt", "água.txt", "Banana.txt", "zebra.txt"),
            list().map { it.name },
        )
    }

    @Test
    fun `informa tamanho data e tipo`() {
        val file = temp.newFile("a.txt").apply {
            writeText("12345")
            setLastModified(1_700_000_000_000)
        }
        val item = list().single()

        assertEquals(file.toPath(), item.path)
        assertEquals(5L, item.size)
        assertEquals(1_700_000_000_000, item.modifiedMillis)
        assertTrue(!item.isDirectory)
    }

    @Test
    fun `nao mostra ocultos`() {
        temp.newFile(".nomedia")
        temp.newFolder(".cache")
        assertTrue(list().isEmpty())
    }

    @Test
    fun `pasta vazia devolve lista vazia`() = assertTrue(list().isEmpty())

    @Test
    fun `pasta inexistente falha`() {
        assertThrows(NoSuchFileException::class.java) {
            runBlocking { repository.list(temp.root.toPath().resolve("nada")) }
        }
    }

    @Test
    fun `lista 10 mil arquivos em ordem`() {
        val root = temp.root.toPath()
        repeat(10_000) { Files.createFile(root.resolve("arquivo%05d.txt".format(9_999 - it))) }

        val names = list().map { it.name }

        assertEquals(10_000, names.size)
        assertEquals(names.sorted(), names)
    }

    @Test
    fun `criar nunca substitui`() {
        val file = temp.newFile("a.txt").apply { writeText("x") }
        val root = temp.root.toPath()
        for (create in listOf(repository::createFile, repository::createFolder)) {
            assertThrows(FileAlreadyExistsException::class.java) { runBlocking { create(root, "a.txt") } }
        }
        assertEquals("x", file.readText())

        runBlocking {
            repository.createFile(root, "b.txt")
            repository.createFolder(root, "pasta")
        }
        assertEquals(listOf("pasta", "a.txt", "b.txt"), list().map { it.name })
    }

    @Test
    fun `renomear preserva o conteudo e nunca substitui`() {
        val a = temp.newFile("a.txt").apply { writeText("a") }
        val b = temp.newFile("b.txt").apply { writeText("b") }
        assertThrows(FileAlreadyExistsException::class.java) {
            runBlocking { repository.rename(a.toPath(), "b.txt") }
        }
        assertEquals("a", a.readText())
        assertEquals("b", b.readText())

        runBlocking { repository.rename(a.toPath(), "c.txt") }
        assertEquals(listOf("b.txt", "c.txt"), list().map { it.name })
        assertEquals("a", temp.root.resolve("c.txt").readText())
    }

    @Test
    fun `renomear troca so maiusculas`() {
        val file = temp.newFile("foto.txt").apply { writeText("x") }
        runBlocking { repository.rename(file.toPath(), "Foto.txt") }
        assertEquals(listOf("Foto.txt"), list().map { it.name })
        assertEquals("x", temp.root.resolve("Foto.txt").readText())
    }

    @Test
    fun `recusa nome que escapa da pasta`() {
        val file = temp.newFile("a.txt")
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.rename(file.toPath(), "../a.txt") }
        }
        assertTrue(file.exists())
    }
}

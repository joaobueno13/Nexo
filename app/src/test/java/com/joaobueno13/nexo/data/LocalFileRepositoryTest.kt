package com.joaobueno13.nexo.data

import com.joaobueno13.nexo.domain.ListOptions
import com.joaobueno13.nexo.domain.SortKey
import com.joaobueno13.nexo.domain.Totals
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNoException
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalFileRepositoryTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val repository = LocalFileRepository()

    private fun list(options: ListOptions = ListOptions()) =
        runBlocking { repository.list(temp.root.toPath(), options) }

    private fun search(text: String, options: ListOptions = ListOptions()) = runBlocking {
        val root = temp.root.toPath()
        repository.search(root, text, options).toList().flatten()
            .map { root.relativize(it.path).joinToString("/") }
    }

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
        temp.newFolder(".NexoLixeira")
        assertTrue(list().isEmpty())
        assertEquals(listOf(".cache", ".nomedia"), list(ListOptions(showHidden = true)).map { it.name })
    }

    @Test
    fun `ordena por data tamanho e tipo com pastas primeiro`() {
        temp.newFolder("pasta b")
        temp.newFolder("pasta a")
        for ((index, name) in listOf("c.TXT", "a.zip", "b.txt", "sem").withIndex()) {
            temp.newFile(name).apply {
                writeText("x".repeat(10 - index))
                setLastModified(1_700_000_000_000 + index * 60_000)
            }
        }
        fun files(key: SortKey, descending: Boolean = false): List<String> {
            val names = list(ListOptions(key, descending)).map { it.name }
            assertEquals(setOf("pasta a", "pasta b"), names.take(2).toSet())
            return names.drop(2)
        }
        assertEquals(listOf("c.TXT", "a.zip", "b.txt", "sem"), files(SortKey.DATE))
        assertEquals(listOf("sem", "b.txt", "a.zip", "c.TXT"), files(SortKey.DATE, descending = true))
        assertEquals(listOf("sem", "b.txt", "a.zip", "c.TXT"), files(SortKey.SIZE))
        assertEquals(listOf("sem", "b.txt", "c.TXT", "a.zip"), files(SortKey.TYPE))
        assertEquals(listOf("sem", "c.TXT", "b.txt", "a.zip"), files(SortKey.NAME, descending = true))
        assertEquals(
            listOf("pasta a", "pasta b"),
            list(ListOptions(SortKey.SIZE, descending = true)).take(2).map { it.name },
        )
    }

    @Test
    fun `busca nas subpastas sem diferenciar acentos nem maiusculas`() {
        val folder = temp.newFolder("Relações", "2024")
        folder.resolve("RELACAO.txt").createNewFile()
        folder.resolve("outro.txt").createNewFile()
        temp.newFile("relação.pdf")
        temp.newFolder(".oculta").resolve("relacao").createNewFile()
        temp.newFolder(".NexoLixeira").resolve("relacao").createNewFile()

        val visible = listOf("relação.pdf", "Relações/2024/RELACAO.txt")
        assertEquals(visible, search("relaca"))
        assertEquals(listOf("Relações") + visible, search("RELAÇ"))
        assertEquals(
            (visible + ".oculta/relacao").toSet(),
            search("relacao", ListOptions(showHidden = true)).toSet(),
        )
        assertTrue(search("nada").isEmpty())
    }

    @Test
    fun `busca nao entra em links`() {
        val folder = temp.newFolder("a")
        folder.resolve("alvo.txt").createNewFile()
        try {
            Files.createSymbolicLink(folder.toPath().resolve("circulo"), temp.root.toPath())
        } catch (e: IOException) {
            assumeNoException(e)
        }
        assertEquals(listOf("a/alvo.txt"), search("alvo"))
    }

    @Test
    fun `soma o conteudo das pastas inclusive ocultos`() = runBlocking {
        val folder = temp.newFolder("a")
        folder.resolve(".oculto").writeText("123")
        folder.resolve("b/c").mkdirs()
        folder.resolve("b/c/x").writeText("12345")
        temp.newFile("solto").writeText("1")
        val items = repository.list(temp.root.toPath())
        assertEquals(Totals(files = 3, folders = 3, size = 9), repository.measure(items).toList().last())
        assertEquals(
            Totals(files = 1, size = 1),
            repository.measure(items.filter { it.name == "solto" }).toList().last(),
        )
        folder.deleteRecursively()
        assertEquals(1, repository.measure(items).toList().last().unreadable)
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

package com.joaobueno13.nexo.data

import com.joaobueno13.nexo.domain.TrashItem
import java.io.File
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNoException
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalTrashRepositoryTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val repository = LocalTrashRepository()
    private val root get() = temp.root.toPath()
    private val trashFolder get() = File(temp.root, ".NexoLixeira")

    private fun file(path: String, text: String = path) =
        File(temp.root, path).apply {
            parentFile!!.mkdirs()
            writeText(text)
        }

    private fun trash(vararg files: File) =
        runBlocking { repository.trash(files.map { it.toPath() }, root) }

    private fun list() = runBlocking { repository.list(listOf(root)) }
    private fun restore(item: TrashItem, keepBoth: Boolean = false) =
        runBlocking { repository.restore(item, keepBoth) }
    private fun delete(item: TrashItem) = runBlocking { repository.delete(item) }

    @Test
    fun `excluir e restaurar devolve pasta com conteudo ao lugar`() {
        val file = file("fotos/viagem/a.txt", "conteúdo")
        trash(File(temp.root, "fotos/viagem"))
        assertFalse(file.exists())

        val item = list().single()
        assertEquals("viagem", item.name)
        assertEquals(root.resolve("fotos/viagem"), item.origin)
        assertTrue(item.isDirectory)

        restore(item)
        assertEquals("conteúdo", file.readText())
        assertTrue(list().isEmpty())
        assertEquals(0, trashFolder.list()!!.size)
    }

    @Test
    fun `itens com o mesmo nome nao se misturam`() {
        trash(file("a/x.txt", "um"), file("b/x.txt", "dois"))
        assertEquals(setOf("um", "dois"), list().map { it.content.toFile().readText() }.toSet())
    }

    @Test
    fun `falha em um item nao impede os outros nem deixa sobras`() {
        val good = file("bom.txt")
        val result = trash(File(temp.root, "nao-existe"), good)

        assertEquals(listOf(root.resolve("nao-existe")), result.failed)
        assertEquals(listOf(good.toPath()), result.moved.map { it.origin })
        assertEquals(1, trashFolder.list()!!.size)
    }

    @Test
    fun `recusa excluir a raiz e o que esta fora do volume`() {
        for (path in listOf(root, root.parent.resolve("fora"))) {
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { repository.trash(listOf(path), root) }
            }
        }
    }

    @Test
    fun `protege as pastas do sistema mas nao o conteudo`() {
        val inside = file("Android/media/app/a.txt")
        val folders = listOf("Android", "Android/media", "android").map { File(temp.root, it) }
        assertEquals(folders.map { it.toPath() }, trash(*folders.toTypedArray()).failed)
        assertTrue(inside.exists())

        assertTrue(trash(inside).failed.isEmpty())
        assertTrue(trash(file("fotos/Android/a.txt").parentFile!!).failed.isEmpty())
    }

    @Test
    fun `restaurar nunca sobrescreve`() {
        val file = file("a.txt", "antigo")
        trash(file)
        file.writeText("novo")
        val item = list().single()

        assertThrows(FileAlreadyExistsException::class.java) { restore(item) }
        assertEquals("novo", file.readText())
        assertEquals("antigo", list().single().content.toFile().readText())

        file("a (1).txt", "ocupado")
        restore(item, keepBoth = true)
        assertEquals("novo", file.readText())
        assertEquals("ocupado", File(temp.root, "a (1).txt").readText())
        assertEquals("antigo", File(temp.root, "a (2).txt").readText())
    }

    @Test
    fun `restaurar recria a pasta original`() {
        val file = file("some/a.txt")
        trash(file)
        file.parentFile!!.delete()
        restore(list().single())
        assertTrue(file.exists())
    }

    @Test
    fun `se a pasta original virou arquivo o item continua na lixeira`() {
        val file = file("some/a.txt")
        trash(file)
        file.parentFile!!.delete()
        file("some", "agora sou arquivo")

        val error = assertThrows(IOException::class.java) { restore(list().single(), keepBoth = true) }
        assertFalse(error is FileAlreadyExistsException)
        assertEquals(1, list().size)
    }

    @Test
    fun `excluir de vez apaga so o item escolhido`() {
        trash(file("p/q/a.txt"), file("fica.txt"))
        delete(list().single { it.name == "a.txt" })
        assertEquals("fica.txt", list().single().name)
        assertEquals(1, trashFolder.list()!!.size)
    }

    @Test
    fun `excluir de vez nao segue link simbolico`() {
        val target = file("importante/a.txt").parentFile!!
        val folder = File(temp.root, "pasta").apply { mkdir() }
        try {
            Files.createSymbolicLink(folder.toPath().resolve("link"), target.toPath())
        } catch (e: IOException) {
            assumeNoException("Este sistema não permite criar links", e)
        }
        trash(folder)
        delete(list().single())
        assertTrue(File(target, "a.txt").exists())
        assertTrue(list().isEmpty())
    }

    @Test
    fun `interrupcao antes de mover nao mostra item fantasma`() {
        File(trashFolder, "1-0/item").mkdirs()
        file(".NexoLixeira/1-0/origem", "a.txt")
        assertTrue(list().isEmpty())
        assertEquals(0, trashFolder.list()!!.size)
    }

    @Test
    fun `registro perdido ou adulterado restaura na raiz do volume`() {
        file(".NexoLixeira/1-0/item/a.txt")
        file(".NexoLixeira/2-0/item/b.txt")
        file(".NexoLixeira/2-0/origem", "../../fora/b.txt")
        assertEquals(listOf(root.resolve("b.txt"), root.resolve("a.txt")), list().map { it.origin })
    }

    @Test
    fun `sem lixeira a lista e vazia e nada e criado`() {
        assertTrue(list().isEmpty())
        assertFalse(trashFolder.exists())
    }
}

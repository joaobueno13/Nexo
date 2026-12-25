package com.joaobueno13.nexo.operations

import com.joaobueno13.nexo.data.FileRepository
import com.joaobueno13.nexo.data.LocalArchiveRepository
import com.joaobueno13.nexo.data.LocalFileRepository
import com.joaobueno13.nexo.data.LocalTransferRepository
import com.joaobueno13.nexo.data.LocalTrashRepository
import com.joaobueno13.nexo.domain.FailureReason
import com.joaobueno13.nexo.domain.Operation
import com.joaobueno13.nexo.domain.Rename
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OperationQueueTest {
    @get:Rule
    val temp = TemporaryFolder()

    private var starts = 0
    private val trash = LocalTrashRepository()
    private val journalFolder by lazy { File(temp.root, "registro") }

    private fun CoroutineScope.queue(): OperationQueue {
        val journal = OperationJournal(journalFolder.toPath())
        return OperationQueue(LocalTransferRepository(trash, journal), LocalArchiveRepository(journal), trash, LocalFileRepository(), journal, this) { starts++ }
    }

    private fun copy(source: File, target: File) =
        Operation.Transfer(listOf(source.toPath()), target.toPath(), false, listOf(temp.root.toPath()))

    @Test
    fun `executa em ordem e guarda os resultados`() = runBlocking {
        val queue = queue()
        val source = temp.newFile("a.txt")
        val target = temp.newFolder("destino")
        queue.enqueue(copy(source, target))
        queue.enqueue(copy(File(target, "a.txt"), target))
        assertEquals(2, starts)

        assertTrue(queue.runNext())
        assertEquals(1, queue.state.value.pending.size)
        assertTrue(queue.runNext())
        assertFalse(queue.runNext())
        assertEquals(setOf("a.txt", "a (1).txt"), target.list()!!.toSet())
        assertEquals(listOf(1, 1), queue.state.value.outcomes.map { it.result.done })
        assertEquals(null, queue.state.value.running)
    }

    @Test
    fun `limite de tempo esvazia a fila e informa`() = runBlocking {
        val queue = queue()
        queue.enqueue(copy(temp.newFile("a.txt"), temp.newFolder("destino")))
        queue.stopAll()
        assertFalse(queue.runNext())
        assertEquals(
            listOf(FailureReason.TIME_LIMIT),
            queue.state.value.outcomes.single().result.failures.map { it.reason },
        )
    }

    @Test
    fun `renomeia em lote sem sobrescrever e informa o que falhou`() = runBlocking {
        val queue = queue()
        val folder = temp.newFolder("lote").toPath()
        for (name in listOf("a", "b", "c")) Files.write(folder.resolve(name), name.toByteArray())
        queue.enqueue(
            Operation.RenameAll(
                listOf(
                    Rename(folder.resolve("a"), "novo"),
                    Rename(folder.resolve("b"), "c"),
                    Rename(folder.resolve("sumiu"), "d"),
                ),
            ),
        )
        queue.runNext()
        val result = queue.state.value.outcomes.single().result
        assertEquals(1, result.done)
        assertEquals(
            listOf("b" to FailureReason.CONFLICT, "sumiu" to FailureReason.NOT_FOUND),
            result.failures.map { it.name to it.reason },
        )
        assertEquals("a", String(Files.readAllBytes(folder.resolve("novo"))))
        assertEquals("b", String(Files.readAllBytes(folder.resolve("b"))))
        assertEquals("c", String(Files.readAllBytes(folder.resolve("c"))))
    }

    @Test
    fun `cancelar o lote mantem os nomes que faltavam`() = runBlocking {
        val folder = temp.newFolder("lote").toPath()
        for (name in listOf("a", "b", "c")) Files.createFile(folder.resolve(name))
        lateinit var queue: OperationQueue
        val local = LocalFileRepository()
        val stopping = object : FileRepository by local {
            override suspend fun rename(path: Path, newName: String) {
                local.rename(path, newName)
                queue.stopCurrent()
            }
        }
        val journal = OperationJournal(journalFolder.toPath())
        queue = OperationQueue(
            LocalTransferRepository(trash, journal), LocalArchiveRepository(journal), trash, stopping, journal, this,
        ) {}
        queue.enqueue(Operation.RenameAll(listOf("a", "b", "c").map { Rename(folder.resolve(it), "novo $it") }))
        queue.runNext()
        val result = queue.state.value.outcomes.single().result
        assertEquals(1, result.done)
        assertEquals(listOf("b", "c"), result.failures.map { it.name })
        assertTrue(result.failures.all { it.reason == FailureReason.STOPPED })
        assertEquals(setOf("novo a", "b", "c"), folder.toFile().list()!!.toSet())
    }

    @Test
    fun `exclui de vez e ignora pedido repetido`() = runBlocking {
        val queue = queue()
        trash.trash(listOf(temp.newFile("a.txt").toPath()), temp.root.toPath())
        val delete = Operation.Delete(trash.list(listOf(temp.root.toPath())))
        queue.enqueue(delete)
        queue.enqueue(delete)
        repeat(2) { queue.runNext() }
        assertTrue(trash.list(listOf(temp.root.toPath())).isEmpty())
        assertTrue(queue.state.value.outcomes.all { it.result.failures.isEmpty() })
    }

    @Test
    fun `apos interrupcao limpa so o que o app registrou e avisa`() = runBlocking {
        val mine = temp.newFolder(".nexo-1.part")
        File(mine, "pasta").mkdir()
        File(mine, "pasta/a.txt").writeText("x")
        val other = temp.newFile("download.part")
        val document = temp.newFile("documento.txt")
        OperationJournal(journalFolder.toPath()).apply {
            begin()
            partCreated(mine.toPath())
        }
        // Registro adulterado apontando para algo que não é temporário.
        Files.write(journalFolder.toPath().resolve("parts/x"), document.path.toByteArray())

        val queue = queue()
        assertFalse(queue.runNext())
        assertTrue(queue.state.value.interrupted)
        assertFalse(mine.exists())
        assertTrue(other.exists())
        assertTrue(document.exists())
        assertFalse(OperationJournal(journalFolder.toPath()).recover())
    }

    @Test
    fun `cartao ausente mantem o registro para limpar depois`() {
        val card = temp.newFolder("cartao")
        val part = File(card, ".nexo-1.part")
        val journal = OperationJournal(journalFolder.toPath())
        journal.partCreated(part.toPath())
        card.delete()
        journal.recover()

        card.mkdir()
        part.createNewFile()
        journal.recover()
        assertFalse(part.exists())
    }
}

package com.joaobueno13.nexo.operations

import com.joaobueno13.nexo.data.LocalArchiveRepository
import com.joaobueno13.nexo.data.LocalTransferRepository
import com.joaobueno13.nexo.data.LocalTrashRepository
import com.joaobueno13.nexo.domain.FailureReason
import com.joaobueno13.nexo.domain.Operation
import java.io.File
import java.nio.file.Files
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
        return OperationQueue(LocalTransferRepository(trash, journal), LocalArchiveRepository(journal), trash, journal, this) { starts++ }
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

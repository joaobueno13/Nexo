package com.joaobueno13.nexo.data

import com.joaobueno13.nexo.domain.ConflictChoice
import com.joaobueno13.nexo.domain.Failure
import com.joaobueno13.nexo.domain.FailureReason
import com.joaobueno13.nexo.domain.Operation
import com.joaobueno13.nexo.domain.OperationResult
import com.joaobueno13.nexo.domain.Progress
import com.joaobueno13.nexo.operations.OperationControl
import com.joaobueno13.nexo.operations.OperationJournal
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalTransferRepositoryTest {
    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var internal: File
    private lateinit var card: File
    private lateinit var journalFolder: File
    private var freeSpace = Long.MAX_VALUE
    private val trash = LocalTrashRepository()
    private val repository by lazy {
        LocalTransferRepository(trash, OperationJournal(journalFolder.toPath())) { freeSpace }
    }

    @Before
    fun setUp() {
        internal = temp.newFolder("interno")
        card = temp.newFolder("cartao")
        journalFolder = temp.newFolder("registro")
    }

    /** Vale para todos os casos: nenhuma operação deixa temporários nem registros. */
    @After
    fun `nao sobram temporarios`() {
        val leftovers = temp.root.walk().filter { it.name.endsWith(".part") }.toList()
        assertTrue(leftovers.toString(), leftovers.isEmpty())
    }

    private fun file(root: File, path: String, text: String = path) =
        File(root, path).apply {
            parentFile!!.mkdirs()
            writeText(text)
        }

    private fun folder(root: File, path: String) = File(root, path).apply { mkdirs() }

    private fun transfer(
        source: File,
        targetFolder: File,
        move: Boolean = false,
        choice: ConflictChoice? = null,
        onProgress: OperationControl.(Progress) -> Unit = {},
    ) = transfer(listOf(source), targetFolder, move, choice, onProgress)

    private fun transfer(
        sources: List<File>,
        targetFolder: File,
        move: Boolean,
        choice: ConflictChoice?,
        onProgress: OperationControl.(Progress) -> Unit = {},
    ): OperationResult = runBlocking {
        val paths = sources.map { it.toPath() }
        val choices = if (choice == null) {
            emptyMap()
        } else {
            repository.findConflicts(paths, targetFolder.toPath()).associate { it.source.path to choice }
        }
        lateinit var control: OperationControl
        control = OperationControl(intervalNanos = 0) { control.onProgress(it) }
        repository.transfer(
            Operation.Transfer(paths, targetFolder.toPath(), move, listOf(internal.toPath(), card.toPath()), choices),
            control,
        )
    }

    private fun trashed() = runBlocking { trash.list(listOf(internal.toPath(), card.toPath())) }

    private val ok = OperationResult(1, 0, emptyList())

    private fun failed(name: String, reason: FailureReason) =
        OperationResult(0, 0, listOf(Failure(name, reason)))

    @Test
    fun `copia pasta com ocultos vazias e data`() {
        val a = file(internal, "fotos/x/a.txt", "conteúdo").apply { setLastModified(1_700_000_000_000) }
        file(internal, "fotos/.oculto")
        folder(internal, "fotos/vazia")

        assertEquals(ok, transfer(File(internal, "fotos"), card))
        val copy = File(card, "fotos/x/a.txt")
        assertEquals("conteúdo", copy.readText())
        assertEquals(1_700_000_000_000, copy.lastModified())
        assertTrue(File(card, "fotos/.oculto").exists())
        assertTrue(File(card, "fotos/vazia").isDirectory)
        assertTrue(a.exists())
    }

    @Test
    fun `copia arquivo maior que um bloco e arquivo vazio`() {
        val bytes = ByteArray(5_000_001) { (it % 251).toByte() }
        val big = File(internal, "grande.bin").apply { writeBytes(bytes) }
        val empty = file(internal, "vazio", "")
        assertEquals(2, transfer(listOf(big, empty), card, move = true, choice = null).done)
        assertArrayEquals(bytes, File(card, "grande.bin").readBytes())
        assertEquals(0, File(card, "vazio").length())
        assertFalse(big.exists())
        assertFalse(empty.exists())
    }

    @Test
    fun `move no mesmo volume e entre volumes`() {
        for (target in listOf(folder(internal, "destino"), card)) {
            file(internal, "p/a.txt", "x")
            folder(internal, "p/vazia")
            assertEquals(ok, transfer(File(internal, "p"), target, move = true))
            assertFalse(File(internal, "p").exists())
            assertEquals("x", File(target, "p/a.txt").readText())
            assertTrue(File(target, "p/vazia").isDirectory)
        }
    }

    @Test
    fun `sem decisao nunca sobrescreve`() {
        for (move in listOf(false, true)) {
            val source = file(internal, "a.txt", "novo")
            val target = file(card, "a.txt", "antigo")
            assertEquals(failed("a.txt", FailureReason.CONFLICT), transfer(source, card, move))
            assertEquals("novo", source.readText())
            assertEquals("antigo", target.readText())
        }
    }

    @Test
    fun `substituir guarda o antigo na lixeira`() {
        for (move in listOf(false, true)) {
            val source = file(internal, "a.txt", "novo")
            val target = file(card, "a.txt", "antigo")
            assertEquals(ok, transfer(source, card, move, ConflictChoice.REPLACE))
            assertEquals("novo", target.readText())
            assertEquals("antigo", trashed().first().content.toFile().readText())
            assertEquals(!move, source.exists())
        }
    }

    @Test
    fun `pular e manter ambos`() {
        val source = file(internal, "a.txt", "novo")
        val target = file(card, "a.txt", "antigo")
        assertEquals(OperationResult(0, 1, emptyList()), transfer(source, card, true, ConflictChoice.SKIP))
        assertTrue(source.exists())

        assertEquals(ok, transfer(source, card, true, ConflictChoice.KEEP_BOTH))
        assertEquals("antigo", target.readText())
        assertEquals("novo", File(card, "a (1).txt").readText())
        assertFalse(source.exists())
    }

    @Test
    fun `mescla pastas e so o conflito fica para tras ao pular`() {
        for (target in listOf(folder(internal, "destino"), card)) {
            file(internal, "p/novo.txt")
            file(internal, "p/igual.txt", "origem")
            file(target, "p/igual.txt", "destino")
            file(target, "p/antigo.txt")

            val result = transfer(File(internal, "p"), target, move = true, choice = ConflictChoice.SKIP)
            assertEquals(OperationResult(0, 1, emptyList()), result)
            assertEquals(listOf("igual.txt"), File(internal, "p").list()!!.toList())
            assertEquals("destino", File(target, "p/igual.txt").readText())
            assertEquals(setOf("igual.txt", "antigo.txt", "novo.txt"), File(target, "p").list()!!.toSet())
        }
    }

    @Test
    fun `copiar na mesma pasta cria outra e mover e recusado`() {
        val source = file(internal, "a.txt", "x")
        assertEquals(ok, transfer(source, internal))
        assertEquals("x", File(internal, "a (1).txt").readText())
        assertEquals(failed("a.txt", FailureReason.SAME_FOLDER), transfer(source, internal, move = true))
        assertTrue(source.exists())
    }

    @Test
    fun `recusa colar pasta dentro dela mesma`() {
        val inside = folder(internal, "p/q")
        file(internal, "p/a.txt")
        for (move in listOf(false, true)) {
            for (target in listOf(inside, inside.parentFile!!)) {
                assertEquals(
                    failed("p", FailureReason.INSIDE_ITSELF),
                    transfer(File(internal, "p"), target, move),
                )
            }
        }
        assertEquals(setOf("q", "a.txt"), File(internal, "p").list()!!.toSet())
    }

    @Test
    fun `substituir a pasta que contem a origem e recusado`() {
        val source = file(internal, "x/x", "dado")
        assertEquals(
            failed("x", FailureReason.CONFLICT),
            transfer(source, internal, move = true, choice = ConflictChoice.REPLACE),
        )
        assertEquals("dado", source.readText())
    }

    @Test
    fun `nao move pasta do sistema`() {
        file(internal, "Android/data/a")
        assertEquals(
            failed("Android", FailureReason.SYSTEM_FOLDER),
            transfer(File(internal, "Android"), card, move = true),
        )
    }

    @Test
    fun `sem espaco nada e copiado mas mover no mesmo volume nao precisa de espaco`() {
        val source = file(internal, "a.txt", "12345")
        freeSpace = 4
        assertEquals(failed("a.txt", FailureReason.NO_SPACE), transfer(source, card, move = true))
        assertTrue(source.exists())
        assertEquals(0, card.list()!!.size)
        assertEquals(ok, transfer(source, folder(internal, "destino"), move = true))
    }

    @Test
    fun `cancelar no meio preserva a origem e informa o que faltou`() {
        val first = file(internal, "a.txt", "a")
        val big = File(internal, "b.bin").apply { writeBytes(ByteArray(5_000_000)) }
        val last = file(internal, "c.txt", "c")
        val result = transfer(listOf(first, big, last), card, move = true, choice = null) {
            if (it.name == "b.bin") stop()
        }
        assertEquals(1, result.done)
        assertEquals(
            listOf("b.bin", "c.txt").map { Failure(it, FailureReason.STOPPED) },
            result.failures,
        )
        assertEquals(listOf("a.txt"), card.list()!!.toList())
        assertFalse(first.exists())
        assertEquals(5_000_000, big.length())
        assertTrue(last.exists())
    }

    @Test
    fun `copia corrompida nao apaga a origem nem substitui o destino`() {
        val source = file(internal, "a.txt", "original")
        val target = file(card, "a.txt", "antigo")
        val result = transfer(source, card, move = true, choice = ConflictChoice.REPLACE) {
            card.listFiles()!!.filter { it.name.endsWith(".part") }.forEach { it.writeText("estragad") }
        }
        assertEquals(failed("a.txt", FailureReason.VERIFY_FAILED), result)
        assertEquals("original", source.readText())
        assertEquals("antigo", target.readText())
        assertTrue(trashed().isEmpty())
    }

    @Test
    fun `origem alterada durante a copia e recusada`() {
        val source = file(internal, "a.txt", "original")
        assertEquals(
            failed("a.txt", FailureReason.CHANGED),
            transfer(source, card) { source.appendText("mais") },
        )
        assertEquals(0, card.list()!!.size)
    }

    @Test
    fun `falha em um item nao impede os demais`() {
        val good = file(internal, "bom.txt")
        val result = transfer(listOf(File(internal, "nao-existe"), good), card, move = true, choice = null)
        assertEquals(OperationResult(1, 0, listOf(Failure("nao-existe", FailureReason.NOT_FOUND))), result)
        assertTrue(File(card, "bom.txt").exists())
    }

    @Test
    fun `arquivo que aparece no destino durante a copia nao e sobrescrito`() {
        val source = file(internal, "a.txt", "novo")
        val target = File(card, "a.txt")
        val result = transfer(source, card, move = true) { if (!target.exists()) target.writeText("intruso") }
        assertEquals(failed("a.txt", FailureReason.CONFLICT), result)
        assertEquals("intruso", target.readText())
        assertEquals("novo", source.readText())
    }
}

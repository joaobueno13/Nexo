package com.joaobueno13.nexo.data

import com.joaobueno13.nexo.domain.FailureReason
import com.joaobueno13.nexo.operations.OperationJournal
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalTextRepositoryTest {
    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var folder: File
    private lateinit var repository: LocalTextRepository

    @Before
    fun setUp() {
        folder = temp.newFolder("textos")
        val private = temp.newFolder("app").toPath()
        repository = LocalTextRepository(OperationJournal(private.resolve("op")), private.resolve("rascunho"), 1000, 500)
    }

    private fun file(bytes: ByteArray) = folder.resolve("a.txt").apply { writeBytes(bytes) }

    private fun read(file: File) = runBlocking { repository.read(file.toPath()) }

    private fun refusal(block: suspend () -> Unit) =
        assertThrows(Refused::class.java) { runBlocking { block() } }.reason

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test
    fun `abre e salva sem mudar um byte em qualquer codificacao e quebra`() {
        val samples = listOf(
            "" to ByteArray(0),
            "ação\n" to "ação\n".toByteArray(),
            "a\nb\n" to "a\r\nb\r\n".toByteArray(),
            "a\nb" to "a\rb".toByteArray(),
            "a\r\nb\nc\rd" to "a\r\nb\nc\rd".toByteArray(),
            "é😀" to bytes(0xEF, 0xBB, 0xBF) + "é😀".toByteArray(),
            "é\nç" to bytes(0xFF, 0xFE) + "é\r\nç".toByteArray(Charsets.UTF_16LE),
            "é" to bytes(0xFE, 0xFF) + "é".toByteArray(Charsets.UTF_16BE),
            "ação €" to "ação €".toByteArray(charset("windows-1252")),
        )
        for ((text, bytes) in samples) {
            val file = file(bytes)
            val opened = read(file)
            assertEquals(text, opened.text)
            runBlocking { repository.save(file.toPath(), opened, overwrite = false) }
            assertArrayEquals(text, bytes, file.readBytes())
        }
        assertEquals(listOf("a.txt"), folder.list()!!.toList())
    }

    @Test
    fun `mantem a quebra do arquivo no texto novo`() {
        val file = file("a\r\n".toByteArray())
        val opened = read(file)
        runBlocking { repository.save(file.toPath(), opened.copy(text = "a\nb\r\nc"), overwrite = false) }
        assertEquals("a\r\nb\r\nc", file.readText())
    }

    @Test
    fun `recusa o que nao e texto ou e grande demais`() {
        assertEquals(FailureReason.NOT_TEXT, refusal { read(file(bytes(0x50, 0x4B, 0, 1))) })
        assertEquals(FailureReason.NOT_TEXT, refusal { read(file(bytes(0xFF, 0xFE, 0x41))) })
        assertEquals(FailureReason.TOO_LARGE, refusal { read(file(ByteArray(1001) { 65 })) })
        assertEquals(1000, read(file(ByteArray(1000) { if (it == 500) 10 else 65 })).text.length)
        assertEquals(FailureReason.LONG_LINE, refusal { read(file(ByteArray(501) { 65 })) })
        assertEquals(FailureReason.LONG_LINE, refusal { read(file(ByteArray(600) { if (it == 501) 13 else 65 })) })
    }

    @Test
    fun `caractere que nao cabe na codificacao nao estraga o arquivo`() {
        val original = "ação".toByteArray(charset("windows-1252"))
        val file = file(original)
        val opened = read(file)
        val typed = opened.copy(text = "ação 😀")
        assertEquals(FailureReason.ENCODING, refusal { repository.save(file.toPath(), typed, false) })
        assertArrayEquals(original, file.readBytes())

        val utf8 = typed.copy(format = typed.format.copy(charset = Charsets.UTF_8))
        runBlocking { repository.save(file.toPath(), utf8, overwrite = false) }
        assertEquals("ação 😀", file.readText())
    }

    @Test
    fun `arquivo alterado ou apagado por fora so e substituido se o usuario insistir`() {
        val file = file("a".toByteArray())
        val opened = read(file).copy(text = "meu")
        file.writeText("de outro app")
        assertEquals(FailureReason.CHANGED, refusal { repository.save(file.toPath(), opened, false) })
        assertEquals("de outro app", file.readText())
        assertEquals(listOf("a.txt"), folder.list()!!.toList())

        val version = runBlocking { repository.save(file.toPath(), opened, overwrite = true) }
        assertEquals("meu", file.readText())
        runBlocking { repository.save(file.toPath(), opened.copy(text = "2", version = version), false) }
        assertEquals("2", file.readText())

        assertTrue(file.delete())
        assertEquals(FailureReason.CHANGED, refusal { repository.save(file.toPath(), opened, false) })
        assertTrue(folder.list()!!.isEmpty())
    }

    @Test
    fun `rascunho guarda tudo e some ao ser apagado`() = runBlocking {
        val file = file("a\r\n".toByteArray())
        val draft = Draft(file.toPath(), read(file).copy(text = "novo 😀\n\uD83D sozinho"))
        assertNull(repository.loadDraft())
        repository.saveDraft(draft)
        assertEquals(draft, repository.loadDraft())
        repository.deleteDraft()
        assertNull(repository.loadDraft())
    }
}

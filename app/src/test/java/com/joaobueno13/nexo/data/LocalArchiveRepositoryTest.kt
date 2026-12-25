package com.joaobueno13.nexo.data

import com.joaobueno13.nexo.domain.ArchiveContents
import com.joaobueno13.nexo.domain.ArchiveInfo
import com.joaobueno13.nexo.domain.Failure
import com.joaobueno13.nexo.domain.FailureReason
import com.joaobueno13.nexo.domain.Operation
import com.joaobueno13.nexo.domain.OperationResult
import com.joaobueno13.nexo.domain.Progress
import com.joaobueno13.nexo.operations.OperationControl
import com.joaobueno13.nexo.operations.OperationJournal
import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.charset.Charset
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNoException
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalArchiveRepositoryTest {
    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var folder: File
    private lateinit var journalFolder: File
    private var freeSpace = Long.MAX_VALUE
    private var handlerOf: (Path) -> ArchiveHandler = ::handlerFor
    private val repository by lazy {
        LocalArchiveRepository(OperationJournal(journalFolder.toPath()), handlerOf) { freeSpace }
    }

    @Before
    fun setUp() {
        folder = temp.newFolder("pasta")
        journalFolder = temp.newFolder("registro")
    }

    /** Vale para todos os casos: nada fica pela metade nem é gravado fora da pasta. */
    @After
    fun `nao sobram temporarios`() {
        val leftovers = temp.root.walk().filter { it.name.endsWith(".part") }.toList()
        assertTrue(leftovers.toString(), leftovers.isEmpty())
        assertEquals(setOf("pasta", "registro"), temp.root.list()!!.toSet())
    }

    private fun file(path: String, bytes: ByteArray = path.toByteArray()) =
        File(folder, path).apply {
            parentFile!!.mkdirs()
            writeBytes(bytes)
        }

    private fun control(onProgress: OperationControl.(Progress) -> Unit): OperationControl {
        lateinit var control: OperationControl
        control = OperationControl(intervalNanos = 0) { control.onProgress(it) }
        return control
    }

    private fun compress(
        vararg names: String,
        password: String? = null,
        onProgress: OperationControl.(Progress) -> Unit = {},
    ): OperationResult = runBlocking {
        val sources = names.map { File(folder, it).toPath() }
        repository.compress(Operation.Compress(sources, zip.toPath(), password), control(onProgress))
    }

    private fun extract(password: String? = null, onProgress: OperationControl.(Progress) -> Unit = {}) = runBlocking {
        repository.extract(Operation.Extract(zip.toPath(), password), control(onProgress))
    }

    /** A extensão escolhe o formato. */
    private var archiveName = "x.zip"
    private val zip get() = File(folder, archiveName)
    private val out get() = File(folder, "x")

    private fun foreignZip(vararg entries: Pair<String, String>, charset: Charset = Charsets.UTF_8) =
        ZipOutputStream(zip.outputStream(), charset).use { output ->
            for ((name, text) in entries) {
                output.putNextEntry(ZipEntry(name))
                output.write(text.toByteArray())
                output.closeEntry()
            }
        }

    private fun reasons(result: OperationResult) = result.failures.map { it.reason }

    private fun roundTrip(password: String?) {
        val big = Random(1).nextBytes(700_001)
        file("fotos/grande.jpg", big)
        file("fotos/grande.bin", big)
        file("fotos/sub/ação 日本.txt").setLastModified(1_600_000_000_000)
        file("fotos/vazio.txt", ByteArray(0))
        File(folder, "fotos/pasta vazia").mkdir()
        file("solto.txt", ByteArray(500_000))

        assertEquals(OperationResult(2, 0, emptyList()), compress("fotos", "solto.txt", password = password))
        assertEquals(OperationResult(5, 0, emptyList()), extract(password))
        assertArrayEquals(big, File(out, "fotos/grande.jpg").readBytes())
        assertArrayEquals(big, File(out, "fotos/grande.bin").readBytes())
        assertEquals("fotos/sub/ação 日本.txt", File(out, "fotos/sub/ação 日本.txt").readText())
        assertEquals(1_600_000_000_000, File(out, "fotos/sub/ação 日本.txt").lastModified())
        assertEquals(0, File(out, "fotos/vazio.txt").length())
        assertTrue(File(out, "fotos/pasta vazia").isDirectory)
        assertArrayEquals(ByteArray(500_000), File(out, "solto.txt").readBytes())
    }

    @Test
    fun `ida e volta sem senha`() = roundTrip(null)

    @Test
    fun `ida e volta com senha`() = roundTrip("sênha 1")

    @Test
    fun `ida e volta em 7z`() {
        archiveName = "x.7z"
        roundTrip(null)
    }

    @Test
    fun `ida e volta em tar gz`() {
        archiveName = "x.tar.gz"
        roundTrip(null)
    }

    @Test
    fun `outro leitor abre o zip e fotos entram sem recompressao`() {
        file("a.jpg", ByteArray(100_000))
        file("a.txt", ByteArray(100_000))
        compress("a.jpg", "a.txt")
        ZipFile(zip).use {
            assertEquals(ZipEntry.STORED, it.getEntry("a.jpg").method)
            assertEquals(ZipEntry.DEFLATED, it.getEntry("a.txt").method)
            assertArrayEquals(ByteArray(100_000), it.getInputStream(it.getEntry("a.jpg")).readBytes())
        }
        assertTrue(zip.length() < 105_000)
    }

    @Test
    fun `compactar nunca sobrescreve`() {
        file("a.txt")
        zip.writeText("antigo")
        assertEquals(listOf(FailureReason.CONFLICT), reasons(compress("a.txt")))
        assertEquals("antigo", zip.readText())
    }

    @Test
    fun `arquivo que muda durante a leitura invalida o zip`() {
        val source = file("a.bin", ByteArray(600_000))
        val result = compress("a.bin") { source.appendBytes(ByteArray(10)) }
        assertEquals(OperationResult(0, 0, listOf(Failure("a.bin", FailureReason.CHANGED))), result)
        assertFalse(zip.exists())
    }

    @Test
    fun `defeito na escrita e percebido antes do nome definitivo`() {
        val real = ZipHandler
        val broken = object : ArchiveHandler by real {
            override fun write(channel: FileChannel, password: String?): ArchiveWriter {
                val writer = real.write(channel, password)
                return object : ArchiveWriter by writer {
                    override fun write(buffer: ByteArray, count: Int) {
                        writer.write(buffer.copyOf().also { it[0]++ }, count)
                    }
                }
            }
        }
        handlerOf = { broken }
        file("a.txt")
        assertEquals(listOf(FailureReason.VERIFY_FAILED), reasons(compress("a.txt")))
        assertFalse(zip.exists())
    }

    @Test
    fun `item que sumiu e informado e os outros entram`() {
        file("a.txt")
        assertEquals(
            OperationResult(1, 0, listOf(Failure("sumiu", FailureReason.NOT_FOUND))),
            compress("a.txt", "sumiu"),
        )
        assertEquals(listOf(FailureReason.CONFLICT), reasons(compress("sumiu")))
        zip.delete()
        assertEquals(listOf(FailureReason.NOT_FOUND), reasons(compress("sumiu")))
        assertFalse(zip.exists())
    }

    @Test
    fun `link simbolico nao entra no zip`() {
        val secret = file("fora.txt")
        File(folder, "fotos").mkdir()
        try {
            Files.createSymbolicLink(File(folder, "fotos/link").toPath(), secret.toPath())
        } catch (e: IOException) {
            assumeNoException(e)
        }
        assertEquals(listOf(Failure("fotos/link", FailureReason.UNSUPPORTED)), compress("fotos").failures)
        assertEquals(0, extract().done)
    }

    @Test
    fun `cancelar compactacao ou extracao nao deixa nada`() {
        file("a.jpg", ByteArray(2_000_000))
        assertEquals(listOf(Failure("x.zip", FailureReason.STOPPED)), compress("a.jpg") { stop() }.failures)
        assertFalse(zip.exists())
        // Também durante a conferência.
        assertEquals(listOf(FailureReason.STOPPED), reasons(compress("a.jpg") { if (it.done > 2_100_000) stop() }))
        assertFalse(zip.exists())

        compress("a.jpg")
        assertEquals(listOf(Failure("x.zip", FailureReason.STOPPED)), extract { stop() }.failures)
        assertFalse(out.exists())
        assertTrue(zip.exists())
    }

    @Test
    fun `extrair usa outro nome se a pasta existir`() {
        file("x/meu.txt")
        foreignZip("a.txt" to "a")
        extract()
        assertEquals(listOf("meu.txt"), out.list()!!.toList())
        assertEquals("a", File(folder, "x (1)/a.txt").readText())
    }

    @Test
    fun `nomes que saem da pasta sao recusados`() {
        foreignZip(
            "../fora.txt" to "x",
            "a/../../fora.txt" to "x",
            "..\\fora.txt" to "x",
            "/fora.txt" to "x",
            "\\fora.txt" to "x",
            "bom.txt" to "bom",
        )
        val result = extract()
        assertEquals(1, result.done)
        assertEquals(List(5) { FailureReason.UNSAFE_NAME }, reasons(result))
        assertEquals(listOf("bom.txt"), out.list()!!.toList())
        assertEquals(setOf("x", "x.zip"), folder.list()!!.toSet())
    }

    @Test
    fun `link simbolico dentro do zip e recusado`() {
        net.lingala.zip4j.io.outputstream.ZipOutputStream(zip.outputStream()).use { output ->
            output.putNextEntry(net.lingala.zip4j.model.ZipParameters().apply { fileNameInZip = "link" })
            output.write("/sdcard".toByteArray())
            output.closeEntry()
        }
        // Tipo "link" (0xA) no modo Unix do índice, 38 bytes depois da assinatura.
        val bytes = zip.readBytes()
        val index = String(bytes, Charsets.ISO_8859_1).indexOf("PK\u0001\u0002")
        bytes[index + 41] = 0xA1.toByte()
        zip.writeBytes(bytes)

        assertEquals(listOf(FailureReason.UNSUPPORTED), reasons(extract()))
        assertFalse(out.exists())
    }

    @Test
    fun `nomes repetidos ou proibidos sao mantidos com outro nome`() {
        foreignZip("Foto.jpg" to "1", "foto:1?.jpg" to "2", "fim." to "3", "pasta\\b.txt" to "4", "./c.txt" to "5")
        assertEquals(OperationResult(5, 0, emptyList()), extract())
        assertEquals(setOf("Foto.jpg", "foto_1_.jpg", "fim_", "pasta", "c.txt"), out.list()!!.toSet())
        assertEquals("4", File(out, "pasta/b.txt").readText())

        out.deleteRecursively()
        foreignZip("a?.txt" to "1", "a*.txt" to "2")
        assertEquals(2, extract().done)
        assertEquals("1", File(out, "a_.txt").readText())
        assertEquals("2", File(out, "a_ (1).txt").readText())
    }

    @Test
    fun `acentos de zip feito no windows em portugues`() {
        foreignZip("ação/é.txt" to "1", charset = Charset.forName("IBM850"))
        assertEquals(1, extract().done)
        assertEquals("1", File(out, "ação/é.txt").readText())
    }

    @Test
    fun `corrompido e informado e os outros ficam`() {
        file("a.jpg", ByteArray(1000) { 7 })
        file("b.txt")
        compress("a.jpg", "b.txt")
        zip.writeBytes(zip.readBytes().also { it[500]++ })
        val result = extract()
        assertEquals(OperationResult(1, 0, listOf(Failure("a.jpg", FailureReason.CORRUPT))), result)
        assertEquals(listOf("b.txt"), out.list()!!.toList())
    }

    @Test
    fun `arquivo que nao e zip ou esta truncado e recusado`() = runBlocking {
        file("a.txt", ByteArray(50_000))
        compress("a.txt")
        val whole = zip.readBytes()
        for (bytes in listOf(ByteArray(0), "nada".toByteArray(), ByteArray(5000), whole.copyOf(whole.size / 2))) {
            zip.writeBytes(bytes)
            try {
                repository.inspect(zip.toPath())
                throw AssertionError("aceitou ${bytes.size}")
            } catch (e: IOException) {
                assertEquals(FailureReason.CORRUPT, reasonOf(e))
            }
            assertEquals(listOf(FailureReason.CORRUPT), reasons(extract()))
            assertFalse(out.exists())
        }
    }

    @Test
    fun `bytes trocados ao acaso nunca derrubam nem deixam sobras`() {
        file("a.jpg", Random(2).nextBytes(300))
        file("b.txt", ByteArray(3000))
        compress("a.jpg", "b.txt", password = null)
        val whole = zip.readBytes()
        val random = Random(3)
        repeat(400) {
            zip.writeBytes(whole.copyOf().also { bytes -> repeat(3) { bytes[random.nextInt(bytes.size)] = random.nextInt().toByte() } })
            extract()
            folder.listFiles()!!.filter { it.isDirectory }.forEach { it.deleteRecursively() }
        }
    }

    @Test
    fun `tamanho declarado menor que o real e recusado`() {
        foreignZip("bomba" to "a".repeat(100_000))
        val bytes = zip.readBytes()
        val index = String(bytes, Charsets.ISO_8859_1).indexOf("PK\u0001\u0002")
        bytes[index + 24] = 10
        bytes[index + 25] = 0
        bytes[index + 26] = 0
        zip.writeBytes(bytes)
        assertEquals(listOf(FailureReason.CORRUPT), reasons(extract()))
        assertFalse(out.exists())
    }

    @Test
    fun `sem espaco nem comeca`() {
        file("a.jpg", ByteArray(1000))
        freeSpace = 999
        assertEquals(listOf(FailureReason.NO_SPACE), reasons(compress("a.jpg")))
        freeSpace = 1000
        assertEquals(1, compress("a.jpg").done)
        freeSpace = 999
        assertEquals(listOf(FailureReason.NO_SPACE), reasons(extract()))
        assertFalse(out.exists())
    }

    @Test
    fun `senha e conferida e a errada nao extrai nada`() = runBlocking {
        file("a.txt")
        file("b.txt")
        compress("a.txt", "b.txt", password = "certa")
        val path: Path = zip.toPath()
        assertEquals(ArchiveInfo(ArchiveContents(2, 10), encrypted = true), repository.inspect(path))
        assertTrue(repository.acceptsPassword(path, "certa"))
        assertFalse(repository.acceptsPassword(path, "errada"))
        assertEquals(List(2) { FailureReason.WRONG_PASSWORD }, reasons(extract("errada")))
        assertFalse(out.exists())
        assertEquals(2, extract("certa").done)
    }
}

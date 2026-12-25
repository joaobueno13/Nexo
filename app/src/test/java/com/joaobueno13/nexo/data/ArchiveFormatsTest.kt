package com.joaobueno13.nexo.data

import com.joaobueno13.nexo.domain.ArchiveContents
import com.joaobueno13.nexo.domain.ArchiveInfo
import com.joaobueno13.nexo.domain.Failure
import com.joaobueno13.nexo.domain.FailureReason
import com.joaobueno13.nexo.domain.Operation
import com.joaobueno13.nexo.domain.OperationResult
import com.joaobueno13.nexo.domain.Progress
import com.joaobueno13.nexo.domain.archiveBaseName
import com.joaobueno13.nexo.operations.OperationControl
import com.joaobueno13.nexo.operations.OperationJournal
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.zip.GZIPOutputStream
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.XZOutputStream

/**
 * 7z, TAR e RAR. Em resources/compactados, os .rar vêm dos testes da junrar (senha "junrar") e os
 * demais foram criados com o 7-Zip (senha "certa").
 */
class ArchiveFormatsTest {
    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var folder: File
    private var freeSpace = Long.MAX_VALUE
    private val repository by lazy {
        LocalArchiveRepository(OperationJournal(File(temp.root, "registro").toPath())) { freeSpace }
    }

    @Before
    fun setUp() {
        folder = temp.newFolder("pasta")
        temp.newFolder("registro")
    }

    @After
    fun `nao sobram temporarios nem arquivos fora da pasta`() {
        val leftovers = temp.root.walk().filter { it.name.endsWith(".part") }.toList()
        assertTrue(leftovers.toString(), leftovers.isEmpty())
        assertEquals(setOf("pasta", "registro"), temp.root.list()!!.toSet())
    }

    private fun sample(name: String): File = File(folder, name).apply {
        writeBytes(checkNotNull(ArchiveFormatsTest::class.java.getResource("/compactados/$name")).readBytes())
    }

    private fun extract(
        archive: File,
        password: String? = null,
        onProgress: OperationControl.(Progress) -> Unit = {},
    ): OperationResult {
        lateinit var control: OperationControl
        control = OperationControl(intervalNanos = 0) { control.onProgress(it) }
        return runBlocking { repository.extract(Operation.Extract(archive.toPath(), password), control) }
    }

    private fun out(archive: File) = File(folder, archiveBaseName(archive.name))

    private fun inspect(archive: File) = runBlocking { repository.inspect(archive.toPath()) }

    private fun accepts(archive: File, password: String) =
        runBlocking { repository.acceptsPassword(archive.toPath(), password) }

    private fun reasons(result: OperationResult) = result.failures.map { it.reason }

    private fun compress(name: String, onProgress: OperationControl.(Progress) -> Unit = {}): OperationResult {
        lateinit var control: OperationControl
        control = OperationControl(intervalNanos = 0) { control.onProgress(it) }
        val sources = listOf(File(folder, "dados").toPath())
        return runBlocking { repository.compress(Operation.Compress(sources, File(folder, name).toPath(), null), control) }
    }

    private fun data(vararg files: Pair<String, ByteArray>) = files.forEach { (name, bytes) ->
        File(folder, "dados/$name").apply { parentFile!!.mkdirs() }.writeBytes(bytes)
    }

    private fun tar(vararg items: Pair<TarArchiveEntry, ByteArray>): ByteArray {
        val bytes = ByteArrayOutputStream()
        TarArchiveOutputStream(bytes, "UTF-8").use { tar ->
            tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
            for ((item, content) in items) {
                item.size = content.size.toLong()
                tar.putArchiveEntry(item)
                tar.write(content)
                tar.closeArchiveEntry()
            }
        }
        return bytes.toByteArray()
    }

    private fun packed(bytes: ByteArray, wrap: (OutputStream) -> OutputStream): ByteArray {
        val output = ByteArrayOutputStream()
        wrap(output).use { it.write(bytes) }
        return output.toByteArray()
    }

    private val compressions: Map<String, (ByteArray) -> ByteArray> = mapOf(
        "gz" to { bytes -> packed(bytes, ::GZIPOutputStream) },
        "bz2" to { bytes -> packed(bytes, ::BZip2CompressorOutputStream) },
        "xz" to { bytes -> packed(bytes) { XZOutputStream(it, LZMA2Options(1)) } },
    )

    private fun assertSampleFolder(archive: File, result: OperationResult) {
        assertEquals(OperationResult(4, 0, emptyList()), result)
        val root = File(out(archive), "pasta")
        assertEquals("ação", File(root, "ação.txt").readText())
        assertEquals("b", File(root, "b.txt").readText())
        assertEquals(0, File(root, "nada.txt").length())
        assertTrue(File(root, "vazia").isDirectory)
        assertArrayEquals(ByteArray(100_000), File(root, "zeros.bin").readBytes())
    }

    @Test
    fun `tar puro e comprimido`() {
        val tar = tar(
            TarArchiveEntry("a/${"n".repeat(90)}/ação.txt") to "1".toByteArray(),
            TarArchiveEntry("a/vazio") to ByteArray(0),
        )
        val files = compressions.map { (suffix, pack) -> "$suffix.tar.$suffix" to pack(tar) } + ("puro.tar" to tar)
        for ((name, bytes) in files) {
            val archive = File(folder, name).apply { writeBytes(bytes) }
            val contents = if (name == "puro.tar") ArchiveContents(2, 1) else null
            assertEquals(ArchiveInfo(contents, encrypted = false), inspect(archive))
            assertEquals(OperationResult(2, 0, emptyList()), extract(archive))
            assertEquals("1", File(out(archive), "a/${"n".repeat(90)}/ação.txt").readText())
        }
    }

    @Test
    fun `arquivo unico comprimido recebe o nome sem a extensao`() {
        for ((suffix, pack) in compressions) {
            val content = Random(1).nextBytes(300_000)
            // Dois trechos seguidos formam um arquivo válido, que não pode sair pela metade.
            val archive = File(folder, "$suffix.txt.$suffix").apply { writeBytes(pack(content) + pack(content)) }
            assertEquals(ArchiveInfo(null, encrypted = false), inspect(archive))
            assertEquals(OperationResult(1, 0, emptyList()), extract(archive))
            assertArrayEquals(content + content, File(out(archive), "$suffix.txt").readBytes())
        }
    }

    @Test
    fun `7z solido do 7-zip`() {
        val archive = sample("solido.7z")
        assertEquals(ArchiveInfo(ArchiveContents(4, 100_007), encrypted = false), inspect(archive))
        assertSampleFolder(archive, extract(archive))
    }

    @Test
    fun `7z criado abre com arquivos de qualquer tamanho`() {
        // Só a repetição do começo no fim usa o dicionário inteiro.
        val files = List(60) { index ->
            val start = Random(index).nextBytes(4000 + index * 517)
            "$index.txt" to start + start.copyOf(600)
        }
        data(*files.toTypedArray())
        assertEquals(OperationResult(1, 0, emptyList()), compress("x.7z"))
        assertEquals(60, extract(File(folder, "x.7z")).done)
    }

    @Test
    fun `7z com metodo desconhecido informa a causa em todos os arquivos`() {
        val archive = sample("ppmd.7z")
        val result = extract(archive)
        assertEquals(List(3) { FailureReason.FORMAT }, reasons(result))
    }

    @Test
    fun `7z com senha inclusive nos nomes`() {
        val contents = mapOf("senha.7z" to ArchiveContents(4, 100_007), "senha-e-nomes.7z" to null)
        for ((name, expected) in contents) {
            val archive = sample(name)
            assertEquals(ArchiveInfo(expected, encrypted = true), inspect(archive))
            assertFalse(accepts(archive, "errada"))
            assertTrue(accepts(archive, "certa"))
            val wrong = extract(archive, "errada")
            assertEquals(setOf(FailureReason.WRONG_PASSWORD), reasons(wrong).toSet())
            out(archive).deleteRecursively()
            assertSampleFolder(archive, extract(archive, "certa"))
        }
    }

    @Test
    fun `zip com deflate64`() {
        val archive = sample("deflate64.zip")
        assertEquals(ArchiveInfo(ArchiveContents(4, 100_007), encrypted = false), inspect(archive))
        assertSampleFolder(archive, extract(archive))

        val encrypted = sample("deflate64-senha.zip")
        assertTrue(inspect(encrypted).encrypted)
        assertTrue(FailureReason.FORMAT in reasons(extract(encrypted, "certa")))
    }

    @Test
    fun `rar 4 e 5 solidos ou nao`() {
        val plain = sample("rar5.rar")
        assertEquals(ArchiveInfo(ArchiveContents(2, 14), encrypted = false), inspect(plain))
        assertEquals(OperationResult(2, 0, emptyList()), extract(plain))
        assertEquals(setOf(7L), out(plain).walk().filter { it.isFile }.map { it.length() }.toSet())
        for (name in listOf("rar4-solid.rar", "rar5-solid.rar")) {
            val archive = sample(name)
            assertEquals(OperationResult(9, 0, emptyList()), extract(archive))
            assertEquals(9, out(archive).walk().filter { it.isFile }.map { it.readText() }.toSet().size)
        }
    }

    @Test
    fun `rar com senha inclusive nos nomes`() {
        for (version in 4..5) {
            for ((kind, contents) in mapOf("password" to ArchiveContents(1, 6), "encrypted" to null)) {
                val archive = sample("rar$version-$kind-junrar.rar")
                assertEquals(archive.name, ArchiveInfo(contents, encrypted = true), inspect(archive))
                assertFalse(archive.name, accepts(archive, "errada"))
                assertTrue(archive.name, accepts(archive, "junrar"))
                assertEquals(listOf(FailureReason.WRONG_PASSWORD), reasons(extract(archive, "errada")))
                assertEquals(OperationResult(1, 0, emptyList()), extract(archive, "junrar"))
            }
        }
    }

    @Test
    fun `rar em partes exige todas a partir da primeira`() {
        val parts = (1..3).map { sample("test-documents.part$it.rar") }
        val expected = checkNotNull(inspect(parts[0]).contents)
        assertEquals(OperationResult(expected.files, 0, emptyList()), extract(parts[0]))
        val root = File(folder, "test-documents")
        assertEquals(expected.size, root.walk().filter { it.isFile }.sumOf { it.length() })
        root.deleteRecursively()

        assertEquals(listOf(FailureReason.MISSING_PART), reasons(extract(parts[1])))
        parts[2].delete()
        assertEquals(listOf(FailureReason.MISSING_PART), reasons(extract(parts[0])))
        assertFalse(root.exists())
    }

    @Test
    fun `rar vizinho com o proximo numero nao e tratado como parte`() {
        val archive = File(folder, "2024.rar").apply { writeBytes(sample("rar5.rar").readBytes()) }
        File(folder, "2025.rar").writeText("outro")
        assertEquals(2, extract(archive).done)
    }

    @Test
    fun `nomes e links maliciosos sao recusados`() {
        val names = listOf("../fora.txt", "a/../../fora.txt", "/fora.txt", "..\\fora.txt")
        val content = "x".toByteArray()
        val items = names.map { TarArchiveEntry(it, true) to content } +
            (TarArchiveEntry("link", TarConstants.LF_SYMLINK).apply { linkName = "/sdcard" } to ByteArray(0)) +
            (TarArchiveEntry("duro", TarConstants.LF_LINK).apply { linkName = "../../fora" } to ByteArray(0)) +
            (TarArchiveEntry("bom.txt") to content)
        val tar = tar(*items.toTypedArray())
        val sevenZip = File(folder, "s.7z")
        SevenZOutputFile(sevenZip).use { output ->
            for (name in names + "bom.txt") {
                output.putArchiveEntry(output.createArchiveEntry(folder, name).apply { isDirectory = false })
                output.write(content)
                output.closeArchiveEntry()
            }
        }
        val archives = mapOf(
            sevenZip to 0,
            File(folder, "t.tar").apply { writeBytes(tar) } to 2,
            File(folder, "g.tar.gz").apply { writeBytes(compressions.getValue("gz")(tar)) } to 2,
        )
        for ((archive, links) in archives) {
            val result = extract(archive)
            assertEquals(1, result.done)
            assertEquals(
                List(4) { FailureReason.UNSAFE_NAME } + List(links) { FailureReason.UNSUPPORTED },
                reasons(result),
            )
            assertEquals(listOf("bom.txt"), out(archive).list()!!.toList())
        }

        val rar = sample("rar5-links-hostile.rar")
        val result = extract(rar)
        assertTrue(result.failures.isNotEmpty())
        assertTrue(reasons(result).all { it == FailureReason.UNSUPPORTED || it == FailureReason.UNSAFE_NAME })
        assertTrue(out(rar).walk().none { java.nio.file.Files.isSymbolicLink(it.toPath()) })
    }

    @Test
    fun `tar gz interrompido mantem o que saiu inteiro e avisa`() {
        val noise = Random(4).nextBytes(400_000)
        val whole = compressions.getValue("gz")(
            tar(TarArchiveEntry("a.bin") to noise, TarArchiveEntry("b.bin") to noise),
        )
        val archive = File(folder, "x.tar.gz").apply { writeBytes(whole.copyOf(whole.size * 3 / 4)) }
        val result = extract(archive)
        assertEquals(1, result.done)
        assertEquals(setOf(FailureReason.CORRUPT), reasons(result).toSet())
        assertEquals(listOf("a.bin"), out(archive).list()!!.toList())
    }

    @Test
    fun `lixo e truncados sao recusados em todos os formatos`() {
        data("a.txt" to Random(5).nextBytes(20_000))
        compress("x.7z")
        compress("x.tar.gz")
        val wholes = mapOf(
            "x.7z" to File(folder, "x.7z").readBytes(),
            "x.tar.gz" to File(folder, "x.tar.gz").readBytes(),
            "x.tar" to tar(TarArchiveEntry("a.txt") to ByteArray(20_000)),
            "x.txt.xz" to compressions.getValue("xz")(Random(5).nextBytes(20_000)),
            "x.txt.bz2" to compressions.getValue("bz2")(Random(5).nextBytes(20_000)),
            "x.rar" to sample("rar5-password-junrar.rar").readBytes(),
        )
        for ((name, whole) in wholes) {
            val archive = File(folder, name)
            for (bytes in listOf(ByteArray(0), "nada".toByteArray(), Random(6).nextBytes(5000), whole.copyOf(whole.size / 2))) {
                archive.writeBytes(bytes)
                val result = extract(archive)
                assertEquals("$name ${bytes.size}", 0, result.done)
                assertTrue("$name ${bytes.size}: $result", result.failures.isNotEmpty())
                assertTrue("$name ${bytes.size}: $result", reasons(result).all { it == FailureReason.CORRUPT })
                assertFalse(out(archive).exists())
            }
        }
    }

    @Test
    fun `bytes trocados ao acaso nunca derrubam nem deixam sobras`() {
        data("a.jpg" to Random(2).nextBytes(300), "b.txt" to ByteArray(3000))
        compress("x.7z")
        compress("x.tar.gz")
        val tar = tar(TarArchiveEntry("a.txt") to Random(2).nextBytes(300), TarArchiveEntry("b.txt") to ByteArray(30))
        val wholes = mapOf(
            "x.7z" to File(folder, "x.7z").readBytes(),
            "x.tar.gz" to File(folder, "x.tar.gz").readBytes(),
            "x.tar" to tar,
            "x.tar.xz" to compressions.getValue("xz")(tar),
            "x.tar.bz2" to compressions.getValue("bz2")(tar),
            "x.rar" to sample("rar5-solid.rar").readBytes(),
            "y.rar" to sample("rar4-solid.rar").readBytes(),
            "x.zip" to sample("deflate64.zip").readBytes(),
        )
        val random = Random(3)
        for ((name, whole) in wholes) {
            val archive = File(folder, name)
            repeat(150) {
                archive.writeBytes(whole.copyOf().also { bytes -> repeat(2) { bytes[random.nextInt(bytes.size)] = random.nextInt().toByte() } })
                try {
                    inspect(archive)
                } catch (_: IOException) {
                    // Recusar é uma resposta válida.
                }
                extract(archive)
                out(archive).deleteRecursively()
            }
        }
    }

    @Test
    fun `cancelar nao deixa nada em nenhum formato`() {
        data("a.bin" to Random(7).nextBytes(1_000_000))
        for (name in listOf("x.7z", "x.tar.gz")) {
            val archive = File(folder, name)
            assertEquals(listOf(Failure(name, FailureReason.STOPPED)), compress(name) { stop() }.failures)
            assertEquals(listOf(FailureReason.STOPPED), reasons(compress(name) { if (it.done > 1_000_000) stop() }))
            assertFalse(archive.exists())
            assertEquals(1, compress(name).done)
            assertEquals(listOf(Failure(name, FailureReason.STOPPED)), extract(archive) { stop() }.failures)
            assertFalse(out(archive).exists())
            assertTrue(archive.exists())
        }
        val rar = sample("rar5-solid.rar")
        assertEquals(listOf(FailureReason.STOPPED), reasons(extract(rar) { stop() }))
        assertFalse(out(rar).exists())
    }

    @Test
    fun `sem espaco mesmo quando o tamanho so aparece na extracao`() {
        val rar = sample("rar5.rar")
        freeSpace = 13
        assertEquals(listOf(FailureReason.NO_SPACE), reasons(extract(rar)))
        assertFalse(out(rar).exists())

        val bomb = File(folder, "zeros.gz").apply { writeBytes(compressions.getValue("gz")(ByteArray(40_000_000))) }
        freeSpace = 1_000_000
        var written = 0L
        assertEquals(listOf(FailureReason.NO_SPACE), reasons(extract(bomb) { written = it.done }))
        assertTrue(written.toString(), written < 20_000_000)
        assertFalse(out(bomb).exists())
    }

    @Test
    fun `7z e tar nao aceitam senha em silencio`() = runBlocking {
        data("a.txt" to ByteArray(1))
        for (name in listOf("x.7z", "x.tar.gz")) {
            val target = File(folder, name)
            val request = Operation.Compress(listOf(File(folder, "dados").toPath()), target.toPath(), "senha")
            assertEquals(listOf(FailureReason.FORMAT), reasons(repository.compress(request, OperationControl())))
            assertFalse(target.exists())
        }
    }
}

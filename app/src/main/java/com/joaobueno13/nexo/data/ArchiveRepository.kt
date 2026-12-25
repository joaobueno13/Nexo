package com.joaobueno13.nexo.data

import com.joaobueno13.nexo.domain.ArchiveContents
import com.joaobueno13.nexo.domain.ArchiveInfo
import com.joaobueno13.nexo.domain.Failure
import com.joaobueno13.nexo.domain.FailureReason
import com.joaobueno13.nexo.domain.Operation
import com.joaobueno13.nexo.domain.OperationResult
import com.joaobueno13.nexo.domain.archiveBaseName
import com.joaobueno13.nexo.domain.isAlreadyCompressed
import com.joaobueno13.nexo.domain.safeName
import com.joaobueno13.nexo.operations.OperationControl
import com.joaobueno13.nexo.operations.OperationJournal
import com.joaobueno13.nexo.operations.OperationStopped
import com.joaobueno13.nexo.operations.PART_PREFIX
import com.joaobueno13.nexo.operations.PART_SUFFIX
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.util.UUID
import java.util.zip.CRC32
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

interface ArchiveRepository {
    /** Lança [IOException] se não for possível ler; [reasonOf] diz o motivo. */
    suspend fun inspect(archive: Path): ArchiveInfo

    suspend fun acceptsPassword(archive: Path, password: String): Boolean

    /** Cria um arquivo novo; nunca sobrescreve. */
    suspend fun compress(request: Operation.Compress, control: OperationControl): OperationResult

    /** Extrai para uma pasta nova ao lado do arquivo; nunca sobrescreve. */
    suspend fun extract(request: Operation.Extract, control: OperationControl): OperationResult
}

class LocalArchiveRepository(
    private val journal: OperationJournal,
    private val handlerOf: (archive: Path) -> ArchiveHandler = ::handlerFor,
    private val freeSpace: (Path) -> Long = { it.toFile().usableSpace },
) : ArchiveRepository {
    override suspend fun inspect(archive: Path): ArchiveInfo = withContext(Dispatchers.IO) {
        try {
            handlerOf(archive).read(archive, null).use { reader ->
                if (!reader.isIndexed) return@use ArchiveInfo(null, encrypted = false)
                val files = reader.entries.filter { !it.isDirectory }.toList()
                ArchiveInfo(ArchiveContents(files.size, totalSize(files)), files.any { it.isEncrypted })
            }
        } catch (e: Refused) {
            // Até a lista de arquivos está cifrada.
            if (e.reason != FailureReason.WRONG_PASSWORD) throw e
            ArchiveInfo(null, encrypted = true)
        }
    }

    override suspend fun acceptsPassword(archive: Path, password: String): Boolean = withContext(Dispatchers.IO) {
        try {
            handlerOf(archive).read(archive, password).use { reader ->
                // Chegar ao outro lado de um 7z ou RAR sólido exigiria descompactar tudo o que vem antes.
                var before = 0L
                val nearby = reader.entries
                    .filter { it.isEncrypted && !it.isDirectory && it.size != 0L }
                    .takeWhile { entry -> (before <= PASSWORD_SEARCH_BYTES).also { before += entry.size } }
                // Ler o menor até o fim, quando cabe no limite, confere também o conteúdo.
                nearby.minByOrNull { it.size }?.let { entry ->
                    var total = 0
                    reader.read(entry) { _, _, count ->
                        total += count
                        if (total >= PASSWORD_SAMPLE_BYTES) throw SampleRead()
                    }
                }
            }
            true
        } catch (_: SampleRead) {
            true
        } catch (e: IOException) {
            // Outros problemas aparecem com o nome do arquivo durante a extração.
            reasonOf(e) != FailureReason.WRONG_PASSWORD
        }
    }

    override suspend fun compress(request: Operation.Compress, control: OperationControl): OperationResult =
        withContext(Dispatchers.IO) { Compression(request, control).run() }

    override suspend fun extract(request: Operation.Extract, control: OperationControl): OperationResult =
        withContext(Dispatchers.IO) { Extraction(request, control).run() }

    /** Interrompe a leitura quando a amostra basta para conferir a senha. */
    private class SampleRead : Exception()

    private class Source(val path: Path, val name: String, val attributes: BasicFileAttributes)

    private class Written(val name: String, val size: Long, val crc: Long?)

    private inner class Compression(
        private val request: Operation.Compress,
        private val control: OperationControl,
    ) {
        private val handler = handlerOf(request.target)
        private val base = request.sources.first().parent
        private val pump = Pump(control)
        private val failures = mutableListOf<Failure>()
        private val written = mutableListOf<Written>()

        /** O que citar se a criação toda falhar. */
        private var current = request.target.fileName.toString()

        fun run(): OperationResult {
            val part = temporaryBeside(request.target)
            try {
                if (exists(request.target)) throw FileAlreadyExistsException(request.target.toString())
                val sources = scan()
                val files = sources.filter { it.attributes.isRegularFile }
                val incompressible = files.filter { isAlreadyCompressed(it.name) }.sumOf { it.attributes.size() }
                if (incompressible > freeSpace(request.target.parent)) throw Refused(FailureReason.NO_SPACE)
                // Cada byte é lido da origem e depois conferido no arquivo pronto.
                control.start(files.sumOf { it.attributes.size() } * 2)
                journal.partCreated(part)
                writeArchive(sources, part)
                if (written.isEmpty()) return OperationResult(0, 0, failures)
                verify(part)
                control.check()
                current = request.target.fileName.toString()
                // Sem REPLACE_EXISTING: destino ocupado neste meio-tempo não é sobrescrito.
                Files.move(part, request.target)
            } catch (_: OperationStopped) {
                return OperationResult(0, 0, listOf(Failure(request.target.fileName.toString(), FailureReason.STOPPED)))
            } catch (e: IOException) {
                return OperationResult(0, 0, failures + Failure(current, reasonOf(e)))
            } finally {
                Files.deleteIfExists(part)
                journal.partGone(part)
            }
            val incomplete = failures.mapTo(HashSet()) { it.name.substringBefore('/') }
            return OperationResult(
                request.sources.count { it.fileName.toString() !in incomplete },
                0,
                failures,
            )
        }

        private fun nameOf(path: Path) = base.relativize(path).joinToString("/")

        private fun scan(): List<Source> {
            val found = mutableListOf<Source>()
            val visitor = object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    found.add(Source(dir, nameOf(dir), attrs))
                    return FileVisitResult.CONTINUE
                }

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    control.check()
                    if (attrs.isRegularFile) {
                        found.add(Source(file, nameOf(file), attrs))
                    } else {
                        failures.add(Failure(nameOf(file), FailureReason.UNSUPPORTED))
                    }
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                    failures.add(Failure(nameOf(file), reasonOf(exc)))
                    return FileVisitResult.CONTINUE
                }

                override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                    if (exc != null) failures.add(Failure(nameOf(dir), reasonOf(exc)))
                    return FileVisitResult.CONTINUE
                }
            }
            request.sources.forEach { Files.walkFileTree(it, visitor) }
            return found
        }

        private fun writeArchive(sources: List<Source>, part: Path) {
            FileChannel.open(part, CREATE_NEW, WRITE).use { channel ->
                val archive = handler.write(channel, request.password)
                for (source in sources) {
                    control.check()
                    current = source.name
                    if (source.attributes.isDirectory) {
                        archive.addFolder(source.name, source.attributes.lastModifiedTime().toMillis())
                        written.add(Written(source.name, 0, null))
                    } else {
                        addFile(source, archive)
                    }
                }
                archive.finish()
                channel.force(true)
            }
        }

        private fun addFile(source: Source, archive: ArchiveWriter) {
            val input = try {
                Files.newInputStream(source.path)
            } catch (e: IOException) {
                failures.add(Failure(source.name, reasonOf(e)))
                return
            }
            // Daqui em diante uma falha invalida o arquivo inteiro, que não aceita um item pela metade.
            input.use {
                val size = source.attributes.size()
                val date = source.attributes.lastModifiedTime()
                archive.beginFile(source.name, size, date.toMillis(), !isAlreadyCompressed(source.name))
                val buffer = ByteArray(BUFFER_BYTES)
                val crc = pump.run(size, source.name, FailureReason.CHANGED, { bytes, _, count ->
                    archive.write(bytes, count)
                }) { sink ->
                    while (true) {
                        val count = it.read(buffer)
                        if (count < 0) break
                        sink(buffer, 0, count)
                    }
                }
                archive.endFile()
                if (Files.getLastModifiedTime(source.path) != date) throw Refused(FailureReason.CHANGED)
                written.add(Written(source.name, size, crc))
            }
        }

        /** Relê tudo e compara com o que saiu das origens, antes de dar o nome definitivo. */
        private fun verify(part: Path) {
            try {
                handler.read(part, request.password).use { reader ->
                    val missing = written.iterator()
                    for (entry in reader.entries) {
                        if (!missing.hasNext()) throw Refused(FailureReason.VERIFY_FAILED)
                        val expected = missing.next()
                        current = expected.name
                        val isFolder = expected.crc == null
                        if (entry.name.removeSuffix("/") != expected.name || entry.isDirectory != isFolder) {
                            throw Refused(FailureReason.VERIFY_FAILED)
                        }
                        if (isFolder) continue
                        val crc = pump.run(expected.size, expected.name, FailureReason.VERIFY_FAILED) { sink ->
                            reader.read(entry, sink)
                        }
                        if (crc != expected.crc) throw Refused(FailureReason.VERIFY_FAILED)
                    }
                    if (missing.hasNext()) throw Refused(FailureReason.VERIFY_FAILED)
                }
            } catch (_: Refused) {
                throw Refused(FailureReason.VERIFY_FAILED)
            }
        }
    }

    private inner class Extraction(
        private val request: Operation.Extract,
        private val control: OperationControl,
    ) {
        private val archiveName = request.archive.fileName.toString()
        private val pump = Pump(control)
        private val failures = mutableListOf<Failure>()
        private val folders = HashSet<Path>()
        private var done = 0

        /** Falso se o total só aparece durante a extração; aí o espaço livre é conferido no caminho. */
        private var isTotalKnown = false
        private var uncheckedBytes = 0

        fun run(): OperationResult {
            val wanted = request.archive.resolveSibling(safeName(archiveBaseName(archiveName)))
            val part = temporaryBeside(wanted)
            try {
                handlerOf(request.archive).read(request.archive, request.password).use { reader ->
                    if (reader.isIndexed) {
                        val total = totalSize(reader.entries.asIterable())
                        if (total > freeSpace(request.archive.parent)) throw Refused(FailureReason.NO_SPACE)
                        control.start(total)
                        isTotalKnown = reader.entries.all { it.size >= 0 }
                    }
                    journal.partCreated(part)
                    Files.createDirectory(part)
                    extractAll(reader, part)
                }
                control.check()
                if (done > 0 || failures.isEmpty()) {
                    Files.move(part, if (exists(wanted)) freeName(wanted, isDirectory = true) else wanted)
                }
                return OperationResult(done, 0, failures)
            } catch (_: OperationStopped) {
                return OperationResult(0, 0, listOf(Failure(archiveName, FailureReason.STOPPED)))
            } catch (e: IOException) {
                return OperationResult(0, 0, failures + Failure(archiveName, reasonOf(e)))
            } finally {
                if (exists(part)) deleteTree(part)
                journal.partGone(part)
            }
        }

        private fun extractAll(reader: ArchiveReader, root: Path) {
            try {
                for (entry in reader.entries) extractOrReport(reader, entry, root)
                val isEmpty = done == 0 && failures.isEmpty() && folders.isEmpty()
                if (reader.isDamaged || isEmpty) throw Refused(FailureReason.CORRUPT)
            } catch (e: Refused) {
                // Daqui em diante não dá para ler, mas o que já saiu está conferido.
                if (done == 0 || e.reason == FailureReason.NO_SPACE) throw e
                failures.add(Failure(archiveName, e.reason))
            }
        }

        private fun extractOrReport(reader: ArchiveReader, entry: ArchiveEntry, root: Path) {
            control.check()
            try {
                extractEntry(reader, entry, root)
            } catch (e: IOException) {
                val reason = reasonOf(e)
                // Sem espaço, nenhum dos seguintes caberia.
                if (reason == FailureReason.NO_SPACE) throw e
                failures.add(Failure(entry.name, reason))
            }
        }

        private fun extractEntry(reader: ArchiveReader, entry: ArchiveEntry, root: Path) {
            if (entry.isSpecial) throw Refused(FailureReason.UNSUPPORTED)
            val target = destination(entry, root)
            val folder = if (entry.isDirectory) target else target.parent
            if (folder !in folders) {
                Files.createDirectories(folder)
                folders.add(folder)
            }
            if (entry.isDirectory) return
            // Nomes repetidos, ou que só diferem em maiúsculas: mantém ambos.
            writeFile(reader, entry, if (exists(target)) freeName(target, isDirectory = false) else target)
            done++
        }

        private fun checkSpace(count: Int, folder: Path) {
            if (isTotalKnown) return
            uncheckedBytes += count
            if (uncheckedBytes < SPACE_CHECK_BYTES) return
            uncheckedBytes = 0
            if (freeSpace(folder) < RESERVED_BYTES) throw Refused(FailureReason.NO_SPACE)
        }

        /** Nomes vêm de fora: nada pode apontar para além de [root]. */
        private fun destination(entry: ArchiveEntry, root: Path): Path {
            val path = entry.name.replace('\\', '/')
            val segments = path.split('/').filter { it.isNotEmpty() && it != "." }
            if (path.startsWith("/") || ".." in segments || (segments.isEmpty() && !entry.isDirectory)) {
                throw Refused(FailureReason.UNSAFE_NAME)
            }
            return segments.fold(root) { folder, name -> folder.resolve(safeName(name)) }
        }

        private fun writeFile(reader: ArchiveReader, entry: ArchiveEntry, target: Path) {
            val output = FileChannel.open(target, CREATE_NEW, WRITE)
            try {
                output.use {
                    val crc = pump.run(entry.size, entry.name, FailureReason.CORRUPT, { buffer, start, count ->
                        val bytes = ByteBuffer.wrap(buffer, start, count)
                        while (bytes.hasRemaining()) output.write(bytes)
                        checkSpace(count, target.parent)
                    }) { sink -> reader.read(entry, sink) }
                    if (entry.crc != null && entry.crc != crc) throw Refused(FailureReason.CORRUPT)
                    output.force(true)
                }
            } catch (e: IOException) {
                Files.deleteIfExists(target)
                throw e
            }
            if (entry.modifiedMillis > 0) keepDate(target, FileTime.fromMillis(entry.modifiedMillis))
        }
    }

    /** Leva o conteúdo de [source] a [write] exigindo o tamanho esperado, se conhecido; devolve o CRC. */
    private class Pump(private val control: OperationControl) {
        fun run(
            size: Long,
            name: String,
            mismatch: FailureReason,
            write: Sink = { _, _, _ -> },
            source: (Sink) -> Unit,
        ): Long {
            val crc = CRC32()
            var total = 0L
            source { buffer, start, count ->
                control.check()
                total += count
                // Um conteúdo maior que o declarado encheria o armazenamento.
                if (size in 0..<total) throw Refused(mismatch)
                crc.update(buffer, start, count)
                write(buffer, start, count)
                control.advance(count.toLong(), name)
            }
            if (size >= 0 && total != size) throw Refused(mismatch)
            return crc.value
        }
    }

    private fun temporaryBeside(target: Path): Path =
        target.resolveSibling("$PART_PREFIX${UUID.randomUUID()}$PART_SUFFIX")

    /** Tamanhos declarados podem ser absurdos: satura em vez de dar a volta. */
    private fun totalSize(entries: Iterable<ArchiveEntry>): Long = entries.fold(0L) { total, entry ->
        val size = entry.size.coerceAtLeast(0)
        if (size > Long.MAX_VALUE - total) Long.MAX_VALUE else total + size
    }

    private companion object {
        const val BUFFER_BYTES = 256 * 1024
        const val PASSWORD_SAMPLE_BYTES = 64 * 1024
        const val PASSWORD_SEARCH_BYTES = 16L * 1024 * 1024
        const val SPACE_CHECK_BYTES = 16 * 1024 * 1024
        const val RESERVED_BYTES = 64L * 1024 * 1024
    }
}

package com.joaobueno13.nexo.data

import com.joaobueno13.nexo.domain.FailureReason
import com.joaobueno13.nexo.domain.archiveBaseName
import java.io.InputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import org.apache.commons.compress.archivers.tar.TarFile
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.tukaani.xz.XZInputStream

/** TAR puro ou comprimido; cria só TAR.GZ. */
internal object TarHandler : ArchiveHandler {
    override fun read(archive: Path, password: String?): ArchiveReader = reading {
        if (archive.isPlainTar()) opening(archive, ::IndexedReader) else StreamReader(archive)
    }

    private fun Path.isPlainTar() = fileName.toString().endsWith(".tar", ignoreCase = true)

    private fun entry(item: TarArchiveEntry) = ArchiveEntry(
        name = item.name,
        size = item.realSize,
        modifiedMillis = item.lastModifiedTime.toMillis(),
        isDirectory = item.isDirectory,
        isSpecial = item.isSymbolicLink || item.isLink || item.isFIFO || item.isBlockDevice || item.isCharacterDevice,
        isEncrypted = false,
        crc = null,
    )

    private class IndexedReader(channel: FileChannel) : ArchiveReader {
        private val tar = TarFile(
            channel,
            TarConstants.DEFAULT_BLKSIZE,
            TarConstants.DEFAULT_RCDSIZE,
            Charsets.UTF_8.name(),
            false,
        )
        private val items = tar.entries.associateBy(::entry)

        override val entries get() = items.keys.asSequence()

        override fun read(entry: ArchiveEntry, sink: Sink) =
            reading { tar.getInputStream(items.getValue(entry)) }.sendTo(sink)

        override fun close() = tar.close()
    }

    private class StreamReader(archive: Path) : ArchiveReader {
        private val tar = TarArchiveInputStream(decompress(archive), Charsets.UTF_8.name())

        override val isIndexed get() = false

        override val entries = generateSequence { reading { tar.nextEntry }?.let(::entry) }

        override fun read(entry: ArchiveEntry, sink: Sink) =
            object : InputStream() {
                override fun read() = tar.read()
                override fun read(b: ByteArray, off: Int, len: Int) = tar.read(b, off, len)
                // Sem fechar: os próximos itens vêm do mesmo fluxo.
            }.sendTo(sink)

        override fun close() = tar.close()
    }

    override fun write(channel: FileChannel, password: String?): ArchiveWriter {
        if (password != null) throw Refused(FailureReason.FORMAT)
        return object : ArchiveWriter {
            private val gzip = GZIPOutputStream(channel.buffered(), STREAM_BYTES)
            private val tar = TarArchiveOutputStream(gzip, Charsets.UTF_8.name()).apply {
                setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX)
                setAddPaxHeadersForNonAsciiNames(true)
            }

            override fun addFolder(name: String, modifiedMillis: Long) {
                tar.putArchiveEntry(item("$name/", modifiedMillis))
                tar.closeArchiveEntry()
            }

            override fun beginFile(name: String, size: Long, modifiedMillis: Long, compress: Boolean) =
                tar.putArchiveEntry(item(name, modifiedMillis).apply { this.size = size })

            override fun write(buffer: ByteArray, count: Int) = tar.write(buffer, 0, count)

            override fun endFile() = tar.closeArchiveEntry()

            override fun finish() {
                tar.finish()
                gzip.close()
            }
        }
    }

    private fun item(name: String, modifiedMillis: Long) = TarArchiveEntry(name).apply {
        setModTime(modifiedMillis)
        // A biblioteca preencheria com o usuário do sistema.
        userName = ""
    }
}

/** GZ, BZ2 ou XZ de um arquivo só, que recebe o nome do próprio arquivo compactado. */
internal object SingleFileHandler : ArchiveHandler {
    override fun read(archive: Path, password: String?): ArchiveReader = reading {
        val input = decompress(archive)
        val entry = ArchiveEntry(
            name = archiveBaseName(archive.fileName.toString()),
            size = -1,
            modifiedMillis = Files.getLastModifiedTime(archive).toMillis(),
            isDirectory = false,
            isSpecial = false,
            isEncrypted = false,
            crc = null,
        )
        object : ArchiveReader {
            override val isIndexed get() = false
            override val entries get() = sequenceOf(entry)
            override fun read(entry: ArchiveEntry, sink: Sink) = input.sendTo(sink)
            override fun close() = input.close()
        }
    }
}

private fun decompress(archive: Path): InputStream {
    val name = archive.fileName.toString().lowercase()
    val input = Files.newInputStream(archive).buffered(STREAM_BYTES)
    try {
        return when {
            name.endsWith("bz2") -> BZip2CompressorInputStream(input, true)
            name.endsWith("xz") -> XZInputStream(input, (memoryLimitBytes / 1024).toInt())
            else -> GZIPInputStream(input, STREAM_BYTES)
        }
    } catch (e: Exception) {
        input.close()
        throw e
    }
}

package com.joaobueno13.nexo.data

import com.joaobueno13.nexo.domain.FailureReason
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.file.Path
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.exception.ZipException
import net.lingala.zip4j.io.outputstream.ZipOutputStream
import net.lingala.zip4j.model.FileHeader
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipFile as CommonsZipFile

/**
 * A extração pronta da zip4j tem falhas conhecidas que gravam fora da pasta de destino, então daqui
 * só se usam os fluxos de leitura e escrita.
 */
internal object ZipHandler : ArchiveHandler {
    override fun read(archive: Path, password: String?): ArchiveReader = reading {
        val zip = ZipFile(archive.toFile(), password?.toCharArray())
        // Preserva os bytes dos nomes, para a decodificação ficar com nameOf.
        zip.charset = Charsets.ISO_8859_1
        val fileHeaders = try {
            zip.fileHeaders
        } catch (e: ZipException) {
            if (e.type != ZipException.Type.UNKNOWN_COMPRESSION_METHOD) throw e
            zip.close()
            return opening(archive, ::OtherMethodsReader)
        }
        if (zip.isSplitArchive) throw Refused(FailureReason.FORMAT)
        val headers = fileHeaders.associateBy(::entry)
        if (headers.isEmpty()) throw Refused(FailureReason.CORRUPT)
        object : ArchiveReader {
            override val entries get() = headers.keys.asSequence()
            override fun read(entry: ArchiveEntry, sink: Sink) =
                reading { zip.getInputStream(headers.getValue(entry)) }.sendTo(sink)

            override fun close() = zip.close()
        }
    }

    private fun entry(header: FileHeader) = ArchiveEntry(
        name = nameOf(header.fileName.toByteArray(Charsets.ISO_8859_1)),
        size = header.uncompressedSize.coerceAtLeast(0),
        modifiedMillis = header.lastModifiedTimeEpoch,
        isDirectory = header.isDirectory,
        isSpecial = isLink(header),
        isEncrypted = header.isEncrypted,
        // AES-2 não guarda o CRC; a zip4j confere a autenticação ao chegar ao fim.
        crc = header.crc.takeUnless { it == 0L && header.encryptionMethod == EncryptionMethod.AES },
    )

    /** Sem a marca de UTF-8, o nome pode estar em UTF-8 mesmo assim ou na codificação do Windows em português. */
    private fun nameOf(bytes: ByteArray): String =
        try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            String(bytes, Charset.forName("IBM850"))
        }

    private fun isLink(header: FileHeader): Boolean {
        val unixMode = header.externalFileAttributes ?: return false
        return unixMode[3].toInt() and 0xF0 == 0xA0
    }

    /** Deflate64, que o Windows usa em arquivos grandes, e outros métodos que a zip4j não lê. Sem senha. */
    private class OtherMethodsReader(channel: FileChannel) : ArchiveReader {
        private val zip = CommonsZipFile.builder().setSeekableByteChannel(channel).get()
        private val items = zip.entries.asSequence().associateBy(::entry)

        private fun entry(item: ZipArchiveEntry) = ArchiveEntry(
            name = nameOf(item.rawName),
            size = item.size.coerceAtLeast(0),
            modifiedMillis = item.time,
            isDirectory = item.isDirectory,
            isSpecial = item.isUnixSymlink,
            isEncrypted = item.generalPurposeBit.usesEncryption(),
            crc = item.crc,
        )

        override val entries get() = items.keys.asSequence()

        override fun read(entry: ArchiveEntry, sink: Sink) =
            reading { zip.getInputStream(items.getValue(entry)) }.sendTo(sink)

        override fun close() = zip.close()
    }

    override fun write(channel: FileChannel, password: String?): ArchiveWriter = object : ArchiveWriter {
        private val zip = ZipOutputStream(channel.buffered(), password?.toCharArray())

        override fun addFolder(name: String, modifiedMillis: Long) {
            zip.putNextEntry(parameters("$name/", 0, modifiedMillis))
            zip.closeEntry()
        }

        override fun beginFile(name: String, size: Long, modifiedMillis: Long, compress: Boolean) {
            val parameters = parameters(name, size, modifiedMillis)
            parameters.compressionMethod = if (compress) CompressionMethod.DEFLATE else CompressionMethod.STORE
            if (password != null) {
                parameters.isEncryptFiles = true
                parameters.encryptionMethod = EncryptionMethod.AES
            }
            zip.putNextEntry(parameters)
        }

        // Sempre a partir do zero: com AES, a zip4j 2.12.0 ignora o deslocamento e grava bytes errados.
        override fun write(buffer: ByteArray, count: Int) = zip.write(buffer, 0, count)

        override fun endFile() {
            zip.closeEntry()
        }

        override fun finish() = zip.close()
    }

    private fun parameters(name: String, size: Long, modifiedMillis: Long) = ZipParameters().apply {
        fileNameInZip = name
        entrySize = size
        lastModifiedFileTime = modifiedMillis
    }
}

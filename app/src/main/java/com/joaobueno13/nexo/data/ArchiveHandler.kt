package com.joaobueno13.nexo.data

import com.joaobueno13.nexo.domain.FailureReason
import java.io.Closeable
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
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

/**
 * Lê e escreve um formato, sem tocar no armazenamento: quem decide onde gravar é o repositório.
 * Falhas de leitura vêm como [Refused].
 */
interface ArchiveHandler {
    fun read(archive: Path, password: String?): ArchiveReader

    fun write(output: OutputStream, password: String?): ArchiveWriter
}

/** [name] e [size] são o que o arquivo declara: não confiar em nenhum dos dois. */
class ArchiveEntry(
    val name: String,
    val size: Long,
    val modifiedMillis: Long,
    val isDirectory: Boolean,
    val isLink: Boolean,
    val isEncrypted: Boolean,
    /** Null se o formato não guarda; nesse caso a própria leitura confere o conteúdo. */
    val crc: Long?,
)

interface ArchiveReader : Closeable {
    val entries: Collection<ArchiveEntry>

    fun open(entry: ArchiveEntry): InputStream
}

interface ArchiveWriter {
    fun addFolder(name: String, modifiedMillis: Long)

    fun beginFile(name: String, size: Long, modifiedMillis: Long, compress: Boolean)

    fun write(buffer: ByteArray, count: Int)

    fun endFile()

    /** Grava o índice; sem isso o arquivo não é válido. */
    fun finish()
}

/**
 * A extração pronta da zip4j tem falhas conhecidas que gravam fora da pasta de destino, então daqui
 * só se usam os fluxos de leitura e escrita.
 */
class ZipHandler : ArchiveHandler {
    override fun read(archive: Path, password: String?): ArchiveReader = reading {
        val zip = ZipFile(archive.toFile(), password?.toCharArray())
        // Preserva os bytes dos nomes, para a decodificação ficar com nameOf.
        zip.charset = Charsets.ISO_8859_1
        if (zip.isSplitArchive) throw Refused(FailureReason.FORMAT)
        val headers = zip.fileHeaders.associateBy(::entry)
        if (headers.isEmpty()) throw Refused(FailureReason.CORRUPT)
        object : ArchiveReader {
            override val entries get() = headers.keys
            override fun open(entry: ArchiveEntry) = Stream(reading { zip.getInputStream(headers.getValue(entry)) })
            override fun close() = zip.close()
        }
    }

    private fun entry(header: FileHeader) = ArchiveEntry(
        name = nameOf(header),
        size = header.uncompressedSize.coerceAtLeast(0),
        modifiedMillis = header.lastModifiedTimeEpoch,
        isDirectory = header.isDirectory,
        isLink = isLink(header),
        isEncrypted = header.isEncrypted,
        // AES-2 não guarda o CRC; a zip4j confere a autenticação ao chegar ao fim.
        crc = header.crc.takeUnless { it == 0L && header.encryptionMethod == EncryptionMethod.AES },
    )

    /** Sem a marca de UTF-8, o nome pode estar em UTF-8 mesmo assim ou na codificação do Windows em português. */
    private fun nameOf(header: FileHeader): String {
        val bytes = header.fileName.toByteArray(Charsets.ISO_8859_1)
        return try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            String(bytes, Charset.forName("IBM850"))
        }
    }

    private fun isLink(header: FileHeader): Boolean {
        val unixMode = header.externalFileAttributes ?: return false
        return unixMode[3].toInt() and 0xF0 == 0xA0
    }

    override fun write(output: OutputStream, password: String?): ArchiveWriter = object : ArchiveWriter {
        private val zip = ZipOutputStream(output, password?.toCharArray())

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

    private class Stream(input: InputStream) : FilterInputStream(input) {
        override fun read(b: ByteArray, off: Int, len: Int): Int = reading { super.read(b, off, len) }
    }
}

/** Um arquivo malformado também provoca exceções que não são de leitura. */
private inline fun <T> reading(block: () -> T): T =
    try {
        block()
    } catch (e: Refused) {
        throw e
    } catch (e: ZipException) {
        throw Refused(
            when (e.type) {
                ZipException.Type.WRONG_PASSWORD -> FailureReason.WRONG_PASSWORD
                ZipException.Type.UNKNOWN_COMPRESSION_METHOD,
                ZipException.Type.UNSUPPORTED_ENCRYPTION -> FailureReason.FORMAT
                else -> FailureReason.CORRUPT
            },
        )
    } catch (_: IOException) {
        throw Refused(FailureReason.CORRUPT)
    } catch (_: RuntimeException) {
        throw Refused(FailureReason.CORRUPT)
    }

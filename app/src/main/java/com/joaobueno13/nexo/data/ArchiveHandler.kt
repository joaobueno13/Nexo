package com.joaobueno13.nexo.data

import com.github.junrar.exception.MissingNextVolumeException
import com.github.junrar.exception.MissingPreviousVolumeException
import com.github.junrar.exception.UnsupportedDictionarySizeException
import com.github.junrar.exception.UnsupportedRarEncryptedException
import com.github.junrar.exception.UnsupportedRarMethodException
import com.github.junrar.exception.UnsupportedRarVersionException
import com.github.junrar.exception.WrongPasswordException
import com.joaobueno13.nexo.domain.ArchiveFormat
import com.joaobueno13.nexo.domain.FailureReason
import com.joaobueno13.nexo.domain.archiveFormat
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.file.Path
import java.nio.file.StandardOpenOption.READ
import net.lingala.zip4j.exception.ZipException
import org.apache.commons.compress.MemoryLimitException
import org.apache.commons.compress.PasswordRequiredException
import org.apache.commons.compress.archivers.zip.UnsupportedZipFeatureException

/**
 * Lê e escreve um formato, sem tocar no armazenamento: quem decide onde gravar é o repositório.
 * Falhas de leitura vêm como [Refused].
 */
interface ArchiveHandler {
    /** Sem a senha que o próprio índice exige, lança [FailureReason.WRONG_PASSWORD]. */
    fun read(archive: Path, password: String?): ArchiveReader

    /** Quem chama fecha o [channel]. */
    fun write(channel: FileChannel, password: String?): ArchiveWriter = throw Refused(FailureReason.FORMAT)
}

internal fun handlerFor(archive: Path): ArchiveHandler = when (archiveFormat(archive.fileName.toString())) {
    ArchiveFormat.SEVEN_ZIP -> SevenZipHandler
    ArchiveFormat.RAR -> RarHandler
    ArchiveFormat.TAR -> TarHandler
    ArchiveFormat.SINGLE -> SingleFileHandler
    ArchiveFormat.ZIP, null -> ZipHandler
}

/** [name] e [size] são o que o arquivo declara: não confiar em nenhum dos dois. */
class ArchiveEntry(
    val name: String,
    /** Negativo se o formato não informa. */
    val size: Long,
    val modifiedMillis: Long,
    val isDirectory: Boolean,
    /** Link, dispositivo ou outro item que não é um arquivo comum. */
    val isSpecial: Boolean,
    val isEncrypted: Boolean,
    /** Null se o formato não guarda ou se a própria leitura já confere o conteúdo. */
    val crc: Long?,
)

/** Recebe um trecho do conteúdo: buffer, início e quantidade. */
typealias Sink = (ByteArray, Int, Int) -> Unit

interface ArchiveReader : Closeable {
    /**
     * Falso quando conhecer o conteúdo exigiria descompactar tudo. Nesse caso [entries] só pode ser
     * percorrido uma vez, e só o item atual pode ser lido.
     */
    val isIndexed: Boolean get() = true

    /** Parte do índice se perdeu, e com ela a lista completa de itens. */
    val isDamaged: Boolean get() = false

    val entries: Sequence<ArchiveEntry>

    /** Mais rápido na ordem de [entries]. Exceções de [sink] chegam intactas a quem chamou. */
    fun read(entry: ArchiveEntry, sink: Sink)
}

interface ArchiveWriter {
    fun addFolder(name: String, modifiedMillis: Long)

    fun beginFile(name: String, size: Long, modifiedMillis: Long, compress: Boolean)

    fun write(buffer: ByteArray, count: Int)

    fun endFile()

    /** Grava o índice; sem isso o arquivo não é válido. */
    fun finish()
}

/** O fechamento fica com o canal, depois de os dados chegarem ao disco. */
internal fun FileChannel.buffered(): OutputStream =
    object : BufferedOutputStream(Channels.newOutputStream(this), STREAM_BYTES) {
        override fun close() = flush()
    }

/** As bibliotecas largam o arquivo aberto quando falham; num cartão removido, o Android encerraria o app. */
internal inline fun <T> opening(archive: Path, block: (FileChannel) -> T): T {
    val channel = FileChannel.open(archive, READ)
    try {
        return block(channel)
    } catch (e: Throwable) {
        channel.close()
        throw e
    }
}

internal const val STREAM_BYTES = 256 * 1024

/** Um dicionário maior que isto derrubaria o app por falta de memória. */
internal val memoryLimitBytes: Long get() = Runtime.getRuntime().maxMemory() / 2

internal fun InputStream.sendTo(sink: Sink) = use {
    val buffer = ByteArray(STREAM_BYTES)
    while (true) {
        val count = reading { read(buffer) }
        if (count < 0) break
        sink(buffer, 0, count)
    }
}

/** Um arquivo malformado também provoca exceções que não são de leitura. */
internal inline fun <T> reading(block: () -> T): T =
    try {
        block()
    } catch (e: Refused) {
        throw e
    } catch (e: Exception) {
        throw Refused(readFailure(e))
    } catch (_: OutOfMemoryError) {
        throw Refused(FailureReason.NO_MEMORY)
    } catch (_: LinkageError) {
        // Método que exige uma biblioteca que o Nexo não traz, como Zstandard.
        throw Refused(FailureReason.FORMAT)
    }

internal fun readFailure(e: Throwable): FailureReason = when (e) {
    is ZipException -> when (e.type) {
        ZipException.Type.WRONG_PASSWORD -> FailureReason.WRONG_PASSWORD
        ZipException.Type.UNKNOWN_COMPRESSION_METHOD,
        ZipException.Type.UNSUPPORTED_ENCRYPTION -> FailureReason.FORMAT
        else -> FailureReason.CORRUPT
    }
    is PasswordRequiredException, is WrongPasswordException, is UnsupportedRarEncryptedException ->
        FailureReason.WRONG_PASSWORD
    is MemoryLimitException, is org.tukaani.xz.MemoryLimitException, is UnsupportedDictionarySizeException ->
        FailureReason.NO_MEMORY
    is MissingNextVolumeException, is MissingPreviousVolumeException -> FailureReason.MISSING_PART
    is UnsupportedZipFeatureException, is org.tukaani.xz.UnsupportedOptionsException,
    is UnsupportedRarMethodException, is UnsupportedRarVersionException -> FailureReason.FORMAT
    // A leitura de 7z só distingue método desconhecido ("unsupported", "not yet supported") pelo texto.
    else -> if ("supported" in e.message.orEmpty()) FailureReason.FORMAT else FailureReason.CORRUPT
}

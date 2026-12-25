package com.joaobueno13.nexo.data

import com.joaobueno13.nexo.domain.FailureReason
import java.nio.channels.FileChannel
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.sevenz.SevenZMethod
import org.apache.commons.compress.archivers.sevenz.SevenZMethodConfiguration
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.tukaani.xz.LZMA2Options

internal object SevenZipHandler : ArchiveHandler {
    override fun read(archive: Path, password: String?): ArchiveReader = reading {
        opening(archive) { Reader(archive, it, password) }
    }

    private class Reader(archive: Path, channel: FileChannel, password: String?) : ArchiveReader {
        private val file = open(archive, channel, password)

        /** Num bloco que não abriu, os itens seguintes falham com erros sem relação com a causa. */
        private var blockFailure: FailureReason? = null
        private val isEncrypted = password != null || needsPassword()
        private val items = file.entries.associateBy(::entry)

        private fun open(archive: Path, channel: FileChannel, password: String?): SevenZFile {
            fun build(channel: FileChannel, password: String?) = SevenZFile.builder()
                .setSeekableByteChannel(channel)
                .setDefaultName(archive.fileName.toString())
                .setPassword(password?.toCharArray())
                .setMaxMemoryLimitKiB((memoryLimitBytes / 1024).toInt())
                .setUseDefaultNameForUnnamedEntries(true)
                .get()
            if (password == null) return build(channel, null)
            return try {
                build(channel, password)
            } catch (e: Exception) {
                // Com o índice cifrado, a senha errada produz lixo: só abrindo sem ela se sabe se era preciso.
                val cause = runCatching { opening(archive) { build(it, null).close() } }.exceptionOrNull() ?: e
                throw Refused(readFailure(cause))
            }
        }

        /** shortcut: olha só o primeiro arquivo; rever se aparecer um 7z com apenas parte cifrada. */
        private fun needsPassword(): Boolean {
            val first = file.entries.firstOrNull { it.hasStream() } ?: return false
            return try {
                reading { file.getInputStream(first).read() }
                false
            } catch (e: Refused) {
                // Outros defeitos aparecem com o nome do arquivo durante a extração.
                blockFailure = e.reason
                e.reason == FailureReason.WRONG_PASSWORD
            }
        }

        private fun entry(item: SevenZArchiveEntry) = ArchiveEntry(
            name = item.name,
            size = item.size,
            modifiedMillis = if (item.hasLastModifiedDate) item.lastModifiedTime.toMillis() else 0,
            isDirectory = item.isDirectory,
            isSpecial = item.isAntiItem || isLink(item),
            isEncrypted = isEncrypted && item.hasStream(),
            crc = if (item.hasCrc) item.crcValue else null,
        )

        /** Fora do Windows, os bits altos dos atributos guardam o modo Unix. */
        private fun isLink(item: SevenZArchiveEntry) =
            item.hasWindowsAttributes && (item.windowsAttributes ushr 16) and 0xF000 == 0xA000

        override val entries get() = items.keys.asSequence()

        override fun read(entry: ArchiveEntry, sink: Sink) {
            val item = items.getValue(entry)
            // Pedir um arquivo vazio faria a biblioteca descompactar o bloco de novo desde o começo.
            if (!item.hasStream()) return
            try {
                reading { file.getInputStream(item) }.sendTo(sink)
                blockFailure = null
            } catch (e: Refused) {
                if (e.reason != FailureReason.CORRUPT) blockFailure = e.reason
                // O formato não diz se a senha está certa: ela só se revela pelo conteúdo ilegível.
                val unreadable = if (entry.isEncrypted) FailureReason.WRONG_PASSWORD else FailureReason.CORRUPT
                throw Refused(blockFailure ?: unreadable)
            }
        }

        override fun close() = file.close()
    }

    /** A biblioteca não cria 7z com senha, e gravar sem ela em silêncio exporia o conteúdo. */
    override fun write(channel: FileChannel, password: String?): ArchiveWriter {
        if (password != null) throw Refused(FailureReason.FORMAT)
        return object : ArchiveWriter {
            private val output = SevenZOutputFile(channel)

            override fun addFolder(name: String, modifiedMillis: Long) {
                output.putArchiveEntry(item(name, modifiedMillis).apply { isDirectory = true })
                output.closeArchiveEntry()
            }

            override fun beginFile(name: String, size: Long, modifiedMillis: Long, compress: Boolean) {
                val item = item(name, modifiedMillis)
                item.setContentMethods(
                    if (compress) {
                        val options = LZMA2Options(PRESET).apply { dictSize = dictionaryFor(size) }
                        SevenZMethodConfiguration(SevenZMethod.LZMA2, options)
                    } else {
                        SevenZMethodConfiguration(SevenZMethod.COPY)
                    },
                )
                output.putArchiveEntry(item)
            }

            override fun write(buffer: ByteArray, count: Int) = output.write(buffer, 0, count)

            override fun endFile() = output.closeArchiveEntry()

            override fun finish() = output.finish()
        }
    }

    /**
     * A memória do compactador acompanha o dicionário, que não precisa passar muito do arquivo. Só potência
     * de dois: outro valor seria gravado arredondado para baixo, e o arquivo ficaria ilegível.
     */
    private fun dictionaryFor(size: Long): Int {
        var dictionary = LZMA2Options.DICT_SIZE_MIN
        while (dictionary < size && dictionary < MAX_DICTIONARY_BYTES) dictionary *= 2
        return dictionary
    }

    private fun item(name: String, modifiedMillis: Long) = SevenZArchiveEntry().apply {
        this.name = name
        lastModifiedTime = FileTime.fromMillis(modifiedMillis)
    }

    /** Medido com 19 MB variados: metade do tempo do nível padrão (6) por 4% a mais de tamanho. */
    private const val PRESET = 3
    private const val MAX_DICTIONARY_BYTES = 4 * 1024 * 1024
}

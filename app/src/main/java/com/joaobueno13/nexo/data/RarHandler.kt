package com.joaobueno13.nexo.data

import com.github.junrar.Archive
import com.github.junrar.ArchiveOptions
import com.github.junrar.rarfile.EndArcHeader
import com.github.junrar.rarfile.FileHeader
import com.github.junrar.rarfile.HostSystem
import com.github.junrar.rarfile.rar5.Rar5MainHeader
import com.github.junrar.volume.FileVolume
import com.github.junrar.volume.FileVolumeManager
import com.joaobueno13.nexo.domain.FailureReason
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Path

/** Só extração: a licença da junrar proíbe usá-la para criar um compactador RAR. */
internal object RarHandler : ArchiveHandler {
    override fun read(archive: Path, password: String?): ArchiveReader =
        reading { Reader(archive.toFile(), password) }

    private class Item(val volume: Int, val index: Int)

    private class Reader(first: File, private val password: String?) : ArchiveReader {
        private val volumes = mutableListOf(first)
        private val items = LinkedHashMap<ArchiveEntry, Item>()
        private val rar: Archive

        /** Num RAR sólido, cada arquivo depende do conteúdo de todos os anteriores. */
        private var solidFailure: FailureReason? = null

        override var isDamaged = false
            private set

        init {
            // Cada parte só lista o que começa nela.
            var number = 0
            while (number < volumes.size) {
                open(volumes[number]).use { volume -> addItems(volume, number) }
                number++
            }
            rar = open(first)
        }

        private fun open(file: File) = Archive(
            file,
            ArchiveOptions.builder().password(password).maxDictionarySize(memoryLimitBytes).build(),
        )

        private fun addItems(volume: Archive, number: Int) {
            val headers = volume.fileHeaders
            // No RAR4 com nomes cifrados, a senha que falta ou está errada só aparece como uma lista vazia.
            if (headers.isEmpty() && volume.isEncrypted) throw Refused(FailureReason.WRONG_PASSWORD)
            if (number == 0 && headers.firstOrNull()?.isSplitBefore == true) throw Refused(FailureReason.MISSING_PART)
            headers.forEachIndexed { index, header ->
                if (!header.isSplitBefore) items[entry(header)] = Item(number, index)
            }
            if (volume.hasBrokenHeaders()) isDamaged = true
            if (headers.lastOrNull()?.isSplitAfter == true || volume.headers.any(::announcesNextVolume)) {
                val next = (volume.volumeManager.nextVolume(volume, volume.volume) as FileVolume).file
                if (!next.isFile || next in volumes) throw Refused(FailureReason.MISSING_PART)
                volumes.add(next)
            }
        }

        private fun announcesNextVolume(block: Any) =
            (block is Rar5MainHeader && block.isNextVolume) ||
                (block is EndArcHeader && block.flags.toInt() and NEXT_VOLUME != 0)

        private fun entry(header: FileHeader) = ArchiveEntry(
            name = header.fileName,
            size = if (header.isUnpSizeUnknown) -1 else header.fullUnpackSize,
            modifiedMillis = header.lastModifiedTime?.toMillis() ?: 0,
            isDirectory = header.isDirectory,
            isSpecial = header.redirection != null || isLink(header),
            isEncrypted = header.isEncrypted,
            crc = null,
        )

        private fun isLink(header: FileHeader) =
            header.hostOS == HostSystem.unix && header.fileAttr and 0xF000 == 0xA000

        override val entries get() = items.keys.asSequence()

        override fun read(entry: ArchiveEntry, sink: Sink) {
            val item = items.getValue(entry)
            var sinkFailure: Exception? = null
            val output = object : OutputStream() {
                override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
                override fun write(b: ByteArray, off: Int, len: Int) =
                    try {
                        sink(b, off, len)
                    } catch (e: Exception) {
                        sinkFailure = e
                        throw IOException(e)
                    }
            }
            try {
                reading {
                    val file = volumes[item.volume]
                    if ((rar.volume as FileVolume).file != file) rar.setVolume(FileVolume(rar, file))
                    val header = rar.fileHeaders[item.index]
                    if (!header.isSolid) solidFailure = null
                    solidFailure?.let { throw Refused(it) }
                    rar.extractFile(header, output)
                }
            } catch (e: Refused) {
                sinkFailure?.let { throw it }
                val isUnreadable = entry.isEncrypted && e.reason == FailureReason.CORRUPT
                val reason = if (isUnreadable) FailureReason.WRONG_PASSWORD else e.reason
                solidFailure = reason
                throw Refused(reason)
            }
        }

        override fun close() = rar.close()
    }

    private const val NEXT_VOLUME = 1
}

package com.joaobueno13.nexo.operations

import com.joaobueno13.nexo.data.deleteTree
import com.joaobueno13.nexo.data.exists
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/**
 * Registro, na área privada do app, do que está em andamento. Se o processo for encerrado, é por
 * ele que a próxima abertura sabe quais `.part` apagar: só os que o próprio app criou.
 */
class OperationJournal(private val folder: Path) {
    private val running get() = folder.resolve("em-andamento")
    private val parts get() = folder.resolve("parts")

    fun begin() {
        Files.createDirectories(folder)
        Files.write(running, ByteArray(0))
    }

    fun end() {
        Files.deleteIfExists(running)
    }

    fun partCreated(part: Path) {
        Files.createDirectories(parts)
        Files.write(parts.resolve(part.fileName.toString()), part.toString().toByteArray())
    }

    fun partGone(part: Path) {
        Files.deleteIfExists(parts.resolve(part.fileName.toString()))
    }

    /** Limpa as sobras e informa se havia uma operação interrompida. */
    fun recover(): Boolean {
        if (Files.exists(parts)) {
            Files.newDirectoryStream(parts).use { it.toList() }.forEach(::removePart)
        }
        return Files.deleteIfExists(running)
    }

    private fun removePart(record: Path) {
        try {
            val part = Paths.get(String(Files.readAllBytes(record)))
            val name = part.fileName.toString()
            if (name.startsWith(PART_PREFIX) && name.endsWith(PART_SUFFIX)) {
                // Com o cartão fora do aparelho o registro fica, para limpar quando ele voltar.
                if (!Files.isDirectory(part.parent)) return
                // Uma extração deixa uma pasta inteira.
                if (exists(part)) deleteTree(part)
            }
            Files.delete(record)
        } catch (_: IOException) {
            // Tenta de novo na próxima abertura.
        }
    }
}

const val PART_PREFIX = ".nexo-"
const val PART_SUFFIX = ".part"

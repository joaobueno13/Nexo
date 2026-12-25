package com.joaobueno13.nexo.data

import com.joaobueno13.nexo.domain.TrashItem
import com.joaobueno13.nexo.domain.TrashResult
import com.joaobueno13.nexo.domain.isSystemFolder
import com.joaobueno13.nexo.domain.numberedName
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.BasicFileAttributes
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

interface TrashRepository {
    /** Move para a lixeira do volume. Um item que falha fica onde estava e não impede os demais. */
    suspend fun trash(paths: List<Path>, volumeRoot: Path): TrashResult

    /** Itens das lixeiras dos volumes, do mais recente ao mais antigo. */
    suspend fun list(volumeRoots: List<Path>): List<TrashItem>

    /** Lança [FileAlreadyExistsException] se a origem estiver ocupada e [keepBoth] for falso. */
    @Throws(IOException::class)
    suspend fun restore(item: TrashItem, keepBoth: Boolean = false)

    /**
     * Exclusão definitiva. Em caso de falha, o que sobrar continua na lixeira.
     * [checkStopped] é chamado a cada arquivo e pode lançar uma exceção para parar.
     */
    @Throws(IOException::class)
    suspend fun delete(item: TrashItem, checkStopped: () -> Unit = {})
}

// Uma operação por vez, mesmo com mais de uma instância: list() limpa entradas incompletas.
private val trashMutex = Mutex()

/**
 * Cada exclusão ocupa `<volume>/.NexoLixeira/<momento>-<n>/`, com o arquivo `origem` (caminho
 * relativo ao volume) e a pasta `item`, que guarda o excluído com o nome original.
 */
class LocalTrashRepository : TrashRepository {
    override suspend fun trash(paths: List<Path>, volumeRoot: Path): TrashResult = locked {
        val moved = mutableListOf<TrashItem>()
        val failed = mutableListOf<Path>()
        for (path in paths) {
            coroutineContext.ensureActive()
            try {
                moved.add(trashOne(path, volumeRoot))
            } catch (_: IOException) {
                failed.add(path)
            }
        }
        TrashResult(moved, failed)
    }

    private fun trashOne(path: Path, volumeRoot: Path): TrashItem {
        require(path != volumeRoot && path.startsWith(volumeRoot)) { "Fora do volume: $path" }
        if (isSystemFolder(path, volumeRoot)) throw IOException("Pasta do sistema: $path")
        val attributes = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        val trashRoot = Files.createDirectories(volumeRoot.resolve(TRASH_FOLDER))
        val now = System.currentTimeMillis()
        val entry = createEntry(trashRoot, now)
        try {
            val content = Files.createDirectory(entry.resolve(CONTENT)).resolve(path.fileName)
            // A origem é gravada antes de mover: uma interrupção nunca deixa um item sem ela.
            Files.write(
                entry.resolve(ORIGIN),
                volumeRoot.relativize(path).toString().toByteArray(),
                CREATE_NEW,
                WRITE,
            )
            // Atômico: ou move inteiro no mesmo volume, ou falha sem copiar nada.
            Files.move(path, content, ATOMIC_MOVE)
            return TrashItem(entry, content, path, attributes.isDirectory, attributes.size(), now)
        } catch (e: IOException) {
            removeEmptyEntry(entry)
            throw e
        }
    }

    private fun createEntry(trashRoot: Path, now: Long): Path {
        var number = 0
        while (true) {
            try {
                return Files.createDirectory(trashRoot.resolve("$now-${number++}"))
            } catch (_: FileAlreadyExistsException) {
                // Outra exclusão no mesmo milissegundo.
            }
        }
    }

    override suspend fun list(volumeRoots: List<Path>): List<TrashItem> = locked {
        volumeRoots.flatMap { root ->
            children(root.resolve(TRASH_FOLDER)).mapNotNull { entry ->
                coroutineContext.ensureActive()
                readEntry(entry, root)
            }
        }.sortedByDescending { it.deletedMillis }
    }

    private fun readEntry(entry: Path, volumeRoot: Path): TrashItem? {
        val content = children(entry.resolve(CONTENT)).firstOrNull()
        if (content == null) {
            removeEmptyEntry(entry)
            return null
        }
        return try {
            val attributes = Files.readAttributes(content, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
            TrashItem(
                entry = entry,
                content = content,
                origin = readOrigin(entry, volumeRoot) ?: volumeRoot.resolve(content.fileName),
                isDirectory = attributes.isDirectory,
                size = attributes.size(),
                deletedMillis = entry.fileName.toString().substringBefore('-').toLongOrNull() ?: 0,
            )
        } catch (_: IOException) {
            null
        }
    }

    /** Null se o registro sumiu, está ilegível ou aponta para fora do volume. */
    private fun readOrigin(entry: Path, volumeRoot: Path): Path? =
        try {
            volumeRoot.resolve(String(Files.readAllBytes(entry.resolve(ORIGIN)))).normalize()
                .takeIf {
                    it != volumeRoot && it.startsWith(volumeRoot) &&
                        !it.startsWith(volumeRoot.resolve(TRASH_FOLDER))
                }
        } catch (_: IOException) {
            null
        } catch (_: InvalidPathException) {
            null
        }

    override suspend fun restore(item: TrashItem, keepBoth: Boolean): Unit = locked {
        try {
            Files.createDirectories(item.origin.parent)
        } catch (e: FileAlreadyExistsException) {
            throw IOException("A pasta de origem agora é um arquivo", e)
        }
        var target = item.origin
        var number = 1
        while (keepBoth && Files.exists(target, NOFOLLOW_LINKS)) {
            val name = numberedName(item.origin.fileName.toString(), number++, item.isDirectory)
            target = item.origin.resolveSibling(name)
        }
        // Sem REPLACE_EXISTING: destino ocupado lança FileAlreadyExistsException.
        Files.move(item.content, target)
        removeEmptyEntry(item.entry)
    }

    override suspend fun delete(item: TrashItem, checkStopped: () -> Unit): Unit = locked {
        // Pode já ter sido excluído por um pedido anterior na fila.
        if (Files.exists(item.content, NOFOLLOW_LINKS)) deleteTree(item.content, checkStopped)
        removeEmptyEntry(item.entry)
    }

    /** walkFileTree não segue links: apaga o link, nunca o destino. */
    private fun deleteTree(root: Path, checkStopped: () -> Unit) {
        Files.walkFileTree(
            root,
            object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    checkStopped()
                    Files.delete(file)
                    return FileVisitResult.CONTINUE
                }

                override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                    if (exc != null) throw exc
                    Files.delete(dir)
                    return FileVisitResult.CONTINUE
                }
            },
        )
    }

    /** Files.delete recusa pasta com conteúdo, então nunca apaga um item guardado. */
    private fun removeEmptyEntry(entry: Path) {
        try {
            Files.deleteIfExists(entry.resolve(CONTENT))
            Files.deleteIfExists(entry.resolve(ORIGIN))
            Files.deleteIfExists(entry)
        } catch (_: IOException) {
            // Sobra só uma entrada vazia, que a próxima listagem tenta remover.
        }
    }

    private fun children(folder: Path): List<Path> =
        try {
            Files.newDirectoryStream(folder).use { it.toList() }
        } catch (_: IOException) {
            emptyList()
        }

    private suspend fun <T> locked(block: suspend () -> T): T =
        withContext(Dispatchers.IO) { trashMutex.withLock { block() } }

    private companion object {
        const val TRASH_FOLDER = ".NexoLixeira"
        const val ORIGIN = "origem"
        const val CONTENT = "item"
    }
}

package com.joaobueno13.nexo.data

import com.joaobueno13.nexo.domain.FileItem
import com.joaobueno13.nexo.domain.ListOptions
import com.joaobueno13.nexo.domain.Space
import com.joaobueno13.nexo.domain.Totals
import com.joaobueno13.nexo.domain.isValidName
import com.joaobueno13.nexo.domain.searchable
import java.io.IOException
import java.nio.file.DirectoryIteratorException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

interface FileRepository {
    /** Os itens da pasta, na ordem pedida. A lixeira do Nexo nunca aparece. */
    @Throws(IOException::class)
    suspend fun list(folder: Path, options: ListOptions = ListOptions()): List<FileItem>

    /**
     * Itens de [folder] e das subpastas com [text] no nome, sem diferenciar maiúsculas nem acentos.
     * Emite uma lista por pasta lida, mesmo vazia. Subpastas sem permissão de leitura são puladas.
     */
    fun search(folder: Path, text: String, options: ListOptions): Flow<List<FileItem>>

    /** Soma [items] e o conteúdo das pastas. Emite parciais, no máximo 2 por segundo, e o resultado. */
    fun measure(items: List<FileItem>): Flow<Totals>

    /** Null quando o armazenamento não está mais disponível. */
    suspend fun space(root: Path): Space?

    /** As operações abaixo lançam [FileAlreadyExistsException] se o nome estiver ocupado. */
    @Throws(IOException::class)
    suspend fun createFolder(parent: Path, name: String)

    @Throws(IOException::class)
    suspend fun createFile(parent: Path, name: String)

    @Throws(IOException::class)
    suspend fun rename(path: Path, newName: String)
}

class LocalFileRepository : FileRepository {
    // Cada consulta ao armazenamento compartilhado é lenta; 4 em paralelo foi ~4,6x mais rápido
    // no emulador (Android 11), e 8 ou 16 quase não melhoraram.
    private val attributeReaders = Dispatchers.IO.limitedParallelism(4)

    override suspend fun list(folder: Path, options: ListOptions) = withContext(Dispatchers.IO) {
        read(folder, options.showHidden).sortedWith(options.comparator())
    }

    override fun search(folder: Path, text: String, options: ListOptions) = flow {
        val wanted = searchable(text)
        val order = options.comparator()
        val pending = ArrayDeque<Path>()
        pending.add(folder)
        while (pending.isNotEmpty()) {
            val current = pending.removeFirst()
            val items = try {
                read(current, options.showHidden)
            } catch (e: IOException) {
                if (current === folder) throw e
                continue
            }
            // Links não são seguidos: poderiam formar um círculo.
            items.filter { it.isDirectory && !Files.isSymbolicLink(it.path) }.forEach { pending.add(it.path) }
            emit(items.filter { wanted in searchable(it.name) }.sortedWith(order))
        }
    }.flowOn(Dispatchers.IO)

    override fun measure(items: List<FileItem>) = flow {
        var totals = Totals()
        val pending = ArrayDeque<Path>()
        fun add(found: List<FileItem>) {
            val (folders, files) = found.partition { it.isDirectory }
            totals = totals.copy(
                files = totals.files + files.size,
                folders = totals.folders + folders.size,
                size = totals.size + files.sumOf { it.size },
            )
            folders.filter { !Files.isSymbolicLink(it.path) }.forEach { pending.add(it.path) }
        }
        add(items)
        var emittedAt = System.nanoTime()
        while (pending.isNotEmpty()) {
            try {
                add(read(pending.removeFirst(), showHidden = true))
            } catch (_: IOException) {
                totals = totals.copy(unreadable = totals.unreadable + 1)
            }
            if (System.nanoTime() - emittedAt > PARTIAL_NANOS) {
                emittedAt = System.nanoTime()
                emit(totals)
            }
        }
        emit(totals)
    }.flowOn(Dispatchers.IO)

    override suspend fun space(root: Path) = withContext(Dispatchers.IO) {
        val file = root.toFile()
        Space(file.usableSpace, file.totalSpace).takeIf { it.total > 0 }
    }

    private suspend fun read(folder: Path, showHidden: Boolean): List<FileItem> = coroutineScope {
        val paths = ArrayList<Path>()
        try {
            Files.newDirectoryStream(folder).use { entries ->
                for (path in entries) {
                    ensureActive()
                    val name = path.fileName.toString()
                    if (name != TRASH_FOLDER && (showHidden || !name.startsWith("."))) paths.add(path)
                }
            }
        } catch (e: DirectoryIteratorException) {
            throw e.cause ?: e
        }
        paths.chunked(CHUNK_SIZE)
            .map { chunk ->
                async(attributeReaders) {
                    chunk.mapNotNull { path ->
                        ensureActive()
                        readItem(path)
                    }
                }
            }
            .awaitAll()
            .flatten()
    }

    override suspend fun createFolder(parent: Path, name: String) {
        require(isValidName(name))
        withContext(Dispatchers.IO) { Files.createDirectory(parent.resolve(name)) }
    }

    override suspend fun createFile(parent: Path, name: String) {
        require(isValidName(name))
        withContext(Dispatchers.IO) { Files.createFile(parent.resolve(name)) }
    }

    override suspend fun rename(path: Path, newName: String) {
        require(isValidName(newName))
        if (newName == path.fileName.toString()) return
        withContext(Dispatchers.IO) {
            val target = path.resolveSibling(newName)
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS) && Files.isSameFile(path, target)) {
                renameCase(path, target)
            } else {
                // Sem REPLACE_EXISTING: nunca sobrescreve.
                Files.move(path, target)
            }
        }
    }

    /**
     * "foto" para "Foto": o armazenamento não diferencia maiúsculas e ignoraria a troca direta.
     * O nome provisório é visível, para o arquivo ser achado se o app for encerrado no meio.
     */
    private fun renameCase(path: Path, target: Path) {
        val temporary = path.resolveSibling("${path.fileName} (renomeando)")
        Files.move(path, temporary)
        try {
            Files.move(temporary, target)
        } catch (e: IOException) {
            Files.move(temporary, path)
            throw e
        }
    }

    private fun readItem(path: Path): FileItem? = readAttributes(path)?.let { attributes ->
        FileItem(
            path = path,
            name = path.fileName.toString(),
            isDirectory = attributes.isDirectory,
            size = attributes.size(),
            modifiedMillis = attributes.lastModifiedTime().toMillis(),
        )
    }

    /** Null quando o item foi apagado durante a leitura; link quebrado mostra os dados do próprio link. */
    private fun readAttributes(path: Path): BasicFileAttributes? =
        try {
            Files.readAttributes(path, BasicFileAttributes::class.java)
        } catch (_: IOException) {
            try {
                Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
            } catch (_: IOException) {
                null
            }
        }
}

private const val CHUNK_SIZE = 64
private const val PARTIAL_NANOS = 500_000_000L

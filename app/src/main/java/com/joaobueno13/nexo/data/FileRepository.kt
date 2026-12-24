package com.joaobueno13.nexo.data

import com.joaobueno13.nexo.domain.FileItem
import java.io.IOException
import java.nio.file.DirectoryIteratorException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.text.Collator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

interface FileRepository {
    /** Itens não ocultos: pastas primeiro, depois arquivos, em ordem alfabética. */
    @Throws(IOException::class)
    suspend fun list(folder: Path): List<FileItem>
}

class LocalFileRepository : FileRepository {
    // Cada consulta ao armazenamento compartilhado é lenta; 4 em paralelo foi ~4,6x mais rápido
    // no emulador (Android 11), e 8 ou 16 quase não melhoraram.
    private val attributeReaders = Dispatchers.IO.limitedParallelism(4)

    override suspend fun list(folder: Path): List<FileItem> = withContext(Dispatchers.IO) {
        val paths = ArrayList<Path>()
        try {
            Files.newDirectoryStream(folder).use { entries ->
                for (path in entries) {
                    ensureActive()
                    if (!path.fileName.toString().startsWith(".")) paths.add(path)
                }
            }
        } catch (e: DirectoryIteratorException) {
            throw e.cause ?: e
        }
        val items = paths.chunked(CHUNK_SIZE)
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
        val collator = Collator.getInstance()
        items.sortedWith(
            compareByDescending<FileItem> { it.isDirectory }
                .thenBy(collator) { it.name }
                .thenBy { it.name },
        )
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

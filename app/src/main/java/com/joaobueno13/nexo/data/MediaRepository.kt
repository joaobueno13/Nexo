package com.joaobueno13.nexo.data

import android.content.Context
import android.provider.MediaStore
import android.provider.MediaStore.Files.FileColumns
import com.joaobueno13.nexo.domain.FileItem
import com.joaobueno13.nexo.domain.FileKind
import java.io.IOException
import java.nio.file.Paths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

interface MediaRepository {
    /** Arquivos do tipo em todos os armazenamentos, sem os de pastas ocultas. */
    @Throws(IOException::class)
    suspend fun list(kind: FileKind): List<FileItem>
}

/** Usa o índice que o Android já mantém: nenhuma pasta é percorrida. */
class LocalMediaRepository(private val context: Context) : MediaRepository {
    override suspend fun list(kind: FileKind) = withContext(Dispatchers.IO) {
        val (column, value) = when (kind) {
            FileKind.IMAGE -> FileColumns.MEDIA_TYPE to "${FileColumns.MEDIA_TYPE_IMAGE}"
            FileKind.VIDEO -> FileColumns.MEDIA_TYPE to "${FileColumns.MEDIA_TYPE_VIDEO}"
            FileKind.AUDIO -> FileColumns.MEDIA_TYPE to "${FileColumns.MEDIA_TYPE_AUDIO}"
            FileKind.DOCUMENT -> FileColumns.MEDIA_TYPE to "${FileColumns.MEDIA_TYPE_DOCUMENT}"
            FileKind.APP -> FileColumns.MIME_TYPE to "application/vnd.android.package-archive"
            FileKind.ARCHIVE -> throw IllegalArgumentException("O índice não separa arquivos compactados")
        }
        // Mais recentes primeiro; músicas são procuradas pelo nome.
        val order = if (kind == FileKind.AUDIO) {
            "${FileColumns.DISPLAY_NAME} COLLATE NOCASE"
        } else {
            "${FileColumns.DATE_MODIFIED} DESC"
        }
        val cursor = context.contentResolver.query(
            MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
            arrayOf(FileColumns.DATA, FileColumns.SIZE, FileColumns.DATE_MODIFIED),
            "$column = ?",
            arrayOf(value),
            order,
        ) ?: throw IOException("Índice indisponível")
        cursor.use {
            buildList {
                while (it.moveToNext()) {
                    ensureActive()
                    val path = it.getString(0) ?: continue
                    // Inclui a lixeira do Nexo.
                    if ("/." in path) continue
                    val file = Paths.get(path)
                    add(FileItem(file, file.fileName.toString(), false, it.getLong(1), it.getLong(2) * 1000))
                }
            }
        }
    }
}

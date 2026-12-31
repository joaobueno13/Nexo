package com.joaobueno13.nexo.ui

import android.graphics.Bitmap
import android.media.ThumbnailUtils
import android.util.LruCache
import android.util.Size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.joaobueno13.nexo.domain.FileItem
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Sem [image], o arquivo não tem miniatura; guardado para não tentar de novo a cada rolagem. */
private class Thumbnail(val image: Bitmap?)

private val cache = object : LruCache<Pair<FileItem, Int>, Thumbnail>(
    (Runtime.getRuntime().maxMemory() / 16).toInt(),
) {
    override fun sizeOf(key: Pair<FileItem, Int>, value: Thumbnail) = value.image?.allocationByteCount ?: 256
}

private val decoders = Dispatchers.IO.limitedParallelism(2)

/** Null enquanto carrega ou quando não há. Sair da tela antes da vez cancela a leitura. */
@Composable
internal fun thumbnail(item: FileItem, sizePx: Int): ImageBitmap? {
    // O tamanho faz parte da chave: a miniatura da lista ficaria borrada na grade.
    val key = item to sizePx
    val thumbnail by produceState(cache[key], key) {
        if (value == null) value = withContext(decoders) { decode(item, sizePx) }.also { cache.put(key, it) }
    }
    return thumbnail?.image?.asImageBitmap()
}

private fun decode(item: FileItem, sizePx: Int): Thumbnail {
    val file = item.path.toFile()
    val size = Size(sizePx, sizePx)
    return Thumbnail(
        try {
            if (mimeType(item.name)?.startsWith("video/") == true) {
                ThumbnailUtils.createVideoThumbnail(file, size, null)
            } else {
                ThumbnailUtils.createImageThumbnail(file, size, null)
            }
        } catch (_: IOException) {
            null
        },
    )
}

internal fun hasThumbnail(item: FileItem): Boolean =
    !item.isDirectory && mimeType(item.name).orEmpty().let { it.startsWith("image/") || it.startsWith("video/") }

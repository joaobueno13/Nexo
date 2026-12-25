package com.joaobueno13.nexo.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.FileProvider
import com.joaobueno13.nexo.R
import com.joaobueno13.nexo.domain.FileItem
import com.joaobueno13.nexo.domain.commonType
import com.joaobueno13.nexo.domain.extension
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Acima disso o pedido não cabe no limite do Android para a conversa entre apps. */
private const val MAX_SHARED = 200

private const val ANY_TYPE = "*/*"

/** Null quando o Android não conhece a extensão. */
internal fun mimeType(name: String): String? =
    MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension(name))

/** Abre no app padrão do tipo; com [choose], ou se não houver padrão, o Android mostra as opções. */
internal suspend fun openInOtherApp(context: Context, item: FileItem, choose: Boolean = false) {
    // Instalar exigiria uma permissão que o Nexo não tem, e o Android falharia sem avisar.
    if (extension(item.name) == "apk" && !choose) return notify(context, R.string.apk_not_supported)
    val uri = uris(context, listOf(item)).singleOrNull() ?: return notify(context, R.string.file_gone)
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, mimeType(item.name) ?: ANY_TYPE)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    start(context, if (choose) Intent.createChooser(intent, null) else intent)
}

internal suspend fun share(context: Context, items: List<FileItem>) {
    if (items.size > MAX_SHARED) {
        return notify(context, context.getString(R.string.share_limit, MAX_SHARED))
    }
    val uris = uris(context, items)
    if (uris.size != items.size) return notify(context, R.string.file_gone)
    val intent = if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.single())
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
    }
    // A permissão de leitura só alcança a tela de escolha do Android pelo ClipData.
    intent.clipData = ClipData.newRawUri(null, uris.first()).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
    intent.setType(commonType(items.map { mimeType(it.name) ?: ANY_TYPE }))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    start(context, Intent.createChooser(intent, null))
}

private suspend fun uris(context: Context, items: List<FileItem>): List<Uri> = withContext(Dispatchers.IO) {
    items.filter { Files.exists(it.path) }
        .map { FileProvider.getUriForFile(context, "${context.packageName}.arquivos", it.path.toFile()) }
}

private fun start(context: Context, intent: Intent) {
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        notify(context, R.string.no_app)
    } catch (_: SecurityException) {
        // Há apps que se oferecem para abrir o tipo, mas não aceitam chamadas de fora.
        notify(context, R.string.no_app)
    }
}

private fun notify(context: Context, text: Int) = notify(context, context.getString(text))

private fun notify(context: Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

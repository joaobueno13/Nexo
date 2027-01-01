package com.joaobueno13.nexo.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.joaobueno13.nexo.R
import com.joaobueno13.nexo.domain.FileItem
import com.joaobueno13.nexo.domain.FileKind

/** Fotos e vídeos em grade, onde segurar mostra na pasta; o resto em lista, com um botão para isso. */
@Composable
internal fun CollectionContent(
    collection: MediaCollection,
    padding: PaddingValues,
    onOpen: (FileItem) -> Unit,
    onShowInFolder: (FileItem) -> Unit,
) {
    val items = when (val content = collection.content) {
        FolderContent.Loading -> return LoadingIndicator(padding)
        is FolderContent.Failed -> return Message(padding, content.error.message)
        is FolderContent.Loaded -> content.items
    }
    if (items.isEmpty()) return Message(padding, R.string.empty_collection)
    val grid = collection.kind == FileKind.IMAGE || collection.kind == FileKind.VIDEO
    // Outra coleção começa do topo.
    key(collection.kind) {
        LazyVerticalGrid(
            if (grid) GridCells.Adaptive(GRID_CELL_MIN) else GridCells.Fixed(1),
            Modifier.fillMaxSize(),
            contentPadding = padding,
        ) {
            items(items, key = { it.path.toString() }) { item ->
                if (grid) {
                    FileCell(
                        item,
                        selected = false,
                        onClick = { onOpen(item) },
                        onLongClick = { onShowInFolder(item) },
                        onLongClickLabel = stringResource(R.string.show_in_folder),
                    )
                } else {
                    FileRow(
                        item,
                        onClick = { onOpen(item) },
                        location = item.path.parent?.fileName?.toString(),
                        trailing = {
                            IconAction(R.drawable.ic_folder, R.string.show_in_folder) { onShowInFolder(item) }
                        },
                    )
                }
            }
        }
    }
}

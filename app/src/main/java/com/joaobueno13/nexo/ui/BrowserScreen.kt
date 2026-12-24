package com.joaobueno13.nexo.ui

import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.joaobueno13.nexo.R
import com.joaobueno13.nexo.domain.FileItem
import java.nio.file.Path

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(viewModel: BrowserViewModel) {
    val state by viewModel.state.collectAsState()
    BackHandler(enabled = !state.isRoot, onBack = viewModel::goUp)

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        if (state.isRoot) {
                            stringResource(R.string.internal_storage)
                        } else {
                            state.folder.fileName.toString()
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        },
    ) { padding ->
        when (val content = state.content) {
            FolderContent.Loading -> Centered(padding) {
                val loading = stringResource(R.string.loading)
                CircularProgressIndicator(Modifier.semantics { contentDescription = loading })
            }
            is FolderContent.Failed -> Message(padding, content.error.message)
            is FolderContent.Loaded ->
                if (content.items.isEmpty()) {
                    Message(padding, R.string.empty_folder)
                } else {
                    // Cada pasta começa no topo.
                    key(state.folder) { FileList(content.items, padding, viewModel::open) }
                }
        }
    }
}

private val FolderError.message: Int
    get() = when (this) {
        FolderError.ACCESS_DENIED -> R.string.error_access_denied
        FolderError.NOT_FOUND -> R.string.error_not_found
        FolderError.OTHER -> R.string.error_other
    }

@Composable
private fun FileList(items: List<FileItem>, padding: PaddingValues, onOpenFolder: (Path) -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
        items(items, key = { it.name }, contentType = { it.isDirectory }) { item ->
            FileRow(item, onOpenFolder)
        }
    }
}

@Composable
private fun FileRow(item: FileItem, onOpenFolder: (Path) -> Unit) {
    val context = LocalContext.current
    val date = DateUtils.formatDateTime(
        context,
        item.modifiedMillis,
        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or
            DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL,
    )
    ListItem(
        headlineContent = { Text(item.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Text(
                if (item.isDirectory) {
                    date
                } else {
                    stringResource(
                        R.string.file_details,
                        Formatter.formatShortFileSize(context, item.size),
                        date,
                    )
                },
            )
        },
        leadingContent = {
            Icon(
                painterResource(if (item.isDirectory) R.drawable.ic_folder else R.drawable.ic_file),
                contentDescription = stringResource(if (item.isDirectory) R.string.folder else R.string.file),
                tint = if (item.isDirectory) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        },
        modifier = if (item.isDirectory) Modifier.clickable { onOpenFolder(item.path) } else Modifier,
    )
}

@Composable
private fun Message(padding: PaddingValues, text: Int) =
    Centered(padding) { Text(stringResource(text), Modifier.padding(24.dp)) }

@Composable
private fun Centered(padding: PaddingValues, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { content() }
}

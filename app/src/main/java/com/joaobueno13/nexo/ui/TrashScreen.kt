package com.joaobueno13.nexo.ui

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.joaobueno13.nexo.R
import com.joaobueno13.nexo.domain.TrashItem

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrashScreen(viewModel: TrashViewModel, onClose: () -> Unit) {
    val state by viewModel.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    var chosen by remember { mutableStateOf<TrashItem?>(null) }
    var toDelete by remember { mutableStateOf<List<TrashItem>?>(null) }
    val items = state.items

    LaunchedEffect(Unit) { viewModel.refresh() }
    BackHandler(onBack = onClose)
    Notice(state.notice, snackbar, viewModel::dismissNotice)

    chosen?.let { item ->
        ItemDialog(
            item,
            onRestore = {
                chosen = null
                viewModel.restore(item)
            },
            onDelete = {
                chosen = null
                toDelete = listOf(item)
            },
            onDismiss = { chosen = null },
        )
    }
    toDelete?.let { targets ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text(pluralStringResource(R.plurals.delete_forever_title, targets.size, targets.size)) },
            text = { Text(stringResource(R.string.delete_forever_text)) },
            confirmButton = {
                DialogButton(R.string.delete_forever) {
                    toDelete = null
                    viewModel.delete(targets)
                }
            },
            dismissButton = { DialogButton(R.string.cancel) { toDelete = null } },
        )
    }
    state.conflict?.let { item ->
        AlertDialog(
            onDismissRequest = viewModel::dismissConflict,
            title = { Text(stringResource(R.string.restore_conflict_title)) },
            text = { Text(stringResource(R.string.restore_conflict_text, item.name)) },
            confirmButton = {
                DialogButton(R.string.keep_both, enabled = !state.busy) { viewModel.restore(item, keepBoth = true) }
            },
            dismissButton = { DialogButton(R.string.cancel, onClick = viewModel::dismissConflict) },
        )
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text(stringResource(R.string.trash)) },
                    navigationIcon = { IconAction(R.drawable.ic_back, R.string.back, onClick = onClose) },
                    actions = {
                        if (!items.isNullOrEmpty()) {
                            DialogButton(R.string.empty_trash, enabled = !state.busy) { toDelete = items }
                        }
                    },
                )
                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { padding ->
        when {
            items == null -> Centered(padding) {
                val loading = stringResource(R.string.loading)
                CircularProgressIndicator(Modifier.semantics { contentDescription = loading })
            }
            items.isEmpty() -> Message(padding, R.string.trash_empty)
            else -> TrashList(items, padding, onClick = { if (!state.busy) chosen = it })
        }
    }
}

@Composable
private fun TrashList(items: List<TrashItem>, padding: PaddingValues, onClick: (TrashItem) -> Unit) {
    val context = LocalContext.current
    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
        items(items, key = { it.entry.toString() }) { item ->
            ListItem(
                headlineContent = { Text(item.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                supportingContent = {
                    Text(
                        stringResource(
                            R.string.trash_details,
                            item.origin.parent.toString(),
                            formatDate(context, item.deletedMillis),
                        ),
                    )
                },
                trailingContent = if (item.isDirectory) {
                    null
                } else {
                    { Text(Formatter.formatShortFileSize(context, item.size)) }
                },
                leadingContent = {
                    Icon(
                        painterResource(if (item.isDirectory) R.drawable.ic_folder else R.drawable.ic_file),
                        contentDescription = stringResource(
                            if (item.isDirectory) R.string.folder else R.string.file,
                        ),
                    )
                },
                modifier = Modifier.clickable { onClick(item) },
            )
        }
    }
}

@Composable
private fun ItemDialog(
    item: TrashItem,
    onRestore: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(item.name) },
        text = {
            Text(
                stringResource(
                    R.string.trash_details,
                    item.origin.parent.toString(),
                    formatDate(LocalContext.current, item.deletedMillis),
                ),
            )
        },
        confirmButton = { DialogButton(R.string.restore, onClick = onRestore) },
        dismissButton = { DialogButton(R.string.delete_forever, onClick = onDelete) },
    )
}

@Composable
private fun Notice(notice: TrashNotice?, snackbar: SnackbarHostState, onDismiss: () -> Unit) {
    if (notice == null) return
    val failure = when (notice.outcome) {
        TrashOutcome.RESTORE_FAILED -> R.string.restore_failed
        TrashOutcome.DELETE_FAILED -> R.string.delete_failed
        TrashOutcome.RESTORED, TrashOutcome.DELETED -> null
    }
    if (failure != null) {
        FailureDialog(stringResource(failure), message = null, notice.names, onDismiss)
        return
    }
    val text = if (notice.outcome == TrashOutcome.RESTORED) {
        stringResource(R.string.restored, notice.names.joinToString())
    } else {
        stringResource(R.string.deleted_forever)
    }
    LaunchedEffect(notice) {
        snackbar.showSnackbar(text)
        onDismiss()
    }
}

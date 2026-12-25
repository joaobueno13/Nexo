package com.joaobueno13.nexo.ui

import android.content.Context
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.joaobueno13.nexo.R
import com.joaobueno13.nexo.domain.Crumb
import com.joaobueno13.nexo.domain.FileItem
import com.joaobueno13.nexo.domain.Volume
import com.joaobueno13.nexo.domain.breadcrumbs
import com.joaobueno13.nexo.operations.OperationQueue
import java.nio.file.Path

@Composable
fun BrowserScreen(viewModel: BrowserViewModel, queue: OperationQueue, onOpenTrash: () -> Unit) {
    val operations by queue.state.collectAsState()
    val state by viewModel.state.collectAsState()
    val tab = state.active
    val selecting = tab.selection.isNotEmpty()
    val snackbar = remember { SnackbarHostState() }
    BackHandler(enabled = selecting || tab.history.isNotEmpty(), onBack = viewModel::goBack)
    ReportSnackbar(state.report, snackbar, viewModel)
    state.nameDialog?.let { NameDialog(it, state.busy, viewModel::confirmName, viewModel::dismissNameDialog) }

    state.extract?.let { ExtractDialog(it, state.busy, viewModel::confirmExtract, viewModel::dismissExtract) }

    state.conflict?.let { prompt ->
        key(prompt.current) { ConflictDialog(prompt, viewModel::resolveConflict, viewModel::cancelConflicts) }
    }

    Scaffold(
        topBar = {
            // Fundo opaco: a lista rola por trás da barra.
            Surface {
                Column(
                    Modifier.windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                    ),
                ) {
                    BrowserTabs(state, viewModel::selectTab)
                    if (selecting) {
                        SelectionBar(tab.selection.size, enabled = !state.busy, viewModel)
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) {
                                key(state.activeTab) {
                                    Breadcrumbs(tab.folder, state.volumes, viewModel::open)
                                }
                            }
                            IconAction(R.drawable.ic_delete, R.string.trash, onClick = onOpenTrash)
                        }
                    }
                    if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        },
        bottomBar = {
            val clipboard = state.clipboard
            if (clipboard != null || operations.running != null) {
                BottomPanel {
                    if (clipboard != null) {
                        val canPaste = !state.busy && tab.content is FolderContent.Loaded
                        PasteRow(clipboard, canPaste, viewModel::paste, viewModel::clearClipboard)
                    }
                    OperationRow(operations, queue::stopCurrent)
                }
            }
        },
        floatingActionButton = {
            if (!selecting && tab.content is FolderContent.Loaded) CreateButton(viewModel::askNewName)
        },
        snackbarHost = { SnackbarHost(snackbar) },
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { padding ->
        when (val content = tab.content) {
            FolderContent.Loading -> Centered(padding) {
                val loading = stringResource(R.string.loading)
                CircularProgressIndicator(Modifier.semantics { contentDescription = loading })
            }
            is FolderContent.Failed -> Message(padding, content.error.message)
            is FolderContent.Loaded ->
                if (content.items.isEmpty()) {
                    Message(padding, R.string.empty_folder)
                } else {
                    key(tab.visit) {
                        FileList(
                            content.items,
                            tab.selection,
                            tab.visit.scroll,
                            padding,
                            onOpenFolder = viewModel::open,
                            onOpenFile = viewModel::openFile,
                            onToggle = viewModel::toggleSelection,
                        )
                    }
                }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BrowserTabs(state: BrowserState, onSelect: (Int) -> Unit) {
    PrimaryTabRow(state.activeTab) {
        state.tabs.forEachIndexed { index, tab ->
            Tab(
                selected = index == state.activeTab,
                onClick = { onSelect(index) },
                unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                text = {
                    Text(
                        breadcrumbs(tab.folder, state.volumes).last().name,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }
    }
}

@Composable
private fun Breadcrumbs(folder: Path, volumes: List<Volume>, onOpenFolder: (Path) -> Unit) {
    val crumbs = breadcrumbs(folder, volumes)
    val scroll = rememberScrollState()
    // O final do caminho fica sempre visível.
    LaunchedEffect(folder, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }

    Row(
        Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        VolumeCrumb(crumbs.first(), volumes, onOpenFolder)
        crumbs.drop(1).forEach { crumb ->
            Icon(
                painterResource(R.drawable.ic_chevron_right),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            CrumbButton(crumb.name) { onOpenFolder(crumb.folder) }
        }
    }
}

/** Com mais de um armazenamento, o primeiro trecho abre a escolha entre eles. */
@Composable
private fun VolumeCrumb(crumb: Crumb, volumes: List<Volume>, onOpenFolder: (Path) -> Unit) {
    if (volumes.size == 1) {
        CrumbButton(crumb.name) { onOpenFolder(crumb.folder) }
        return
    }
    var expanded by remember { mutableStateOf(false) }
    Box {
        CrumbButton(crumb.name, onClickLabel = stringResource(R.string.choose_storage), isMenu = true) {
            expanded = true
        }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            volumes.forEach { volume ->
                DropdownMenuItem(
                    text = { Text(volume.name) },
                    onClick = {
                        expanded = false
                        onOpenFolder(volume.root)
                    },
                )
            }
        }
    }
}

@Composable
private fun CrumbButton(
    name: String,
    onClickLabel: String? = null,
    isMenu: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .clickable(onClickLabel = onClickLabel, role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(name, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        if (isMenu) Icon(painterResource(R.drawable.ic_arrow_drop_down), contentDescription = null)
    }
}

private val FolderError.message: Int
    get() = when (this) {
        FolderError.ACCESS_DENIED -> R.string.error_access_denied
        FolderError.NOT_FOUND -> R.string.error_not_found
        FolderError.VOLUME_REMOVED -> R.string.error_volume_removed
        FolderError.OTHER -> R.string.error_other
    }

@Composable
private fun FileList(
    items: List<FileItem>,
    selection: Set<Path>,
    scroll: LazyListState,
    padding: PaddingValues,
    onOpenFolder: (Path) -> Unit,
    onOpenFile: (FileItem) -> Unit,
    onToggle: (Path) -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize(), state = scroll, contentPadding = padding) {
        items(items, key = { it.name }, contentType = { it.isDirectory }) { item ->
            FileRow(
                item,
                selected = item.path in selection,
                onClick = {
                    if (selection.isNotEmpty()) {
                        onToggle(item.path)
                    } else if (item.isDirectory) {
                        onOpenFolder(item.path)
                    } else {
                        onOpenFile(item)
                    }
                },
                onLongClick = { onToggle(item.path) },
            )
        }
        // Espaço para o último item não ficar atrás do botão de criar.
        item(contentType = "espaço") { Spacer(Modifier.height(88.dp)) }
    }
}

@Composable
private fun FileRow(item: FileItem, selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val context = LocalContext.current
    val date = formatDate(context, item.modifiedMillis)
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
                painterResource(
                    when {
                        selected -> R.drawable.ic_check
                        item.isDirectory -> R.drawable.ic_folder
                        else -> R.drawable.ic_file
                    },
                ),
                contentDescription = stringResource(if (item.isDirectory) R.string.folder else R.string.file),
                tint = if (selected || item.isDirectory) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        },
        colors = ListItemDefaults.colors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.surface
            },
        ),
        modifier = Modifier
            .semantics { this.selected = selected }
            .combinedClickable(
                onLongClickLabel = stringResource(R.string.select),
                onLongClick = onLongClick,
                onClick = onClick,
            ),
    )
}

@Composable
internal fun Message(padding: PaddingValues, text: Int) =
    Centered(padding) { Text(stringResource(text), Modifier.padding(24.dp)) }

@Composable
internal fun Centered(padding: PaddingValues, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { content() }
}

internal fun formatDate(context: Context, millis: Long): String = DateUtils.formatDateTime(
    context,
    millis,
    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or
        DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL,
)

@Composable
internal fun IconAction(icon: Int, label: Int, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick, enabled = enabled) {
        Icon(painterResource(icon), contentDescription = stringResource(label))
    }
}

@Composable
private fun SelectionBar(count: Int, enabled: Boolean, viewModel: BrowserViewModel) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconAction(R.drawable.ic_close, R.string.clear_selection, onClick = viewModel::clearSelection)
        Text(
            pluralStringResource(R.plurals.selected, count, count),
            Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium,
        )
        IconAction(R.drawable.ic_copy, R.string.copy, enabled) { viewModel.copySelection(move = false) }
        IconAction(R.drawable.ic_move, R.string.move, enabled) { viewModel.copySelection(move = true) }
        IconAction(R.drawable.ic_delete, R.string.move_to_trash, enabled, viewModel::trashSelection)
        MoreActions(count, enabled, viewModel)
    }
}

/** O que não cabe em telas estreitas. */
@Composable
private fun MoreActions(count: Int, enabled: Boolean, viewModel: BrowserViewModel) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconAction(R.drawable.ic_more, R.string.more_actions, enabled) { expanded = true }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            if (count == 1) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.rename)) },
                    onClick = {
                        expanded = false
                        viewModel.askRename()
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.compress)) },
                onClick = {
                    expanded = false
                    viewModel.askCompress()
                },
            )
        }
    }
}

@Composable
private fun CreateButton(onCreate: (isFolder: Boolean) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        FloatingActionButton(onClick = { expanded = true }) {
            Icon(painterResource(R.drawable.ic_add), contentDescription = stringResource(R.string.create))
        }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            for ((label, isFolder) in listOf(R.string.new_folder to true, R.string.new_file to false)) {
                DropdownMenuItem(
                    text = { Text(stringResource(label)) },
                    onClick = {
                        expanded = false
                        onCreate(isFolder)
                    },
                )
            }
        }
    }
}

/** Sucesso vira um aviso breve com "Desfazer"; falhas ficam na tela até serem lidas. */
@Composable
private fun ReportSnackbar(report: TrashReport?, snackbar: SnackbarHostState, viewModel: BrowserViewModel) {
    if (report == null) return
    val moved = pluralStringResource(R.plurals.moved_to_trash, report.trashed.size, report.trashed.size)
    val undo = stringResource(R.string.undo)
    if (report.failed.isEmpty()) {
        LaunchedEffect(report) {
            val result = snackbar.showSnackbar(moved, undo, duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) viewModel.undoTrash() else viewModel.dismissReport()
        }
    } else {
        FailureDialog(
            title = stringResource(R.string.not_completed),
            message = if (report.trashed.isEmpty()) null else moved,
            names = report.failed,
            onDismiss = viewModel::dismissReport,
            onUndo = if (report.trashed.isEmpty()) null else viewModel::undoTrash,
        )
    }
}

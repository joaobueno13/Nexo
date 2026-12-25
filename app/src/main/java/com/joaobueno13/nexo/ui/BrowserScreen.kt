package com.joaobueno13.nexo.ui

import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.joaobueno13.nexo.R
import com.joaobueno13.nexo.domain.Crumb
import com.joaobueno13.nexo.domain.FileItem
import com.joaobueno13.nexo.domain.Volume
import com.joaobueno13.nexo.domain.breadcrumbs
import java.nio.file.Path

@Composable
fun BrowserScreen(viewModel: BrowserViewModel) {
    val state by viewModel.state.collectAsState()
    val tab = state.active
    BackHandler(enabled = tab.history.isNotEmpty(), onBack = viewModel::goBack)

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
                    key(state.activeTab) { Breadcrumbs(tab.folder, state.volumes, viewModel::open) }
                }
            }
        },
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
                        FileList(content.items, tab.visit.scroll, padding, viewModel::open)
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
    scroll: LazyListState,
    padding: PaddingValues,
    onOpenFolder: (Path) -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize(), state = scroll, contentPadding = padding) {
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

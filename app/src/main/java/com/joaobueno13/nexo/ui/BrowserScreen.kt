package com.joaobueno13.nexo.ui

import android.content.Context
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.joaobueno13.nexo.R
import com.joaobueno13.nexo.domain.Crumb
import com.joaobueno13.nexo.domain.FileItem
import com.joaobueno13.nexo.domain.FileKind
import com.joaobueno13.nexo.domain.ListOptions
import com.joaobueno13.nexo.domain.SortKey
import com.joaobueno13.nexo.domain.Volume
import com.joaobueno13.nexo.domain.archiveFormat
import com.joaobueno13.nexo.domain.breadcrumbs
import com.joaobueno13.nexo.domain.isText
import com.joaobueno13.nexo.operations.OperationQueue
import java.nio.file.Path
import kotlinx.coroutines.launch

@Composable
fun BrowserScreen(
    viewModel: BrowserViewModel,
    queue: OperationQueue,
    onOpenTrash: () -> Unit,
    onOpenAppearance: () -> Unit,
    onEditText: (FileItem) -> Unit,
    openingText: Boolean,
) {
    val operations by queue.state.collectAsState()
    val state by viewModel.state.collectAsState()
    state.batch?.let {
        return BatchRenameScreen(it, viewModel::confirmBatchRename, viewModel::dismissBatchRename)
    }
    val tab = state.active
    val search = state.search
    val collection = state.collection
    val inFolder = search == null && collection == null
    val selecting = tab.selection.isNotEmpty()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    fun openFile(item: FileItem) {
        when {
            archiveFormat(item.name) != null -> viewModel.openArchive(item)
            isText(item.name) -> onEditText(item)
            else -> scope.launch { openInOtherApp(context, item) }
        }
    }
    val pager = rememberPagerState(state.activeTab) { state.tabs.size }
    // Só ao parar: ler a pasta durante o gesto seria desperdício se o usuário voltasse.
    LaunchedEffect(pager) { snapshotFlow { pager.settledPage }.collect(viewModel::selectTab) }
    val snackbar = remember { SnackbarHostState() }
    BackHandler(enabled = !inFolder || selecting || tab.history.isNotEmpty(), onBack = viewModel::goBack)
    ReportSnackbar(state.report, snackbar, viewModel)
    state.nameDialog?.let { NameDialog(it, state.busy, viewModel::confirmName, viewModel::dismissNameDialog) }

    state.properties?.let { PropertiesDialog(it, viewModel::dismissProperties) }

    state.extract?.let { ExtractDialog(it, state.busy, viewModel::confirmExtract, viewModel::dismissExtract) }

    state.conflict?.let { prompt ->
        key(prompt.current) { ConflictDialog(prompt, viewModel::resolveConflict, viewModel::cancelConflicts) }
    }

    // Fora do histórico de pastas: com o menu aberto, "voltar" só o fecha.
    val drawer = rememberDrawerState(DrawerValue.Closed)
    ModalNavigationDrawer(
        drawerContent = {
            PlacesMenu(
                state,
                drawer,
                onOpenFolder = { folder ->
                    scope.launch { drawer.close() }
                    viewModel.open(folder)
                },
                onOpenCollection = { kind ->
                    scope.launch { drawer.close() }
                    viewModel.openCollection(kind)
                },
                onOpenTrash = {
                    // Fecha antes: a lixeira troca a tela, e o menu voltaria aberto.
                    scope.launch {
                        drawer.snapTo(DrawerValue.Closed)
                        onOpenTrash()
                    }
                },
            )
        },
        drawerState = drawer,
        // Fechado, arrastar troca de aba.
        gesturesEnabled = drawer.isOpen,
    ) {
        Scaffold(
            topBar = {
                // Fundo opaco: a lista rola por trás da barra.
                Surface {
                    Column(
                        Modifier.windowInsetsPadding(
                            WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                        ),
                    ) {
                        if (search != null) {
                            SearchBar(
                                search,
                                breadcrumbs(search.folder, state.volumes).last().name,
                                viewModel::search,
                                viewModel::stopSearch,
                                viewModel::closeSearch,
                            )
                        } else if (selecting && collection == null) {
                            SelectionBar(tab.selection.size, viewModel::clearSelection, viewModel::selectAll)
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconAction(R.drawable.ic_menu, R.string.open_menu) {
                                    viewModel.loadSpaces()
                                    scope.launch { drawer.open() }
                                }
                                Text(
                                    if (collection != null) {
                                        stringResource(collection.kind.label)
                                    } else {
                                        breadcrumbs(tab.folder, state.volumes).last().name
                                    },
                                    Modifier.weight(1f).semantics { heading() },
                                    style = MaterialTheme.typography.titleLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                state.options?.takeIf { collection == null }?.let { options ->
                                    IconAction(R.drawable.ic_search, R.string.search, onClick = viewModel::openSearch)
                                    OptionsMenu(
                                        options,
                                        tab.filter,
                                        viewModel::changeOptions,
                                        viewModel::setFilter,
                                        onOpenAppearance,
                                    )
                                }
                            }
                        }
                        // Também durante a seleção, para a lista não pular.
                        if (inFolder) {
                            key(state.activeTab) { Breadcrumbs(tab.folder, state.volumes, viewModel::open) }
                            tab.filter?.let { kind -> FilterChip(kind) { viewModel.setFilter(null) } }
                        }
                        if (state.busy || openingText) LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
            },
            bottomBar = {
                val actions = selecting && inFolder
                // A seleção tem prioridade; o que foi copiado volta a aparecer quando ela termina.
                val clipboard = state.clipboard.takeIf { inFolder && !selecting }
                val hasPanel = actions || clipboard != null || operations.running != null
                if (hasPanel || inFolder) {
                    BottomPanel(with(MaterialTheme.colorScheme) { if (hasPanel) surfaceContainer else surface }) {
                        if (clipboard != null) {
                            val canPaste = !state.busy && tab.content is FolderContent.Loaded
                            PasteRow(clipboard, canPaste, viewModel::paste, viewModel::clearClipboard)
                        }
                        OperationRow(operations, queue::stopCurrent)
                        if (actions) SelectionActions(viewModel.selectedItems(), enabled = !state.busy, viewModel)
                        if (inFolder) {
                            TabDots(state, pager.currentPage) { scope.launch { pager.animateScrollToPage(it) } }
                        }
                    }
                }
            },
            floatingActionButton = {
                if (!selecting && inFolder && tab.content is FolderContent.Loaded) CreateButton(viewModel::askNewName)
            },
            snackbarHost = { SnackbarHost(snackbar) },
            contentWindowInsets = WindowInsets.safeDrawing,
        ) { padding ->
            if (search != null) {
                SearchResults(
                    search,
                    padding,
                    onOpen = { item ->
                        if (item.isDirectory) {
                            viewModel.closeSearch()
                            viewModel.open(item.path)
                        } else {
                            openFile(item)
                        }
                    },
                    onShowInFolder = viewModel::showInFolder,
                )
                return@Scaffold
            }
            if (collection != null) {
                CollectionContent(collection, padding, ::openFile, viewModel::showInFolder)
                return@Scaffold
            }
            HorizontalPager(pager, key = { it }) { page ->
                // Um toque com a página ainda em movimento agiria na outra aba.
                fun ifActive(action: () -> Unit) {
                    if (page == state.activeTab) action()
                }
                TabContent(
                    state.tabs[page],
                    state.options?.grid == true,
                    padding,
                    onOpenFolder = { ifActive { viewModel.open(it) } },
                    onOpenFile = { ifActive { openFile(it) } },
                    onToggle = { ifActive { viewModel.toggleSelection(it) } },
                )
            }
        }
    }
}

@Composable
private fun TabContent(
    tab: TabState,
    grid: Boolean,
    padding: PaddingValues,
    onOpenFolder: (Path) -> Unit,
    onOpenFile: (FileItem) -> Unit,
    onToggle: (Path) -> Unit,
) {
    when (val content = tab.content) {
        FolderContent.Loading -> LoadingIndicator(padding)
        is FolderContent.Failed -> Message(padding, content.error.message)
        is FolderContent.Loaded ->
            if (content.items.isEmpty()) {
                Message(padding, if (content.all.isEmpty()) R.string.empty_folder else R.string.nothing_of_kind)
            } else {
                key(tab.visit) {
                    FileList(
                        content.items,
                        tab.selection,
                        tab.visit.scroll,
                        grid,
                        padding,
                        onOpenFolder = onOpenFolder,
                        onOpenFile = onOpenFile,
                        onToggle = onToggle,
                    )
                }
            }
    }
}

/** Um ponto por aba; tocar também troca, para quem não consegue arrastar. */
@Composable
private fun TabDots(state: BrowserState, current: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.Center) {
        state.tabs.forEachIndexed { index, tab ->
            val folder = breadcrumbs(tab.folder, state.volumes).last().name
            val description = stringResource(R.string.tab_description, index + 1, folder)
            val selected = index == current
            Box(
                Modifier
                    .size(width = 48.dp, height = 24.dp)
                    .selectable(selected, role = Role.Tab) { onSelect(index) }
                    .semantics { contentDescription = description },
                contentAlignment = Alignment.Center,
            ) {
                val color = with(MaterialTheme.colorScheme) { if (selected) primary else outline }
                Box(Modifier.size(width = if (selected) 24.dp else 8.dp, height = 8.dp).background(color, CircleShape))
            }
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
        Modifier
            .padding(horizontal = 12.dp)
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape)
            .clip(CircleShape)
            .horizontalScroll(scroll)
            .padding(horizontal = 8.dp),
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

internal val FolderError.message: Int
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
    scroll: LazyGridState,
    grid: Boolean,
    padding: PaddingValues,
    onOpenFolder: (Path) -> Unit,
    onOpenFile: (FileItem) -> Unit,
    onToggle: (Path) -> Unit,
) {
    // A lista é uma grade de uma coluna: assim a rolagem se mantém ao trocar a visualização.
    val columns = if (grid) GridCells.Adaptive(GRID_CELL_MIN) else GridCells.Fixed(1)
    LazyVerticalGrid(columns, Modifier.fillMaxSize(), state = scroll, contentPadding = padding) {
        items(items, key = { it.name }, contentType = { it.isDirectory }) { item ->
            val selected = item.path in selection
            val onClick = {
                if (selection.isNotEmpty()) {
                    onToggle(item.path)
                } else if (item.isDirectory) {
                    onOpenFolder(item.path)
                } else {
                    onOpenFile(item)
                }
            }
            val onLongClick = { onToggle(item.path) }
            if (grid) FileCell(item, selected, onClick, onLongClick) else FileRow(item, onClick, selected, onLongClick)
        }
        // Espaço para o último item não ficar atrás do botão de criar.
        item(span = { GridItemSpan(maxLineSpan) }, contentType = "espaço") { Spacer(Modifier.height(88.dp)) }
    }
}

@Composable
internal fun FileCell(
    item: FileItem,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onLongClickLabel: String = stringResource(R.string.select),
) {
    Column(
        Modifier
            .padding(4.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .semantics { this.selected = selected }
            .combinedClickable(
                onLongClickLabel = onLongClickLabel,
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        FileIcon(item, selected, Modifier.fillMaxWidth().aspectRatio(1f), GRID_CELL_MIN, iconSize = 56.dp)
        Text(
            item.name,
            Modifier.padding(top = 4.dp),
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
            // Sempre duas linhas, para as células da mesma fila ficarem alinhadas.
            minLines = 2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun FileRow(
    item: FileItem,
    onClick: () -> Unit,
    selected: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    location: String? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val context = LocalContext.current
    val date = formatDate(context, item.modifiedMillis)
    ListItem(
        headlineContent = { Text(item.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Column {
                if (location != null) Text(location, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
            }
        },
        leadingContent = { FileIcon(item, selected, Modifier.size(THUMBNAIL_SIZE), THUMBNAIL_SIZE, iconSize = 24.dp) },
        trailingContent = trailing,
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
private fun FileIcon(item: FileItem, selected: Boolean, modifier: Modifier, thumbnailSize: Dp, iconSize: Dp) {
    val description = stringResource(if (item.isDirectory) R.string.folder else R.string.file)
    Box(modifier, contentAlignment = Alignment.Center) {
        val image = if (!selected && remember(item) { hasThumbnail(item) }) {
            thumbnail(item, with(LocalDensity.current) { thumbnailSize.roundToPx() })
        } else {
            null
        }
        if (image != null) {
            Image(
                image,
                description,
                Modifier.fillMaxSize().clip(MaterialTheme.shapes.small),
                contentScale = ContentScale.Crop,
            )
        } else {
            Icon(
                painterResource(
                    when {
                        selected -> R.drawable.ic_check
                        item.isDirectory -> R.drawable.ic_folder
                        else -> R.drawable.ic_file
                    },
                ),
                description,
                Modifier.size(iconSize),
                tint = if (selected || item.isDirectory) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}

private val THUMBNAIL_SIZE = 40.dp

/** Três colunas nos celulares comuns. */
internal val GRID_CELL_MIN = 112.dp

@Composable
internal fun LoadingIndicator(padding: PaddingValues) = Centered(padding) {
    val loading = stringResource(R.string.loading)
    CircularProgressIndicator(Modifier.semantics { contentDescription = loading })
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
private fun SelectionBar(count: Int, onClear: () -> Unit, onSelectAll: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconAction(R.drawable.ic_close, R.string.clear_selection, onClick = onClear)
        Text(
            pluralStringResource(R.plurals.selected, count, count),
            Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium,
        )
        IconAction(R.drawable.ic_select_all, R.string.select_all, onClick = onSelectAll)
    }
}

/** Os botões ficam sempre no mesmo lugar; o que não se aplica à seleção aparece desativado. */
@Composable
private fun SelectionActions(items: List<FileItem>, enabled: Boolean, viewModel: BrowserViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Pastas não podem ser enviadas a outros apps.
    val onlyFiles = items.isNotEmpty() && items.none { it.isDirectory }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        IconAction(R.drawable.ic_copy, R.string.copy, enabled) { viewModel.copySelection(move = false) }
        IconAction(R.drawable.ic_move, R.string.move, enabled) { viewModel.copySelection(move = true) }
        IconAction(R.drawable.ic_delete, R.string.move_to_trash, enabled, viewModel::trashSelection)
        IconAction(R.drawable.ic_share, R.string.share, enabled && onlyFiles) {
            scope.launch { share(context, items) }
        }
        IconAction(R.drawable.ic_rename, R.string.rename, enabled, viewModel::askRename)
        MoreActions(items.singleOrNull()?.takeIf { onlyFiles }, enabled, viewModel)
    }
}

/** Lembra que parte da pasta está escondida e desfaz com um toque. */
@Composable
private fun FilterChip(kind: FileKind, onRemove: () -> Unit) {
    InputChip(
        selected = true,
        onClick = onRemove,
        label = { Text(stringResource(kind.label)) },
        modifier = Modifier.padding(horizontal = 16.dp),
        trailingIcon = {
            Icon(painterResource(R.drawable.ic_close), stringResource(R.string.remove_filter), Modifier.size(18.dp))
        },
    )
}

internal val FileKind.label: Int
    get() = when (this) {
        FileKind.IMAGE -> R.string.kind_image
        FileKind.VIDEO -> R.string.kind_video
        FileKind.AUDIO -> R.string.kind_audio
        FileKind.DOCUMENT -> R.string.kind_document
        FileKind.ARCHIVE -> R.string.kind_archive
        FileKind.APP -> R.string.kind_app
    }

private val SortKey.label: Int
    get() = when (this) {
        SortKey.NAME -> R.string.sort_name
        SortKey.DATE -> R.string.sort_date
        SortKey.SIZE -> R.string.sort_size
        SortKey.TYPE -> R.string.sort_type
    }

private enum class MenuPage { MAIN, FILTER, SORT }

@Composable
private fun OptionsMenu(
    options: ListOptions,
    filter: FileKind?,
    onChange: (ListOptions) -> Unit,
    onFilter: (FileKind?) -> Unit,
    onOpenAppearance: () -> Unit,
) {
    var page by remember { mutableStateOf<MenuPage?>(null) }
    @Composable
    fun Option(label: Int, checked: Boolean, role: Role, onPick: () -> Unit) {
        DropdownMenuItem(
            text = { Text(stringResource(label)) },
            onClick = {
                page = null
                onPick()
            },
            modifier = Modifier.semantics {
                this.role = role
                if (role == Role.Checkbox) toggleableState = ToggleableState(checked) else selected = checked
            },
            trailingIcon = {
                if (checked) Icon(painterResource(R.drawable.ic_check), contentDescription = null)
            },
        )
    }
    @Composable
    fun Submenu(label: Int, value: Int, target: MenuPage) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.menu_value, stringResource(label), stringResource(value))) },
            onClick = { page = target },
            trailingIcon = { Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null) },
        )
    }
    Box {
        IconAction(R.drawable.ic_more, R.string.more_options) { page = MenuPage.MAIN }
        // Um menu por página: cada um abre do topo e com a largura do próprio conteúdo.
        DropdownMenu(page == MenuPage.MAIN, onDismissRequest = { page = null }) {
            Option(R.string.grid_view, options.grid, Role.Checkbox) { onChange(options.copy(grid = !options.grid)) }
            Submenu(R.string.filter, filter?.label ?: R.string.filter_all, MenuPage.FILTER)
            Submenu(R.string.sort, options.sortKey.label, MenuPage.SORT)
            Option(R.string.show_hidden, options.showHidden, Role.Checkbox) {
                onChange(options.copy(showHidden = !options.showHidden))
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text(stringResource(R.string.appearance)) },
                onClick = {
                    page = null
                    onOpenAppearance()
                },
            )
        }
        DropdownMenu(page == MenuPage.FILTER, onDismissRequest = { page = null }) {
            for (kind in listOf(null) + FileKind.entries) {
                Option(kind?.label ?: R.string.filter_all, kind == filter, Role.RadioButton) {
                    if (kind != filter) onFilter(kind)
                }
            }
        }
        DropdownMenu(page == MenuPage.SORT, onDismissRequest = { page = null }) {
            for (key in SortKey.entries) {
                Option(key.label, key == options.sortKey, Role.RadioButton) {
                    if (key != options.sortKey) onChange(options.copy(sortKey = key))
                }
            }
            HorizontalDivider()
            Option(R.string.descending, options.descending, Role.Checkbox) {
                onChange(options.copy(descending = !options.descending))
            }
        }
    }
}

/** O que não cabe em telas estreitas. */
@Composable
private fun MoreActions(singleFile: FileItem?, enabled: Boolean, viewModel: BrowserViewModel) {
    var expanded by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    @Composable
    fun Action(label: Int, onClick: () -> Unit) {
        DropdownMenuItem(
            text = { Text(stringResource(label)) },
            onClick = {
                expanded = false
                onClick()
            },
        )
    }
    Box {
        IconAction(R.drawable.ic_more, R.string.more_actions, enabled) { expanded = true }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            if (singleFile != null) {
                Action(R.string.open_with) {
                    scope.launch { openInOtherApp(context, singleFile, choose = true) }
                }
            }
            Action(R.string.compress, viewModel::askCompress)
            Action(R.string.properties, viewModel::showProperties)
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

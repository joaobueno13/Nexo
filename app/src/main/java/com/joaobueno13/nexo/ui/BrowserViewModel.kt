package com.joaobueno13.nexo.ui

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.joaobueno13.nexo.data.ArchiveRepository
import com.joaobueno13.nexo.data.FileRepository
import com.joaobueno13.nexo.data.MediaRepository
import com.joaobueno13.nexo.data.OptionsRepository
import com.joaobueno13.nexo.data.TransferRepository
import com.joaobueno13.nexo.data.TrashRepository
import com.joaobueno13.nexo.data.reasonOf
import com.joaobueno13.nexo.domain.ArchiveInfo
import com.joaobueno13.nexo.domain.Conflict
import com.joaobueno13.nexo.domain.ConflictChoice
import com.joaobueno13.nexo.domain.FailureReason
import com.joaobueno13.nexo.domain.FileItem
import com.joaobueno13.nexo.domain.FileKind
import com.joaobueno13.nexo.domain.ListOptions
import com.joaobueno13.nexo.domain.Operation
import com.joaobueno13.nexo.domain.Rename
import com.joaobueno13.nexo.domain.Space
import com.joaobueno13.nexo.domain.Totals
import com.joaobueno13.nexo.domain.TrashItem
import com.joaobueno13.nexo.domain.Volume
import com.joaobueno13.nexo.domain.containing
import com.joaobueno13.nexo.domain.isSystemFolder
import com.joaobueno13.nexo.domain.isValidName
import com.joaobueno13.nexo.domain.ofKind
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface FolderContent {
    data object Loading : FolderContent

    /** [items] é o que aparece; [all] inclui o que o filtro escondeu. */
    data class Loaded(val items: List<FileItem>, val all: List<FileItem> = items) : FolderContent

    data class Failed(val error: FolderError) : FolderContent
}

enum class FolderError { ACCESS_DENIED, NOT_FOUND, VOLUME_REMOVED, OTHER }

/** Uma passagem por uma pasta; guarda a rolagem para quando o usuário voltar a ela. */
class Visit(val folder: Path) {
    val scroll = LazyGridState()

    /** Item a deixar visível na primeira leitura. */
    var reveal: Path? = null
}

data class TabState(
    val visit: Visit,
    val history: List<Visit> = emptyList(),
    val content: FolderContent = FolderContent.Loading,
    val selection: Set<Path> = emptySet(),
    /** Continua ao mudar de pasta; não é salvo, para arquivos não parecerem perdidos ao reabrir o app. */
    val filter: FileKind? = null,
) {
    val folder: Path get() = visit.folder
}

sealed interface NameRequest {
    data class Create(val parent: Path, val isFolder: Boolean) : NameRequest
    data class Rename(val item: FileItem) : NameRequest

    /** Os itens estão todos em [parent]; [suggestion] vem sem a extensão. */
    data class Compress(val parent: Path, val sources: List<Path>, val suggestion: String) : NameRequest
}

enum class NameError { INVALID, EXISTS, FAILED }

data class NameDialog(val request: NameRequest, val error: NameError? = null)

/** Resultado de excluir ou desfazer, para informar o que foi e o que não foi concluído. */
data class TrashReport(val trashed: List<TrashItem>, val failed: List<String>)

/** Itens à espera de um destino. */
data class Clipboard(val paths: List<Path>, val move: Boolean)

/** Conflitos ainda sem decisão; a operação só começa quando não houver mais nenhum. */
data class ConflictPrompt(val operation: Operation.Transfer, val conflicts: List<Conflict>) {
    val current get() = conflicts.first()
    val remaining get() = conflicts.size
}

/** Um arquivo compactado tocado pelo usuário. Sem [info], [error] diz por que não foi possível ler. */
data class ExtractPrompt(val archive: FileItem, val info: ArchiveInfo?, val error: FailureReason? = null)

enum class SearchStatus { NOT_STARTED, RUNNING, STOPPED, FINISHED }

data class Search(
    val folder: Path,
    val text: String = "",
    val items: List<FileItem> = emptyList(),
    val status: SearchStatus = SearchStatus.NOT_STARTED,
    val error: FolderError? = null,
)

/** Todos os arquivos de um tipo, de qualquer pasta. */
data class MediaCollection(val kind: FileKind, val content: FolderContent = FolderContent.Loading)

/** [totals] é parcial enquanto [counting]. */
data class Properties(val items: List<FileItem>, val totals: Totals = Totals(), val counting: Boolean = true)

/** [existing] são os nomes já ocupados na pasta dos [items]. */
data class BatchRename(val items: List<FileItem>, val existing: List<String>)

data class BrowserState(
    val tabs: List<TabState>,
    val activeTab: Int,
    val volumes: List<Volume>,
    /** Pela raiz de cada volume; lido só ao abrir o menu. */
    val spaces: Map<Path, Space> = emptyMap(),
    val nameDialog: NameDialog? = null,
    val report: TrashReport? = null,
    val busy: Boolean = false,
    val clipboard: Clipboard? = null,
    val conflict: ConflictPrompt? = null,
    val extract: ExtractPrompt? = null,
    val search: Search? = null,
    val collection: MediaCollection? = null,
    val properties: Properties? = null,
    val batch: BatchRename? = null,
    /** Null até a primeira leitura do que ficou salvo. */
    val options: ListOptions? = null,
) {
    val active: TabState get() = tabs[activeTab]
}

class BrowserViewModel(
    private val repository: FileRepository,
    private val trash: TrashRepository,
    private val transfers: TransferRepository,
    private val archives: ArchiveRepository,
    private val savedOptions: OptionsRepository,
    private val media: MediaRepository,
    private val enqueue: (Operation) -> Unit,
    private val internalStorage: Volume,
    private val removableVolumes: suspend () -> List<Volume>,
) : ViewModel() {
    private val _state = MutableStateFlow(
        BrowserState(
            tabs = List(TAB_COUNT) { TabState(Visit(internalStorage.root)) },
            activeTab = 0,
            volumes = listOf(internalStorage),
        ),
    )
    val state: StateFlow<BrowserState> = _state.asStateFlow()

    private var loadJob: Job? = null
    private var searchJob: Job? = null
    private var collectionJob: Job? = null
    private var countJob: Job? = null

    fun open(folder: Path) {
        closeCollection()
        val tab = _state.value.active
        if (folder == tab.folder) return
        updateActiveTab { TabState(Visit(folder), it.history + it.visit, filter = it.filter) }
        refresh()
    }

    /** Fecha a busca ou desmarca a seleção, se houver; senão volta no histórico. */
    fun goBack() {
        if (_state.value.search != null) return closeSearch()
        if (_state.value.collection != null) return closeCollection()
        if (_state.value.active.selection.isNotEmpty()) return clearSelection()
        val previous = _state.value.active.history.lastOrNull() ?: return
        updateActiveTab { TabState(previous, it.history.dropLast(1), filter = it.filter) }
        refresh()
    }

    fun selectTab(index: Int) {
        if (index == _state.value.activeTab) return
        _state.update { it.copy(activeTab = index) }
        refresh()
    }

    /** Relê a pasta da aba visível mantendo a lista atual até o resultado chegar. */
    fun refresh() {
        _state.value.collection?.let { loadCollection(it.kind) }
        // Trocar de aba ou de pasta passa por aqui, então o resultado sempre é da aba ativa.
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val volumes = listOf(internalStorage) + removableVolumes()
            _state.update { it.copy(volumes = volumes) }
            val options = _state.value.options ?: savedOptions.load()
            _state.update { it.copy(options = options) }
            val (visit, filter) = _state.value.active.let { it.visit to it.filter }
            val content = load(visit.folder, volumes, options, filter)
            val present = (content as? FolderContent.Loaded)?.items?.mapTo(HashSet()) { it.path }.orEmpty()
            if (content is FolderContent.Loaded && visit.reveal != null) {
                val index = content.items.indexOfFirst { it.path == visit.reveal }
                if (index >= 0) visit.scroll.requestScrollToItem(index)
                visit.reveal = null
            }
            updateActiveTab { it.copy(content = content, selection = it.selection intersect present) }
        }
    }

    /** Vale para as duas abas. Mudar a ordem ou os ocultos volta ao topo da lista. */
    fun changeOptions(options: ListOptions) {
        viewModelScope.launch { savedOptions.save(options) }
        if (options == _state.value.options?.copy(grid = options.grid)) {
            return _state.update { it.copy(options = options) }
        }
        val sameItems = options.showHidden == _state.value.options?.showHidden
        val loaded = (_state.value.active.content as? FolderContent.Loaded).takeIf { sameItems }
        _state.update { state ->
            state.copy(
                options = options,
                tabs = state.tabs.map { it.copy(visit = Visit(it.folder), content = FolderContent.Loading) },
            )
        }
        rearrange(loaded, options)
    }

    /** Vale para a aba visível, que volta ao topo da lista. */
    fun setFilter(filter: FileKind?) {
        val options = _state.value.options ?: return
        val loaded = _state.value.active.content as? FolderContent.Loaded
        updateActiveTab {
            it.copy(
                visit = Visit(it.folder),
                content = FolderContent.Loading,
                selection = emptySet(),
                filter = filter,
            )
        }
        rearrange(loaded, options)
    }

    /** Mudar só a ordem ou o filtro dispensa reler a pasta, o que é lento quando ela é grande. */
    private fun rearrange(loaded: FolderContent.Loaded?, options: ListOptions) {
        // Com uma leitura em andamento, o que está na tela pode estar desatualizado.
        if (loaded == null || loadJob?.isActive == true) return refresh()
        val filter = _state.value.active.filter
        loadJob = viewModelScope.launch {
            val content = withContext(Dispatchers.Default) {
                val all = loaded.all.sortedWith(options.comparator())
                FolderContent.Loaded(all.ofKind(filter), all)
            }
            updateActiveTab { it.copy(content = content) }
        }
    }

    /** Relê também quais são os armazenamentos: o cartão pode ter sido trocado com o app na tela. */
    fun loadSpaces() {
        viewModelScope.launch {
            val volumes = listOf(internalStorage) + removableVolumes()
            _state.update { it.copy(volumes = volumes) }
            for (volume in volumes) {
                val space = repository.space(volume.root)
                _state.update {
                    it.copy(spaces = if (space == null) it.spaces - volume.root else it.spaces + (volume.root to space))
                }
            }
        }
    }

    fun openCollection(kind: FileKind) {
        _state.update { it.copy(collection = MediaCollection(kind)) }
        loadCollection(kind)
    }

    private fun closeCollection() {
        collectionJob?.cancel()
        _state.update { it.copy(collection = null) }
    }

    /** Mantém a lista atual até o resultado chegar. */
    private fun loadCollection(kind: FileKind) {
        collectionJob?.cancel()
        collectionJob = viewModelScope.launch {
            val content = try {
                FolderContent.Loaded(media.list(kind))
            } catch (e: IOException) {
                FolderContent.Failed(folderError(e))
            }
            _state.update { it.copy(collection = MediaCollection(kind, content)) }
        }
    }

    fun openSearch() = _state.update { it.copy(search = Search(it.active.folder)) }

    fun closeSearch() {
        searchJob?.cancel()
        _state.update { it.copy(search = null) }
    }

    fun stopSearch() {
        searchJob?.cancel()
        updateSearch { it.copy(status = SearchStatus.STOPPED) }
    }

    fun search(typed: String) {
        val folder = _state.value.search?.folder ?: return
        val options = _state.value.options ?: return
        val text = typed.trim()
        if (text.isEmpty()) return
        searchJob?.cancel()
        updateSearch { Search(folder, text, status = SearchStatus.RUNNING) }
        searchJob = viewModelScope.launch {
            val found = ArrayList<FileItem>()
            var shownAt = 0L
            val error = try {
                repository.search(folder, text, options).collect { items ->
                    found.addAll(items)
                    val now = System.nanoTime()
                    if (found.size > _state.value.search?.items.orEmpty().size && now - shownAt > SEARCH_UPDATE_NANOS) {
                        shownAt = now
                        updateSearch { it.copy(items = found.toList()) }
                    }
                }
                null
            } catch (e: IOException) {
                folderError(e)
            }
            updateSearch { it.copy(items = found, status = SearchStatus.FINISHED, error = error) }
        }
    }

    /** Fecha a busca ou a coleção e mostra o item selecionado na pasta dele. */
    fun showInFolder(item: FileItem) {
        closeSearch()
        closeCollection()
        updateActiveTab {
            val visit = Visit(item.path.parent).apply { reveal = item.path }
            val history = if (visit.folder == it.folder) it.history else it.history + it.visit
            TabState(visit, history, selection = setOf(item.path))
        }
        refresh()
    }

    private fun updateSearch(change: (Search) -> Search) =
        _state.update { it.copy(search = it.search?.let(change)) }

    // plusElement/minusElement: Path é iterável, e "+" somaria os segmentos do caminho.
    fun toggleSelection(path: Path) = updateActiveTab {
        val selection = it.selection
        it.copy(selection = if (path in selection) selection.minusElement(path) else selection.plusElement(path))
    }

    fun clearSelection() = updateActiveTab { it.copy(selection = emptySet()) }

    fun selectAll() = updateActiveTab { tab ->
        val items = (tab.content as? FolderContent.Loaded)?.items.orEmpty()
        tab.copy(selection = items.mapTo(LinkedHashSet()) { it.path })
    }

    fun showProperties() {
        val items = selectedItems()
        if (items.isEmpty()) return
        _state.update { it.copy(properties = Properties(items)) }
        countJob = viewModelScope.launch {
            repository.measure(items).collect { totals -> updateProperties { it.copy(totals = totals) } }
            updateProperties { it.copy(counting = false) }
        }
    }

    fun dismissProperties() {
        countJob?.cancel()
        _state.update { it.copy(properties = null) }
    }

    private fun updateProperties(change: (Properties) -> Properties) =
        _state.update { it.copy(properties = it.properties?.let(change)) }

    fun askNewName(isFolder: Boolean) =
        showNameDialog(NameRequest.Create(_state.value.active.folder, isFolder))

    fun selectedItems(): List<FileItem> {
        val tab = _state.value.active
        return (tab.content as? FolderContent.Loaded)?.items.orEmpty().filter { it.path in tab.selection }
    }

    fun askRename() {
        val items = selectedItems()
        val protected = items.filter { item -> _state.value.volumes.any { isSystemFolder(item.path, it.root) } }
        when {
            items.isEmpty() -> return
            protected.isNotEmpty() -> showReport(emptyList(), protected.map { it.name })
            items.size == 1 -> showNameDialog(NameRequest.Rename(items.single()))
            else -> askBatchRename(items)
        }
    }

    private fun askBatchRename(items: List<FileItem>) = runOperation {
        try {
            val existing = repository.list(items.first().path.parent, ListOptions(showHidden = true)).map { it.name }
            _state.update { it.copy(batch = BatchRename(items, existing)) }
        } catch (_: IOException) {
            // A pasta sumiu ou ficou ilegível: a releitura ao final mostra o motivo.
        }
    }

    fun dismissBatchRename() = _state.update { it.copy(batch = null) }

    fun confirmBatchRename(renames: List<Rename>) {
        dismissBatchRename()
        clearSelection()
        enqueue(Operation.RenameAll(renames))
    }

    fun askCompress() {
        val items = selectedItems()
        val folder = _state.value.active.folder
        val only = items.singleOrNull()
        val suggestion = when {
            items.isEmpty() -> return
            only == null -> folder.fileName.toString()
            only.isDirectory -> only.name
            else -> only.name.substringBeforeLast('.')
        }
        showNameDialog(NameRequest.Compress(folder, items.map { it.path }, suggestion))
    }

    fun dismissNameDialog() = _state.update { it.copy(nameDialog = null) }

    /** [archiveExtension] só importa ao compactar, e o nome digitado pode vir sem ela. */
    fun confirmName(text: String, password: String = "", archiveExtension: String = ".zip") {
        val request = _state.value.nameDialog?.request ?: return
        val typed = text.trim()
        val name = if (request is NameRequest.Compress && typed.isNotEmpty()) typed + archiveExtension else typed
        if (!isValidName(name)) return showNameDialog(request, NameError.INVALID)
        runOperation {
            try {
                when (request) {
                    is NameRequest.Create ->
                        if (request.isFolder) {
                            repository.createFolder(request.parent, name)
                        } else {
                            repository.createFile(request.parent, name)
                        }
                    is NameRequest.Rename -> repository.rename(request.item.path, name)
                    is NameRequest.Compress -> {
                        // O armazenamento não diferencia maiúsculas.
                        val existing = repository.list(request.parent, ListOptions(showHidden = true))
                        if (existing.any { it.name.equals(name, ignoreCase = true) }) {
                            throw FileAlreadyExistsException(name)
                        }
                        val target = request.parent.resolve(name)
                        enqueue(Operation.Compress(request.sources, target, password.ifEmpty { null }))
                        clearSelection()
                    }
                }
                dismissNameDialog()
            } catch (_: FileAlreadyExistsException) {
                showNameDialog(request, NameError.EXISTS)
            } catch (_: IOException) {
                showNameDialog(request, NameError.FAILED)
            }
        }
    }

    fun trashSelection() {
        val paths = _state.value.active.selection.toList()
        val volume = _state.value.volumes.containing(_state.value.active.folder) ?: return
        if (paths.isEmpty()) return
        runOperation {
            val result = trash.trash(paths, volume.root)
            showReport(result.moved, result.failed.map { it.fileName.toString() })
        }
    }

    fun copySelection(move: Boolean) {
        val paths = _state.value.active.selection.toList()
        if (paths.isEmpty()) return
        _state.update { it.copy(clipboard = Clipboard(paths, move)) }
        clearSelection()
    }

    fun clearClipboard() = _state.update { it.copy(clipboard = null) }

    fun paste() {
        val state = _state.value
        val clipboard = state.clipboard ?: return
        val operation = Operation.Transfer(
            sources = clipboard.paths,
            targetFolder = state.active.folder,
            move = clipboard.move,
            volumeRoots = state.volumes.map { it.root },
        )
        runOperation {
            startOrAsk(ConflictPrompt(operation, transfers.findConflicts(clipboard.paths, operation.targetFolder)))
        }
    }

    fun resolveConflict(choice: ConflictChoice, toAll: Boolean) {
        val prompt = _state.value.conflict ?: return
        val decided = if (toAll) prompt.conflicts else prompt.conflicts.take(1)
        val choices = prompt.operation.choices + decided.associate { it.source.path to choice }
        startOrAsk(ConflictPrompt(prompt.operation.copy(choices = choices), prompt.conflicts.drop(decided.size)))
    }

    /** Desiste de colar aqui; os itens continuam à espera de um destino. */
    fun cancelConflicts() = _state.update { it.copy(conflict = null) }

    private fun startOrAsk(prompt: ConflictPrompt) {
        if (prompt.conflicts.isNotEmpty()) return _state.update { it.copy(conflict = prompt) }
        _state.update { it.copy(conflict = null, clipboard = null) }
        enqueue(prompt.operation)
    }

    fun openArchive(item: FileItem) {
        runOperation {
            val prompt = try {
                ExtractPrompt(item, archives.inspect(item.path))
            } catch (e: IOException) {
                ExtractPrompt(item, null, reasonOf(e))
            }
            _state.update { it.copy(extract = prompt) }
        }
    }

    fun confirmExtract(password: String) {
        val prompt = _state.value.extract ?: return
        val encrypted = prompt.info?.encrypted ?: return
        val path = prompt.archive.path
        runOperation {
            if (encrypted && !archives.acceptsPassword(path, password)) {
                // Se o usuário fechou a janela durante a conferência, ela não volta.
                _state.update { it.copy(extract = it.extract?.copy(error = FailureReason.WRONG_PASSWORD)) }
            } else if (_state.value.extract != null) {
                dismissExtract()
                enqueue(Operation.Extract(path, password.takeIf { encrypted }))
            }
        }
    }

    fun dismissExtract() = _state.update { it.copy(extract = null) }

    fun undoTrash() {
        val items = _state.value.report?.trashed ?: return
        dismissReport()
        runOperation {
            val failed = items.filter { item ->
                try {
                    trash.restore(item)
                    false
                } catch (_: IOException) {
                    true
                }
            }
            if (failed.isNotEmpty()) showReport(emptyList(), failed.map { it.name })
        }
    }

    fun dismissReport() = _state.update { it.copy(report = null) }

    private fun showNameDialog(request: NameRequest, error: NameError? = null) =
        _state.update { it.copy(nameDialog = NameDialog(request, error)) }

    private fun showReport(trashed: List<TrashItem>, failed: List<String>) =
        _state.update { it.copy(report = TrashReport(trashed, failed)) }

    /** Uma alteração por vez; ao final, relê a pasta visível. */
    private fun runOperation(block: suspend () -> Unit) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            block()
            _state.update { it.copy(busy = false) }
            refresh()
        }
    }

    private suspend fun load(folder: Path, volumes: List<Volume>, options: ListOptions, filter: FileKind?): FolderContent {
        if (volumes.containing(folder) == null) return FolderContent.Failed(FolderError.VOLUME_REMOVED)
        return try {
            val all = repository.list(folder, options)
            val shown = if (filter == null) all else withContext(Dispatchers.Default) { all.ofKind(filter) }
            FolderContent.Loaded(shown, all)
        } catch (e: IOException) {
            FolderContent.Failed(folderError(e))
        }
    }

    private fun folderError(e: IOException) = when (e) {
        is AccessDeniedException -> FolderError.ACCESS_DENIED
        is NoSuchFileException -> FolderError.NOT_FOUND
        else -> FolderError.OTHER
    }

    private fun updateActiveTab(change: (TabState) -> TabState) = _state.update { state ->
        state.copy(
            tabs = state.tabs.mapIndexed { index, tab -> if (index == state.activeTab) change(tab) else tab },
        )
    }

    private companion object {
        const val TAB_COUNT = 2
        const val SEARCH_UPDATE_NANOS = 500_000_000L
    }
}

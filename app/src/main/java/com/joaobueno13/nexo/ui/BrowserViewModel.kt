package com.joaobueno13.nexo.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.joaobueno13.nexo.data.ArchiveRepository
import com.joaobueno13.nexo.data.FileRepository
import com.joaobueno13.nexo.data.TransferRepository
import com.joaobueno13.nexo.data.TrashRepository
import com.joaobueno13.nexo.data.reasonOf
import com.joaobueno13.nexo.domain.ArchiveInfo
import com.joaobueno13.nexo.domain.Conflict
import com.joaobueno13.nexo.domain.ConflictChoice
import com.joaobueno13.nexo.domain.FailureReason
import com.joaobueno13.nexo.domain.FileItem
import com.joaobueno13.nexo.domain.Operation
import com.joaobueno13.nexo.domain.TrashItem
import com.joaobueno13.nexo.domain.Volume
import com.joaobueno13.nexo.domain.archiveFormat
import com.joaobueno13.nexo.domain.containing
import com.joaobueno13.nexo.domain.isSystemFolder
import com.joaobueno13.nexo.domain.isValidName
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface FolderContent {
    data object Loading : FolderContent
    data class Loaded(val items: List<FileItem>) : FolderContent
    data class Failed(val error: FolderError) : FolderContent
}

enum class FolderError { ACCESS_DENIED, NOT_FOUND, VOLUME_REMOVED, OTHER }

/** Uma passagem por uma pasta; guarda a rolagem para quando o usuário voltar a ela. */
class Visit(val folder: Path) {
    val scroll = LazyListState()
}

data class TabState(
    val visit: Visit,
    val history: List<Visit> = emptyList(),
    val content: FolderContent = FolderContent.Loading,
    val selection: Set<Path> = emptySet(),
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

data class BrowserState(
    val tabs: List<TabState>,
    val activeTab: Int,
    val volumes: List<Volume>,
    val nameDialog: NameDialog? = null,
    val report: TrashReport? = null,
    val busy: Boolean = false,
    val clipboard: Clipboard? = null,
    val conflict: ConflictPrompt? = null,
    val extract: ExtractPrompt? = null,
) {
    val active: TabState get() = tabs[activeTab]
}

class BrowserViewModel(
    private val repository: FileRepository,
    private val trash: TrashRepository,
    private val transfers: TransferRepository,
    private val archives: ArchiveRepository,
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

    fun open(folder: Path) {
        val tab = _state.value.active
        if (folder == tab.folder) return
        updateActiveTab { TabState(Visit(folder), it.history + it.visit) }
        refresh()
    }

    /** Desmarca a seleção, se houver; senão volta no histórico. */
    fun goBack() {
        if (_state.value.active.selection.isNotEmpty()) return clearSelection()
        val previous = _state.value.active.history.lastOrNull() ?: return
        updateActiveTab { TabState(previous, it.history.dropLast(1)) }
        refresh()
    }

    fun selectTab(index: Int) {
        if (index == _state.value.activeTab) return
        _state.update { it.copy(activeTab = index) }
        refresh()
    }

    /** Relê a pasta da aba visível mantendo a lista atual até o resultado chegar. */
    fun refresh() {
        // Trocar de aba ou de pasta passa por aqui, então o resultado sempre é da aba ativa.
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val volumes = listOf(internalStorage) + removableVolumes()
            _state.update { it.copy(volumes = volumes) }
            val content = load(_state.value.active.folder, volumes)
            val present = (content as? FolderContent.Loaded)?.items?.mapTo(HashSet()) { it.path }.orEmpty()
            updateActiveTab { it.copy(content = content, selection = it.selection intersect present) }
        }
    }

    // plusElement/minusElement: Path é iterável, e "+" somaria os segmentos do caminho.
    fun toggleSelection(path: Path) = updateActiveTab {
        val selection = it.selection
        it.copy(selection = if (path in selection) selection.minusElement(path) else selection.plusElement(path))
    }

    fun clearSelection() = updateActiveTab { it.copy(selection = emptySet()) }

    fun askNewName(isFolder: Boolean) =
        showNameDialog(NameRequest.Create(_state.value.active.folder, isFolder))

    private fun selectedItems(): List<FileItem> {
        val tab = _state.value.active
        return (tab.content as? FolderContent.Loaded)?.items.orEmpty().filter { it.path in tab.selection }
    }

    fun askRename() {
        val item = selectedItems().singleOrNull() ?: return
        if (_state.value.volumes.any { isSystemFolder(item.path, it.root) }) {
            showReport(emptyList(), listOf(item.name))
        } else {
            showNameDialog(NameRequest.Rename(item))
        }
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
                        if (repository.list(request.parent).any { it.name.equals(name, ignoreCase = true) }) {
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

    /** Por enquanto só compactados abrem; os demais tipos vêm com o "abrir com". */
    fun openFile(item: FileItem) {
        if (archiveFormat(item.name) == null) return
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

    private suspend fun load(folder: Path, volumes: List<Volume>): FolderContent {
        if (volumes.containing(folder) == null) return FolderContent.Failed(FolderError.VOLUME_REMOVED)
        return try {
            FolderContent.Loaded(repository.list(folder))
        } catch (_: AccessDeniedException) {
            FolderContent.Failed(FolderError.ACCESS_DENIED)
        } catch (_: NoSuchFileException) {
            FolderContent.Failed(FolderError.NOT_FOUND)
        } catch (_: IOException) {
            FolderContent.Failed(FolderError.OTHER)
        }
    }

    private fun updateActiveTab(change: (TabState) -> TabState) = _state.update { state ->
        state.copy(
            tabs = state.tabs.mapIndexed { index, tab -> if (index == state.activeTab) change(tab) else tab },
        )
    }

    private companion object {
        const val TAB_COUNT = 2
    }
}

package com.joaobueno13.nexo.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.joaobueno13.nexo.data.FileRepository
import com.joaobueno13.nexo.domain.FileItem
import com.joaobueno13.nexo.domain.Volume
import com.joaobueno13.nexo.domain.containing
import java.io.IOException
import java.nio.file.AccessDeniedException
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
) {
    val folder: Path get() = visit.folder
}

data class BrowserState(val tabs: List<TabState>, val activeTab: Int, val volumes: List<Volume>) {
    val active: TabState get() = tabs[activeTab]
}

class BrowserViewModel(
    private val repository: FileRepository,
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

    fun goBack() {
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
            updateActiveTab { it.copy(content = content) }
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

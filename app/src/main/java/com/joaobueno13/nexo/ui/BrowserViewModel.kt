package com.joaobueno13.nexo.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.joaobueno13.nexo.data.FileRepository
import com.joaobueno13.nexo.domain.FileItem
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface FolderContent {
    data object Loading : FolderContent
    data class Loaded(val items: List<FileItem>) : FolderContent
    data class Failed(val error: FolderError) : FolderContent
}

enum class FolderError { ACCESS_DENIED, NOT_FOUND, OTHER }

data class BrowserState(val folder: Path, val isRoot: Boolean, val content: FolderContent)

class BrowserViewModel(
    private val repository: FileRepository,
    private val root: Path,
) : ViewModel() {
    private val _state = MutableStateFlow(BrowserState(root, isRoot = true, FolderContent.Loading))
    val state: StateFlow<BrowserState> = _state.asStateFlow()

    private var loadJob: Job? = null

    fun open(folder: Path) {
        _state.value = BrowserState(folder, isRoot = folder == root, FolderContent.Loading)
        refresh()
    }

    fun goUp() {
        val folder = _state.value.folder
        if (folder != root) open(folder.parent)
    }

    /** Relê a pasta atual mantendo a lista visível até o resultado chegar. */
    fun refresh() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val content = try {
                FolderContent.Loaded(repository.list(_state.value.folder))
            } catch (_: AccessDeniedException) {
                FolderContent.Failed(FolderError.ACCESS_DENIED)
            } catch (_: NoSuchFileException) {
                FolderContent.Failed(FolderError.NOT_FOUND)
            } catch (_: IOException) {
                FolderContent.Failed(FolderError.OTHER)
            }
            _state.value = _state.value.copy(content = content)
        }
    }
}

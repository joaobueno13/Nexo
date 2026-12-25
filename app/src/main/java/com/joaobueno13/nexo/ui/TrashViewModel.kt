package com.joaobueno13.nexo.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.joaobueno13.nexo.data.TrashRepository
import com.joaobueno13.nexo.domain.TrashItem
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Path
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class TrashOutcome { RESTORED, DELETED, RESTORE_FAILED, DELETE_FAILED }

data class TrashNotice(val outcome: TrashOutcome, val names: List<String>)

data class TrashState(
    /** Null até a primeira leitura. */
    val items: List<TrashItem>? = null,
    val busy: Boolean = false,
    /** Item cuja origem está ocupada, à espera da escolha do usuário. */
    val conflict: TrashItem? = null,
    val notice: TrashNotice? = null,
)

class TrashViewModel(
    private val trash: TrashRepository,
    private val volumeRoots: suspend () -> List<Path>,
) : ViewModel() {
    private val _state = MutableStateFlow(TrashState())
    val state: StateFlow<TrashState> = _state.asStateFlow()

    fun refresh() = runOperation {}

    fun restore(item: TrashItem, keepBoth: Boolean = false) = runOperation {
        _state.update { it.copy(conflict = null) }
        try {
            trash.restore(item, keepBoth)
            notice(TrashOutcome.RESTORED, listOf(item))
        } catch (_: FileAlreadyExistsException) {
            _state.update { it.copy(conflict = item) }
        } catch (_: IOException) {
            notice(TrashOutcome.RESTORE_FAILED, listOf(item))
        }
    }

    fun delete(items: List<TrashItem>) = runOperation {
        val failed = items.filter { item ->
            try {
                trash.delete(item)
                false
            } catch (_: IOException) {
                true
            }
        }
        if (failed.isEmpty()) notice(TrashOutcome.DELETED, items) else notice(TrashOutcome.DELETE_FAILED, failed)
    }

    fun dismissConflict() = _state.update { it.copy(conflict = null) }

    fun dismissNotice() = _state.update { it.copy(notice = null) }

    private fun notice(outcome: TrashOutcome, items: List<TrashItem>) =
        _state.update { it.copy(notice = TrashNotice(outcome, items.map(TrashItem::name))) }

    private fun runOperation(block: suspend () -> Unit) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            block()
            val items = trash.list(volumeRoots())
            _state.update { it.copy(items = items, busy = false) }
        }
    }
}

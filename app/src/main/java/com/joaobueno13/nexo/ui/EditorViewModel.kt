package com.joaobueno13.nexo.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.joaobueno13.nexo.data.Draft
import com.joaobueno13.nexo.data.TextRepository
import com.joaobueno13.nexo.data.reasonOf
import com.joaobueno13.nexo.domain.FailureReason
import com.joaobueno13.nexo.domain.FileItem
import com.joaobueno13.nexo.domain.TextFile
import java.io.IOException
import java.nio.file.Path
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class EditorState(
    val path: Path,
    /** Como foi lido ou salvo por último. */
    val file: TextFile,
    val modified: Boolean = false,
    val saving: Boolean = false,
    /** Por que não foi possível salvar. */
    val problem: FailureReason? = null,
    val recovered: Boolean = false,
)

data class OpenFailure(val item: FileItem, val reason: FailureReason)

class EditorViewModel(private val texts: TextRepository) : ViewModel() {
    private val _state = MutableStateFlow<EditorState?>(null)
    val state: StateFlow<EditorState?> = _state.asStateFlow()

    private val _failure = MutableStateFlow<OpenFailure?>(null)
    val failure: StateFlow<OpenFailure?> = _failure.asStateFlow()

    private val _opening = MutableStateFlow(false)
    val opening: StateFlow<Boolean> = _opening.asStateFlow()

    /** O conteúdo na tela. Copiar o texto inteiro para o estado a cada tecla seria lento. */
    var text: CharSequence = ""
    var cursor = 0

    init {
        viewModelScope.launch {
            texts.loadDraft()?.let { show(EditorState(it.path, it.file, modified = true, recovered = true)) }
        }
    }

    fun open(item: FileItem) {
        if (_opening.value) return
        _opening.value = true
        viewModelScope.launch {
            try {
                show(EditorState(item.path, texts.read(item.path)))
            } catch (e: IOException) {
                _failure.value = OpenFailure(item, reasonOf(e))
            } finally {
                _opening.value = false
            }
        }
    }

    private fun show(opened: EditorState) {
        text = opened.file.text
        cursor = 0
        _state.value = opened
    }

    fun dismissFailure() {
        _failure.value = null
    }

    fun textChanged() {
        if (_state.value?.modified == false) update { it.copy(modified = true) }
    }

    fun save(closeAfter: Boolean = false, overwrite: Boolean = false, asUtf8: Boolean = false) {
        val current = _state.value ?: return
        if (current.saving) return
        val format = if (asUtf8) current.file.format.copy(charset = Charsets.UTF_8) else current.file.format
        val file = current.file.copy(text = text.toString(), format = format)
        // O que for digitado durante a gravação volta a marcar como modificado.
        update { it.copy(modified = false, saving = true, problem = null) }
        viewModelScope.launch {
            try {
                val version = texts.save(current.path, file, overwrite)
                update { it.copy(file = file.copy(version = version), saving = false, recovered = false) }
                if (_state.value?.modified == false) {
                    texts.deleteDraft()
                    if (closeAfter) _state.value = null
                }
            } catch (e: IOException) {
                update { it.copy(modified = true, saving = false, problem = reasonOf(e)) }
            }
        }
    }

    fun dismissProblem() = update { it.copy(problem = null) }

    /** Fecha sem salvar. */
    fun close() {
        if (_state.value?.saving == true) return
        _state.value = null
        text = ""
        viewModelScope.launch { texts.deleteDraft() }
    }

    /** Chamado quando o app sai da tela: a partir daí o Android pode encerrá-lo sem aviso. */
    fun saveDraft() {
        val current = _state.value ?: return
        if (!current.modified && !current.saving) return
        val draft = Draft(current.path, current.file.copy(text = text.toString()))
        viewModelScope.launch {
            try {
                texts.saveDraft(draft)
            } catch (_: IOException) {
                // Sem espaço para o rascunho; o texto continua na memória.
            }
        }
    }

    private fun update(change: (EditorState) -> EditorState) = _state.update { it?.let(change) }
}

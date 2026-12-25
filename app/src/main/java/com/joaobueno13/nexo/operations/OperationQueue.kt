package com.joaobueno13.nexo.operations

import com.joaobueno13.nexo.data.ArchiveRepository
import com.joaobueno13.nexo.data.FileRepository
import com.joaobueno13.nexo.data.TransferRepository
import com.joaobueno13.nexo.data.TrashRepository
import com.joaobueno13.nexo.data.reasonOf
import com.joaobueno13.nexo.domain.Failure
import com.joaobueno13.nexo.domain.FailureReason
import com.joaobueno13.nexo.domain.Operation
import com.joaobueno13.nexo.domain.OperationResult
import com.joaobueno13.nexo.domain.Progress
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class Outcome(val operation: Operation, val result: OperationResult)

data class QueueState(
    val running: Operation? = null,
    val progress: Progress? = null,
    val pending: List<Operation> = emptyList(),
    /** Resultados ainda não vistos pelo usuário. */
    val outcomes: List<Outcome> = emptyList(),
    /** O processo anterior foi encerrado no meio de uma operação. */
    val interrupted: Boolean = false,
) {
    /** Null enquanto o total não é conhecido. */
    val percent: Int?
        get() = progress?.takeIf { it.total > 0 }?.let { (it.done * 100 / it.total).toInt().coerceAtMost(100) }
}

/** Vive no processo, não na tela. Quem executa é o serviço, chamando [runNext]. */
class OperationQueue(
    private val transfers: TransferRepository,
    private val archives: ArchiveRepository,
    private val trash: TrashRepository,
    private val files: FileRepository,
    private val journal: OperationJournal,
    scope: CoroutineScope,
    private val startService: () -> Unit,
) {
    private val _state = MutableStateFlow(QueueState())
    val state: StateFlow<QueueState> = _state.asStateFlow()

    @Volatile
    private var control: OperationControl? = null

    private val recovery = scope.launch(Dispatchers.IO) {
        val interrupted = try {
            journal.recover()
        } catch (_: IOException) {
            false
        }
        if (interrupted) _state.update { it.copy(interrupted = true) }
    }

    fun enqueue(operation: Operation) {
        _state.update { it.copy(pending = it.pending + operation) }
        startService()
    }

    /** Retoma uma fila que o Android não deixou começar com o app fora da tela. */
    fun resume() {
        if (_state.value.pending.isNotEmpty()) startService()
    }

    /** Para só a operação atual; as seguintes continuam na fila. */
    fun stopCurrent() {
        control?.stop()
    }

    /** O Android retirou a permissão de continuar em segundo plano. */
    fun stopAll() {
        val abandoned = _state.getAndUpdate { it.copy(pending = emptyList()) }.pending
        stopCurrent()
        abandoned.forEach { finish(it, OperationResult(0, 0, failuresFor(it, FailureReason.TIME_LIMIT))) }
    }

    fun dismissOutcome() = _state.update { it.copy(outcomes = it.outcomes.drop(1)) }

    fun dismissInterrupted() = _state.update { it.copy(interrupted = false) }

    /** Executa a próxima operação; devolve falso se a fila estava vazia. */
    suspend fun runNext(): Boolean {
        recovery.join()
        val operation = _state.getAndUpdate {
            it.copy(running = it.pending.firstOrNull(), progress = null, pending = it.pending.drop(1))
        }.pending.firstOrNull() ?: return false

        val control = OperationControl { progress -> _state.update { it.copy(progress = progress) } }
        this.control = control
        val result = try {
            withContext(Dispatchers.IO) {
                journal.begin()
                try {
                    when (operation) {
                        is Operation.Transfer -> transfers.transfer(operation, control)
                        is Operation.Compress -> archives.compress(operation, control)
                        is Operation.Extract -> archives.extract(operation, control)
                        is Operation.RenameAll ->
                            forEach(operation.renames, { it.path.fileName.toString() }, control) {
                                files.rename(it.path, it.newName)
                            }
                        is Operation.Delete ->
                            forEach(operation.items, { it.name }, control) { trash.delete(it, control::check) }
                    }
                } finally {
                    journal.end()
                }
            }
        } catch (_: IOException) {
            OperationResult(0, 0, failuresFor(operation, FailureReason.OTHER))
        } finally {
            this.control = null
            _state.update { it.copy(running = null, progress = null) }
        }
        finish(operation, result)
        return true
    }

    private suspend fun <T> forEach(
        items: List<T>,
        nameOf: (T) -> String,
        control: OperationControl,
        action: suspend (T) -> Unit,
    ): OperationResult {
        val failures = mutableListOf<Failure>()
        var done = 0
        control.start(items.size.toLong())
        items.forEachIndexed { index, item ->
            try {
                control.check()
                control.advance(0, nameOf(item))
                action(item)
                control.advance(1, nameOf(item))
                done++
            } catch (_: OperationStopped) {
                val rest = items.drop(index).map { Failure(nameOf(it), FailureReason.STOPPED) }
                return OperationResult(done, 0, failures + rest)
            } catch (e: IOException) {
                failures.add(Failure(nameOf(item), reasonOf(e)))
            }
        }
        return OperationResult(done, 0, failures)
    }

    private fun failuresFor(operation: Operation, reason: FailureReason): List<Failure> = when (operation) {
        is Operation.Transfer -> operation.sources.map { Failure(it.fileName.toString(), reason) }
        is Operation.Compress -> listOf(Failure(operation.target.fileName.toString(), reason))
        is Operation.Extract -> listOf(Failure(operation.archive.fileName.toString(), reason))
        is Operation.RenameAll -> operation.renames.map { Failure(it.path.fileName.toString(), reason) }
        is Operation.Delete -> operation.items.map { Failure(it.name, reason) }
    }

    private fun finish(operation: Operation, result: OperationResult) =
        _state.update { it.copy(outcomes = it.outcomes + Outcome(operation, result)) }
}

package com.joaobueno13.nexo.operations

import com.joaobueno13.nexo.domain.Progress

class OperationStopped : Exception()

/** Liga quem executa a operação a quem a acompanha: progresso num sentido, parada no outro. */
class OperationControl(
    private val intervalNanos: Long = 500_000_000,
    private val onProgress: (Progress) -> Unit = {},
) {
    @Volatile
    private var stopped = false
    private var progress = Progress(0, 0, "")
    private var lastReport: Long? = null

    fun stop() {
        stopped = true
    }

    fun check() {
        if (stopped) throw OperationStopped()
    }

    fun start(total: Long) {
        progress = Progress(0, total, "")
    }

    fun advance(amount: Long, name: String) {
        progress = progress.copy(done = progress.done + amount, name = name)
        val now = System.nanoTime()
        if (lastReport.let { it == null || now - it >= intervalNanos }) {
            lastReport = now
            onProgress(progress)
        }
    }
}

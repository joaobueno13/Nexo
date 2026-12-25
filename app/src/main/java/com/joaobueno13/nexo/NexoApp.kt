package com.joaobueno13.nexo

import android.app.Application
import android.content.Intent
import com.joaobueno13.nexo.data.LocalArchiveRepository
import com.joaobueno13.nexo.data.LocalFileRepository
import com.joaobueno13.nexo.data.LocalTextRepository
import com.joaobueno13.nexo.data.LocalTransferRepository
import com.joaobueno13.nexo.data.LocalTrashRepository
import com.joaobueno13.nexo.operations.OperationJournal
import com.joaobueno13.nexo.operations.OperationQueue
import com.joaobueno13.nexo.operations.OperationService
import kotlinx.coroutines.MainScope

/** Guarda o que precisa sobreviver às telas. */
class NexoApp : Application() {
    val trash = LocalTrashRepository()
    val files = LocalFileRepository()
    private val journal by lazy { OperationJournal(filesDir.toPath().resolve("operacoes")) }
    val transfers by lazy { LocalTransferRepository(trash, journal) }
    val texts by lazy { LocalTextRepository(journal, filesDir.toPath().resolve("rascunho")) }
    val archives by lazy { LocalArchiveRepository(journal) }
    val queue by lazy { OperationQueue(transfers, archives, trash, files, journal, MainScope(), ::startOperations) }

    var isOnScreen = false

    private fun startOperations() {
        try {
            startForegroundService(Intent(this, OperationService::class.java))
        } catch (_: IllegalStateException) {
            // O app saiu da tela antes de começar: a fila é retomada quando ele voltar.
        }
    }
}

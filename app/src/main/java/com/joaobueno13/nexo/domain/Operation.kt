package com.joaobueno13.nexo.domain

import java.nio.file.Path

enum class ConflictChoice { REPLACE, SKIP, KEEP_BOTH }

data class Conflict(val source: FileItem, val target: FileItem)

sealed interface Operation {
    val count: Int

    data class Transfer(
        val sources: List<Path>,
        val targetFolder: Path,
        val move: Boolean,
        val volumeRoots: List<Path>,
        /** Decisão do usuário para cada origem em conflito. */
        val choices: Map<Path, ConflictChoice> = emptyMap(),
    ) : Operation {
        override val count get() = sources.size
    }

    data class Delete(val items: List<TrashItem>) : Operation {
        override val count get() = items.size
    }
}

enum class FailureReason {
    CONFLICT, NO_SPACE, INSIDE_ITSELF, SAME_FOLDER, SYSTEM_FOLDER, CHANGED, VERIFY_FAILED,
    NOT_FOUND, ACCESS_DENIED, UNSUPPORTED, STOPPED, TIME_LIMIT, OTHER,
}

data class Failure(val name: String, val reason: FailureReason)

/** [done] e [skipped] contam os itens escolhidos pelo usuário, não o conteúdo das pastas. */
data class OperationResult(val done: Int, val skipped: Int, val failures: List<Failure>)

/** Bytes numa cópia; itens numa exclusão. [total] zero significa que ainda não se sabe. */
data class Progress(val done: Long, val total: Long, val name: String)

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

    /** Os itens de [sources] estão todos na mesma pasta. */
    data class Compress(val sources: List<Path>, val target: Path, val password: String?) : Operation {
        override val count get() = sources.size
    }

    data class Extract(val archive: Path, val password: String?) : Operation {
        override val count get() = 1
    }

    /** Na ordem em que nenhum nome novo esbarra em um ainda ocupado. */
    data class RenameAll(val renames: List<Rename>) : Operation {
        override val count get() = renames.size
    }

    data class Delete(val items: List<TrashItem>) : Operation {
        override val count get() = items.size
    }
}

enum class FailureReason {
    CONFLICT, NO_SPACE, INSIDE_ITSELF, SAME_FOLDER, SYSTEM_FOLDER, CHANGED, VERIFY_FAILED,
    NOT_FOUND, ACCESS_DENIED, UNSUPPORTED, CORRUPT, FORMAT, WRONG_PASSWORD, UNSAFE_NAME,
    MISSING_PART, NO_MEMORY, TOO_LARGE, LONG_LINE, NOT_TEXT, ENCODING, STOPPED, TIME_LIMIT, OTHER,
}

data class Failure(val name: String, val reason: FailureReason)

/** [done] e [skipped] contam os itens escolhidos pelo usuário, não o conteúdo das pastas; na extração, arquivos. */
data class OperationResult(val done: Int, val skipped: Int, val failures: List<Failure>)

/** [size] é o declarado, já descompactado. Null se só dá para saber extraindo ou com a senha. */
data class ArchiveContents(val files: Int, val size: Long)

/** [encrypted] se algum arquivo precisa de senha. */
data class ArchiveInfo(val contents: ArchiveContents?, val encrypted: Boolean)

/** Conteúdo somado de pastas e arquivos; [unreadable] são as pastas que o Android não deixou ler. */
data class Totals(val files: Int = 0, val folders: Int = 0, val size: Long = 0, val unreadable: Int = 0)

/** Bytes; itens numa exclusão ou renomeação. [total] zero significa que ainda não se sabe. */
data class Progress(val done: Long, val total: Long, val name: String)

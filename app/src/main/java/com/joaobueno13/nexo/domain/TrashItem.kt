package com.joaobueno13.nexo.domain

import java.nio.file.Path

data class TrashItem(
    /** Pasta desta exclusão dentro da lixeira. */
    val entry: Path,
    /** O arquivo ou a pasta excluída, com o nome original. */
    val content: Path,
    /** Para onde o item volta ao ser restaurado. */
    val origin: Path,
    val isDirectory: Boolean,
    val size: Long,
    val deletedMillis: Long,
) {
    val name: String get() = content.fileName.toString()
}

data class TrashResult(val moved: List<TrashItem>, val failed: List<Path>)

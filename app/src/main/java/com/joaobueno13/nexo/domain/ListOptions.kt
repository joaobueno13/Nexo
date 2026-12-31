package com.joaobueno13.nexo.domain

import java.text.Collator
import java.text.Normalizer

enum class SortKey { NAME, DATE, SIZE, TYPE }

data class ListOptions(
    val sortKey: SortKey = SortKey.NAME,
    val descending: Boolean = false,
    val showHidden: Boolean = false,
    val grid: Boolean = false,
) {
    /** Pastas sempre primeiro. O tamanho delas não é conhecido, então ali vale o nome. */
    fun comparator(): Comparator<FileItem> {
        val byName = compareBy<FileItem, String>(Collator.getInstance()) { it.name }.thenBy { it.name }
        val byKey = when (sortKey) {
            SortKey.NAME -> byName
            SortKey.DATE -> compareBy { it.modifiedMillis }
            SortKey.SIZE -> compareBy { if (it.isDirectory) 0 else it.size }
            SortKey.TYPE -> compareBy { if (it.isDirectory) "" else extension(it.name) }
        }
        return compareByDescending<FileItem> { it.isDirectory }
            .then(if (descending) byKey.reversed() else byKey)
            .then(byName)
    }
}

/** Sem maiúsculas nem acentos: "Ação" vira "acao". */
fun searchable(text: String): String =
    Normalizer.normalize(text, Normalizer.Form.NFD).replace(ACCENTS, "").lowercase()

private val ACCENTS = Regex("\\p{Mn}+")

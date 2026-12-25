package com.joaobueno13.nexo.domain

import java.nio.file.Path

sealed interface RenameRule {
    data class Replace(val from: String, val to: String) : RenameRule
    data class Affix(val prefix: String, val suffix: String) : RenameRule
    data class Number(val base: String) : RenameRule
}

/** SWAP: os nomes trocariam entre si, o que exigiria nomes provisórios. */
enum class RenameProblem { INVALID, DUPLICATE, EXISTS, SWAP }

data class Rename(val path: Path, val newName: String)

data class RenameLine(val item: FileItem, val newName: String, val problem: RenameProblem? = null) {
    val changes get() = newName != item.name
}

/** [renames] já na ordem em que nenhum nome novo esbarra em um antigo. */
data class RenamePlan(val lines: List<RenameLine>, val renames: List<Rename>) {
    val isReady get() = renames.isNotEmpty() && lines.none { it.problem != null }
}

/** [existing] são todos os nomes da pasta, inclusive ocultos e os dos próprios [items]. */
fun planRename(items: List<FileItem>, existing: List<String>, rule: RenameRule): RenamePlan {
    val width = maxOf(3, items.size.toString().length)
    val named = items.mapIndexed { index, item ->
        val extension = fixedExtension(item)
        val stem = item.name.dropLast(extension.length)
        val newStem = when (rule) {
            is RenameRule.Replace -> if (rule.from.isEmpty()) stem else stem.replace(rule.from, rule.to)
            is RenameRule.Affix -> rule.prefix + stem + rule.suffix
            is RenameRule.Number -> "${rule.base} ${(index + 1).toString().padStart(width, '0')}".trimStart()
        }
        item to newStem + extension
    }
    // O armazenamento não diferencia maiúsculas.
    val leaving = named.filter { (item, name) -> name != item.name }.associateBy { (item, _) -> item.name.lowercase() }
    val staying = existing.map { it.lowercase() }.filter { it !in leaving }.toSet()
    val repeated = named.groupingBy { (_, name) -> name.lowercase() }.eachCount()

    val order = ArrayList<Pair<FileItem, String>>()
    val swaps = HashSet<FileItem>()
    val settled = HashSet<String>()
    for (start in leaving.keys) {
        // Quem ocupa o nome desejado precisa sair primeiro.
        val chain = LinkedHashSet<String>()
        var next: String? = start
        while (next != null && next in leaving && next !in settled && chain.add(next)) {
            val target = leaving.getValue(next).second.lowercase()
            next = target.takeIf { it != next }
        }
        val pairs = chain.map(leaving::getValue)
        if (next != null && next in chain) pairs.mapTo(swaps) { it.first }
        order.addAll(pairs.asReversed())
        settled.addAll(chain)
    }
    val lines = named.map { (item, name) ->
        val problem = when {
            name == item.name -> null
            !isValidName(name) -> RenameProblem.INVALID
            name.lowercase() in staying -> RenameProblem.EXISTS
            repeated.getValue(name.lowercase()) > 1 -> RenameProblem.DUPLICATE
            item in swaps -> RenameProblem.SWAP
            else -> null
        }
        RenameLine(item, name, problem)
    }
    return RenamePlan(lines, order.map { (item, name) -> Rename(item.path, name) })
}

/** O final do nome que o lote não altera; ".tar.gz" conta inteiro. */
private fun fixedExtension(item: FileItem): String {
    if (item.isDirectory) return ""
    val dot = item.name.lastIndexOf('.')
    if (dot <= 0) return ""
    val archive = archiveFormat(item.name)?.extensions?.first { item.name.endsWith(it, ignoreCase = true) }
    val length = archive?.length?.takeIf { it < item.name.length } ?: (item.name.length - dot)
    return item.name.takeLast(length)
}

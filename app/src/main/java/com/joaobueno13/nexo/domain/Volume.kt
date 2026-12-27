package com.joaobueno13.nexo.domain

import java.nio.file.Path

data class Volume(val root: Path, val name: String)

/** Em bytes. */
data class Space(val free: Long, val total: Long)

data class Crumb(val name: String, val folder: Path)

fun List<Volume>.containing(folder: Path): Volume? = find { folder.startsWith(it.root) }

/** Do volume até [folder]. Se o volume foi removido, só o primeiro volume, para haver como sair dali. */
fun breadcrumbs(folder: Path, volumes: List<Volume>): List<Crumb> {
    val volume = volumes.containing(folder)
        ?: return listOf(volumes.first().let { Crumb(it.name, it.root) })
    val subfolders = generateSequence(folder) { it.parent }
        .takeWhile { it != volume.root }
        .map { Crumb(it.fileName.toString(), it) }
        .toList()
    return listOf(Crumb(volume.name, volume.root)) + subfolders.asReversed()
}

private val systemFolders = setOf("android", "android/data", "android/media", "android/obb")

/**
 * Pastas em que os outros apps guardam dados; excluí-las ou renomeá-las quebraria esses apps.
 * O conteúdo delas não é bloqueado. O armazenamento não diferencia maiúsculas.
 */
fun isSystemFolder(path: Path, volumeRoot: Path): Boolean =
    path.startsWith(volumeRoot) &&
        volumeRoot.relativize(path).joinToString("/").lowercase() in systemFolders

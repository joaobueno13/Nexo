package com.joaobueno13.nexo.domain

import java.nio.file.Path

data class Volume(val root: Path, val name: String)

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

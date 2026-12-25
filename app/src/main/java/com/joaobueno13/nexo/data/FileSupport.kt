package com.joaobueno13.nexo.data

import com.joaobueno13.nexo.domain.FailureReason
import com.joaobueno13.nexo.domain.numberedName
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime

internal class Refused(val reason: FailureReason) : IOException(reason.name)

internal fun reasonOf(e: IOException): FailureReason = when {
    e is Refused -> e.reason
    e is AccessDeniedException -> FailureReason.ACCESS_DENIED
    e is NoSuchFileException -> FailureReason.NOT_FOUND
    e is FileAlreadyExistsException -> FailureReason.CONFLICT
    e.message.orEmpty().let { "ENOSPC" in it || "No space left" in it } -> FailureReason.NO_SPACE
    else -> FailureReason.OTHER
}

internal fun exists(path: Path) = Files.exists(path, NOFOLLOW_LINKS)

internal fun freeName(wanted: Path, isDirectory: Boolean): Path =
    generateSequence(1) { it + 1 }
        .map { wanted.resolveSibling(numberedName(wanted.fileName.toString(), it, isDirectory)) }
        .first { !exists(it) }

internal fun keepDate(path: Path, date: FileTime) {
    try {
        Files.setLastModifiedTime(path, date)
    } catch (_: IOException) {
        // Nem todo cartão aceita; a data não justifica perder a cópia.
    }
}

/** walkFileTree não segue links: apaga o link, nunca o destino. */
internal fun deleteTree(root: Path, checkStopped: () -> Unit = {}) {
    Files.walkFileTree(
        root,
        object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                checkStopped()
                Files.delete(file)
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                if (exc != null) throw exc
                Files.delete(dir)
                return FileVisitResult.CONTINUE
            }
        },
    )
}

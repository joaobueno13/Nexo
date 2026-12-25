package com.joaobueno13.nexo.data

import com.joaobueno13.nexo.domain.Conflict
import com.joaobueno13.nexo.domain.ConflictChoice
import com.joaobueno13.nexo.domain.Failure
import com.joaobueno13.nexo.domain.FailureReason
import com.joaobueno13.nexo.domain.FileItem
import com.joaobueno13.nexo.domain.Operation
import com.joaobueno13.nexo.domain.OperationResult
import com.joaobueno13.nexo.domain.isSystemFolder
import com.joaobueno13.nexo.domain.numberedName
import com.joaobueno13.nexo.operations.OperationControl
import com.joaobueno13.nexo.operations.OperationJournal
import com.joaobueno13.nexo.operations.OperationStopped
import com.joaobueno13.nexo.operations.PART_SUFFIX
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.AccessDeniedException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.DirectoryIteratorException
import java.nio.file.DirectoryNotEmptyException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

interface TransferRepository {
    /** Arquivos cujo destino já está ocupado, inclusive dentro de pastas a mesclar. */
    suspend fun findConflicts(sources: List<Path>, targetFolder: Path): List<Conflict>

    /** Copia ou move. Falhas não interrompem os demais itens: vêm no resultado. */
    suspend fun transfer(request: Operation.Transfer, control: OperationControl): OperationResult
}

class LocalTransferRepository(
    private val trash: TrashRepository,
    private val journal: OperationJournal,
    private val freeSpace: (Path) -> Long = { it.toFile().usableSpace },
) : TransferRepository {
    override suspend fun findConflicts(sources: List<Path>, targetFolder: Path): List<Conflict> =
        withContext(Dispatchers.IO) {
            buildList { for (source in sources) addConflicts(source, targetFolder.resolve(source.fileName)) }
        }

    private fun MutableList<Conflict>.addConflicts(source: Path, target: Path) {
        val from = attributesOrNull(source) ?: return
        val to = attributesOrNull(target) ?: return
        when {
            Files.isSameFile(source, target) -> return
            from.isDirectory && to.isDirectory ->
                // Pasta ilegível: a própria cópia vai informar a falha.
                childrenOrNull(source)?.forEach { addConflicts(it, target.resolve(it.fileName)) }
            else -> add(Conflict(item(source, from), item(target, to)))
        }
    }

    override suspend fun transfer(request: Operation.Transfer, control: OperationControl): OperationResult =
        withContext(Dispatchers.IO) { Transfer(request, control).run() }

    /** Estado de uma única operação. */
    private inner class Transfer(
        private val request: Operation.Transfer,
        private val control: OperationControl,
    ) {
        private val targetRoot = rootOf(request.targetFolder)
        private val failures = mutableListOf<Failure>()
        private var skippedFiles = 0
        private var done = 0
        private var skipped = 0

        private fun rootOf(path: Path): Path? = request.volumeRoots.find { path.startsWith(it) }

        private fun sameVolume(path: Path) = targetRoot != null && rootOf(path) == targetRoot

        suspend fun run(): OperationResult {
            var next = 0
            try {
                val sources = request.sources.map { source -> source to blockReason(source) }
                val bytes = sources.sumOf { (source, reason) -> if (reason == null) bytesToWrite(source) else 0 }
                val noSpace = bytes > freeSpace(request.targetFolder)
                // Ao mover entre volumes, cada byte é escrito e depois conferido.
                control.start(if (request.move) bytes * 2 else bytes)
                for ((source, reason) in sources) {
                    control.check()
                    val failuresBefore = failures.size
                    val skippedBefore = skippedFiles
                    attempt(source) {
                        when {
                            reason != null -> throw Refused(reason)
                            noSpace -> throw Refused(FailureReason.NO_SPACE)
                            else -> transferItem(source, request.targetFolder.resolve(source.fileName))
                        }
                    }
                    if (failures.size == failuresBefore) {
                        if (skippedFiles == skippedBefore) done++ else skipped++
                    }
                    next++
                }
            } catch (_: OperationStopped) {
                request.sources.drop(next).forEach { fail(it, FailureReason.STOPPED) }
            }
            return OperationResult(done, skipped, failures)
        }

        private fun blockReason(source: Path): FailureReason? = when {
            attributesOrNull(source) == null -> FailureReason.NOT_FOUND
            !Files.isDirectory(request.targetFolder) -> FailureReason.NOT_FOUND
            isInside(request.targetFolder, source) -> FailureReason.INSIDE_ITSELF
            !request.move -> null
            rootOf(source)?.let { isSystemFolder(source, it) } == true -> FailureReason.SYSTEM_FOLDER
            Files.isSameFile(source.parent, request.targetFolder) -> FailureReason.SAME_FOLDER
            else -> null
        }

        private suspend fun transferItem(source: Path, wanted: Path) {
            control.check()
            val attributes = Files.readAttributes(source, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
            if (!attributes.isDirectory && !attributes.isRegularFile) throw Refused(FailureReason.UNSUPPORTED)
            val occupant = attributesOrNull(wanted)
            val ontoItself = occupant != null && Files.isSameFile(source, wanted)
            if (occupant?.isDirectory == true && attributes.isDirectory && !ontoItself) {
                transferChildren(source, wanted)
                return
            }
            val choice = when {
                occupant == null -> null
                ontoItself -> ConflictChoice.KEEP_BOTH
                else -> request.choices[source] ?: throw Refused(FailureReason.CONFLICT)
            }
            when (choice) {
                null -> place(source, attributes, wanted, replace = false)
                ConflictChoice.SKIP -> skippedFiles++
                ConflictChoice.KEEP_BOTH ->
                    place(source, attributes, freeName(wanted, attributes.isDirectory), replace = false)
                ConflictChoice.REPLACE -> {
                    // O destino é a pasta que contém a origem: substituir levaria a origem junto.
                    if (isInside(source, wanted)) throw Refused(FailureReason.CONFLICT)
                    place(source, attributes, wanted, replace = true)
                }
            }
        }

        private suspend fun place(
            source: Path,
            attributes: BasicFileAttributes,
            target: Path,
            replace: Boolean,
        ) {
            if (request.move && sameVolume(source)) {
                try {
                    install(target, replace) {
                        // Atômico para nunca virar uma cópia sem conferência.
                        if (exists(target)) throw FileAlreadyExistsException(target.toString())
                        Files.move(source, target, ATOMIC_MOVE)
                    }
                    return
                } catch (_: AtomicMoveNotSupportedException) {
                    // Área montada à parte dentro do mesmo armazenamento: copia e confere.
                }
            }
            if (attributes.isDirectory) {
                install(target, replace) { Files.createDirectory(target) }
                transferChildren(source, target)
            } else {
                copyFile(source, attributes, target, replace)
            }
        }

        private suspend fun transferChildren(source: Path, target: Path) {
            for (child in children(source)) {
                attempt(child) { transferItem(child, target.resolve(child.fileName)) }
            }
            if (!request.move) return
            try {
                Files.delete(source)
            } catch (_: DirectoryNotEmptyException) {
                // Restou o que foi pulado ou falhou, já contabilizado.
            }
        }

        private suspend fun copyFile(
            source: Path,
            before: BasicFileAttributes,
            target: Path,
            replace: Boolean,
        ) {
            val part = target.resolveSibling(".nexo-${UUID.randomUUID()}$PART_SUFFIX")
            journal.partCreated(part)
            try {
                writePart(source, before.size(), part)
                if (request.move && !sameContent(source, part)) throw Refused(FailureReason.VERIFY_FAILED)
                val after = Files.readAttributes(source, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
                if (
                    after.size() != before.size() ||
                    after.lastModifiedTime() != before.lastModifiedTime() ||
                    Files.size(part) != before.size()
                ) {
                    throw Refused(FailureReason.CHANGED)
                }
                keepDate(part, before)
                control.check()
                // Sem REPLACE_EXISTING: destino ocupado neste meio-tempo não é sobrescrito.
                install(target, replace) { Files.move(part, target) }
                if (request.move) Files.delete(source)
            } finally {
                Files.deleteIfExists(part)
                journal.partGone(part)
            }
        }

        private fun writePart(source: Path, size: Long, part: Path) {
            FileChannel.open(source, READ).use { input ->
                FileChannel.open(part, CREATE_NEW, WRITE).use { output ->
                    var position = 0L
                    while (true) {
                        control.check()
                        val copied = input.transferTo(position, CHUNK_BYTES, output)
                        if (copied <= 0) break
                        position += copied
                        // Um arquivo que cresce sem parar encheria o destino.
                        if (position > size) throw Refused(FailureReason.CHANGED)
                        control.advance(copied, source.fileName.toString())
                    }
                    output.force(true)
                }
            }
        }

        private fun sameContent(first: Path, second: Path): Boolean {
            val a = ByteBuffer.allocate(CHUNK_BYTES.toInt())
            val b = ByteBuffer.allocate(CHUNK_BYTES.toInt())
            FileChannel.open(first, READ).use { one ->
                FileChannel.open(second, READ).use { two ->
                    while (true) {
                        control.check()
                        fill(one, a)
                        fill(two, b)
                        // Arrays.equals é muito mais rápido que ByteBuffer.equals no Android. O que sobra
                        // além do limite veio do bloco anterior, que já era igual.
                        if (a.limit() != b.limit() || !a.array().contentEquals(b.array())) return false
                        if (!a.hasRemaining()) return true
                        control.advance(a.remaining().toLong(), first.fileName.toString())
                    }
                }
            }
        }

        private fun fill(channel: FileChannel, buffer: ByteBuffer) {
            buffer.clear()
            while (buffer.hasRemaining() && channel.read(buffer) >= 0) { /* até encher ou acabar */ }
            buffer.flip()
        }

        private fun keepDate(part: Path, attributes: BasicFileAttributes) {
            try {
                Files.setLastModifiedTime(part, attributes.lastModifiedTime())
            } catch (_: IOException) {
                // Nem todo cartão aceita; a data não justifica perder a cópia.
            }
        }

        /** Ao substituir, o antigo vai para a lixeira e volta se o novo não puder ser posto no lugar. */
        private suspend fun install(target: Path, replace: Boolean, put: () -> Unit) {
            if (!replace) return put()
            val root = targetRoot ?: throw Refused(FailureReason.OTHER)
            val old = trash.trash(listOf(target), root).moved.singleOrNull()
                ?: throw Refused(FailureReason.CONFLICT)
            try {
                put()
            } catch (e: IOException) {
                withContext(NonCancellable) { trash.restore(old) }
                throw e
            }
        }

        private fun bytesToWrite(source: Path): Long {
            if (request.move && sameVolume(source)) return 0
            var total = 0L
            Files.walkFileTree(
                source,
                object : SimpleFileVisitor<Path>() {
                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        control.check()
                        if (request.choices[file] != ConflictChoice.SKIP) total += attrs.size()
                        return FileVisitResult.CONTINUE
                    }

                    // O que não puder ser lido aparece como falha durante a cópia.
                    override fun visitFileFailed(file: Path, exc: IOException) = FileVisitResult.CONTINUE
                    override fun postVisitDirectory(dir: Path, exc: IOException?) = FileVisitResult.CONTINUE
                },
            )
            return total
        }

        private suspend fun attempt(source: Path, block: suspend () -> Unit) {
            try {
                block()
            } catch (e: IOException) {
                fail(source, reasonOf(e))
            }
        }

        private fun fail(source: Path, reason: FailureReason) {
            val base = request.sources.first().parent
            failures.add(Failure(base.relativize(source).toString(), reason))
        }
    }

    private class Refused(val reason: FailureReason) : IOException(reason.name)

    private fun reasonOf(e: IOException): FailureReason = when {
        e is Refused -> e.reason
        e is AccessDeniedException -> FailureReason.ACCESS_DENIED
        e is NoSuchFileException -> FailureReason.NOT_FOUND
        e is FileAlreadyExistsException -> FailureReason.CONFLICT
        e.message.orEmpty().let { "ENOSPC" in it || "No space left" in it } -> FailureReason.NO_SPACE
        else -> FailureReason.OTHER
    }

    /** Compara pelo arquivo, não pelo texto: o armazenamento não diferencia maiúsculas. */
    private fun isInside(path: Path, folder: Path): Boolean =
        generateSequence(path) { it.parent }.any { exists(it) && Files.isSameFile(it, folder) }

    private fun freeName(wanted: Path, isDirectory: Boolean): Path =
        generateSequence(1) { it + 1 }
            .map { wanted.resolveSibling(numberedName(wanted.fileName.toString(), it, isDirectory)) }
            .first { !exists(it) }

    private fun exists(path: Path) = Files.exists(path, NOFOLLOW_LINKS)

    private fun attributesOrNull(path: Path): BasicFileAttributes? =
        try {
            Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        } catch (_: IOException) {
            null
        }

    private fun children(folder: Path): List<Path> =
        try {
            Files.newDirectoryStream(folder).use { it.toList() }
        } catch (e: DirectoryIteratorException) {
            throw e.cause ?: e
        }

    private fun childrenOrNull(folder: Path): List<Path>? =
        try {
            children(folder)
        } catch (_: IOException) {
            null
        }

    private fun item(path: Path, attributes: BasicFileAttributes) = FileItem(
        path = path,
        name = path.fileName.toString(),
        isDirectory = attributes.isDirectory,
        size = attributes.size(),
        modifiedMillis = attributes.lastModifiedTime().toMillis(),
    )

    private companion object {
        const val CHUNK_BYTES = 2L * 1024 * 1024
    }
}

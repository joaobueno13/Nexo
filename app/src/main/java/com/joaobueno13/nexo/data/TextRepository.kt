package com.joaobueno13.nexo.data

import com.joaobueno13.nexo.domain.FailureReason
import com.joaobueno13.nexo.domain.FileVersion
import com.joaobueno13.nexo.domain.TextFile
import com.joaobueno13.nexo.domain.TextFormat
import com.joaobueno13.nexo.operations.OperationJournal
import com.joaobueno13.nexo.operations.PART_PREFIX
import com.joaobueno13.nexo.operations.PART_SUFFIX
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.channels.FileChannel
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

data class Draft(val path: Path, val file: TextFile)

interface TextRepository {
    @Throws(IOException::class)
    suspend fun read(path: Path): TextFile

    /**
     * Grava [file] inteiro ao lado e só então o põe no lugar do original. Recusa com CHANGED se o
     * arquivo não estiver mais na versão lida, a não ser com [overwrite].
     */
    @Throws(IOException::class)
    suspend fun save(path: Path, file: TextFile, overwrite: Boolean): FileVersion

    /** O que ainda não foi salvo quando o app saiu da tela. */
    suspend fun saveDraft(draft: Draft)

    suspend fun loadDraft(): Draft?

    suspend fun deleteDraft()
}

class LocalTextRepository(
    private val journal: OperationJournal,
    private val draftFile: Path,
    private val maxBytes: Int = 1024 * 1024,
    private val maxLine: Int = 100_000,
) : TextRepository {
    override suspend fun read(path: Path): TextFile = withContext(Dispatchers.IO) {
        // Antes da leitura: se o arquivo mudar durante ela, salvar vai perceber.
        val version = versionOf(path) ?: throw NoSuchFileException(path.toString())
        if (version.size > maxBytes) throw Refused(FailureReason.TOO_LARGE)
        val bytes = Files.readAllBytes(path)
        val (charset, bom) = BOMS.entries.firstOrNull { (_, bom) -> bytes.startsWith(bom) }?.toPair()
            ?: (null to ByteArray(0))
        val content = bytes.copyOfRange(bom.size, bytes.size)
        val candidates = when {
            charset != null -> listOf(charset)
            // Texto sem marca não tem bytes zerados; eles indicam um arquivo de outro tipo.
            content.any { it == 0.toByte() } -> emptyList()
            else -> listOf(Charsets.UTF_8, WINDOWS)
        }
        for (candidate in candidates) {
            val text = decode(content, candidate) ?: continue
            val lineBreak = lineBreakOf(text)
            return@withContext TextFile(
                if (lineBreak == "\n") text else text.replace(lineBreak, "\n"),
                TextFormat(candidate, bom.isNotEmpty(), lineBreak),
                version,
            )
        }
        throw Refused(FailureReason.NOT_TEXT)
    }

    override suspend fun save(path: Path, file: TextFile, overwrite: Boolean): FileVersion =
        withContext(Dispatchers.IO + NonCancellable) {
            val format = file.format
            val text = if (format.lineBreak == "\n") {
                file.text
            } else {
                file.text.replace("\r\n", "\n").replace("\n", format.lineBreak)
            }
            val content = encode(text, format.charset) ?: throw Refused(FailureReason.ENCODING)
            val bom = if (format.hasBom) BOMS.getValue(format.charset) else ByteArray(0)
            val part = path.resolveSibling("$PART_PREFIX${UUID.randomUUID()}$PART_SUFFIX")
            journal.partCreated(part)
            try {
                FileChannel.open(part, CREATE_NEW, WRITE).use { output ->
                    for (buffer in listOf(ByteBuffer.wrap(bom), content)) {
                        while (buffer.hasRemaining()) output.write(buffer)
                    }
                    output.force(true)
                }
                if (!overwrite && versionOf(path) != file.version) throw Refused(FailureReason.CHANGED)
                // Troca de uma vez só: em qualquer momento existe o antigo ou o novo, inteiro.
                Files.move(part, path, ATOMIC_MOVE)
            } finally {
                Files.deleteIfExists(part)
                journal.partGone(part)
            }
            versionOf(path) ?: throw NoSuchFileException(path.toString())
        }

    override suspend fun saveDraft(draft: Draft) = withContext(Dispatchers.IO + NonCancellable) {
        val temporary = draftFile.resolveSibling("${draftFile.fileName}.novo")
        DataOutputStream(Files.newOutputStream(temporary).buffered()).use { output ->
            val (text, format, version) = draft.file
            output.writeUTF(draft.path.toString())
            output.writeUTF(format.charset.name())
            output.writeBoolean(format.hasBom)
            output.writeUTF(format.lineBreak)
            output.writeLong(version.size)
            output.writeLong(version.modifiedMillis)
            output.writeInt(text.length)
            output.writeChars(text)
        }
        Files.move(temporary, draftFile, ATOMIC_MOVE)
        Unit
    }

    override suspend fun loadDraft(): Draft? = withContext(Dispatchers.IO) {
        if (!Files.exists(draftFile)) return@withContext null
        try {
            DataInputStream(Files.newInputStream(draftFile).buffered()).use { input ->
                val path = Paths.get(input.readUTF())
                val format = TextFormat(Charset.forName(input.readUTF()), input.readBoolean(), input.readUTF())
                val version = FileVersion(input.readLong(), input.readLong())
                val text = CharArray(input.readInt()) { input.readChar() }
                Draft(path, TextFile(String(text), format, version))
            }
        } catch (_: IOException) {
            null
        }
    }

    override suspend fun deleteDraft() = withContext(Dispatchers.IO + NonCancellable) {
        Files.deleteIfExists(draftFile)
        Unit
    }

    private fun versionOf(path: Path): FileVersion? =
        try {
            val attributes = Files.readAttributes(path, BasicFileAttributes::class.java)
            FileVersion(attributes.size(), attributes.lastModifiedTime().toMillis())
        } catch (_: NoSuchFileException) {
            null
        }

    /** "\n" também quando o arquivo mistura tipos ou não tem nenhum. */
    private fun lineBreakOf(text: String): String {
        val found = HashSet<String>()
        var lineStart = 0
        var position = 0
        while (position <= text.length) {
            val lineBreak = when {
                position == text.length -> ""
                text.startsWith("\r\n", position) -> "\r\n"
                text[position] == '\r' -> "\r"
                text[position] == '\n' -> "\n"
                else -> null
            }
            if (lineBreak == null) {
                position++
                continue
            }
            // O Android recalcula a linha inteira a cada tecla: 1 MB em uma só levou 0,45 s por tecla.
            if (position - lineStart > maxLine) throw Refused(FailureReason.LONG_LINE)
            if (lineBreak.isNotEmpty()) found.add(lineBreak)
            position += lineBreak.length.coerceAtLeast(1)
            lineStart = position
        }
        return found.singleOrNull() ?: "\n"
    }

    /** Null se a volta não der os mesmos bytes: salvar alteraria o que o usuário não tocou. */
    private fun decode(bytes: ByteArray, charset: Charset): String? =
        try {
            val text = charset.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
            text.takeIf { encode(it, charset) == ByteBuffer.wrap(bytes) }
        } catch (_: CharacterCodingException) {
            null
        }

    /** Null se a codificação não tiver algum dos caracteres. */
    private fun encode(text: String, charset: Charset): ByteBuffer? =
        try {
            charset.newEncoder().encode(CharBuffer.wrap(text))
        } catch (_: CharacterCodingException) {
            null
        }

    private fun ByteArray.startsWith(prefix: ByteArray) =
        size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

    private companion object {
        val WINDOWS: Charset = Charset.forName("windows-1252")
        val BOMS = mapOf(
            Charsets.UTF_8 to byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()),
            Charsets.UTF_16LE to byteArrayOf(0xFF.toByte(), 0xFE.toByte()),
            Charsets.UTF_16BE to byteArrayOf(0xFE.toByte(), 0xFF.toByte()),
        )
    }
}

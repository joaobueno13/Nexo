package com.joaobueno13.nexo.domain

private const val MAX_NAME_BYTES = 255
private const val FORBIDDEN = "/\\:*?\"<>|"

/** Regras do cartão SD (FAT/exFAT), mais restritas, para o nome valer em qualquer armazenamento. */
fun isValidName(name: String): Boolean =
    name.isNotBlank() &&
        name.none { it in FORBIDDEN || it.isISOControl() } &&
        !name.endsWith(".") &&
        !name.endsWith(" ") &&
        name.toByteArray().size <= MAX_NAME_BYTES

/** "foto.jpg" vira "foto (1).jpg"; em pastas o número vai no final. */
fun numberedName(name: String, number: Int, isDirectory: Boolean): String {
    val dot = if (isDirectory) -1 else name.lastIndexOf('.')
    return if (dot <= 0) "$name ($number)" else "${name.substring(0, dot)} ($number)${name.substring(dot)}"
}

/** Nome vindo de fora, com o que não vale em qualquer armazenamento trocado por "_". */
fun safeName(name: String): String {
    val clean = name.map { if (it in FORBIDDEN || it.isISOControl()) '_' else it }.joinToString("")
    return if (clean.endsWith(".") || clean.endsWith(" ")) clean.dropLast(1) + "_" else clean
}

/** [extensions] em ordem: ".tar.gz" precisa ser reconhecido antes de ".gz". */
enum class ArchiveFormat(vararg val extensions: String) {
    ZIP(".zip"),
    SEVEN_ZIP(".7z"),
    RAR(".rar"),
    TAR(".tar", ".tar.gz", ".tgz", ".tar.bz2", ".tbz2", ".tar.xz", ".txz"),

    /** Um arquivo só, comprimido, sem nome nem tamanho guardados. */
    SINGLE(".gz", ".bz2", ".xz"),
}

fun archiveFormat(name: String): ArchiveFormat? =
    ArchiveFormat.entries.firstOrNull { format -> format.extensions.any { name.endsWith(it, ignoreCase = true) } }

/** "fotos.tar.gz" e "fotos.part1.rar" viram "fotos". */
fun archiveBaseName(name: String): String {
    val format = archiveFormat(name) ?: return name
    val base = name.dropLast(format.extensions.first { name.endsWith(it, ignoreCase = true) }.length)
    val clean = if (format == ArchiveFormat.RAR) base.replace(RAR_PART, "") else base
    return clean.ifBlank { name }
}

private val RAR_PART = Regex("""\.part\d+$""", RegexOption.IGNORE_CASE)

/** Em minúsculas e sem o ponto; vazia quando não há. */
fun extension(name: String): String = name.substringAfterLast('.', "").lowercase()

/** O tipo MIME que descreve todos: "image/png" e "image/jpeg" viram o tipo genérico de imagem. */
fun commonType(types: List<String>): String {
    types.distinct().singleOrNull()?.let { return it }
    val family = types.map { it.substringBefore('/') }.distinct().singleOrNull() ?: "*"
    return "$family/*"
}

/** Fotos, vídeos e afins: comprimir de novo gastaria bateria sem reduzir o tamanho. */
fun isAlreadyCompressed(name: String): Boolean = extension(name) in COMPRESSED

private val COMPRESSED = setOf(
    "jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "avif",
    "mp4", "m4v", "mkv", "webm", "mov", "avi", "3gp", "ts",
    "mp3", "m4a", "aac", "ogg", "opus", "flac", "wma",
    "zip", "7z", "rar", "gz", "tgz", "bz2", "xz", "zst", "apk", "jar", "epub",
    "docx", "xlsx", "pptx", "odt", "ods", "odp",
)

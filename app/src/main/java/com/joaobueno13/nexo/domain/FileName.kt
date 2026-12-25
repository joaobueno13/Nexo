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

fun isZip(name: String): Boolean = name.endsWith(".zip", ignoreCase = true)

/** Fotos, vídeos e afins: comprimir de novo gastaria bateria sem reduzir o tamanho. */
fun isAlreadyCompressed(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in COMPRESSED

private val COMPRESSED = setOf(
    "jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "avif",
    "mp4", "m4v", "mkv", "webm", "mov", "avi", "3gp", "ts",
    "mp3", "m4a", "aac", "ogg", "opus", "flac", "wma",
    "zip", "7z", "rar", "gz", "tgz", "bz2", "xz", "zst", "apk", "jar", "epub",
    "docx", "xlsx", "pptx", "odt", "ods", "odp",
)

package com.joaobueno13.nexo.domain

enum class FileKind { IMAGE, VIDEO, AUDIO, DOCUMENT, ARCHIVE, APP }

/** Pela extensão, sem abrir o arquivo. Null quando não é nenhum dos tipos conhecidos. */
fun fileKind(name: String): FileKind? = when (extension(name)) {
    in IMAGES -> FileKind.IMAGE
    in VIDEOS -> FileKind.VIDEO
    in AUDIOS -> FileKind.AUDIO
    in DOCUMENTS -> FileKind.DOCUMENT
    in APPS -> FileKind.APP
    else -> when {
        archiveFormat(name) != null -> FileKind.ARCHIVE
        isText(name) -> FileKind.DOCUMENT
        else -> null
    }
}

/** As pastas ficam sempre, para dar para continuar navegando. */
fun List<FileItem>.ofKind(kind: FileKind?): List<FileItem> =
    if (kind == null) this else filter { it.isDirectory || fileKind(it.name) == kind }

private val IMAGES = setOf(
    "jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "avif", "bmp", "svg", "tif", "tiff", "dng",
)
private val VIDEOS = setOf("mp4", "m4v", "mkv", "webm", "mov", "avi", "3gp", "ts", "mpg", "mpeg", "wmv", "flv")
private val AUDIOS = setOf(
    "mp3", "m4a", "aac", "ogg", "oga", "opus", "flac", "wma", "wav", "amr", "mid", "midi",
)
private val DOCUMENTS = setOf(
    "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp", "rtf", "epub", "html", "htm",
)
private val APPS = setOf("apk", "apks", "xapk")

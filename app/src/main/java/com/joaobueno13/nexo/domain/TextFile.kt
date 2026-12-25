package com.joaobueno13.nexo.domain

import java.nio.charset.Charset

/** Como o texto estava gravado, para salvar do mesmo jeito. */
data class TextFormat(val charset: Charset, val hasBom: Boolean, val lineBreak: String)

/** Tamanho e data, para perceber que outro app mudou o arquivo. */
data class FileVersion(val size: Long, val modifiedMillis: Long)

/** As quebras de linha em [text] são "\n", a não ser que o arquivo misture tipos. */
data class TextFile(val text: String, val format: TextFormat, val version: FileVersion)

fun isText(name: String): Boolean = extension(name) in TEXT

/** Sem os que têm app próprio, como páginas, contatos e agendas. */
private val TEXT = setOf(
    "txt", "text", "md", "markdown", "json", "csv", "tsv", "log", "xml", "yml", "yaml", "toml",
    "ini", "cfg", "conf", "properties", "env", "srt", "vtt", "lrc", "nfo", "sql",
    "sh", "bat", "ps1", "gradle", "kt", "kts", "java", "js", "css", "py", "c", "h", "cpp", "cs", "php",
)

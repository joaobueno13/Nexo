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

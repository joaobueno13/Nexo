package com.joaobueno13.nexo.domain

import java.nio.file.Path

data class FileItem(
    val path: Path,
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val modifiedMillis: Long,
)

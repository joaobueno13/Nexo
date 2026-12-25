package com.joaobueno13.nexo.data

import android.content.Context
import android.os.Environment
import android.os.storage.StorageManager
import com.joaobueno13.nexo.domain.Volume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Cartões SD montados; o armazenamento interno não entra na lista. */
suspend fun removableVolumes(context: Context): List<Volume> = withContext(Dispatchers.IO) {
    context.getSystemService(StorageManager::class.java).storageVolumes
        .filter { !it.isPrimary && it.state == Environment.MEDIA_MOUNTED }
        .mapNotNull { volume ->
            volume.directory?.let { Volume(it.toPath(), volume.getDescription(context)) }
        }
}

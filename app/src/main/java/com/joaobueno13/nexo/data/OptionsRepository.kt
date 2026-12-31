package com.joaobueno13.nexo.data

import android.content.Context
import androidx.core.content.edit
import com.joaobueno13.nexo.domain.ListOptions
import com.joaobueno13.nexo.domain.SortKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

interface OptionsRepository {
    suspend fun load(): ListOptions

    suspend fun save(options: ListOptions)
}

class LocalOptionsRepository(private val context: Context) : OptionsRepository {
    private fun preferences() = context.getSharedPreferences("lista", Context.MODE_PRIVATE)

    override suspend fun load() = withContext(Dispatchers.IO) {
        val saved = preferences()
        ListOptions(
            SortKey.entries.find { it.name == saved.getString("ordem", null) } ?: SortKey.NAME,
            saved.getBoolean("decrescente", false),
            saved.getBoolean("ocultos", false),
            saved.getBoolean("grade", false),
        )
    }

    override suspend fun save(options: ListOptions) = withContext(Dispatchers.IO) {
        preferences().edit {
            putString("ordem", options.sortKey.name)
            putBoolean("decrescente", options.descending)
            putBoolean("ocultos", options.showHidden)
            putBoolean("grade", options.grid)
        }
    }
}

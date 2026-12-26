package com.joaobueno13.nexo.data

import android.app.UiModeManager
import android.content.Context
import android.os.Build
import androidx.core.content.edit
import com.joaobueno13.nexo.domain.Accent
import com.joaobueno13.nexo.domain.Appearance
import com.joaobueno13.nexo.domain.Theme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

interface AppearanceRepository {
    suspend fun load(): Appearance

    suspend fun save(appearance: Appearance)
}

class LocalAppearanceRepository(private val context: Context) : AppearanceRepository {
    private fun preferences() = context.getSharedPreferences("aparencia", Context.MODE_PRIVATE)

    override suspend fun load(): Appearance = withContext(Dispatchers.IO) {
        val saved = preferences()
        val theme = Theme.entries.find { it.name == saved.getString("tema", null) }
        val accent = Accent.entries.find { it.name == saved.getString("destaque", null) }
        Appearance(theme ?: Theme.DARK, accent ?: Accent.BLUE).also { if (theme == null) save(it) }
    }

    override suspend fun save(appearance: Appearance) = withContext(Dispatchers.IO) {
        preferences().edit {
            putString("tema", appearance.theme.name)
            putString("destaque", appearance.accent.name)
        }
        // O sistema guarda a escolha e já abre o app na cor certa, antes de o tema ser lido daqui.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(UiModeManager::class.java).setApplicationNightMode(
                when (appearance.theme) {
                    Theme.DARK -> UiModeManager.MODE_NIGHT_YES
                    Theme.LIGHT -> UiModeManager.MODE_NIGHT_NO
                    Theme.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
                },
            )
        }
    }
}

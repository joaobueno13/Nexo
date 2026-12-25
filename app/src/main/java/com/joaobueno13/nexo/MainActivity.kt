package com.joaobueno13.nexo

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.joaobueno13.nexo.data.LocalFileRepository
import com.joaobueno13.nexo.data.removableVolumes
import com.joaobueno13.nexo.domain.Volume
import com.joaobueno13.nexo.ui.BrowserScreen
import com.joaobueno13.nexo.ui.BrowserViewModel
import com.joaobueno13.nexo.ui.PermissionScreen

class MainActivity : ComponentActivity() {
    private var hasFileAccess by mutableStateOf(false)

    private val browser: BrowserViewModel by viewModels {
        viewModelFactory {
            initializer {
                val context = applicationContext
                BrowserViewModel(
                    LocalFileRepository(),
                    Volume(
                        Environment.getExternalStorageDirectory().toPath(),
                        context.getString(R.string.internal_storage),
                    ),
                    removableVolumes = { removableVolumes(context) },
                )
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                Surface(Modifier.fillMaxSize()) {
                    if (hasFileAccess) {
                        BrowserScreen(browser)
                    } else {
                        PermissionScreen(::openFileAccessSettings)
                    }
                }
            }
        }
    }

    // A permissão e os arquivos podem ter mudado enquanto o app estava fora da tela.
    override fun onResume() {
        super.onResume()
        hasFileAccess = Environment.isExternalStorageManager()
        if (hasFileAccess) browser.refresh()
    }

    private fun openFileAccessSettings() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.fromParts("package", packageName, null),
                ),
            )
        } catch (_: ActivityNotFoundException) {
            // Alguns aparelhos só têm a tela com a lista de todos os apps.
            startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
        }
    }
}

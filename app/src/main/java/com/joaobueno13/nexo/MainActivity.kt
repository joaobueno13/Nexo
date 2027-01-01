package com.joaobueno13.nexo

import android.Manifest
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.joaobueno13.nexo.data.LocalAppearanceRepository
import com.joaobueno13.nexo.data.LocalMediaRepository
import com.joaobueno13.nexo.data.LocalOptionsRepository
import com.joaobueno13.nexo.data.removableVolumes
import com.joaobueno13.nexo.domain.Theme
import com.joaobueno13.nexo.domain.Volume
import com.joaobueno13.nexo.operations.OperationService
import com.joaobueno13.nexo.ui.AppearanceDialog
import com.joaobueno13.nexo.ui.AppearanceViewModel
import com.joaobueno13.nexo.ui.BrowserScreen
import com.joaobueno13.nexo.ui.BrowserViewModel
import com.joaobueno13.nexo.ui.EditorScreen
import com.joaobueno13.nexo.ui.EditorViewModel
import com.joaobueno13.nexo.ui.OpenFailureDialog
import com.joaobueno13.nexo.ui.OperationReports
import com.joaobueno13.nexo.ui.PermissionScreen
import com.joaobueno13.nexo.ui.TrashScreen
import com.joaobueno13.nexo.ui.TrashViewModel
import com.joaobueno13.nexo.ui.colorScheme
import com.joaobueno13.nexo.ui.openInOtherApp
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val app get() = application as NexoApp
    private var hasFileAccess by mutableStateOf(false)
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    private val appearance: AppearanceViewModel by viewModels {
        viewModelFactory { initializer { AppearanceViewModel(LocalAppearanceRepository(applicationContext)) } }
    }

    private val browser: BrowserViewModel by viewModels {
        viewModelFactory {
            initializer {
                val context = applicationContext
                BrowserViewModel(
                    app.files,
                    app.trash,
                    app.transfers,
                    app.archives,
                    LocalOptionsRepository(context),
                    LocalMediaRepository(context),
                    app.queue::enqueue,
                    Volume(
                        Environment.getExternalStorageDirectory().toPath(),
                        context.getString(R.string.internal_storage),
                    ),
                    removableVolumes = { removableVolumes(context) },
                )
            }
        }
    }

    private val editor: EditorViewModel by viewModels {
        viewModelFactory { initializer { EditorViewModel(app.texts) } }
    }

    private val trash: TrashViewModel by viewModels {
        viewModelFactory {
            initializer {
                val context = applicationContext
                TrashViewModel(app.trash, app.queue::enqueue) {
                    listOf(Environment.getExternalStorageDirectory().toPath()) +
                        removableVolumes(context).map { it.root }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val savedLook by appearance.state.collectAsState()
            // Uma leitura curta: até ela terminar aparece só o fundo da janela.
            val look = savedLook ?: return@setContent
            val dark = when (look.theme) {
                Theme.DARK -> true
                Theme.LIGHT -> false
                Theme.SYSTEM -> isSystemInDarkTheme()
            }
            DisposableEffect(dark) {
                val bars = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(bars, bars)
                onDispose {}
            }
            MaterialTheme(colorScheme(look.accent, dark)) {
                Surface(Modifier.fillMaxSize()) {
                    var showTrash by rememberSaveable { mutableStateOf(false) }
                    var showAppearance by rememberSaveable { mutableStateOf(false) }
                    if (showAppearance) AppearanceDialog(look, appearance::change) { showAppearance = false }
                    val operations by app.queue.state.collectAsState()
                    OperationReports(operations, app.queue::dismissOutcome, app.queue::dismissInterrupted)
                    LaunchedEffect(operations.outcomes.size) {
                        if (operations.outcomes.isEmpty()) return@LaunchedEffect
                        browser.refresh()
                        if (showTrash) trash.refresh()
                    }
                    LaunchedEffect(operations.running != null) {
                        if (operations.running != null) askNotificationsIfNeeded()
                    }
                    val scope = rememberCoroutineScope()
                    val openFailure by editor.failure.collectAsState()
                    openFailure?.let { failure ->
                        OpenFailureDialog(
                            failure,
                            onOpenWith = {
                                editor.dismissFailure()
                                scope.launch { openInOtherApp(this@MainActivity, failure.item) }
                            },
                            onDismiss = editor::dismissFailure,
                        )
                    }
                    val editing by editor.state.collectAsState()
                    LaunchedEffect(editing == null) { if (editing == null && hasFileAccess) browser.refresh() }
                    val screens = rememberSaveableStateHolder()
                    val opened = editing
                    when {
                        !hasFileAccess -> PermissionScreen(::openFileAccessSettings)
                        showTrash -> TrashScreen(trash, app.queue) {
                            showTrash = false
                            browser.refresh()
                        }
                        opened != null -> EditorScreen(opened, editor)
                        // Guarda a rolagem dos resultados da busca enquanto o editor está aberto.
                        else -> screens.SaveableStateProvider("pastas") {
                            val opening by editor.opening.collectAsState()
                            BrowserScreen(
                                browser,
                                app.queue,
                                onOpenTrash = { showTrash = true },
                                onOpenAppearance = { showAppearance = true },
                                editor::open,
                                opening,
                            )
                        }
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
        app.queue.resume()
    }

    override fun onStart() {
        super.onStart()
        app.isOnScreen = true
        getSystemService(NotificationManager::class.java).cancel(OperationService.RESULT_ID)
    }

    override fun onStop() {
        super.onStop()
        editor.saveDraft()
        app.isOnScreen = false
    }

    /** Recusar não impede a operação: o progresso também aparece no app. */
    private fun askNotificationsIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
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

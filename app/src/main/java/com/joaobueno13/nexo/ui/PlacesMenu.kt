package com.joaobueno13.nexo.ui

import android.os.Environment
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DrawerState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.joaobueno13.nexo.R
import com.joaobueno13.nexo.domain.FileKind
import com.joaobueno13.nexo.domain.Space
import com.joaobueno13.nexo.domain.containing
import java.nio.file.Path

@Composable
internal fun PlacesMenu(
    state: BrowserState,
    drawer: DrawerState,
    onOpenFolder: (Path) -> Unit,
    onOpenCollection: (FileKind) -> Unit,
    onOpenTrash: () -> Unit,
) {
    val internal = state.volumes.first()
    val downloads = internal.root.resolve(Environment.DIRECTORY_DOWNLOADS)
    val folder = state.active.folder
    val collection = state.collection?.kind
    val inDownloads = collection == null && folder.startsWith(downloads)
    // Mais estreito que o padrão, para sobrar onde tocar e fechar.
    ModalDrawerSheet(drawer, Modifier.width(300.dp)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp)) {
            for (volume in state.volumes) {
                Place(
                    if (volume == internal) R.drawable.ic_storage else R.drawable.ic_sd_card,
                    selected = collection == null && !inDownloads && state.volumes.containing(folder) == volume,
                    onClick = { onOpenFolder(volume.root) },
                ) {
                    Text(volume.name)
                    SpaceInfo(state.spaces[volume.root])
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Place(R.drawable.ic_download, inDownloads, { onOpenFolder(downloads) }) {
                Text(stringResource(R.string.downloads))
            }
            for ((kind, icon) in COLLECTIONS) {
                Place(icon, kind == collection, { onOpenCollection(kind) }) { Text(stringResource(kind.label)) }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Place(R.drawable.ic_delete, selected = false, onOpenTrash) { Text(stringResource(R.string.trash)) }
        }
    }
}

private val COLLECTIONS = listOf(
    FileKind.IMAGE to R.drawable.ic_image,
    FileKind.AUDIO to R.drawable.ic_audio,
    FileKind.VIDEO to R.drawable.ic_video,
    FileKind.DOCUMENT to R.drawable.ic_file,
    FileKind.APP to R.drawable.ic_apps,
)

@Composable
private fun Place(icon: Int, selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit) {
    NavigationDrawerItem(
        label = {
            Column(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(4.dp)) { label() }
        },
        selected = selected,
        onClick = onClick,
        icon = { Icon(painterResource(icon), contentDescription = null) },
    )
}

/** A linha existe mesmo antes da leitura, para o menu não mudar de tamanho ao abrir. */
@Composable
private fun SpaceInfo(space: Space?) {
    val context = LocalContext.current
    Text(
        if (space == null) {
            ""
        } else {
            stringResource(
                R.string.space,
                Formatter.formatShortFileSize(context, space.free),
                Formatter.formatShortFileSize(context, space.total),
            )
        },
        style = MaterialTheme.typography.bodySmall,
    )
    LinearProgressIndicator(
        { if (space == null) 0f else 1f - space.free.toFloat() / space.total },
        // O texto já diz o mesmo.
        Modifier.fillMaxWidth().clearAndSetSemantics {},
        // A cor padrão some no item selecionado.
        trackColor = MaterialTheme.colorScheme.outlineVariant,
        drawStopIndicator = {},
    )
}

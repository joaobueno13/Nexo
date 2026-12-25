package com.joaobueno13.nexo.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.joaobueno13.nexo.R
import com.joaobueno13.nexo.domain.FileItem

/** A busca só começa ao confirmar: refazê-la a cada letra gastaria bateria. */
@Composable
internal fun SearchBar(
    search: Search,
    folderName: String,
    onSearch: (String) -> Unit,
    onStop: () -> Unit,
    onClose: () -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(search.text) }
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(Unit) { if (search.status == SearchStatus.NOT_STARTED) focus.requestFocus() }
    fun submit() {
        if (text.isBlank()) return
        focusManager.clearFocus()
        onSearch(text)
    }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconAction(R.drawable.ic_back, R.string.close_search, onClick = onClose)
            TextField(
                text,
                { text = it },
                Modifier.weight(1f).focusRequester(focus),
                placeholder = {
                    Text(
                        stringResource(R.string.search_in, folderName),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit() }),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                ),
            )
            if (search.status == SearchStatus.RUNNING) {
                IconAction(R.drawable.ic_close, R.string.stop_search, onClick = onStop)
            } else {
                IconAction(R.drawable.ic_search, R.string.search, enabled = text.isNotBlank(), onClick = ::submit)
            }
        }
        if (search.status == SearchStatus.RUNNING) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (search.status != SearchStatus.NOT_STARTED) {
            val count = search.items.size
            val found = pluralStringResource(R.plurals.found, count, count)
            Text(
                when (search.status) {
                    SearchStatus.RUNNING -> stringResource(R.string.searching, found)
                    SearchStatus.STOPPED -> stringResource(R.string.search_stopped, found)
                    else -> found
                },
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    .semantics { if (search.status != SearchStatus.RUNNING) liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

@Composable
internal fun SearchResults(
    search: Search,
    padding: PaddingValues,
    onOpen: (FileItem) -> Unit,
    onShowInFolder: (FileItem) -> Unit,
) {
    if (search.error != null) return Message(padding, search.error.message)
    // Outra busca começa do topo.
    key(search.text) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
            items(search.items, key = { it.path.toString() }, contentType = { it.isDirectory }) { item ->
                val location = search.folder.relativize(item.path.parent).toString()
                FileRow(
                    item,
                    location = location.ifEmpty { stringResource(R.string.this_folder) },
                    onClick = { onOpen(item) },
                    trailing = {
                        IconAction(R.drawable.ic_folder, R.string.show_in_folder) { onShowInFolder(item) }
                    },
                )
            }
        }
    }
}

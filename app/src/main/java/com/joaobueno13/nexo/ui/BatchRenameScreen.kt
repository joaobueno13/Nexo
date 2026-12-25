package com.joaobueno13.nexo.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.joaobueno13.nexo.R
import com.joaobueno13.nexo.domain.Rename
import com.joaobueno13.nexo.domain.RenameLine
import com.joaobueno13.nexo.domain.RenamePlan
import com.joaobueno13.nexo.domain.RenameProblem
import com.joaobueno13.nexo.domain.RenameRule
import com.joaobueno13.nexo.domain.planRename
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BatchRenameScreen(batch: BatchRename, onConfirm: (List<Rename>) -> Unit, onClose: () -> Unit) {
    var mode by rememberSaveable { mutableIntStateOf(0) }
    // Um par de campos por modo, para trocar de modo sem perder o que foi digitado.
    var from by rememberSaveable { mutableStateOf("") }
    var to by rememberSaveable { mutableStateOf("") }
    var prefix by rememberSaveable { mutableStateOf("") }
    var suffix by rememberSaveable { mutableStateOf("") }
    var base by rememberSaveable { mutableStateOf("") }
    val rule = when (mode) {
        0 -> RenameRule.Replace(from, to)
        1 -> RenameRule.Affix(prefix, suffix)
        else -> RenameRule.Number(base)
    }
    // A regra vai junto: enquanto a prévia de uma regra nova não chega, o botão não pode usar a antiga.
    val planned by produceState<Pair<RenameRule, RenamePlan>?>(null, rule, batch) {
        value = rule to withContext(Dispatchers.Default) { planRename(batch.items, batch.existing, rule) }
    }
    val plan = planned?.second
    val ready = planned?.first == rule && plan?.isReady == true
    BackHandler(onBack = onClose)

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(pluralStringResource(R.plurals.rename_items, batch.items.size, batch.items.size))
                },
                navigationIcon = { IconAction(R.drawable.ic_back, R.string.back, onClick = onClose) },
                actions = {
                    DialogButton(R.string.rename, enabled = ready) { plan?.let { onConfirm(it.renames) } }
                },
            )
        },
        contentWindowInsets = WindowInsets.safeDrawing.union(WindowInsets.ime),
    ) { padding ->
        // Os campos rolam junto com a prévia, para caberem com o teclado aberto.
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
            item(contentType = "campos") {
                Column(
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(R.string.rename_replace, R.string.rename_affix, R.string.rename_number)
                            .forEachIndexed { index, label ->
                                FilterChip(mode == index, { mode = index }, { Text(stringResource(label)) })
                            }
                    }
                    when (mode) {
                        0 -> {
                            Field(from, R.string.rename_from) { from = it }
                            Field(to, R.string.rename_to) { to = it }
                        }
                        1 -> {
                            Field(prefix, R.string.rename_prefix) { prefix = it }
                            Field(suffix, R.string.rename_suffix) { suffix = it }
                        }
                        else -> Field(base, R.string.rename_base) { base = it }
                    }
                    Text(stringResource(R.string.rename_hint), style = MaterialTheme.typography.bodySmall)
                    val blocked = plan?.lines.orEmpty().count { it.problem != null }
                    if (blocked > 0) {
                        Text(
                            pluralStringResource(R.plurals.rename_blocked, blocked, blocked),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
            items(plan?.lines.orEmpty(), key = { it.item.name }, contentType = { "nome" }) { PreviewLine(it) }
        }
    }
}

@Composable
private fun Field(value: String, label: Int, onChange: (String) -> Unit) {
    OutlinedTextField(
        value,
        onChange,
        Modifier.fillMaxWidth(),
        label = { Text(stringResource(label)) },
        singleLine = true,
    )
}

@Composable
private fun PreviewLine(line: RenameLine) {
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider()
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(
                line.item.name,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(if (line.changes) line.newName else stringResource(R.string.rename_unchanged))
            line.problem?.let {
                Text(
                    stringResource(
                        when (it) {
                            RenameProblem.INVALID -> R.string.name_invalid
                            RenameProblem.DUPLICATE -> R.string.rename_duplicate
                            RenameProblem.EXISTS -> R.string.name_exists
                            RenameProblem.SWAP -> R.string.rename_swap
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

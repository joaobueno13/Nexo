package com.joaobueno13.nexo.ui

import android.content.res.Resources
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.joaobueno13.nexo.R
import com.joaobueno13.nexo.domain.ConflictChoice
import com.joaobueno13.nexo.domain.FailureReason
import com.joaobueno13.nexo.domain.FileItem
import com.joaobueno13.nexo.domain.Operation
import com.joaobueno13.nexo.operations.Outcome
import com.joaobueno13.nexo.operations.QueueState

/** Área fixa no rodapé, acima da barra de navegação do sistema. */
@Composable
internal fun BottomPanel(
    color: Color = MaterialTheme.colorScheme.surfaceContainer,
    content: @Composable () -> Unit,
) {
    Surface(color = color) {
        Column(
            Modifier.fillMaxWidth().windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
            ),
        ) { content() }
    }
}

@Composable
internal fun PasteRow(clipboard: Clipboard, enabled: Boolean, onPaste: () -> Unit, onCancel: () -> Unit) {
    val label = if (clipboard.move) R.plurals.to_move else R.plurals.to_copy
    Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            pluralStringResource(label, clipboard.paths.size, clipboard.paths.size),
            Modifier.weight(1f),
        )
        DialogButton(R.string.cancel, onClick = onCancel)
        DialogButton(R.string.paste_here, enabled, onPaste)
    }
}

@Composable
internal fun OperationRow(state: QueueState, onStop: () -> Unit) {
    val operation = state.running ?: return
    val percent = state.percent
    val resources = LocalResources.current
    Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            val title = operation.title(resources)
            Text(if (percent == null) title else stringResource(R.string.title_percent, title, percent))
            state.progress?.let {
                Text(
                    it.name,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (state.pending.isNotEmpty()) {
                Text(
                    pluralStringResource(R.plurals.in_queue, state.pending.size, state.pending.size),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        DialogButton(R.string.cancel, onClick = onStop)
    }
    if (percent == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
    } else {
        LinearProgressIndicator({ percent / 100f }, Modifier.fillMaxWidth())
    }
}

internal fun Operation.title(resources: Resources): String {
    val label = when (this) {
        is Operation.Transfer -> if (move) R.plurals.moving else R.plurals.copying
        is Operation.Compress -> R.plurals.compressing
        is Operation.Extract -> return resources.getString(R.string.extracting, archive.fileName.toString())
        is Operation.RenameAll -> R.plurals.renaming
        is Operation.Delete -> R.plurals.deleting
    }
    return resources.getQuantityString(label, count, count)
}

@Composable
internal fun ConflictDialog(
    prompt: ConflictPrompt,
    onChoose: (ConflictChoice, toAll: Boolean) -> Unit,
    onCancel: () -> Unit,
) {
    val conflict = prompt.current
    var toAll by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.name_exists)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(conflict.target.path.toString(), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.conflict_new, details(conflict.source)))
                Text(stringResource(R.string.conflict_old, details(conflict.target)))
                Text(stringResource(R.string.conflict_hint), Modifier.padding(top = 8.dp))
                if (prompt.remaining > 1) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .toggleable(toAll, role = Role.Checkbox) { toAll = it }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(toAll, onCheckedChange = null)
                        Text(
                            stringResource(R.string.apply_to_all, prompt.remaining),
                            Modifier.padding(start = 12.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                DialogButton(R.string.keep_both) { onChoose(ConflictChoice.KEEP_BOTH, toAll) }
                DialogButton(R.string.replace) { onChoose(ConflictChoice.REPLACE, toAll) }
                DialogButton(R.string.skip) { onChoose(ConflictChoice.SKIP, toAll) }
                DialogButton(R.string.cancel, onClick = onCancel)
            }
        },
    )
}

@Composable
private fun details(item: FileItem): String {
    val context = LocalContext.current
    val date = formatDate(context, item.modifiedMillis)
    val first = if (item.isDirectory) {
        stringResource(R.string.folder)
    } else {
        Formatter.formatShortFileSize(context, item.size)
    }
    return stringResource(R.string.file_details, first, date)
}

/** Sucesso vira um aviso breve; falhas ficam na tela até serem lidas. */
@Composable
internal fun OperationReports(state: QueueState, onDismissOutcome: () -> Unit, onDismissInterrupted: () -> Unit) {
    val outcome = state.outcomes.firstOrNull()
    if (state.interrupted) {
        AlertDialog(
            onDismissRequest = onDismissInterrupted,
            title = { Text(stringResource(R.string.interrupted_title)) },
            text = { Text(stringResource(R.string.interrupted_text)) },
            confirmButton = { DialogButton(R.string.ok, onClick = onDismissInterrupted) },
        )
    } else if (outcome != null) {
        OutcomeReport(outcome, onDismissOutcome)
    }
}

@Composable
private fun OutcomeReport(outcome: Outcome, onDismiss: () -> Unit) {
    val result = outcome.result
    val context = LocalContext.current
    val done = pluralStringResource(
        when (outcome.operation) {
            is Operation.Transfer -> if (outcome.operation.move) R.plurals.moved else R.plurals.copied
            is Operation.Compress -> R.plurals.compressed
            is Operation.Extract -> R.plurals.extracted
            is Operation.RenameAll -> R.plurals.renamed
            is Operation.Delete -> R.plurals.deleted_forever
        },
        result.done,
        result.done,
    )
    val summary = listOfNotNull(
        done,
        if (result.skipped == 0) null else pluralStringResource(R.plurals.skipped, result.skipped, result.skipped),
    ).joinToString(" · ")
    if (result.failures.isEmpty()) {
        LaunchedEffect(outcome) {
            Toast.makeText(context, summary, Toast.LENGTH_LONG).show()
            onDismiss()
        }
        return
    }
    val shown = result.failures.take(MAX_FAILURES).map {
        stringResource(R.string.failure_line, it.name, stringResource(it.reason.message))
    }
    val hidden = result.failures.size - shown.size
    FailureDialog(
        title = stringResource(R.string.operation_incomplete),
        message = summary,
        names = if (hidden == 0) shown else shown + stringResource(R.string.more_failures, hidden),
        onDismiss = onDismiss,
    )
}

private const val MAX_FAILURES = 100

internal val FailureReason.message: Int
    get() = when (this) {
        FailureReason.CONFLICT -> R.string.failure_conflict
        FailureReason.NO_SPACE -> R.string.failure_no_space
        FailureReason.INSIDE_ITSELF -> R.string.failure_inside_itself
        FailureReason.SAME_FOLDER -> R.string.failure_same_folder
        FailureReason.SYSTEM_FOLDER -> R.string.failure_system_folder
        FailureReason.CHANGED -> R.string.failure_changed
        FailureReason.VERIFY_FAILED -> R.string.failure_verify
        FailureReason.NOT_FOUND -> R.string.failure_not_found
        FailureReason.ACCESS_DENIED -> R.string.failure_access_denied
        FailureReason.UNSUPPORTED -> R.string.failure_unsupported
        FailureReason.CORRUPT -> R.string.failure_corrupt
        FailureReason.FORMAT -> R.string.failure_format
        FailureReason.WRONG_PASSWORD -> R.string.failure_wrong_password
        FailureReason.UNSAFE_NAME -> R.string.failure_unsafe_name
        FailureReason.MISSING_PART -> R.string.failure_missing_part
        FailureReason.NO_MEMORY -> R.string.failure_no_memory
        FailureReason.TOO_LARGE -> R.string.failure_too_large
        FailureReason.LONG_LINE -> R.string.failure_long_line
        FailureReason.NOT_TEXT -> R.string.failure_not_text
        FailureReason.ENCODING -> R.string.needs_utf8
        FailureReason.STOPPED -> R.string.failure_stopped
        FailureReason.TIME_LIMIT -> R.string.failure_time_limit
        FailureReason.OTHER -> R.string.failure_other
    }

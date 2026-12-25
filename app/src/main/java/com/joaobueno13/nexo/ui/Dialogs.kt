package com.joaobueno13.nexo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.joaobueno13.nexo.R

@Composable
internal fun NameDialog(
    dialog: NameDialog,
    busy: Boolean,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val request = dialog.request
    val initial = when (request) {
        is NameRequest.Create -> if (request.isFolder) "" else stringResource(R.string.default_file_name)
        is NameRequest.Rename -> request.item.name
    }
    var value by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        // Deixa a extensão fora do trecho marcado, para não ser trocada por engano.
        val dot = initial.lastIndexOf('.')
        val isFolder = request is NameRequest.Rename && request.item.isDirectory
        val end = if (isFolder || dot < 0 || (dot == 0 && request is NameRequest.Rename)) initial.length else dot
        mutableStateOf(TextFieldValue(initial, TextRange(0, end)))
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    val hint = when (dialog.error) {
        NameError.INVALID -> R.string.name_invalid
        NameError.EXISTS -> R.string.name_exists
        NameError.FAILED -> R.string.name_failed
        null -> if (value.text.trimStart().startsWith(".")) R.string.name_hidden else null
    }
    val title = when (request) {
        is NameRequest.Create -> if (request.isFolder) R.string.new_folder else R.string.new_file
        is NameRequest.Rename -> R.string.rename
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = {
            OutlinedTextField(
                value,
                onValueChange = { value = it },
                modifier = Modifier.focusRequester(focus),
                label = { Text(stringResource(R.string.name)) },
                supportingText = hint?.let { { Text(stringResource(it)) } },
                isError = dialog.error != null,
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onConfirm(value.text) }),
            )
        },
        confirmButton = { DialogButton(R.string.ok, enabled = !busy) { onConfirm(value.text) } },
        dismissButton = { DialogButton(R.string.cancel, onClick = onDismiss) },
    )
}

@Composable
internal fun FailureDialog(
    title: String,
    message: String?,
    names: List<String>,
    onDismiss: () -> Unit,
    onUndo: (() -> Unit)? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(names.joinToString("\n"))
                message?.let { Text(it) }
            }
        },
        confirmButton = { DialogButton(R.string.ok, onClick = onDismiss) },
        dismissButton = onUndo?.let { { DialogButton(R.string.undo, onClick = it) } },
    )
}

@Composable
internal fun DialogButton(label: Int, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick, enabled = enabled) { Text(stringResource(label)) }
}

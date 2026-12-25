package com.joaobueno13.nexo.ui

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.joaobueno13.nexo.R

@Composable
internal fun NameDialog(
    dialog: NameDialog,
    busy: Boolean,
    onConfirm: (name: String, password: String, archiveExtension: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val request = dialog.request
    val initial = when (request) {
        is NameRequest.Create -> if (request.isFolder) "" else stringResource(R.string.default_file_name)
        is NameRequest.Rename -> request.item.name
        is NameRequest.Compress -> request.suggestion
    }
    var value by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        // Deixa a extensão fora do trecho marcado, para não ser trocada por engano.
        val dot = initial.lastIndexOf('.')
        val isWhole = request is NameRequest.Compress || (request is NameRequest.Rename && request.item.isDirectory)
        val end = if (isWhole || dot < 0 || (dot == 0 && request is NameRequest.Rename)) initial.length else dot
        mutableStateOf(TextFieldValue(initial, TextRange(0, end)))
    }
    // Fora do rememberSaveable: a senha não deve ir para o estado guardado pelo Android.
    var password by remember { mutableStateOf("") }
    var extension by rememberSaveable { mutableStateOf(ARCHIVE_EXTENSIONS.first()) }
    val acceptsPassword = extension == ".zip"
    val confirm = { onConfirm(value.text, if (acceptsPassword) password else "", extension) }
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
        is NameRequest.Compress -> R.string.compress
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value,
                    onValueChange = { value = it },
                    modifier = Modifier.focusRequester(focus),
                    label = { Text(stringResource(R.string.name)) },
                    supportingText = hint?.let { { Text(stringResource(it)) } },
                    isError = dialog.error != null,
                    suffix = if (request is NameRequest.Compress) ({ Text(extension) }) else null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { confirm() }),
                )
                if (request is NameRequest.Compress) {
                    Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ARCHIVE_EXTENSIONS.forEach {
                            FilterChip(it == extension, { extension = it }, { Text(it.drop(1).uppercase()) })
                        }
                    }
                    if (acceptsPassword) {
                        PasswordField(
                            password,
                            R.string.password_optional,
                            if (password.isEmpty()) null else R.string.password_warning,
                            onChange = { password = it },
                            onDone = confirm,
                        )
                    } else {
                        Text(stringResource(R.string.password_zip_only))
                    }
                }
            }
        },
        confirmButton = { DialogButton(R.string.ok, enabled = !busy, onClick = confirm) },
        dismissButton = { DialogButton(R.string.cancel, onClick = onDismiss) },
    )
}

private val ARCHIVE_EXTENSIONS = listOf(".zip", ".7z", ".tar.gz")

/** Texto à vista: errar a senha ao criar um ZIP deixaria o conteúdo inacessível. */
@Composable
private fun PasswordField(
    password: String,
    label: Int,
    hint: Int?,
    onChange: (String) -> Unit,
    onDone: () -> Unit,
    isError: Boolean = false,
) {
    OutlinedTextField(
        password,
        onValueChange = onChange,
        label = { Text(stringResource(label)) },
        supportingText = hint?.let { { Text(stringResource(it)) } },
        isError = isError,
        singleLine = true,
        // O teclado de senha não sugere nem aprende o que foi digitado.
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
    )
}

@Composable
internal fun ExtractDialog(
    prompt: ExtractPrompt,
    busy: Boolean,
    onExtract: (password: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var password by remember { mutableStateOf("") }
    val info = prompt.info
    val canExtract = info != null && !busy && !(info.encrypted && password.isEmpty())
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(prompt.archive.name) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (info == null) {
                    prompt.error?.let { Text(stringResource(R.string.cannot_open, stringResource(it.message))) }
                } else {
                    Text(info.contents?.let {
                        val size = Formatter.formatShortFileSize(LocalContext.current, it.size)
                        pluralStringResource(R.plurals.archive_details, it.files, it.files, size)
                    } ?: stringResource(if (info.encrypted) R.string.contents_encrypted else R.string.contents_unknown))
                    Text(stringResource(R.string.extract_hint))
                    if (info.encrypted) {
                        PasswordField(
                            password,
                            R.string.password,
                            if (prompt.error == null) null else R.string.password_wrong,
                            onChange = { password = it },
                            onDone = { if (canExtract) onExtract(password) },
                            isError = prompt.error != null,
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (info == null) {
                DialogButton(R.string.ok, onClick = onDismiss)
            } else {
                DialogButton(R.string.extract, canExtract) { onExtract(password) }
            }
        },
        dismissButton = if (info == null) null else ({ DialogButton(R.string.cancel, onClick = onDismiss) }),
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

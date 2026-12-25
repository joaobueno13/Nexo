package com.joaobueno13.nexo.ui

import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.union
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.joaobueno13.nexo.R
import com.joaobueno13.nexo.domain.FailureReason

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(state: EditorState, viewModel: EditorViewModel) {
    var askToSave by rememberSaveable { mutableStateOf(false) }
    val leave = { if (state.modified) askToSave = true else viewModel.close() }
    BackHandler(onBack = leave)

    if (askToSave) {
        AlertDialog(
            onDismissRequest = { askToSave = false },
            title = { Text(stringResource(R.string.save_question)) },
            text = { Text(stringResource(R.string.save_question_text)) },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    DialogButton(R.string.save) {
                        askToSave = false
                        viewModel.save(closeAfter = true)
                    }
                    DialogButton(R.string.discard) {
                        askToSave = false
                        viewModel.close()
                    }
                    DialogButton(R.string.cancel) { askToSave = false }
                }
            },
        )
    }
    state.problem?.let { SaveProblem(it, viewModel) }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Column {
                            Text(state.path.fileName.toString(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (state.modified) {
                                Text(
                                    stringResource(if (state.recovered) R.string.draft_recovered else R.string.not_saved),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    },
                    navigationIcon = { IconAction(R.drawable.ic_back, R.string.back, onClick = leave) },
                    actions = {
                        DialogButton(R.string.save, enabled = state.modified && !state.saving) { viewModel.save() }
                    },
                )
                if (state.saving) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        contentWindowInsets = WindowInsets.safeDrawing.union(WindowInsets.ime),
    ) { padding ->
        val textColor = MaterialTheme.colorScheme.onSurface.toArgb()
        val accent = MaterialTheme.colorScheme.primary.toArgb()
        // O campo do Compose recalcula o texto inteiro a cada tecla; o do Android, só o parágrafo.
        AndroidView(
            factory = { context ->
                EditText(context).apply {
                    // O texto fica no ViewModel; no estado da tela passaria do limite do Android.
                    isSaveEnabled = false
                    importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
                    contentDescription = context.getString(R.string.text)
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN
                    gravity = Gravity.TOP or Gravity.START
                    background = null
                    setTextColor(textColor)
                    highlightColor = accent and 0x00FFFFFF or 0x66000000
                    textCursorDrawable?.mutate()?.setTint(accent)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                    isVerticalScrollBarEnabled = true
                    setText(viewModel.text)
                    setSelection(viewModel.cursor.coerceIn(0, length()))
                    viewModel.text = text
                    addTextChangedListener(
                        object : TextWatcher {
                            override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) = Unit
                            override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) = Unit
                            override fun afterTextChanged(s: Editable) = viewModel.textChanged()
                        },
                    )
                }
            },
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 12.dp),
            onRelease = { viewModel.cursor = it.selectionStart },
        )
    }
}

@Composable
private fun SaveProblem(problem: FailureReason, viewModel: EditorViewModel) {
    val canInsist = problem == FailureReason.CHANGED || problem == FailureReason.ENCODING
    AlertDialog(
        onDismissRequest = viewModel::dismissProblem,
        title = { Text(stringResource(R.string.not_saved)) },
        text = {
            Text(
                when (problem) {
                    FailureReason.CHANGED -> stringResource(R.string.changed_outside)
                    FailureReason.ENCODING -> stringResource(R.string.needs_utf8)
                    else -> stringResource(R.string.cannot_save, stringResource(problem.message))
                },
            )
        },
        confirmButton = {
            when (problem) {
                FailureReason.CHANGED -> DialogButton(R.string.replace) { viewModel.save(overwrite = true) }
                FailureReason.ENCODING -> DialogButton(R.string.save_utf8) { viewModel.save(asUtf8 = true) }
                else -> DialogButton(R.string.ok, onClick = viewModel::dismissProblem)
            }
        },
        dismissButton = if (canInsist) {
            { DialogButton(R.string.cancel, onClick = viewModel::dismissProblem) }
        } else {
            null
        },
    )
}

@Composable
internal fun OpenFailureDialog(failure: OpenFailure, onOpenWith: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(failure.item.name) },
        text = { Text(stringResource(R.string.cannot_open, stringResource(failure.reason.message))) },
        confirmButton = { DialogButton(R.string.open_with, onClick = onOpenWith) },
        dismissButton = { DialogButton(R.string.cancel, onClick = onDismiss) },
    )
}

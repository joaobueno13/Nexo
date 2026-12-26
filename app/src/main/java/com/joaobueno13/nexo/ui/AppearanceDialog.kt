package com.joaobueno13.nexo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.joaobueno13.nexo.R
import com.joaobueno13.nexo.domain.Accent
import com.joaobueno13.nexo.domain.Appearance
import com.joaobueno13.nexo.domain.Theme

/** Cada escolha vale na hora. */
@Composable
internal fun AppearanceDialog(appearance: Appearance, onChange: (Appearance) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.appearance)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.theme), style = MaterialTheme.typography.titleSmall)
                Column(Modifier.selectableGroup()) {
                    for (theme in Theme.entries) {
                        val selected = theme == appearance.theme
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .selectable(selected, role = Role.RadioButton) {
                                    onChange(appearance.copy(theme = theme))
                                },
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected, onClick = null)
                            Text(stringResource(theme.label), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
                Text(
                    stringResource(R.string.accent_color),
                    Modifier.padding(top = 16.dp, bottom = 8.dp),
                    style = MaterialTheme.typography.titleSmall,
                )
                FlowRow(Modifier.selectableGroup(), maxItemsInEachRow = 3) {
                    for (accent in Accent.entries) {
                        AccentOption(accent, accent == appearance.accent) {
                            onChange(appearance.copy(accent = accent))
                        }
                    }
                }
            }
        },
        confirmButton = { DialogButton(R.string.close, onClick = onDismiss) },
    )
}

@Composable
private fun AccentOption(accent: Accent, selected: Boolean, onClick: () -> Unit) {
    val name = stringResource(accent.label)
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        // O contorno claro separa as cores escuras do fundo escuro.
        Box(Modifier.size(40.dp).background(Color(accent.light), CircleShape))
        Box(Modifier.size(34.dp).background(Color(accent.base), CircleShape), contentAlignment = Alignment.Center) {
            if (selected) Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = Color.White)
        }
    }
}

private val Theme.label: Int
    get() = when (this) {
        Theme.DARK -> R.string.theme_dark
        Theme.LIGHT -> R.string.theme_light
        Theme.SYSTEM -> R.string.theme_system
    }

private val Accent.label: Int
    get() = when (this) {
        Accent.BLUE -> R.string.accent_blue
        Accent.TEAL -> R.string.accent_teal
        Accent.GREEN -> R.string.accent_green
        Accent.ORANGE -> R.string.accent_orange
        Accent.RED -> R.string.accent_red
        Accent.PURPLE -> R.string.accent_purple
    }

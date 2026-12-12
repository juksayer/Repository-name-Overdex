package com.example.overdex.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import com.example.overdex.model.Pokemon

@Composable
internal fun ImportSpeciesDialog(choices: (String) -> List<Pokemon>, onDismiss: () -> Unit, onSelect: (Int) -> Unit) {
    var query by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Type species") },
        text = {
            Column {
                OutlinedTextField(query, { query = it }, Modifier.focusRequester(focus),
                    singleLine = true, label = { Text("Species name") })
                LazyColumn(Modifier.heightIn(max = 220.dp)) {
                    items(choices(query), key = { it.id }) { species ->
                        TextButton(onClick = { onSelect(species.id) }) { Text(species.name) }
                    }
                }
                LaunchedEffect(Unit) {
                    focus.requestFocus()
                    keyboard?.show()
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

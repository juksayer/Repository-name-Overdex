package com.example.overdex.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.input.KeyboardType

@Composable
internal fun ImportCpDialog(current: Int?, onDismiss: () -> Unit, onConfirm: (Int?) -> Unit) {
    var input by rememberSaveable { mutableStateOf(current?.toString().orEmpty()) }
    val value = input.toIntOrNull()
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Edit CP") }, text = {
        Column {
            OutlinedTextField(value = input, onValueChange = { digits ->
                if (digits.length <= 5 && digits.all { it in '0'..'9' }) input = digits
            }, singleLine = true, label = { Text("CP") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            TextButton(onClick = { onConfirm(null) }) { Text("Leave CP unknown") }
        }
    }, confirmButton = {
        TextButton(onClick = { onConfirm(value) }, enabled = value != null && value > 0) { Text("Use CP") }
    }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

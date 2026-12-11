package com.nightshift.tracker.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.nightshift.tracker.ai.IMPORT_MODELS
import com.nightshift.tracker.ai.ImportPrefs
import com.nightshift.tracker.ui.design.Radius
import com.nightshift.tracker.ui.design.Space
import com.nightshift.tracker.ui.theme.Accent
import com.nightshift.tracker.ui.theme.Outline
import com.nightshift.tracker.ui.theme.Surface1
import com.nightshift.tracker.ui.theme.TextSecondary

private fun modelLabel(id: String) =
    when (id) {
        "claude-opus-5-5" -> "Opus 5.5"
        "claude-sonnet-5-5" -> "Sonnet 5.5"
        "claude-haiku-5-5" -> "Haiku 5.5"
        else -> id
    }

/** Key, model, MRN length and keep-photo for the board's AI import. */
@Composable
fun AiImportSettings() {
    val context = LocalContext.current
    var hasKey by remember { mutableStateOf(ImportPrefs.hasKey(context)) }
    var model by remember { mutableStateOf(ImportPrefs.model(context)) }
    var keep by remember { mutableStateOf(ImportPrefs.keepPhoto(context)) }
    val digits = remember { ImportPrefs.mrnDigits(context) }
    var minText by remember { mutableStateOf(digits.first.toString()) }
    var maxText by remember { mutableStateOf(digits.last.toString()) }
    var editingKey by remember { mutableStateOf(false) }

    fun saveDigits() {
        val lo = minText.toIntOrNull() ?: return
        val hi = maxText.toIntOrNull() ?: return
        if (lo <= hi) ImportPrefs.setMrnDigits(context, lo..hi)
    }

    Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(Surface1, RoundedCornerShape(Radius.md))
                .border(1.dp, Outline, RoundedCornerShape(Radius.md))
                .clickable { editingKey = true }
                .padding(Space.md),
        ) {
            Text(
                if (hasKey) "Import API key: set" else "Import API key: not set",
                style = MaterialTheme.typography.titleMedium,
                color = if (hasKey) Accent else TextSecondary,
            )
            Text(
                "Stored encrypted with this phone's keystore and never shown again. Used only " +
                    "when you press Send on the import review screen.",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary,
            )
        }

        Text("Model", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            IMPORT_MODELS.forEach { id ->
                val on = id == model
                Text(
                    modelLabel(id),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (on) Accent else TextSecondary,
                    modifier =
                        Modifier
                            .background(
                                if (on) Accent.copy(alpha = 0.18f) else Surface1,
                                RoundedCornerShape(Radius.sm),
                            ).border(1.dp, if (on) Accent else Outline, RoundedCornerShape(Radius.sm))
                            .clickable {
                                model = id
                                ImportPrefs.setModel(context, id)
                            }.padding(horizontal = Space.md, vertical = Space.sm),
                )
            }
        }

        Text("MRN length (digits)", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            OutlinedTextField(
                value = minText,
                onValueChange = {
                    minText = it.filter(Char::isDigit).take(2)
                    saveDigits()
                },
                label = { Text("Shortest") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = maxText,
                onValueChange = {
                    maxText = it.filter(Char::isDigit).take(2)
                    saveDigits()
                },
                label = { Text("Longest") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Keep the photo with the job", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Off: the camera photo is deleted once its text is read. Gallery photos are never copied.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                )
            }
            Switch(checked = keep, onCheckedChange = {
                keep = it
                ImportPrefs.setKeepPhoto(context, it)
            })
        }
    }

    if (editingKey) {
        var key by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { editingKey = false },
            title = { Text("Anthropic API key for import") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    OutlinedTextField(
                        value = key,
                        onValueChange = { key = it.trim() },
                        label = { Text("Paste key") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "Leave empty and save to remove the stored key.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    ImportPrefs.setApiKey(context, key)
                    hasKey = ImportPrefs.hasKey(context)
                    editingKey = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editingKey = false }) { Text("Cancel") } },
            containerColor = Surface1,
        )
    }
}

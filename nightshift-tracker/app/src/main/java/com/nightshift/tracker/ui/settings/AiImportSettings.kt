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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.nightshift.tracker.ai.GEMMA_TEST_TEXT
import com.nightshift.tracker.ai.GemmaModel
import com.nightshift.tracker.ai.GemmaScrubber
import com.nightshift.tracker.ai.IMPORT_MODELS
import com.nightshift.tracker.ai.ImportPrefs
import com.nightshift.tracker.ui.design.NsAction
import com.nightshift.tracker.ui.design.Radius
import com.nightshift.tracker.ui.design.Space
import com.nightshift.tracker.ui.theme.Accent
import com.nightshift.tracker.ui.theme.Outline
import com.nightshift.tracker.ui.theme.SoonYellow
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
    var autoSave by remember { mutableStateOf(ImportPrefs.autoSave(context)) }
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

        LevelShiftPicker()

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

        if (GemmaScrubber.available) GemmaSettings()

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Keep the photo", style = MaterialTheme.typography.titleMedium)
                Text(
                    "On: kept with the job, then in the Photos archive after End shift, on this phone " +
                        "only until you delete it. Off: deleted once its text is read. Never in the camera roll.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                )
            }
            Switch(checked = keep, onCheckedChange = {
                keep = it
                ImportPrefs.setKeepPhoto(context, it)
            })
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Skip the check when sure", style = MaterialTheme.typography.titleMedium)
                Text(
                    "On: when initials, MRN, ward and bed are all read and Gemma has finished, the job " +
                        "is saved straight away, with Undo. Anything missing still stops on the check screen.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                )
            }
            Switch(checked = autoSave, onCheckedChange = {
                autoSave = it
                ImportPrefs.setAutoSave(context, it)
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

/**
 * The on-phone Gemma pass: download the model, switch the pass on or off,
 * and a test on a made-up page so you can see it work before a real one.
 */
@Composable
private fun GemmaSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf(GemmaModel.status(context)) }
    var on by remember { mutableStateOf(ImportPrefs.gemmaOn(context)) }
    var wifiOnly by remember { mutableStateOf(ImportPrefs.gemmaWifiOnly(context)) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }

    // Poll while a download runs; DownloadManager has no callback into Compose.
    LaunchedEffect(status is GemmaModel.Status.Downloading) {
        while (status is GemmaModel.Status.Downloading) {
            delay(1000)
            status = GemmaModel.status(context)
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .background(Surface1, RoundedCornerShape(Radius.md))
            .border(1.dp, Outline, RoundedCornerShape(Radius.md))
            .padding(Space.md),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Text("On-phone check: ${GemmaModel.NAME}", style = MaterialTheme.typography.titleMedium)
        Text(
            "After the pattern scrub, Gemma reads what's left on this phone and blanks any other names, " +
                "places or numbers before you see the review screen. Nothing it reads leaves the phone.",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
        )
        when (val st = status) {
            GemmaModel.Status.Missing ->
                Text("Model: not downloaded (${GemmaModel.APPROX_GB}, one-off)", color = SoonYellow)
            is GemmaModel.Status.Downloading -> {
                val pct = if (st.total > 0) (st.done * 100 / st.total).toInt() else 0
                val gb = "%.2f of %.2f GB".format(st.done / 1e9, (if (st.total > 0) st.total else 3_660_000_000L) / 1e9)
                Text("Downloading: $pct% ($gb)" + (st.waiting?.let { ". $it" } ?: ""), color = Accent)
            }
            is GemmaModel.Status.Ready ->
                Text(
                    "Model: ready (%.2f GB)".format(st.bytes / 1e9) + (GemmaScrubber.backend?.let { ", running on $it" } ?: ""),
                    color = Accent,
                )
            is GemmaModel.Status.Failed -> Text("Download stopped: ${st.reason}", color = SoonYellow)
        }

        when (status) {
            GemmaModel.Status.Missing, is GemmaModel.Status.Failed -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Wi-Fi only", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    Switch(checked = wifiOnly, onCheckedChange = {
                        wifiOnly = it
                        ImportPrefs.setGemmaWifiOnly(context, it)
                    })
                }
                NsAction("Download model", { status = GemmaModel.start(context, wifiOnly) }, tone = Accent, filled = true)
            }
            is GemmaModel.Status.Downloading ->
                NsAction("Cancel download", {
                    GemmaModel.cancel(context)
                    status = GemmaModel.status(context)
                })
            is GemmaModel.Status.Ready -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Use Gemma before sending", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    Switch(checked = on, onCheckedChange = {
                        on = it
                        ImportPrefs.setGemmaOn(context, it)
                    })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    NsAction(
                        if (testing) "Testing..." else "Test on a made-up page",
                        {
                            testing = true
                            testResult = null
                            scope.launch {
                                testResult =
                                    when (val r = GemmaScrubber.find(context, GEMMA_TEST_TEXT)) {
                                        is GemmaScrubber.Outcome.Ok -> {
                                            val p = r.reply.patient
                                            "Read in %.1f s. ".format(r.millis / 1000.0) +
                                                (p?.let { "Patient: ${it.given} ${it.family}, MRN ${it.mrn}, building ${it.building}, ward ${it.ward}, room ${it.room}, bed ${it.bed}, age ${it.age}. " } ?: "") +
                                                "Would blank: " +
                                                r.reply.found.joinToString { "${it.text} (${it.kind})" }.ifBlank { "nothing" }
                                        }
                                        is GemmaScrubber.Outcome.Failed -> "Didn't run: ${r.reason}"
                                    }
                                testing = false
                            }
                        },
                        modifier = Modifier.weight(1f),
                        enabled = !testing,
                    )
                    NsAction("Delete model", {
                        GemmaModel.delete(context)
                        status = GemmaModel.status(context)
                        testResult = null
                    }, modifier = Modifier.weight(1f))
                }
                testResult?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                }
            }
        }
    }
}

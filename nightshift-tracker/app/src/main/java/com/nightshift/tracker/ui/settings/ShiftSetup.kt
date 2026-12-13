package com.nightshift.tracker.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import com.nightshift.tracker.ai.ImportPrefs
import com.nightshift.tracker.ai.LEVELS
import com.nightshift.tracker.ai.SHIFT_TYPES
import com.nightshift.tracker.ui.design.Radius
import com.nightshift.tracker.ui.design.Space
import com.nightshift.tracker.ui.theme.Accent
import com.nightshift.tracker.ui.theme.Outline
import com.nightshift.tracker.ui.theme.Surface1
import com.nightshift.tracker.ui.theme.TextSecondary

private fun levelLabel(level: String) =
    when (level) {
        "intern" -> "Intern"
        "reg" -> "Reg"
        "at" -> "AT"
        "consultant" -> "Consultant"
        else -> level
    }

private fun shiftLabel(type: String) =
    when (type) {
        "nights" -> "Nights"
        "days" -> "Days"
        "weekend" -> "Weekend rounds"
        else -> type
    }

@Composable
private fun ChoiceRow(
    options: List<String>,
    selected: String?,
    label: (String) -> String,
    onPick: (String) -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
        modifier = Modifier.horizontalScroll(rememberScrollState()),
    ) {
        options.forEach { id ->
            val on = id == selected
            Text(
                label(id),
                style = MaterialTheme.typography.labelLarge,
                color = if (on) Accent else TextSecondary,
                modifier =
                    Modifier
                        .background(if (on) Accent.copy(alpha = 0.18f) else Surface1, RoundedCornerShape(Radius.sm))
                        .border(1.dp, if (on) Accent else Outline, RoundedCornerShape(Radius.sm))
                        .clickable { onPick(id) }
                        .padding(horizontal = Space.md, vertical = Space.sm),
            )
        }
    }
}

/** Your level and the kind of shift: Claude pitches its checks and consult advice to these. */
@Composable
fun LevelShiftPicker(showReminders: Boolean = true) {
    val context = LocalContext.current
    var level by remember { mutableStateOf(ImportPrefs.level(context)) }
    var shift by remember { mutableStateOf(ImportPrefs.shiftType(context)) }
    var nudges by remember { mutableStateOf(ImportPrefs.nudgesOn(context)) }
    Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Text("Your level", style = MaterialTheme.typography.titleMedium)
        ChoiceRow(LEVELS, level, ::levelLabel) {
            level = it
            ImportPrefs.setLevel(context, it)
        }
        Text("This shift", style = MaterialTheme.typography.titleMedium)
        ChoiceRow(SHIFT_TYPES, shift, ::shiftLabel) {
            shift = it
            ImportPrefs.setShiftType(context, it)
        }
        Text(
            "Claude pitches its checks, and when to call someone, to these. Change them any time here.",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
        )
        if (showReminders) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Reminders", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "A buzz 10 min before a job is due, and \"Chased it?\" an hour after you order " +
                            "bloods, an ECG or a result check. Worked out on the phone, no AI. The lock " +
                            "screen shows only \"Nightshift reminder\".",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary,
                    )
                }
                Switch(checked = nudges, onCheckedChange = {
                    nudges = it
                    ImportPrefs.setNudgesOn(context, it)
                })
            }
        }
    }
}

/** Asked once, the first time the board opens with an import key set and no level chosen. */
@Composable
fun ShiftSetupDialog(onDone: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Set up for this shift") },
        text = { LevelShiftPicker() },
        confirmButton = { TextButton(onClick = onDone) { Text("Done") } },
        containerColor = Surface1,
    )
}

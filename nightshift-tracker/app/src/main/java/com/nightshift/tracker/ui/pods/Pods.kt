package com.nightshift.tracker.ui.pods

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nightshift.tracker.data.Pod
import com.nightshift.tracker.data.teamList
import com.nightshift.tracker.ui.MainViewModel
import com.nightshift.tracker.ui.design.NsAction
import com.nightshift.tracker.ui.design.SectionLabel
import com.nightshift.tracker.ui.design.Space
import com.nightshift.tracker.ui.jobs.collectAsStateValue
import com.nightshift.tracker.ui.settings.AppSettings
import com.nightshift.tracker.ui.theme.Surface1
import com.nightshift.tracker.ui.theme.TextSecondary

/**
 * Which pod a shift covers: the saved pods, "No pod", and a way to add one.
 *
 * A pod is only a name and its teams. Picking one is what makes teams appear
 * on tasks and reviews, and what sorts the handover.
 */
@Composable
fun PodPicker(
    selected: Pod?,
    onSelect: (Pod?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val pods by AppSettings.pods.collectAsStateWithLifecycle()
    var adding by remember { mutableStateOf(false) }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        SectionLabel("POD")
        Row(
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
            modifier = Modifier.horizontalScroll(rememberScrollState()),
        ) {
            NsAction(
                label = "No pod",
                onClick = { onSelect(null) },
                tone = if (selected == null) MaterialTheme.colorScheme.primary else null,
                filled = selected == null,
            )
            pods.forEach { pod ->
                val on = selected?.name == pod.name
                NsAction(
                    label = pod.name,
                    onClick = { onSelect(pod) },
                    tone = if (on) MaterialTheme.colorScheme.primary else null,
                    filled = on,
                )
            }
            NsAction(label = "+ Add pod", onClick = { adding = true })
        }
        if (selected != null) {
            Text(
                selected.teams.joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
            )
        }
    }

    if (adding) {
        AddPodDialog(
            onDismiss = { adding = false },
            onSave = { name, teams ->
                AppSettings.savePod(context, name, teams)?.let { onSelect(it) }
                adding = false
            },
        )
    }
}

@Composable
private fun AddPodDialog(
    onDismiss: () -> Unit,
    onSave: (String, List<String>) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var teams by rememberSaveable { mutableStateOf("") }
    val teamList = teams.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add a pod") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Pod name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = teams,
                    onValueChange = { teams = it },
                    label = { Text("Teams, separated by commas") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "Saving under a name that already exists replaces that pod.",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(name, teamList) },
                enabled = name.isNotBlank() && teamList.isNotEmpty(),
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        containerColor = Surface1,
    )
}

/** Set or change the pod of the shift already under way. */
@Composable
fun PodDialog(
    current: Pod?,
    onPick: (Pod?) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pod for this shift") },
        text = { PodPicker(selected = current, onSelect = onPick) },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        containerColor = Surface1,
    )
}

/**
 * One tap per team; tapping the chosen one clears it.
 *
 * A team that is set but no longer in the pod (the pod was changed mid-shift)
 * is still shown, so it can be seen and cleared rather than silently lost.
 */
@Composable
fun TeamPicker(
    teams: List<String>,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shown = (teams + selected).filter { it.isNotBlank() }.distinctBy { it.lowercase() }
    Row(
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
        modifier = modifier.horizontalScroll(rememberScrollState()),
    ) {
        shown.forEach { team ->
            val on = selected.equals(team, ignoreCase = true)
            NsAction(
                label = team,
                onClick = { onSelect(if (on) "" else team) },
                tone = if (on) MaterialTheme.colorScheme.primary else null,
                filled = on,
            )
        }
    }
}

/**
 * The team row for a task or a review.
 *
 * With a pod on the shift it is the team chips. Without one it is a single
 * button that sets the pod, so a shift started before pods existed, or started
 * in a hurry, can still be sorted by team.
 */
@Composable
fun TeamSection(
    vm: MainViewModel,
    selected: String,
    onSelect: (String) -> Unit,
) {
    val shift = vm.activeShift.collectAsStateValue() ?: return
    val pods by AppSettings.pods.collectAsStateWithLifecycle()
    val teams = shift.teamList()
    var choosingPod by remember { mutableStateOf(false) }

    if (teams.isEmpty()) {
        NsAction(
            label = "Pick a pod to sort by team",
            onClick = { choosingPod = true },
            modifier = Modifier.fillMaxWidth(),
        )
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("TEAM · ${shift.pod}", modifier = Modifier.weight(1f))
            Text(
                "Change pod",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier =
                    Modifier
                        .clickable { choosingPod = true }
                        .padding(horizontal = Space.sm, vertical = 10.dp),
            )
        }
        TeamPicker(teams = teams, selected = selected, onSelect = onSelect)
    }

    if (choosingPod) {
        PodDialog(
            current = pods.firstOrNull { it.name == shift.pod },
            onPick = { vm.setShiftPod(it) },
            onDismiss = { choosingPod = false },
        )
    }
}

package com.nightshift.tracker.ui.jobs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nightshift.tracker.ui.MainViewModel
import com.nightshift.tracker.ui.Screen
import com.nightshift.tracker.ui.capture.bedLabel
import com.nightshift.tracker.ui.capture.scanToTaskText
import com.nightshift.tracker.ui.capture.TextScan
import com.nightshift.tracker.data.PhotoStore
import com.nightshift.tracker.ui.photos.PhotoStrip
import com.nightshift.tracker.ui.components.ArmedDeleteButton
import com.nightshift.tracker.ui.components.DbTextField
import com.nightshift.tracker.ui.components.DueTimeDialog
import com.nightshift.tracker.ui.components.PriorityPicker
import com.nightshift.tracker.ui.design.HandedActions
import com.nightshift.tracker.ui.design.NsAction
import com.nightshift.tracker.ui.design.SectionLabel
import com.nightshift.tracker.ui.design.Space
import com.nightshift.tracker.ui.design.dueColor
import com.nightshift.tracker.ui.design.dueText
import com.nightshift.tracker.ui.pods.TeamSection
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.nightshift.tracker.ui.reviews.GuidancePanel
import com.nightshift.tracker.ui.reviews.suggestTemplates
import com.nightshift.tracker.ui.theme.Accent
import com.nightshift.tracker.ui.theme.Ink
import com.nightshift.tracker.ui.theme.SoonYellow
import com.nightshift.tracker.ui.theme.TextSecondary
import android.widget.Toast
import kotlinx.coroutines.delay

/**
 * One job, on its own screen.
 *
 * Editing used to happen by expanding the card inside the list. That put a form
 * under the keyboard, made the list taller than the screen, and turned every
 * edit into a scroll through rows you could mis-tap. Here nothing scrolls,
 * nothing else is on screen to hit by accident, and the fields sit above the
 * keyboard because the column is laid out from the top with imePadding.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JobDetailScreen(
    vm: MainViewModel,
    jobId: String,
    generation: Int,
) {
    val jobs = vm.jobs.collectAsStateValue()
    val beds = vm.beds.collectAsStateValue()
    val job = jobs.firstOrNull { it.id == jobId }
    var showDuePicker by remember { mutableStateOf(false) }
    var showHelp by rememberSaveable(jobId) { mutableStateOf(false) }

    // Deleted from under us (an undo toast, or a swipe on the list): just leave.
    if (job == null) {
        LaunchedEffect(Unit) { vm.screen.value = Screen.ActiveShift }
        return
    }

    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(job.timerEndAt) {
        while (job.timerEndAt != null) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    val due = job.timerEndAt
    val urgency = dueColor(due, job.priority, now)

    val context = LocalContext.current

    /**
     * Photograph a chart, get its words into the task.
     *
     * The camera app owns the camera, so this needs no CAMERA permission, and
     * the recogniser is the model bundled in the APK, so no part of the image
     * or the text goes anywhere near a network — the app has no INTERNET
     * permission to do it with.
     *
     * The photograph itself is deleted the instant the words are out of it. A
     * picture of a drug chart is about the most identifying thing this app
     * could hold, and once the text is in the task the image has done its job.
     */
    var pendingScan by remember { mutableStateOf<String?>(null) }
    val scanner =
        rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
            val name = pendingScan
            pendingScan = null
            if (!taken || name == null) return@rememberLauncherForActivityResult
            val file = PhotoStore.file(context, name)
            TextScan.read(
                context = context,
                uri = PhotoStore.uriFor(context, name),
                onDone = { raw ->
                    runCatching { file.delete() }
                    val scanned = scanToTaskText(raw)
                    if (scanned.isBlank()) {
                        Toast.makeText(context, "Couldn't read any text", Toast.LENGTH_SHORT).show()
                    } else {
                        vm.appendScannedText(jobId, scanned)
                    }
                },
                onError = { message ->
                    runCatching { file.delete() }
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                },
            )
        }

    fun scan() {
        val name = "scan-" + PhotoStore.newFileName()
        pendingScan = name
        runCatching { scanner.launch(PhotoStore.uriFor(context, name)) }
            .onFailure {
                pendingScan = null
                Toast.makeText(context, "No camera app available", Toast.LENGTH_SHORT).show()
            }
    }
    val back = { vm.screen.value = Screen.ActiveShift }

    Scaffold(
        containerColor = Ink,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Ink),
                navigationIcon = {
                    IconButton(onClick = back) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to the list")
                    }
                },
                title = {
                    Text(
                        if (job.bed.isBlank()) "Job" else bedLabel(job.bed),
                        style = MaterialTheme.typography.titleMedium,
                    )
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding()
                .padding(horizontal = Space.lg),
            verticalArrangement = Arrangement.spacedBy(Space.md),
        ) {
            // The fields scroll only if there are more of them than screen;
            // Close and Delete below stay put either way. Without this, one
            // more row on a small phone pushed the buttons off the bottom.
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Space.md),
            ) {
            DbTextField(
                value = job.text,
                onCommit = { vm.updateJob(job.copy(text = it)) },
                label = "Job",
                seedKey = "$jobId-$generation-text",
                minLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )

            // The job's photos, straight under its words: tap to view, or add one.
            PhotoStrip(ownerId = job.id, vm = vm, generation = generation, force = true)

            NsAction(
                label = "Scan a chart into this task",
                onClick = { scan() },
                icon = Icons.Filled.DocumentScanner,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                DbTextField(
                    value = job.bed,
                    onCommit = { vm.updateJob(job.copy(bed = it)) },
                    label = "Bed",
                    seedKey = "$jobId-$generation-bed",
                    singleLine = true,
                    modifier = Modifier.width(120.dp),
                )
                NsAction(
                    label = if (job.status == 1) "In progress" else "Not started",
                    onClick = { vm.updateJob(job.copy(status = (job.status + 1) % 2)) },
                    tone = if (job.status == 1) MaterialTheme.colorScheme.primary else null,
                    filled = job.status == 1,
                )
            }

            // Who this bed is, on the screen you actually open.
            //
            // The capture bar lifts "MB 122484" off the front of a line and
            // files it on the bed, which is right — it belongs to the patient,
            // not to one task, and it should not have to be retyped into every
            // job for them. But this screen had nowhere to show it, so opening
            // the task you had just written showed your words with the number
            // gone from them and nothing anywhere else on the screen. It read
            // as the app eating the MRN every single time.
            //
            // Edits here go through editBed, which writes one field against the
            // row as it is now, so nothing on this screen can carry a stale
            // copy of the rest of the bed back over it.
            val bed =
                remember(beds, job.bedId, job.bed) {
                    beds.firstOrNull { it.id == job.bedId }
                        ?: beds.firstOrNull { it.label.equals(job.bed.trim(), ignoreCase = true) }
                }
            if (bed != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    DbTextField(
                        value = bed.patientName,
                        onCommit = { entered -> vm.editBed(bed.id) { it.copy(patientName = entered) } },
                        label = "Patient",
                        seedKey = "${bed.id}-$generation-name",
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    DbTextField(
                        value = bed.mrn,
                        onCommit = { entered -> vm.editBed(bed.id) { it.copy(mrn = entered) } },
                        label = "MRN",
                        seedKey = "${bed.id}-$generation-mrn",
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            if (job.aiJson != null) AiJobSection(job, vm) else MakeReviewButton(job, vm)

            TeamSection(vm = vm, selected = job.team, onSelect = { vm.setJobTeam(job.id, it) })

            SectionLabel("PRIORITY")
            PriorityPicker(selected = job.priority, onSelect = { vm.updateJob(job.copy(priority = it)) })

            SectionLabel("WHEN")
            NsAction(
                label = if (due == null) "No time set" else dueText(due, now),
                onClick = { showDuePicker = true },
                icon = Icons.Filled.Alarm,
                tone = if (due == null) null else urgency,
                filled = due != null,
                modifier = Modifier.fillMaxWidth(),
            )

            // What this task might be about, read off its own words.
            //
            // Matched locally against the same presentation templates the
            // review search uses, so it works offline and nothing is sent
            // anywhere. It suggests; it never fills anything in. Hidden until
            // asked for, because most tasks are "chase a potassium" and need
            // no differential at all.
            val suggestions = remember(job.text) { suggestTemplates(job.text) }
            if (suggestions.isNotEmpty() && job.text.isNotBlank()) {
                NsAction(
                    label = if (showHelp) "Hide suggestions" else "What could this be?",
                    onClick = { showHelp = !showHelp },
                    icon = Icons.AutoMirrored.Filled.HelpOutline,
                    tone = if (showHelp) Accent else null,
                    filled = showHelp,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (showHelp) {
                    suggestions.forEach { template ->
                        GuidancePanel(template)
                    }
                    Text(
                        "Suggestions from the words in this task. Nothing is filled in for you, " +
                            "and nothing left the phone to work this out.",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                    )
                }
            }

            NsAction(
                label = if (job.handover) "Flagged for handover" else "Flag for handover",
                onClick = { vm.toggleHandover(job) },
                icon = Icons.Filled.Flag,
                tone = if (job.handover) SoonYellow else null,
                filled = job.handover,
                modifier = Modifier.fillMaxWidth(),
            )

            }

            // No Done button here, on purpose. It used to sit exactly where a
            // thumb lands to close the screen, so finishing a job you were only
            // reading was a single mis-tap. Swiping is a deliberate gesture and
            // cannot be done by accident; closing is now the safe thing under
            // your thumb, and finishing costs a swipe on the board.
            Text(
                "Swipe this left on the board to finish it.",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
                modifier = Modifier.padding(bottom = Space.sm),
            )

            HandedActions(
                modifier = Modifier.padding(bottom = Space.lg),
                secondary = {
                    ArmedDeleteButton(
                        onConfirmedDelete = {
                            vm.deleteJobWithUndo(job)
                            back()
                        },
                    )
                },
                primary = {
                    NsAction(
                        label = "Close",
                        onClick = back,
                        haptic = false,
                    )
                },
            )
        }
    }

    if (showDuePicker) {
        DueTimeDialog(
            title = "When is this due?",
            current = job.timerEndAt,
            onDismiss = { showDuePicker = false },
            onClear =
                if (job.timerEndAt != null) {
                    {
                        vm.setJobTimer(job, null)
                        showDuePicker = false
                    }
                } else {
                    null
                },
            onPick = { at ->
                vm.setJobTimer(job, at)
                showDuePicker = false
            },
        )
    }
}


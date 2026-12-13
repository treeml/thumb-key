package com.nightshift.tracker.ui.jobs

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bloodtype
import androidx.compose.material.icons.filled.Download
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Healing
import androidx.compose.material.icons.filled.LocalHospital
import androidx.compose.material.icons.filled.MedicalServices
import androidx.compose.material.icons.filled.Medication
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.Opacity
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PersonalInjury
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.Vaccines
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.nightshift.tracker.ai.ImportResult
import com.nightshift.tracker.ai.PLACEHOLDER
import com.nightshift.tracker.ai.TapField
import com.nightshift.tracker.data.Job
import com.nightshift.tracker.data.PhotoStore
import com.nightshift.tracker.ui.capture.TextScan
import com.nightshift.tracker.ui.MainViewModel
import com.nightshift.tracker.ui.design.NsAction
import com.nightshift.tracker.ui.design.NsChip
import com.nightshift.tracker.ui.design.Radius
import com.nightshift.tracker.ui.design.SectionLabel
import com.nightshift.tracker.ui.design.Space
import com.nightshift.tracker.ui.theme.Accent
import com.nightshift.tracker.ui.theme.Ink
import com.nightshift.tracker.ui.theme.SoonYellow
import com.nightshift.tracker.ui.theme.Surface1
import com.nightshift.tracker.ui.theme.TextSecondary
import com.nightshift.tracker.ui.theme.UrgentRed
import androidx.compose.ui.text.style.TextOverflow

private fun whenLabel(w: String?): String =
    when (w) {
        "now" -> "now"
        "within_1h" -> "within 1h"
        "before_handover" -> "before handover"
        else -> ""
    }

/**
 * The review screen: the one place text can leave the phone from.
 *
 * Shows exactly what will be sent, with every placeholder in colour. Tap a
 * word to blank it; tap a placeholder to see, on this phone only, what it
 * hides. Send stays disabled while the leak check finds anything.
 */
@Composable
fun ImportReviewDialog(vm: MainViewModel) {
    val draft = vm.importDraft.collectAsStateValue() ?: return
    var reveal by remember(draft.scrubbed) { mutableStateOf<String?>(null) }
    // The word you tapped, waiting for you to say what it is.
    var tapped by remember(draft.scrubbed) { mutableStateOf<Pair<Int, String>?>(null) }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val leaks = draft.leaks
    val id = draft.identity

    Dialog(
        onDismissRequest = { vm.cancelImport() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(color = Ink, modifier = Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxSize().padding(Space.lg),
                verticalArrangement = Arrangement.spacedBy(Space.sm),
            ) {
                Text("Check before sending", style = MaterialTheme.typography.titleLarge)
                Text(
                    "${draft.removed} items removed. Tap any word to set it as the bed, room, ward, MRN " +
                        "or name, or to blank it. Coloured words are already hidden; tap one to see it here.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                )

                SectionLabel("STAYS ON THIS PHONE")
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    LocalField("Initials", id.initials, Modifier.weight(1f)) { vm.editImportIdentity(id.copy(initials = it.uppercase())) }
                    LocalField("MRN", id.mrn, Modifier.weight(1.6f), numeric = true) { vm.editImportIdentity(id.copy(mrn = it.filter(Char::isDigit))) }
                    LocalField("Age", id.age, Modifier.weight(1f), numeric = true) { vm.editImportIdentity(id.copy(age = it.filter(Char::isDigit))) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    LocalField("Bldg", id.building, Modifier.weight(1f)) { vm.editImportIdentity(id.copy(building = it.uppercase())) }
                    LocalField("Ward", id.ward, Modifier.weight(1f)) { vm.editImportIdentity(id.copy(ward = it.uppercase())) }
                    LocalField("Room", id.room, Modifier.weight(1f)) { vm.editImportIdentity(id.copy(room = it.uppercase())) }
                    LocalField("Bed", id.bed, Modifier.weight(1f)) { vm.editImportIdentity(id.copy(bed = it.uppercase())) }
                }

                val missing =
                    listOf("initials" to id.initials, "MRN" to id.mrn, "ward" to id.ward, "bed" to id.bed)
                        .filter { it.second.isBlank() }
                        .map { it.first }
                var showRead by remember(draft.serial) { mutableStateOf(false) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (missing.isEmpty()) "All four found." else "Not found: ${missing.joinToString()}.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (missing.isEmpty()) TextSecondary else SoonYellow,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { showRead = !showRead }) {
                        Text(if (showRead) "Hide photo text" else "What the camera read")
                    }
                }
                if (showRead) {
                    Text(
                        draft.ocr,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(max = 180.dp)
                                .background(Surface1, RoundedCornerShape(Radius.sm))
                                .padding(Space.sm)
                                .verticalScroll(rememberScrollState()),
                    )
                }

                SectionLabel("WILL BE SENT TO CLAUDE", tone = Accent)
                val annotated =
                    remember(draft.text) {
                        buildAnnotatedString {
                            append(draft.text)
                            PLACEHOLDER.findAll(draft.text).forEach {
                                addStyle(
                                    SpanStyle(color = Accent, background = Accent.copy(alpha = 0.15f), fontWeight = FontWeight.Bold),
                                    it.range.first,
                                    it.range.last + 1,
                                )
                            }
                        }
                    }
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(Surface1, RoundedCornerShape(Radius.md))
                        .padding(Space.md)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        annotated,
                        style = MaterialTheme.typography.bodyLarge,
                        onTextLayout = { layout = it },
                        modifier =
                            Modifier.pointerInput(draft.text) {
                                detectTapGestures { pos ->
                                    val l = layout ?: return@detectTapGestures
                                    val offset = l.getOffsetForPosition(pos)
                                    val hit = PLACEHOLDER.findAll(draft.text).firstOrNull { offset in it.range }
                                    if (hit != null) {
                                        val hidden = draft.scrubbed.placeholders[hit.value]
                                        reveal = "${hit.value} = " + (hidden ?: "blanked by you")
                                        tapped = hidden?.let { offset to it }
                                    } else {
                                        reveal = null
                                        tapped = com.nightshift.tracker.ai.wordRangeAt(draft.text, offset)?.let { offset to draft.text.substring(it) }
                                    }
                                }
                            },
                    )
                }
                reveal?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = SoonYellow)
                }
                tapped?.let { (offset, word) ->
                    Text("Set \u201C${word.take(24)}\u201D as", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(Space.sm),
                    ) {
                        TapField.entries.forEach { f ->
                            NsChip(
                                f.label,
                                tone = if (f == TapField.Blank) UrgentRed else Accent,
                                strong = true,
                                modifier =
                                    Modifier.clickable {
                                        vm.assignImportWord(offset, f)
                                        tapped = null
                                        reveal = null
                                    },
                            )
                        }
                    }
                }
                GemmaLine(draft.gemma, onSkip = { vm.skipGemma() })
                if (leaks.isNotEmpty()) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .background(UrgentRed.copy(alpha = 0.15f), RoundedCornerShape(Radius.sm))
                            .padding(Space.sm),
                    ) {
                        Text("Blocked. Blank these first:", color = UrgentRed, style = MaterialTheme.typography.titleSmall)
                        leaks.forEach { Text("• $it", color = UrgentRed, style = MaterialTheme.typography.bodyMedium) }
                    }
                }
                if (!vm.hasImportKey()) {
                    Text(
                        "No API key yet (Settings). Send will save the job as AI pending and nothing goes out.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = SoonYellow,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                    NsAction("Cancel", { vm.cancelImport() }, modifier = Modifier.weight(1f))
                    NsAction(
                        "Send",
                        { vm.sendImport() },
                        modifier = Modifier.weight(1f),
                        tone = Accent,
                        filled = true,
                        enabled = draft.canSend,
                    )
                }
            }
        }
    }
}

/** One line on the review screen saying what the on-phone Gemma pass did. */
@Composable
private fun GemmaLine(
    state: MainViewModel.GemmaState,
    onSkip: () -> Unit,
) {
    when (state) {
        MainViewModel.GemmaState.Off -> Unit
        MainViewModel.GemmaState.Missing ->
            Text(
                "Gemma check off: model not downloaded (Settings, AI IMPORT). Pattern scrub only.",
                style = MaterialTheme.typography.bodyMedium,
                color = SoonYellow,
            )
        MainViewModel.GemmaState.Running ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                Text(
                    "Gemma is reading the page on this phone. Send unlocks when it's done.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Accent,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onSkip) { Text("Skip") }
            }
        is MainViewModel.GemmaState.Done ->
            Text(
                buildString {
                    append(
                        if (state.removed == 0) {
                            "Gemma checked on this phone: nothing more to remove"
                        } else {
                            "Gemma checked on this phone: removed ${state.removed} more"
                        },
                    )
                    if (state.filled.isNotEmpty()) append(". Filled ${state.filled.joinToString()}; check them above")
                    append(" (%.1f s).".format(state.seconds))
                },
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary,
            )
        is MainViewModel.GemmaState.Failed ->
            Text(
                if (state.reason == "Skipped") {
                    "Gemma check skipped. Pattern scrub only."
                } else {
                    "Gemma check didn't run (${state.reason}). Pattern scrub only."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = SoonYellow,
            )
    }
}

@Composable
private fun LocalField(
    label: String,
    value: String,
    modifier: Modifier,
    numeric: Boolean = false,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = if (numeric) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
        modifier = modifier,
    )
}

/** Job types that mean going to see the patient: shown as REVIEW on the board, so no separate Review button is needed. */
val REVIEW_TYPES = com.nightshift.tracker.ai.REVIEW_JOB_TYPES

/**
 * One button in the board's top row: an icon over a short word. Every button
 * takes an equal share of the row, so the row fits the screen with no sideways
 * scrolling.
 */
@Composable
fun RowScope.BarButton(
    label: String,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
    tone: Color = TextSecondary,
    filled: Boolean = false,
    enabled: Boolean = true,
) {
    val color = if (enabled) tone else tone.copy(alpha = 0.4f)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier =
            Modifier
                .weight(1f)
                .background(if (filled) tone.copy(alpha = 0.18f) else Surface1, RoundedCornerShape(Radius.sm))
                .clickable(enabled = enabled, onClick = onClick)
                .padding(vertical = 8.dp),
    ) {
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides color) { icon() }
        Text(label, style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Sparkles with a small download arrow: import from a photo. */
@Composable
fun ImportIcon() {
    Box(Modifier.size(24.dp)) {
        Icon(Icons.Filled.AutoAwesome, contentDescription = "Import from a photo", modifier = Modifier.size(22.dp).align(Alignment.TopStart))
        Icon(
            Icons.Filled.Download,
            contentDescription = null,
            modifier = Modifier.size(12.dp).align(Alignment.BottomEnd).background(Surface1, RoundedCornerShape(6.dp)),
        )
    }
}

/** One small picture per kind of job, so the board can be read without reading it. */
fun jobTypeIcon(type: String?): ImageVector? =
    when (type) {
        "bloods", "low_bsl" -> Icons.Filled.Bloodtype
        "ecg", "chest_pain" -> Icons.Filled.MonitorHeart
        "med_chart" -> Icons.Filled.Medication
        "deterioration" -> Icons.Filled.Warning
        "results_review" -> Icons.Filled.Science
        "cannula" -> Icons.Filled.Vaccines
        "fluids" -> Icons.Filled.WaterDrop
        "low_urine_output" -> Icons.Filled.Opacity
        "fever" -> Icons.Filled.Thermostat
        "fall" -> Icons.Filled.PersonalInjury
        "pain" -> Icons.Filled.Healing
        "family_contact" -> Icons.Filled.People
        "admission" -> Icons.Filled.LocalHospital
        "paperwork" -> Icons.Filled.Description
        "clinical_review" -> Icons.Filled.MedicalServices
        else -> null
    }

/** Who to call, with a phone in front so it stands out from the checks. */
@Composable
fun ConsultLine(consult: String?) {
    val who = consult?.trim()?.takeIf { it.isNotBlank() } ?: return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(Icons.Filled.Phone, contentDescription = "Consult", tint = SoonYellow, modifier = Modifier.size(14.dp))
        Text(
            who,
            style = MaterialTheme.typography.labelMedium,
            color = SoonYellow,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Under a job row on the board: pending/retry, escalate banner, and the short checks list. */
@Composable
fun AiCardLines(
    job: Job,
    vm: MainViewModel,
    expanded: Boolean,
) {
    val importing = vm.importing.collectAsStateValue()
    val r = remember(job.aiJson) { ImportResult.fromJson(job.aiJson) } ?: return
    Column(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (job.id in importing) {
            Text("Sorting with Claude…", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        } else if (job.aiPending) {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalAlignment = Alignment.CenterVertically) {
                NsChip("AI PENDING", SoonYellow, strong = true)
                NsAction("Retry", { vm.retryImport(job) }, tone = SoonYellow)
            }
        }
        if (!r.sorted) return@Column
        if (r.escalate_now == true) EscalateBanner()
        ConsultLine(r.consult)
        // Only the short "check, don't miss" list: anything longer is on the job's own screen.
        val checks = r.checkList
        val done = r.done.orEmpty().toSet()
        if (checks.isNotEmpty()) {
            if (expanded) {
                checks.forEachIndexed { i, c -> WorkupRow(c, "", i in done) { vm.toggleWorkupStep(job, i) } }
            } else {
                val left = checks.filterIndexed { i, _ -> i !in done }
                Text(
                    if (left.isEmpty()) "All checked" else "Check: " + left.joinToString(" · "),
                    style = MaterialTheme.typography.labelMedium,
                    color = TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun EscalateBanner() {
    Text(
        "ESCALATE NOW: call the reg / MET before you walk over",
        style = MaterialTheme.typography.labelLarge,
        color = UrgentRed,
        fontWeight = FontWeight.Bold,
        modifier =
            Modifier
                .fillMaxWidth()
                .background(UrgentRed.copy(alpha = 0.18f), RoundedCornerShape(Radius.sm))
                .padding(horizontal = 8.dp, vertical = 6.dp),
    )
}

@Composable
private fun WorkupRow(
    step: String,
    tag: String,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(vertical = 2.dp),
    ) {
        Icon(
            if (checked) Icons.Filled.CheckBox else Icons.Filled.CheckBoxOutlineBlank,
            contentDescription = if (checked) "Done" else "Not done",
            tint = if (checked) Accent else TextSecondary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            step,
            style = MaterialTheme.typography.bodyMedium,
            color = if (checked) TextSecondary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        if (tag.isNotBlank()) Text(tag, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
    }
}

/** Everything the import knows, on the job's own screen. */
@Composable
fun AiJobSection(
    job: Job,
    vm: MainViewModel,
) {
    val importing = vm.importing.collectAsStateValue()
    val r = remember(job.aiJson) { ImportResult.fromJson(job.aiJson) } ?: return
    var showSource by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        // Your own words first: they are never changed by Tidy or Claude.
        r.original?.takeIf { it.isNotBlank() && it != job.text }?.let { YourWords(job.id, it, vm) }
        when {
            job.aiSource != null -> SectionLabel("FROM PHOTO", tone = Accent)
            r.sorted -> SectionLabel("SORTED BY CLAUDE", tone = Accent)
        }
        if (job.id in importing) {
            Text("Sorting with Claude…", color = TextSecondary)
        } else if (job.aiPending) {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalAlignment = Alignment.CenterVertically) {
                NsChip("AI PENDING", SoonYellow, strong = true)
                NsAction("Retry", { vm.retryImport(job) }, tone = SoonYellow)
            }
        }
        r.local?.let { l ->
            val who = listOfNotNull(l.initials, l.mrn?.let { "MRN $it" }, l.age?.takeIf { it.isNotBlank() }?.let { "${it}yo" })
                .filter { it.isNotBlank() }
            if (who.isNotEmpty()) Text(who.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        }
        if (r.sorted) {
            if (r.escalate_now == true) EscalateBanner()
            r.priority_reason?.takeIf { it.isNotBlank() }?.let { Text("${r.priority?.uppercase()}: $it", style = MaterialTheme.typography.bodyMedium) }
            r.due_by?.takeIf { it.isNotBlank() }?.let { Text("Due $it", style = MaterialTheme.typography.bodyMedium, color = UrgentRed) }
            ConsultLine(r.consult)
            r.checks?.takeIf { it.isNotEmpty() }?.let { checks ->
                SectionLabel("CHECK, DON'T MISS")
                val done = r.done.orEmpty().toSet()
                checks.forEachIndexed { i, c -> WorkupRow(c, "", i in done) { vm.toggleWorkupStep(job, i) } }
            }
            Bullets("RED FLAGS", r.red_flags, UrgentRed)
            val steps = if (r.checks == null) r.workup.orEmpty() else emptyList()
            if (steps.isNotEmpty()) {
                SectionLabel("WORKUP")
                val done = r.done.orEmpty().toSet()
                steps.forEachIndexed { i, s ->
                    Column {
                        WorkupRow(s.step.orEmpty(), whenLabel(s.`when`), i in done) { vm.toggleWorkupStep(job, i) }
                        s.why?.takeIf { it.isNotBlank() }?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = TextSecondary, modifier = Modifier.padding(start = 24.dp))
                        }
                    }
                }
            }
            Bullets("ASK THE NURSE", r.questions_to_ask)
            Bullets("NOT IN THE TEXT", r.missing_info)
            r.patient?.let { p ->
                val lines =
                    listOfNotNull(
                        listOfNotNull(p.age, p.sex, p.team).filter { it.isNotBlank() }.joinToString(" · ").takeIf { it.isNotBlank() },
                        p.issue?.takeIf { it.isNotBlank() }?.let { "Issue: $it" },
                        p.obs?.takeIf { it.isNotBlank() }?.let { "Obs: $it" },
                        p.background?.takeIf { it.isNotEmpty() }?.let { "Bg: " + it.joinToString(", ") },
                        p.results?.takeIf { it.isNotEmpty() }?.let { "Results: " + it.joinToString(", ") },
                        p.relevant_meds?.takeIf { it.isNotEmpty() }?.let { "Meds: " + it.joinToString(", ") },
                    )
                if (lines.isNotEmpty()) Bullets("PATIENT", lines)
            }
            Text(
                "Confidence ${r.confidence ?: "?"} · ${r.model ?: ""}",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
            )
        }
        if (r.isReview) {
            ReviewNoteSection(job, r, vm)
            NsAction("Not a review", { vm.setReview(job.id, false) }, modifier = Modifier.fillMaxWidth())
        } else {
            MakeReviewButton(job, vm)
        }
        job.aiSource?.let { src ->
            NsAction(if (showSource) "Hide what was sent" else "Show what was sent", { showSource = !showSource })
            if (showSource) Text(src, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
    }
}

/** Your own words for a job, before any tidy: select, copy, cut or change them. Stays on the phone. */
@Composable
private fun YourWords(
    jobId: String,
    saved: String,
    vm: MainViewModel,
) {
    var words by remember(jobId) { mutableStateOf(saved) }
    LaunchedEffect(words) {
        kotlinx.coroutines.delay(700)
        if (words.isNotBlank() && words != saved) vm.saveOriginal(jobId, words)
    }
    SectionLabel("YOUR WORDS")
    OutlinedTextField(
        value = words,
        onValueChange = { words = it },
        textStyle = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.fillMaxWidth(),
    )
    NsAction("Put your words back on the board", { vm.restoreOriginal(jobId, words) }, modifier = Modifier.fillMaxWidth())
}

/** Any job, typed or imported, can become a review: S, O/E, Impression, Plan and a DHR note. */
@Composable
fun MakeReviewButton(
    job: Job,
    vm: MainViewModel,
) {
    NsAction("Make it a review", { vm.setReview(job.id, true) }, tone = Accent, modifier = Modifier.fillMaxWidth())
}

/**
 * Your review, typed rough, and the DHR note Claude cleans it into. The note says
 * what you wrote and nothing more; names and numbers are hidden before it goes.
 */
@Composable
private fun ReviewNoteSection(
    job: Job,
    r: ImportResult,
    vm: MainViewModel,
) {
    val context = LocalContext.current
    val noting = vm.noting.collectAsStateValue()
    var s by remember(job.id) { mutableStateOf(r.review?.s.orEmpty()) }
    var oe by remember(job.id) { mutableStateOf(r.review?.oe.orEmpty()) }
    var imp by remember(job.id) { mutableStateOf(r.review?.impression.orEmpty()) }
    var plan by remember(job.id) { mutableStateOf(r.review?.plan.orEmpty()) }
    val note = r.review?.note.orEmpty()
    val review = com.nightshift.tracker.ai.JobReview(s, oe, imp, plan, note)
    LaunchedEffect(s, oe, imp, plan) {
        kotlinx.coroutines.delay(700)
        vm.saveJobReview(job.id, review)
    }
    val unticked = r.checkList.size - r.done.orEmpty().count { it in r.checkList.indices }

    SectionLabel("YOUR REVIEW")
    listOf(
        Triple("S: what they or the nurse said", s) { v: String -> s = v },
        Triple("O/E", oe) { v: String -> oe = v },
        Triple("Impression", imp) { v: String -> imp = v },
        Triple("Plan", plan) { v: String -> plan = v },
    ).forEach { (label, value, set) ->
        OutlinedTextField(
            value = value,
            onValueChange = set,
            label = { Text(label) },
            minLines = 2,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    if (unticked > 0 && review.ready) {
        Text(
            "$unticked ${if (unticked == 1) "check" else "checks"} above not ticked yet.",
            style = MaterialTheme.typography.bodySmall,
            color = SoonYellow,
        )
    }
    NsAction(
        when {
            job.id in noting -> "Writing note…"
            note.isNotBlank() -> "Rewrite DHR note"
            else -> "Write DHR note"
        },
        { vm.writeNote(job.id, review) },
        tone = Accent,
        filled = note.isBlank(),
        enabled = review.ready && job.id !in noting,
        modifier = Modifier.fillMaxWidth(),
    )
    if (!review.ready) {
        Text(
            "Fill in S or O/E, and Impression, to write the note.",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
        )
    }
    if (note.isNotBlank()) {
        SectionLabel("DHR NOTE", tone = Accent)
        androidx.compose.foundation.text.selection.SelectionContainer {
            Text(
                note,
                style = MaterialTheme.typography.bodyMedium,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .background(Surface1, RoundedCornerShape(Radius.sm))
                        .padding(Space.sm),
            )
        }
        NsAction(
            "Copy note",
            {
                com.nightshift.tracker.ui.reviews.copyToClipboard(context, "DHR note", note)
                Toast.makeText(context, "Note copied", Toast.LENGTH_SHORT).show()
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun Bullets(
    title: String,
    items: List<String>?,
    tone: androidx.compose.ui.graphics.Color? = null,
) {
    if (items.isNullOrEmpty()) return
    SectionLabel(title, tone = tone ?: TextSecondary)
    items.forEach {
        Text("• $it", style = MaterialTheme.typography.bodyMedium, color = tone ?: MaterialTheme.colorScheme.onSurface)
    }
}

/**
 * The board's "AI import" button: camera or gallery, then on-device OCR, then
 * the review screen. Nothing leaves the phone from here; only Send on the
 * review screen does that.
 */
@Composable
fun RowScope.AiImportButton(vm: MainViewModel) {
    val context = LocalContext.current
    var choose by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<String?>(null) }
    // Pages read so far for one job, and the camera files that go with them.
    val pages = remember { mutableStateListOf<com.nightshift.tracker.ai.OcrRead>() }
    val files = remember { mutableStateListOf<String>() }
    var askMore by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf(0) }

    fun finish() {
        askMore = false
        if (pages.isEmpty()) return
        vm.startImport(pages.toList(), files.toList())
        pages.clear()
        files.clear()
    }

    fun read(uri: android.net.Uri, cameraFile: String?, then: () -> Unit) {
        reading++
        TextScan.readLaidOut(
            context = context,
            uri = uri,
            onDone = { read ->
                reading--
                if (read.text.isBlank()) {
                    cameraFile?.let { runCatching { PhotoStore.file(context, it).delete() } }
                    Toast.makeText(context, "Couldn't read any text in that photo", Toast.LENGTH_SHORT).show()
                } else {
                    pages += read
                    cameraFile?.let { files += it }
                }
                then()
            },
            onError = { message ->
                reading--
                cameraFile?.let { runCatching { PhotoStore.file(context, it).delete() } }
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                then()
            },
        )
    }

    val camera =
        rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
            val name = pending
            pending = null
            if (name == null) return@rememberLauncherForActivityResult
            if (!taken) {
                runCatching { PhotoStore.file(context, name).delete() }
                // Backing out of the camera after a page or two finishes with what you have.
                if (pages.isNotEmpty()) askMore = true
                return@rememberLauncherForActivityResult
            }
            read(PhotoStore.uriFor(context, name), name) { if (pages.isNotEmpty()) askMore = true }
        }

    fun shoot() {
        val name = "scan-" + PhotoStore.newFileName()
        pending = name
        runCatching { camera.launch(PhotoStore.uriFor(context, name)) }
            .onFailure {
                pending = null
                Toast.makeText(context, "No camera on this phone", Toast.LENGTH_SHORT).show()
            }
    }

    // Up to 6 photos at once from the gallery, all for one job.
    val gallery =
        rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(6)) { uris ->
            if (uris.isEmpty()) return@rememberLauncherForActivityResult
            var left = uris.size
            uris.forEach { uri -> read(uri, null) { left--; if (left == 0) finish() } }
        }

    BarButton(label = "Import", onClick = { choose = true }, icon = { ImportIcon() }, tone = Accent)
    if (choose) {
        AlertDialog(
            onDismissRequest = { choose = false },
            title = { Text("Import from photos") },
            text = {
                Text(
                    "One job from one or more photos of the same patient. The text is read on this phone." +
                        if (vm.hasImportKey()) "" else "\n\nNo API key yet: add one in Settings, AI IMPORT.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    choose = false
                    shoot()
                }) { Text("Camera") }
            },
            dismissButton = {
                TextButton(onClick = {
                    choose = false
                    gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }) { Text("Gallery") }
            },
        )
    }
    if (askMore && reading == 0) {
        AlertDialog(
            onDismissRequest = { finish() },
            title = { Text(if (pages.size == 1) "1 photo read" else "${pages.size} photos read") },
            text = { Text("Add another page for the same patient, or import now.") },
            confirmButton = { TextButton(onClick = { finish() }) { Text("Import") } },
            dismissButton = {
                TextButton(onClick = {
                    askMore = false
                    shoot()
                }) { Text("Add page") }
            },
        )
    }
}

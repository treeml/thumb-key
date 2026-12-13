package com.nightshift.tracker.ui.jobs

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Bed
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Schedule
import com.nightshift.tracker.ai.ImportPrefs
import com.nightshift.tracker.ai.ImportResult
import com.nightshift.tracker.ui.photos.ShiftPhotos
import com.nightshift.tracker.ui.settings.ShiftSetupDialog
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.UnfoldLess
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.unit.dp
import com.nightshift.tracker.data.Bed
import com.nightshift.tracker.data.Job
import com.nightshift.tracker.data.Review
import com.nightshift.tracker.ui.MainViewModel
import com.nightshift.tracker.ui.board.BoardItem
import com.nightshift.tracker.ui.board.boardOrder
import com.nightshift.tracker.ui.capture.CaptureBar
import com.nightshift.tracker.ui.capture.bedLabel
import com.nightshift.tracker.ui.components.ArmedDeleteButton
import com.nightshift.tracker.ui.components.DbTextField
import com.nightshift.tracker.ui.design.NsAction
import com.nightshift.tracker.ui.design.NsChip
import com.nightshift.tracker.ui.design.Radius
import com.nightshift.tracker.ui.design.Space
import com.nightshift.tracker.ui.design.dueColor
import com.nightshift.tracker.ui.design.dueText
import com.nightshift.tracker.ui.design.isOverdue
import com.nightshift.tracker.ui.design.rememberNow
import com.nightshift.tracker.ui.design.rememberTick
import com.nightshift.tracker.ui.settings.AppSettings
import com.nightshift.tracker.ui.reviews.CompletedReviewRow
import com.nightshift.tracker.ui.theme.Accent
import com.nightshift.tracker.ui.theme.Outline
import com.nightshift.tracker.ui.theme.RoutineGreen
import com.nightshift.tracker.ui.theme.SoonYellow
import com.nightshift.tracker.ui.theme.Surface1
import com.nightshift.tracker.ui.theme.Surface2
import com.nightshift.tracker.ui.theme.TextSecondary
import com.nightshift.tracker.ui.theme.UrgentRed
import androidx.compose.ui.text.font.FontWeight

/**
 * Beds sort naturally: 2 before 10, letters after numbers.
 * A plain string sort puts bed 10 before bed 2, which is exactly the kind of
 * small wrongness that makes a list feel untrustworthy on a round.
 */
internal fun bedRank(label: String): Pair<Int, String> {
    val trimmed = label.trim()
    if (trimmed.isEmpty()) return Int.MAX_VALUE to ""
    val leadingNumber = trimmed.takeWhile { it.isDigit() }.toIntOrNull()
    return (leadingNumber ?: (Int.MAX_VALUE - 1)) to trimmed.lowercase()
}

/**
 * The board: everything outstanding, jobs and reviews together, under the bed
 * it belongs to.
 *
 * They were on separate tabs, which meant the answer to "what have I still got
 * on?" lived in two places and you had to remember to check the other one. A
 * clinical review is a thing you have to do; so is chasing a potassium. The
 * only real difference is what opens when you tap it.
 */
@Composable
fun BoardTab(
    vm: MainViewModel,
    generation: Int,
) {
    val jobs = vm.jobs.collectAsStateValue()
    val reviews = vm.reviews.collectAsStateValue()
    val beds = vm.beds.collectAsStateValue()
    val seed = vm.captureSeed.collectAsStateValue()
    val target = vm.captureTarget.collectAsStateValue()
    val phrases = vm.quickPhrases.collectAsStateValue()
    val receipt = vm.captureReceipt.collectAsStateValue()
    // Ticks, so the board re-sorts itself as deadlines come round.
    val now = rememberNow()

    val items =
        jobs.filter { it.status != 2 }.map { BoardItem.JobItem(it) } +
            reviews.filter { !it.done }.map { BoardItem.ReviewItem(it) }
    val doneJobs = jobs.filter { it.status == 2 }
    val doneReviews = reviews.filter { it.done }
    val doneCount = doneJobs.size + doneReviews.size

    var showCompleted by rememberSaveable { mutableStateOf(false) }
    // The ID, never the row. Holding a Bed here meant the dialog edited a
    // snapshot taken when it opened, and wrote every one of that snapshot's
    // fields back on each keystroke.
    var editingBedId by rememberSaveable { mutableStateOf<String?>(null) }
    var watchOnly by rememberSaveable { mutableStateOf(false) }
    val focused = vm.focusedBed.collectAsStateValue()
    val photoOwners = vm.photoOwners.collectAsStateValue()
    val expanded by AppSettings.expandRows.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val undoLabel = vm.undoLabel.collectAsStateValue()
    val canRestoreTidy = vm.canRestoreTidy.collectAsStateValue()
    val tidying = vm.tidying.collectAsStateValue()
    val shiftPhotos = vm.shiftPhotos.collectAsStateValue()
    val archivedPhotos = vm.archivedPhotos.collectAsStateValue()
    var showPhotos by rememberSaveable { mutableStateOf(false) }
    // One list, most urgent first, with the bed on each row; or the usual list under each bed.
    var byUrgency by rememberSaveable { mutableStateOf(false) }
    val hasKey = remember(generation) { ImportPrefs.hasKey(context) }
    var askSetup by rememberSaveable { mutableStateOf(ImportPrefs.hasKey(context) && ImportPrefs.level(context) == null) }

    val watchedLabels =
        beds.filter { it.watch }.map { it.label.trim().uppercase() }.toSet()

    // Group by the bed text itself rather than by a bed row, so a review that
    // only ever had "56" typed into it still files under bed 56.
    val grouped = items.groupBy { it.bedText.trim().uppercase() }
    val bedGroups =
        grouped.keys
            .filter { it.isNotBlank() }
            .filter { !watchOnly || it in watchedLabels }
            .filter { focused == null || it.equals(focused.trim(), ignoreCase = true) }
            .sortedWith(
                // Watched beds first: the whole point of flagging someone is not
                // having to go looking for them.
                compareBy(
                    { if (it in watchedLabels) 0 else 1 },
                    { bedRank(it).first },
                    { bedRank(it).second },
                ),
            )
    val loose = if (watchOnly || focused != null) emptyList() else grouped[""].orEmpty()

    ImportReviewDialog(vm)

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().weight(1f)) {
            LazyColumn(
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item(key = "board-actions") {
                    Column(verticalArrangement = Arrangement.spacedBy(Space.sm), modifier = Modifier.padding(bottom = 4.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            AiImportButton(vm)
                            if (hasKey && items.any { it is BoardItem.JobItem }) {
                                BarButton(
                                    label = if (tidying) "Tidying" else "Tidy",
                                    onClick = { vm.tidyBoard() },
                                    icon = { Icon(Icons.Filled.AutoFixHigh, contentDescription = "Tidy the board", modifier = Modifier.size(22.dp)) },
                                    tone = Accent,
                                    enabled = !tidying,
                                )
                            }
                            if (undoLabel != null) {
                                BarButton(
                                    label = "Undo",
                                    onClick = { vm.undoLast() },
                                    icon = { Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo", modifier = Modifier.size(22.dp)) },
                                )
                            }
                            if (canRestoreTidy) {
                                // Stays all shift: the board as it was before the first Tidy.
                                BarButton(
                                    label = "Pre-Tidy",
                                    onClick = { vm.restoreBeforeTidy() },
                                    icon = { Icon(Icons.Filled.Restore, contentDescription = "Restore board from before Tidy", modifier = Modifier.size(22.dp)) },
                                )
                            }
                            BarButton(
                                label = if (byUrgency) "Urgent" else "By bed",
                                onClick = { byUrgency = !byUrgency },
                                icon = {
                                    Icon(
                                        if (byUrgency) Icons.Filled.Schedule else Icons.Filled.Bed,
                                        contentDescription = if (byUrgency) "Sorted by urgency" else "Sorted by bed",
                                        modifier = Modifier.size(22.dp),
                                    )
                                },
                                tone = Accent,
                                filled = byUrgency,
                            )
                            if (shiftPhotos.isNotEmpty() || archivedPhotos.isNotEmpty()) {
                                BarButton(
                                    label = if (shiftPhotos.isNotEmpty()) "Photos ${shiftPhotos.size}" else "Photos",
                                    onClick = { showPhotos = true },
                                    icon = { Icon(Icons.Filled.PhotoLibrary, contentDescription = "Photos", modifier = Modifier.size(22.dp)) },
                                )
                            }
                            BarButton(
                                label = if (expanded) "Full" else "1 line",
                                onClick = { AppSettings.setExpandRows(context, !expanded) },
                                icon = {
                                    Icon(
                                        if (expanded) Icons.Filled.UnfoldLess else Icons.Filled.UnfoldMore,
                                        contentDescription = if (expanded) "Full text" else "One line",
                                        modifier = Modifier.size(22.dp),
                                    )
                                },
                                filled = expanded,
                            )
                            if (watchedLabels.isNotEmpty()) {
                                BarButton(
                                    label = "Watch ${watchedLabels.size}",
                                    onClick = { watchOnly = !watchOnly },
                                    icon = {
                                        Icon(
                                            if (watchOnly) Icons.Filled.Star else Icons.Filled.StarBorder,
                                            contentDescription = "Watched beds",
                                            modifier = Modifier.size(22.dp),
                                        )
                                    },
                                    tone = SoonYellow,
                                    filled = watchOnly,
                                )
                            }
                        }
                        if (focused != null) {
                            NsAction(
                                label = "${bedLabel(focused)}  ✕",
                                onClick = { vm.focusBed(null) },
                                tone = Accent,
                                filled = true,
                            )
                        }
                    }
                }

                if (focused != null && bedGroups.isEmpty()) {
                    item(key = "focus-empty") {
                        Text(
                            "Nothing on ${bedLabel(focused)} right now.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 20.dp),
                        )
                    }
                } else if (items.isEmpty()) {
                    item {
                        Text(
                            "Nothing on the list.\n\nType it all into one line below — " +
                                "\"b56 MB 122484 chase potassium 0400\" — and the bed, the " +
                                "patient, the MRN and the alarm come out of it.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 24.dp),
                        )
                    }
                }

                if (byUrgency) {
                    val bedsByLabel = beds.associateBy { it.label.trim().uppercase() }
                    val flat =
                        items
                            .filter { !watchOnly || it.bedText.trim().uppercase() in watchedLabels }
                            .filter { focused == null || it.bedText.trim().equals(focused.trim(), ignoreCase = true) }
                    items(boardOrder(flat, now), key = { it.key }) { item ->
                        val bed = bedsByLabel[item.bedText.trim().uppercase()]
                        val tag =
                            listOfNotNull(
                                item.bedText.takeIf { it.isNotBlank() }?.let { bedLabel(it) },
                                bed?.patientName?.takeIf { it.isNotBlank() },
                            ).joinToString(" · ")
                        BoardRow(item = item, vm = vm, now = now, photoOwners = photoOwners, expanded = expanded, bedTag = tag)
                    }
                } else {
                bedGroups.forEach { key ->
                    val groupItems = grouped[key].orEmpty()
                    val bed = beds.firstOrNull { it.label.trim().equals(key, ignoreCase = true) }
                    item(key = "bed-$key") {
                        BedHeader(
                            label = groupItems.first().bedText,
                            bed = bed,
                            items = groupItems,
                            now = now,
                            onEdit = { bed?.let { editingBedId = it.id } },
                            onToggleWatch = { bed?.let { vm.toggleWatch(it) } },
                            onAdd = { vm.openPad(bed?.label ?: groupItems.first().bedText) },
                        )
                    }
                    items(boardOrder(groupItems, now), key = { it.key }) { item ->
                        BoardRow(item = item, vm = vm, now = now, photoOwners = photoOwners, expanded = expanded)
                    }
                }

                if (loose.isNotEmpty()) {
                    item(key = "loose-header") { GroupHeading("NO BED (${loose.size})") }
                    items(boardOrder(loose, now), key = { it.key }) { item ->
                        BoardRow(item = item, vm = vm, now = now, photoOwners = photoOwners, expanded = expanded)
                    }
                }
                }

                if (doneCount > 0) {
                    item(key = "completed-drawer") {
                        Box(Modifier.padding(top = 12.dp)) {
                            CompletedDrawerHeader(
                                title = "Completed ($doneCount)",
                                expanded = showCompleted,
                                onToggle = { showCompleted = !showCompleted },
                            )
                        }
                    }
                    if (showCompleted) {
                        items(doneJobs, key = { "done-job-${it.id}" }) { job ->
                            CompletedJobRow(job = job, vm = vm)
                        }
                        items(doneReviews, key = { "done-rev-${it.id}" }) { review ->
                            CompletedReviewRow(review = review, vm = vm)
                        }
                    }
                }
            }
        }

        CaptureBar(
            onCapture = { vm.captureJob(it) },
            seed = seed,
            onSeedConsumed = { vm.clearCaptureSeed() },
            targetLabel = target?.label,
            knownBeds = beds.map { it.label },
            onJump = { vm.focusBed(it) },
            quickPhrases = phrases,
            onScan = { line, body -> vm.captureScan(line, body) },
            onPad = { vm.openPad(target?.label) },
            receipt = receipt?.summary,
            onUndoReceipt = { vm.undoCapture() },
        )
    }

    if (showPhotos) ShiftPhotos(vm = vm, generation = generation, onDismiss = { showPhotos = false })
    if (askSetup) ShiftSetupDialog(onDone = { askSetup = false })

    // Looked up live every recomposition, so the dialog always shows and edits
    // the bed as it actually is.
    editingBedId?.let { id ->
        val bed = beds.firstOrNull { it.id == id }
        if (bed == null) {
            editingBedId = null
        } else {
            BedDialog(
                bed = bed,
                generation = generation,
                onDismiss = { editingBedId = null },
                onEdit = { change -> vm.editBed(id, change) },
                onDelete = {
                    vm.deleteBedWithUndo(bed)
                    editingBedId = null
                },
                onExport = {
                    vm.openPatientExport(bed.label)
                    editingBedId = null
                },
            )
        }
    }
}

@Composable
private fun GroupHeading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = TextSecondary,
        modifier = Modifier.padding(start = 6.dp, top = 12.dp, bottom = 2.dp),
    )
}

/**
 * The bed line: location, who is in it, and how much is outstanding — all of
 * which the capture bar filled in on its own. Tap it to correct any of that.
 */
@Composable
private fun BedHeader(
    label: String,
    bed: Bed?,
    items: List<BoardItem>,
    now: Long,
    onEdit: () -> Unit,
    onToggleWatch: () -> Unit,
    onAdd: () -> Unit,
) {
    val overdue = items.count { isOverdue(it.dueAt, now) }
    val urgent = items.count { it.priority == 1 }
    // Name and MRN are laid out separately on purpose. Joined into one line
    // the MRN was the half that got ellipsized away, which is how a number
    // the user had typed in came to look like a number the app had eaten.
    val who = bed?.patientName?.takeIf { it.isNotBlank() }
    val mrn = bed?.mrn?.takeIf { it.isNotBlank() }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(top = 12.dp)
                .clickable(enabled = bed != null, onClick = onEdit)
                .padding(start = 6.dp, end = 6.dp, bottom = 2.dp),
    ) {
        Text(
            bedLabel(label),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        if (who != null) {
            // Who it is matters as much as where: same size as the bed, not a footnote.
            Text(
                who,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        if (mrn != null) {
            // No weight, so it never gives up room: a long name shortens
            // before the MRN loses a single digit.
            Text(
                mrn,
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
                maxLines = 1,
            )
        }
        // Whose patient this is, where any of their items says so.
        val team = items.map { it.team.trim() }.filter { it.isNotEmpty() }.distinct().joinToString("/")
        if (team.isNotEmpty()) NsChip(team, Accent)
        Box(Modifier.weight(1f))
        when {
            overdue > 0 -> NsChip("$overdue overdue", UrgentRed, strong = true)
            urgent > 0 -> NsChip("$urgent urgent", UrgentRed)
        }
        // Straight to the quick-add pad with this bed already chosen. Its own
        // 44dp target, like the star: the heading beside it opens the bed's
        // details, and the two must not be one tap apart by accident.
        Icon(
            Icons.Filled.Add,
            contentDescription = "Quick add for this bed",
            tint = MaterialTheme.colorScheme.primary,
            modifier =
                Modifier
                    .size(44.dp)
                    .clickable(onClick = onAdd)
                    .padding(11.dp),
        )
        // One tap, on the heading itself. A worry you have to open a dialog to
        // record is a worry that goes unrecorded.
        Icon(
            if (bed?.watch == true) Icons.Filled.Star else Icons.Filled.StarBorder,
            contentDescription = if (bed?.watch == true) "Stop watching" else "Watch this patient",
            tint = if (bed?.watch == true) SoonYellow else Outline,
            modifier =
                Modifier
                    // 44dp of tappable area around a 20dp glyph. It sits right
                    // next to the heading, which opens the bed dialog, so the
                    // two need real separation or one becomes the other.
                    .size(44.dp)
                    .clickable(enabled = bed != null, onClick = onToggleWatch)
                    .padding(12.dp),
        )
    }
}

/**
 * One outstanding thing, one line — job or review.
 *
 * Swipe left to finish, swipe right to flag urgent (and again to put it back).
 * Tap opens it full screen. Nothing is editable here, which is the point: this
 * list is for reading and scrolling past, not for typing into.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun BoardRow(
    item: BoardItem,
    vm: MainViewModel,
    now: Long,
    photoOwners: Set<String> = emptySet(),
    expanded: Boolean = false,
    bedTag: String? = null,
) {
    val tick = rememberTick()
    val aiJson = (item as? BoardItem.JobItem)?.job?.aiJson
    val ai = remember(aiJson) { ImportResult.fromJson(aiJson) }
    val typeIcon = jobTypeIcon(ai?.job_type)
    val due = item.dueAt
    val overdue = isOverdue(due, now)
    val urgency = dueColor(due, item.priority, now)

    val dismiss =
        rememberSwipeToDismissBoxState(
            confirmValueChange = { value ->
                when (value) {
                    SwipeToDismissBoxValue.EndToStart -> {
                        tick()
                        when (item) {
                            is BoardItem.JobItem -> vm.completeJob(item.job)
                            is BoardItem.ReviewItem -> vm.completeReview(item.review)
                        }
                        true
                    }
                    SwipeToDismissBoxValue.StartToEnd -> {
                        tick()
                        val flipped = if (item.priority == 1) 2 else 1
                        when (item) {
                            is BoardItem.JobItem -> vm.flipPriority(item.job)
                            is BoardItem.ReviewItem -> vm.updateReview(item.review.copy(priority = flipped))
                        }
                        false
                    }
                    SwipeToDismissBoxValue.Settled -> false
                }
            },
        )

    SwipeToDismissBox(
        state = dismiss,
        backgroundContent = { SwipeBackdrop(dismiss.dismissDirection, item.priority) },
    ) {
      Column {
        Row(
            verticalAlignment = if (expanded) Alignment.Top else Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .background(
                        if (due != null) urgency.copy(alpha = 0.10f) else Surface1,
                        RoundedCornerShape(Radius.sm),
                    ).combinedClickable(
                        onClick = {
                            when (item) {
                                is BoardItem.JobItem -> vm.openJob(item.job)
                                is BoardItem.ReviewItem -> vm.openReview(item.review)
                            }
                        },
                        // Long-press flags it for handover. Both swipes are
                        // already spoken for and the row has no space left for
                        // a third button without becoming the cramped thing it
                        // replaced — and a press costs no layout at all.
                        onLongClick = {
                            tick()
                            when (item) {
                                is BoardItem.JobItem -> vm.toggleHandover(item.job)
                                is BoardItem.ReviewItem -> vm.toggleHandover(item.review)
                            }
                        },
                    ).padding(horizontal = 10.dp, vertical = 10.dp),
        ) {
            Box(
                Modifier
                    .width(3.dp)
                    .height(20.dp)
                    .background(urgency, RoundedCornerShape(2.dp)),
            )
            if (typeIcon != null) {
                Icon(typeIcon, contentDescription = ai?.job_type, tint = urgency.takeIf { due != null || item.priority == 1 } ?: TextSecondary, modifier = Modifier.size(16.dp))
            }
            if (ai?.job_type in REVIEW_TYPES) {
                // Claude decided this one means going to see the patient.
                NsChip("REVIEW", Accent)
            }
            if (item is BoardItem.JobItem && item.job.id in photoOwners) {
                Icon(Icons.Filled.PhotoCamera, contentDescription = "Has a photo", tint = TextSecondary, modifier = Modifier.size(14.dp))
            }
            if (item is BoardItem.ReviewItem) {
                // The one thing that has to be obvious at a glance: this is a
                // patient to go and see, not a task to tick off.
                NsChip("REVIEW", Accent)
                if (item.review.id in photoOwners) {
                    // Otherwise you have to open a review to find out it has one.
                    Icon(
                        Icons.Filled.PhotoCamera,
                        contentDescription = "Has a photo",
                        tint = TextSecondary,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
            Column(Modifier.weight(1f)) {
                if (!bedTag.isNullOrBlank()) {
                    Text(
                        bedTag,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    item.title,
                    style = MaterialTheme.typography.bodyMedium,
                    // Expanded means every word. A clipped line is fine for
                    // scanning and useless for a job you pasted a result into.
                    maxLines = if (expanded) Int.MAX_VALUE else 1,
                    overflow = if (expanded) TextOverflow.Clip else TextOverflow.Ellipsis,
                )
            }
            if (item.handover) {
                Icon(
                    Icons.Filled.Flag,
                    contentDescription = "Flagged for handover",
                    tint = SoonYellow,
                    modifier = Modifier.size(14.dp),
                )
            }
            // Started but not finished. This was a faint "···" that read as
            // nothing at all at arm's length in a corridor; a letter you can
            // actually see is the difference between knowing you have already
            // been to a patient and going back twice.
            if (item.inProgress) {
                NsChip("P", MaterialTheme.colorScheme.primary, strong = true)
            }
            if (due != null) {
                Icon(Icons.Filled.Schedule, contentDescription = null, tint = urgency, modifier = Modifier.size(14.dp))
                Text(
                    dueText(due, now),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = urgency,
                    maxLines = 1,
                )
            } else if (item is BoardItem.JobItem && item.job.aiJson != null && item.priority < 3) {
                // An imported job with no time on it still says when: now, or soon (within the hour).
                Text(
                    if (item.priority == 1) "NOW" else "SOON",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = urgency,
                    maxLines = 1,
                )
            }
            Icon(
                Icons.Filled.ChevronRight,
                contentDescription = "Open",
                tint = if (overdue) urgency else Outline,
                modifier = Modifier.width(18.dp),
            )
        }

        // Pushing a blown timer out used to take five taps through the detail
        // screen and a dialog. It is the single most common thing you do to an
        // overdue job, and only overdue rows carry the cost of showing it.
        if (item is BoardItem.JobItem && item.job.aiJson != null) {
            AiCardLines(item.job, vm, expanded)
        }
        if (overdue && item is BoardItem.JobItem) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Space.sm),
                modifier = Modifier.padding(start = 16.dp, end = 10.dp, bottom = 8.dp),
            ) {
                NsAction("+10", { vm.snoozeJob(item.job, 10) }, tone = UrgentRed)
                NsAction("+30", { vm.snoozeJob(item.job, 30) }, tone = UrgentRed)
                NsAction("Clear", { vm.setJobTimer(item.job, null) })
            }
        }
      }
    }
}

/** What sits behind a row mid-swipe, so the gesture says what it will do. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwipeBackdrop(
    direction: SwipeToDismissBoxValue,
    priority: Int,
) {
    val (tone, label, align) =
        when (direction) {
            SwipeToDismissBoxValue.EndToStart ->
                Triple(RoutineGreen, "DONE ✓", Alignment.CenterEnd as Alignment)
            SwipeToDismissBoxValue.StartToEnd ->
                Triple(
                    UrgentRed,
                    if (priority == 1) "NORMAL" else "URGENT",
                    Alignment.CenterStart as Alignment,
                )
            SwipeToDismissBoxValue.Settled -> return
        }
    Box(
        Modifier
            .fillMaxSize()
            .background(tone.copy(alpha = 0.18f), RoundedCornerShape(Radius.sm))
            .padding(horizontal = Space.lg),
        contentAlignment = align,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = tone)
    }
}

/** Correcting what the capture bar guessed, without a permanent form on screen. */
@Composable
private fun BedDialog(
    bed: Bed,
    generation: Int,
    onDismiss: () -> Unit,
    onEdit: ((Bed) -> Bed) -> Unit,
    onDelete: () -> Unit,
    onExport: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(bedLabel(bed.label)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
                DbTextField(
                    value = bed.label,
                    onCommit = { value -> onEdit { it.copy(label = value) } },
                    label = "Bed",
                    seedKey = "${bed.id}-$generation-label",
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                DbTextField(
                    value = bed.patientName,
                    onCommit = { value -> onEdit { it.copy(patientName = value) } },
                    label = "Patient / initials",
                    seedKey = "${bed.id}-$generation-name",
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                DbTextField(
                    value = bed.mrn,
                    onCommit = { value -> onEdit { it.copy(mrn = value) } },
                    label = "MRN",
                    seedKey = "${bed.id}-$generation-mrn",
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                NsAction(
                    label = "Send this patient's notes",
                    onClick = onExport,
                    icon = Icons.Filled.Share,
                    tone = Accent,
                    filled = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "Removing the bed keeps its jobs — they move to NO BED.",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                )
                ArmedDeleteButton(onConfirmedDelete = onDelete, idleLabel = "Remove bed")
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        containerColor = Surface2,
    )
}

@Composable
fun CompletedDrawerHeader(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier =
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 44.dp)
                .background(Surface2, RoundedCornerShape(Radius.sm))
                .clickable(onClick = onToggle)
                .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.labelLarge,
            color = TextSecondary,
            modifier = Modifier.weight(1f),
        )
        Text(
            if (expanded) "Hide" else "Show",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun CompletedJobRow(
    job: Job,
    vm: MainViewModel,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier =
            Modifier
                .fillMaxWidth()
                .background(Surface1, RoundedCornerShape(Radius.sm))
                .border(1.dp, Outline, RoundedCornerShape(Radius.sm))
                .padding(10.dp),
    ) {
        Text("✓", style = MaterialTheme.typography.bodyMedium, color = RoutineGreen)
        Text(
            (if (job.bed.isNotBlank()) bedLabel(job.bed) + " — " else "") +
                job.text.ifBlank { "(no text)" },
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Box(
            Modifier
                .defaultMinSize(minHeight = 40.dp)
                .background(Surface2, RoundedCornerShape(Radius.sm))
                .clickable { vm.reopenJob(job) }
                .padding(horizontal = 10.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text("Restore", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
        ArmedDeleteButton(onConfirmedDelete = { vm.deleteJobWithUndo(job) }, idleLabel = "Del")
    }
}

// Small helper to keep call sites tidy.
@Composable
fun <T> kotlinx.coroutines.flow.StateFlow<T>.collectAsStateValue(): T = collectAsState().value
